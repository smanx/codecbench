package com.n1.codecbench.codec

import com.n1.codecbench.util.i18n
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import com.n1.codecbench.domain.ClipMeta
import com.n1.codecbench.domain.OutputMode
import com.n1.codecbench.util.RenderCallbackCompat
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport
import kotlin.math.min

/**
 * 解码基准引擎：MediaExtractor 读取测试片源 → MediaCodec(指定 codecName) 解码。
 *  - Surface 输出（默认）：经 DecodeSink(SurfaceTexture + EGL) 消费，配合
 *    OnFrameRenderedListener 获取真实渲染时间；若回调不触发则回退为输出释放时间。
 *  - ByteBuffer 输出（高级选项）：以 dequeueOutputBuffer 返回时间计时并立即释放。
 *
 * 两种运行方式：
 *  - paced=false：不限速连续送帧，测最大吞吐 fps 与首帧延迟
 *  - paced=true ：按目标帧率节拍送帧，逐帧记录 送入→渲染/输出 的延迟
 */
class DecoderEngine(
    private val entry: CodecEntry,
    private val clip: ClipMeta,
    private val outputMode: OutputMode
) {

    fun run(
        frameLimit: Int = clip.frameCount,
        paced: Boolean,
        timeoutMs: Long,
        isCancelled: () -> Boolean = { false }
    ): SessionMetrics {
        val totalFrames = min(frameLimit, clip.frameCount).coerceAtLeast(1)
        val startNs = System.nanoTime()
        var codec: MediaCodec? = null
        var extractor: MediaExtractor? = null
        var sink: DecodeSink? = null
        var cbThread: HandlerThread? = null
        val useSurface = outputMode == OutputMode.SURFACE
        try {
            val renderTimes = ConcurrentHashMap<Long, Long>()
            val releaseTimes = ConcurrentHashMap<Long, Long>()
            val byteTimes = ConcurrentHashMap<Long, Long>()
            val submitTimes = ConcurrentHashMap<Long, Long>()
            val renderedCount = AtomicInteger(0)

            if (useSurface) sink = DecodeSink(clip.width, clip.height)

            val ex = MediaExtractor()
            extractor = ex
            ex.setDataSource(clip.path)
            var track = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until ex.trackCount) {
                val f = ex.getTrackFormat(i)
                val m = f.getString(MediaFormat.KEY_MIME)
                if (m != null && m.startsWith("video/")) {
                    track = i
                    trackFormat = f
                    break
                }
            }
            if (track < 0 || trackFormat == null) throw RuntimeException(i18n("No video track found in test clip", "测试片源中未找到视频轨"))
            ex.selectTrack(track)
            val tf = trackFormat ?: throw RuntimeException(i18n("No video track found in test clip", "测试片源中未找到视频轨"))

            val c = MediaCodec.createByCodecName(entry.name)
            codec = c
            if (useSurface) {
                c.configure(tf, sink!!.surface, null, 0)
            } else {
                c.configure(tf, null, null, 0)
            }
            c.start()

            val thread = HandlerThread("codec-render-cb")
            thread.start()
            cbThread = thread
            val cbHandler = Handler(thread.looper)
            if (useSurface && Build.VERSION.SDK_INT >= 23) {
                runCatching {
                    RenderCallbackCompat.register(c, cbHandler) { ptsUs, nanoTime ->
                        renderTimes[ptsUs] = nanoTime
                        renderedCount.incrementAndGet()
                    }
                }
            }

            val initMs = (System.nanoTime() - startNs) / 1_000_000.0
            val info = MediaCodec.BufferInfo()

            var inputEos = false
            var framesQueued = 0
            var framesReleased = 0
            var eosReceived = false
            var firstSubmitNs = -1L
            var basePtsUs = -1L
            val scheduleStartNs = System.nanoTime()
            val deadlineNs = scheduleStartNs + timeoutMs * 1_000_000L
            var lastProgressNs = System.nanoTime()

            while (true) {
                if (isCancelled()) {
                    return SessionMetrics(initMs = initMs, outputFrames = framesReleased, error = i18n("Cancelled", "已取消"), cancelled = true)
                }
                var progressed = false

                // 1) 送入码流样本（或 EOS）
                if (!inputEos) {
                    if (framesQueued >= totalFrames) {
                        val inIdx = c.dequeueInputBuffer(0L)
                        if (inIdx >= 0) {
                            c.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEos = true
                            progressed = true
                        }
                    } else {
                        val samplePtsUs = ex.sampleTime
                        if (samplePtsUs < 0) {
                            val inIdx = c.dequeueInputBuffer(0L)
                            if (inIdx >= 0) {
                                c.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEos = true
                                progressed = true
                            }
                        } else {
                            if (basePtsUs < 0) basePtsUs = samplePtsUs
                            val targetNs = if (paced) scheduleStartNs + (samplePtsUs - basePtsUs) * 1000L else 0L
                            if (!paced || System.nanoTime() >= targetNs) {
                                val inIdx = c.dequeueInputBuffer(0L)
                                if (inIdx >= 0) {
                                    // 必须写入 MediaCodec 自己的输入缓冲，queueInputBuffer 不接受外部 ByteBuffer
                                    val codecIn = c.getInputBuffer(inIdx)
                                        ?: throw RuntimeException(i18n("Failed to get decoder input buffer", "获取解码器输入缓冲失败"))
                                    codecIn.clear()
                                    val size = ex.readSampleData(codecIn, 0)
                                    if (size < 0) {
                                        c.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        inputEos = true
                                    } else {
                                        if (size > codecIn.capacity()) throw RuntimeException(i18n("Input sample too large: $size", "输入样本过大: $size"))
                                        val flags = if ((ex.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                            MediaCodec.BUFFER_FLAG_KEY_FRAME
                                        } else 0
                                        val now = System.nanoTime()
                                        submitTimes[samplePtsUs] = now
                                        if (firstSubmitNs < 0) firstSubmitNs = now
                                        c.queueInputBuffer(inIdx, 0, size, samplePtsUs, flags)
                                        ex.advance()
                                        framesQueued++
                                    }
                                    progressed = true
                                }
                            }
                        }
                    }
                }

                // 2) 取出解码输出
                while (true) {
                    val outIdx = c.dequeueOutputBuffer(info, 0L)
                    if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        progressed = true
                        continue
                    }
                    if (outIdx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                        progressed = true
                        continue
                    }
                    if (outIdx < 0) break
                    val now = System.nanoTime()
                    val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    val hasData = info.size > 0
                    if (useSurface) {
                        if (hasData || !isEos) {
                            val pts = info.presentationTimeUs
                            releaseTimes[pts] = now
                            c.releaseOutputBuffer(outIdx, true)
                            framesReleased++
                        } else {
                            c.releaseOutputBuffer(outIdx, false)
                        }
                    } else {
                        if (hasData) {
                            byteTimes[info.presentationTimeUs] = now
                            framesReleased++
                        }
                        c.releaseOutputBuffer(outIdx, false)
                    }
                    if (isEos) {
                        eosReceived = true
                        progressed = true
                        break
                    }
                    progressed = true
                }

                // 3) 消费 Surface 输出缓冲，释放解码器输出槽位
                sink?.consume()

                if (progressed) lastProgressNs = System.nanoTime()
                val now = System.nanoTime()
                val idleNs = now - lastProgressNs
                if (eosReceived && (framesReleased >= framesQueued || idleNs > 2_000_000_000L)) break
                // 兜底：所有帧都已输出但个别解码器不回报 EOS 标志
                if (inputEos && framesQueued >= totalFrames && framesReleased >= framesQueued && (eosReceived || idleNs > 500_000_000L)) break
                if (now > deadlineNs) throw RuntimeException(i18n("Decode timeout (${timeoutMs} ms)", "解码超时 (${timeoutMs} ms)"))
                if (!progressed) LockSupport.parkNanos(200_000L)
            }

            // 等待异步渲染回调补齐（OnFrameRenderedListener 稍有延迟）
            if (useSurface) {
                val hadCallbacks = renderedCount.get() > 0
                val waitDeadline = System.nanoTime() + if (hadCallbacks) 2_000_000_000L else 250_000_000L
                while (renderedCount.get() < framesReleased && System.nanoTime() < waitDeadline) {
                    sink?.consume()
                    LockSupport.parkNanos(500_000L)
                }
                sink?.consume()
            }

            // 4) 汇总指标
            val renderMap: Map<Long, Long> = when {
                !useSurface -> byteTimes
                renderTimes.isNotEmpty() -> HashMap<Long, Long>().apply {
                    putAll(releaseTimes)
                    putAll(renderTimes) // 真实渲染时间戳优先
                }
                else -> releaseTimes // 回退：用 releaseOutputBuffer 时间
            }
            val latencies = ArrayList<Double>()
            if (paced) {
                for ((pts, outNs) in renderMap) {
                    val sub = submitTimes[pts] ?: continue
                    val ms = (outNs - sub) / 1_000_000.0
                    if (ms >= 0.0 && ms < 60_000.0) latencies.add(ms)
                }
            }
            var firstRenderNs = Long.MAX_VALUE
            var lastRenderNs = 0L
            for (v in renderMap.values) {
                if (v < firstRenderNs) firstRenderNs = v
                if (v > lastRenderNs) lastRenderNs = v
            }
            val renderedFrames = renderMap.size
            val throughput = if (renderedFrames > 1 && firstSubmitNs > 0 && lastRenderNs > firstSubmitNs) {
                renderedFrames * 1_000_000_000.0 / (lastRenderNs - firstSubmitNs)
            } else 0.0
            val firstFrameMs = if (firstRenderNs != Long.MAX_VALUE && firstRenderNs > startNs) {
                (firstRenderNs - startNs) / 1_000_000.0
            } else 0.0

            return SessionMetrics(
                initMs = initMs,
                firstFrameMs = firstFrameMs,
                latencySamplesMs = latencies,
                throughputFps = throughput,
                outputFrames = renderedFrames
            )
        } catch (t: Throwable) {
            return SessionMetrics(error = t.message ?: t.javaClass.simpleName)
        } finally {
            runCatching { sink?.release() }
            codec?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
            runCatching { extractor?.release() }
            runCatching { cbThread?.quitSafely() }
        }
    }
}
