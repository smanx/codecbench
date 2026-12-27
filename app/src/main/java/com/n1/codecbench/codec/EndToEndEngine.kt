package com.n1.codecbench.codec

import com.n1.codecbench.util.i18n
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import com.n1.codecbench.util.RenderCallbackCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.LockSupport

/**
 * 端到端（编码+解码）引擎：
 * GLES 渲染源帧 → 编码器输入 Surface → 编码输出样本直接送入同配置解码器 →
 * 解码输出 Surface 渲染。延迟 = 解码渲染时刻 - 源帧提交时刻。
 * 同一 impl（硬/软）下编码器与解码器成对使用，不落盘。
 */
class EndToEndEngine(
    private val encoderEntry: CodecEntry,
    private val decoderEntry: CodecEntry,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val bitrate: Int,
    private val iFrameIntervalSec: Int = 1
) {

    fun run(
        totalFrames: Int,
        paced: Boolean,
        timeoutMs: Long,
        isCancelled: () -> Boolean = { false }
    ): SessionMetrics {
        if (totalFrames <= 0) return SessionMetrics(error = i18n("Frame count is 0", "帧数为 0"))
        val startNs = System.nanoTime()
        var enc: MediaCodec? = null
        var dec: MediaCodec? = null
        var renderer: EncoderRenderer? = null
        var inputSurface: Surface? = null
        var sink: DecodeSink? = null
        var cbThread: HandlerThread? = null
        try {
            val submitTimes = ConcurrentHashMap<Long, Long>()
            val renderTimes = ConcurrentHashMap<Long, Long>()
            val releaseTimes = ConcurrentHashMap<Long, Long>()
            val renderedCount = AtomicInteger(0)
            val s = DecodeSink(width, height)
            sink = s

            val ef = MediaFormat.createVideoFormat(encoderEntry.mime, width, height)
            ef.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            ef.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            ef.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec)
            ef.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching { ef.setInteger("max-b-frames", 0) }
            }

            val e = MediaCodec.createByCodecName(encoderEntry.name)
            enc = e
            e.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            // 必须在 configure 之后、start 之前创建输入 Surface
            val surface = e.createInputSurface()
            inputSurface = surface
            e.start()
            val r = EncoderRenderer(surface, width, height)
            renderer = r

            val thread = HandlerThread("e2e-render-cb")
            thread.start()
            cbThread = thread
            val callbackHandler = Handler(thread.looper)
            val initMs = (System.nanoTime() - startNs) / 1_000_000.0

            val encInfo = MediaCodec.BufferInfo()
            val decInfo = MediaCodec.BufferInfo()
            val heldInfo = MediaCodec.BufferInfo()
            var decoderReady = false
            var framesSubmitted = 0
            var framesReleased = 0
            var firstSubmitNs = -1L
            var encEosQueued = false
            var pendingDecEos = false
            var decEosQueued = false
            var decEosReceived = false
            var heldEncIdx = -1
            var heldEncHasData = false
            var heldEncIsEos = false

            fun startDecoder(format: MediaFormat) {
                // 只用基本参数 + csd 构造解码器格式，避免把编码器特有键直接传给解码器导致兼容问题
                val df = MediaFormat.createVideoFormat(encoderEntry.mime, width, height)
                for (key in listOf("csd-0", "csd-1", "csd-2")) {
                    val csd = format.getByteBuffer(key)
                    if (csd != null) df.setByteBuffer(key, csd.duplicate())
                }
                val d = MediaCodec.createByCodecName(decoderEntry.name)
                d.configure(df, s.surface, null, 0)
                d.start()
                if (Build.VERSION.SDK_INT >= 23) {
                    runCatching {
                        RenderCallbackCompat.register(d, callbackHandler) { ptsUs, nanoTime ->
                            renderTimes[ptsUs] = nanoTime
                            renderedCount.incrementAndGet()
                        }
                    }
                }
                dec = d
                decoderReady = true
            }

            val pacingStartNs = System.nanoTime()
            val deadlineNs = pacingStartNs + timeoutMs * 1_000_000L
            var lastProgressNs = System.nanoTime()

            while (true) {
                if (isCancelled()) {
                    return SessionMetrics(initMs = initMs, outputFrames = framesReleased, error = i18n("Cancelled", "已取消"), cancelled = true)
                }
                var progressed = false

                // 1) 提交源帧到编码器（或发送 EOS）
                if (framesSubmitted < totalFrames) {
                    val i = framesSubmitted
                    val targetNs = pacingStartNs + i.toLong() * 1_000_000_000L / fps
                    if (!paced || System.nanoTime() >= targetNs) {
                        val ptsNs = i.toLong() * 1_000_000_000L / fps
                        val ptsUs = ptsNs / 1000L
                        val t0 = System.nanoTime()
                        r.renderFrame(i.toFloat() / fps, ptsNs)
                        submitTimes[ptsUs] = t0
                        if (firstSubmitNs < 0) firstSubmitNs = t0
                        framesSubmitted++
                        progressed = true
                    }
                } else if (!encEosQueued) {
                    e.signalEndOfInputStream()
                    encEosQueued = true
                    progressed = true
                }

                // 2) 从编码器取出一个输出（拿不到槽位时暂存，等解码输入空闲）
                if (heldEncIdx < 0) {
                    var loopHold = true
                    while (loopHold) {
                        val idx = e.dequeueOutputBuffer(encInfo, 0L)
                        when {
                            idx == MediaCodec.INFO_TRY_AGAIN_LATER -> loopHold = false
                            idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (!decoderReady) startDecoder(e.outputFormat)
                                progressed = true
                            }
                            idx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {
                                progressed = true
                            }
                            idx >= 0 -> {
                                heldEncIdx = idx
                                heldInfo.set(encInfo.offset, encInfo.size, encInfo.presentationTimeUs, encInfo.flags)
                                heldEncHasData = encInfo.size > 0
                                heldEncIsEos = (encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                                loopHold = false
                            }
                            else -> loopHold = false
                        }
                    }
                }

                // 3) 把暂存的编码输出送入解码器
                if (heldEncIdx >= 0) {
                    if (heldEncHasData) {
                        if (decoderReady) {
                            val d = dec!!
                            val decInIdx = d.dequeueInputBuffer(0L)
                            if (decInIdx >= 0) {
                                val encBuf = e.getOutputBuffer(heldEncIdx)
                                val decIn = d.getInputBuffer(decInIdx)
                                if (encBuf == null || decIn == null) throw RuntimeException(i18n("Failed to get codec buffer", "获取编解码缓冲失败"))
                                encBuf.position(heldInfo.offset)
                                encBuf.limit(heldInfo.offset + heldInfo.size)
                                decIn.clear()
                                decIn.put(encBuf)
                                d.queueInputBuffer(decInIdx, 0, heldInfo.size, heldInfo.presentationTimeUs, 0)
                                if (heldEncIsEos) pendingDecEos = true
                                e.releaseOutputBuffer(heldEncIdx, false)
                                heldEncIdx = -1
                                progressed = true
                            }
                        }
                    } else if (heldEncIsEos) {
                        e.releaseOutputBuffer(heldEncIdx, false)
                        heldEncIdx = -1
                        pendingDecEos = true
                        progressed = true
                    } else {
                        e.releaseOutputBuffer(heldEncIdx, false)
                        heldEncIdx = -1
                    }
                }

                // 4) 所有编码数据送入后，给解码器发 EOS
                if (pendingDecEos && decoderReady && !decEosQueued && heldEncIdx < 0) {
                    val d = dec!!
                    val decInIdx = d.dequeueInputBuffer(0L)
                    if (decInIdx >= 0) {
                        d.queueInputBuffer(decInIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        decEosQueued = true
                        progressed = true
                    }
                }

                // 5) 取解码输出并渲染
                if (decoderReady) {
                    val d = dec!!
                    while (true) {
                        val outIdx = d.dequeueOutputBuffer(decInfo, 0L)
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
                        val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        val hasData = decInfo.size > 0
                        if (hasData || !isEos) {
                            releaseTimes[decInfo.presentationTimeUs] = now
                            d.releaseOutputBuffer(outIdx, true)
                            framesReleased++
                        } else {
                            d.releaseOutputBuffer(outIdx, false)
                        }
                        if (isEos) decEosReceived = true
                        progressed = true
                        if (isEos) break
                    }
                    s.consume()
                }

                if (progressed) lastProgressNs = System.nanoTime()
                val now = System.nanoTime()
                val idleNs = now - lastProgressNs
                if (decEosReceived && (framesReleased >= totalFrames || idleNs > 2_000_000_000L)) break
                // 兜底：所有帧都已解码且已向解码器发送 EOS，但个别解码器不回报 EOS 输出标志
                if (decEosQueued && framesReleased >= totalFrames && idleNs > 500_000_000L) break
                if (now > deadlineNs) throw RuntimeException(i18n("End-to-end timeout (${timeoutMs} ms)", "端到端超时 (${timeoutMs} ms)"))
                if (!progressed) LockSupport.parkNanos(200_000L)
            }

            // 等待异步渲染回调
            run {
                val hadCallbacks = renderedCount.get() > 0
                val waitDeadline = System.nanoTime() + if (hadCallbacks) 2_000_000_000L else 250_000_000L
                while (renderedCount.get() < framesReleased && System.nanoTime() < waitDeadline) {
                    s.consume()
                    LockSupport.parkNanos(500_000L)
                }
                s.consume()
            }

            val renderMap = HashMap<Long, Long>().apply {
                putAll(releaseTimes)
                putAll(renderTimes) // 真实渲染时间优先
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
            renderer?.let { runCatching { it.release() } }
            runCatching { inputSurface?.release() }
            enc?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
            dec?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
            runCatching { cbThread?.quitSafely() }
        }
    }
}
