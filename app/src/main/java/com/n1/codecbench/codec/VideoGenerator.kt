package com.n1.codecbench.codec

import com.n1.codecbench.util.i18n
import com.n1.codecbench.data.ClipRepository
import com.n1.codecbench.domain.ClipMeta
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.Impl
import kotlin.math.max

/**
 * 测试视频生成器：用最佳可用编码器（优先硬件）把 GLES 动态测试图编码为 MP4，
 * 写入 ClipRepository 缓存，供解码/端到端以外场景复用。
 */
class VideoGenerator(
    private val validator: CapabilityValidator,
    private val repo: ClipRepository
) {

    fun ensureClip(
        codec: CodecKind,
        width: Int,
        height: Int,
        fps: Int,
        durationSec: Int,
        fixedBitrateBps: Int?,
        log: (String) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): ClipMeta {
        val enc = validator.findClipEncoder(codec, width, height, fps)
            ?: throw IllegalStateException(i18n("No encoder available to generate ${codec.label} ${width}x${height}@${fps}fps test clip", "无可用编码器生成 ${codec.label} ${width}x${height}@${fps}fps 测试片源"))
        val bitrate = fixedBitrateBps ?: validator.autoBitrate(width, height, fps, enc)
        repo.find(codec, width, height, fps, durationSec, bitrate)?.let { return it }

        val frames = fps * durationSec
        val outFile = repo.newFile(codec, width, height, fps, bitrate, durationSec)
        log(i18n("Generating clip: ${codec.label} ${width}x${height}@${fps}fps ${durationSec}s ${bitrate / 1000}kbps encoder=${enc.name}", "生成片源: ${codec.label} ${width}x${height}@${fps}fps ${durationSec}s ${bitrate / 1000}kbps 编码器=${enc.name}"))
        val engine = EncoderEngine(
            entry = enc,
            width = width,
            height = height,
            fps = fps,
            bitrate = bitrate,
            iFrameIntervalSec = 1,
            muxPath = outFile.absolutePath
        )
        val result = engine.run(
            totalFrames = frames,
            paced = false,
            timeoutMs = max(120_000L, frames * 2500L),
            isCancelled = isCancelled
        )
        if (result.cancelled) {
            runCatching { outFile.delete() }
            throw IllegalStateException(i18n("Cancelled", "已取消"))
        }
        if (result.error != null || result.outputFrames < frames) {
            runCatching { outFile.delete() }
            throw IllegalStateException(i18n("Clip generation failed: ${result.error ?: "insufficient frames ${result.outputFrames}/$frames"}", "生成片源失败: ${result.error ?: "输出帧不足 ${result.outputFrames}/$frames"}"))
        }
        val meta = ClipMeta(
            codec = codec,
            width = width,
            height = height,
            fps = fps,
            durationSec = durationSec,
            bitrateBps = bitrate,
            frameCount = minOf(result.outputFrames, frames),
            path = outFile.absolutePath,
            encoderName = enc.name,
            encoderIsHardware = enc.impl == Impl.HARDWARE,
            sizeBytes = outFile.length(),
            createdAt = System.currentTimeMillis()
        )
        repo.add(meta)
        return meta
    }
}
