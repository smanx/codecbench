package com.n1.codecbench.codec

import com.n1.codecbench.util.i18n
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.view.Surface
import java.io.File
import java.util.concurrent.locks.LockSupport

/**
 * 编码基准引擎：GLES 动态测试图 → 编码器输入 Surface → MediaCodec 编码
 * 可选 MediaMuxer 落盘（验证真实输出并用于生成解码测试片源）。
 *
 * 两种运行方式：
 *  - paced=false：不限速连续送帧，用于测吞吐（throughputFps）与首帧延迟
 *  - paced=true ：按目标帧率节拍送帧，逐帧记录 提交→编码输出 的延迟
 */
class EncoderEngine(
    private val entry: CodecEntry,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val bitrate: Int,
    private val iFrameIntervalSec: Int = 1,
    private val muxPath: String? = null
) {

    fun run(
        totalFrames: Int,
        paced: Boolean,
        timeoutMs: Long,
        isCancelled: () -> Boolean = { false }
    ): SessionMetrics {
        if (totalFrames <= 0) return SessionMetrics(error = i18n("Frame count is 0", "帧数为 0"))
        val startNs = System.nanoTime()
        var codec: MediaCodec? = null
        var renderer: EncoderRenderer? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            if (muxPath != null) File(muxPath).delete()
            val format = MediaFormat.createVideoFormat(entry.mime, width, height)
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, CodecCapabilities.COLOR_FormatSurface)
            if (Build.VERSION.SDK_INT >= 29) {
                runCatching { format.setInteger("max-b-frames", 0) }
            }

            val c = MediaCodec.createByCodecName(entry.name)
            codec = c
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            // 必须在 configure 之后、start 之前创建输入 Surface
            val surface = c.createInputSurface()
            inputSurface = surface
            c.start()
            val r = EncoderRenderer(surface, width, height)
            renderer = r
            val m = if (muxPath != null) MediaMuxer(muxPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) else null
            muxer = m
            var trackIndex = -1

            val initMs = (System.nanoTime() - startNs) / 1_000_000.0
            val info = MediaCodec.BufferInfo()
            val submitNsByPts = HashMap<Long, Long>()
            val outputNsByPts = HashMap<Long, Long>()
            var framesSubmitted = 0
            var payloadOutputs = 0
            var firstOutputNs = -1L
            var firstSubmitNs = -1L
            var lastOutputNs = -1L
            var eosQueued = false
            var eosOutput = false
            val pacingStartNs = System.nanoTime()
            val deadlineNs = pacingStartNs + timeoutMs * 1_000_000L

            while (!eosOutput) {
                if (isCancelled()) {
                    return SessionMetrics(initMs = initMs, outputFrames = payloadOutputs, error = i18n("Cancelled", "已取消"), cancelled = true)
                }
                var progressed = false

                // 1) 提交源帧（或发送 EOS）
                if (framesSubmitted < totalFrames) {
                    val i = framesSubmitted
                    val targetNs = pacingStartNs + i.toLong() * 1_000_000_000L / fps
                    if (!paced || System.nanoTime() >= targetNs) {
                        val ptsNs = i.toLong() * 1_000_000_000L / fps
                        val ptsUs = ptsNs / 1000L
                        val t0 = System.nanoTime()
                        r.renderFrame(i.toFloat() / fps, ptsNs)
                        submitNsByPts[ptsUs] = t0
                        if (firstSubmitNs < 0) firstSubmitNs = t0
                        framesSubmitted++
                        progressed = true
                    }
                } else if (!eosQueued) {
                    c.signalEndOfInputStream()
                    eosQueued = true
                    progressed = true
                }

                // 2) 排空输出
                while (true) {
                    val idx = c.dequeueOutputBuffer(info, 0L)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (m != null && !muxerStarted) {
                            trackIndex = m.addTrack(c.outputFormat)
                            m.start()
                            muxerStarted = true
                        }
                        progressed = true
                        continue
                    }
                    if (idx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                        progressed = true
                        continue
                    }
                    if (idx < 0) break
                    val now = System.nanoTime()
                    val isEos = (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                    if (info.size > 0) {
                        if (m != null && muxerStarted) {
                            val buf = c.getOutputBuffer(idx)
                            if (buf != null) {
                                buf.position(info.offset)
                                buf.limit(info.offset + info.size)
                                m.writeSampleData(trackIndex, buf, info)
                            }
                        }
                        payloadOutputs++
                        outputNsByPts[info.presentationTimeUs] = now
                        if (firstOutputNs < 0) firstOutputNs = now
                        lastOutputNs = now
                    }
                    c.releaseOutputBuffer(idx, false)
                    if (isEos) {
                        eosOutput = true
                        break
                    }
                    progressed = true
                }

                if (eosOutput) break
                if (System.nanoTime() > deadlineNs) throw RuntimeException(i18n("Encode timeout (${timeoutMs} ms)", "编码超时 (${timeoutMs} ms)"))
                if (!progressed) LockSupport.parkNanos(200_000L)
            }

            val latencySamples = if (paced) {
                outputNsByPts.entries.mapNotNull { (ptsUs, outNs) ->
                    val submitNs = submitNsByPts[ptsUs] ?: return@mapNotNull null
                    val ms = (outNs - submitNs) / 1_000_000.0
                    if (ms >= 0.0 && ms < 60_000.0) ms else null
                }
            } else emptyList()

            val throughput = if (payloadOutputs > 1 && firstSubmitNs > 0 && lastOutputNs > firstSubmitNs) {
                payloadOutputs * 1_000_000_000.0 / (lastOutputNs - firstSubmitNs)
            } else 0.0
            val firstFrameMs = if (firstOutputNs > 0) (firstOutputNs - startNs) / 1_000_000.0 else 0.0

            return SessionMetrics(
                initMs = initMs,
                firstFrameMs = firstFrameMs,
                latencySamplesMs = latencySamples,
                throughputFps = throughput,
                outputFrames = payloadOutputs
            )
        } catch (t: Throwable) {
            return SessionMetrics(error = t.message ?: t.javaClass.simpleName)
        } finally {
            renderer?.let { runCatching { it.release() } }
            muxer?.let { m ->
                if (muxerStarted) runCatching { m.stop() }
                runCatching { m.release() }
            }
            runCatching { inputSurface?.release() }
            codec?.let { c ->
                runCatching { c.stop() }
                runCatching { c.release() }
            }
        }
    }
}
