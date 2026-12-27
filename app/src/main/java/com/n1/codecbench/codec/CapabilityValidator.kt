package com.n1.codecbench.codec

import android.media.MediaCodecInfo.CodecCapabilities
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.domain.Mode
import com.n1.codecbench.domain.TestCase
import com.n1.codecbench.util.LanguageManager
import com.n1.codecbench.util.i18n
import java.util.concurrent.ConcurrentHashMap

data class CaseSupport(
    val supported: Boolean,
    val reason: String? = null,
    val encoder: CodecEntry? = null,
    val decoder: CodecEntry? = null
)

class CapabilityValidator(val catalog: CodecCatalog) {

    // 缓存能力检查结果（空串表示支持，否则为不支持原因）；语言参与 key 避免切换语言后缓存旧文案
    private val checkCache = ConcurrentHashMap<String, String>()

    fun findEncoder(kind: CodecKind, impl: Impl): CodecEntry? = catalog.find(kind, true, impl)

    fun findDecoder(kind: CodecKind, impl: Impl): CodecEntry? = catalog.find(kind, false, impl)

    /** 返回 null 表示支持，否则返回不支持原因（编码器必须支持 Surface 输入） */
    fun checkEncoder(entry: CodecEntry, width: Int, height: Int, fps: Int): String? {
        val key = "${LanguageManager.current.code}|E|${entry.name}|$width|$height|$fps"
        checkCache[key]?.let { return it.ifEmpty { null } }
        val result = doCheckEncoder(entry, width, height, fps)
        checkCache[key] = result ?: ""
        return result
    }

    fun checkDecoder(entry: CodecEntry, width: Int, height: Int, fps: Int): String? {
        val key = "${LanguageManager.current.code}|D|${entry.name}|$width|$height|$fps"
        checkCache[key]?.let { return it.ifEmpty { null } }
        val result = doCheckDecoder(entry, width, height, fps)
        checkCache[key] = result ?: ""
        return result
    }

    private fun doCheckEncoder(entry: CodecEntry, width: Int, height: Int, fps: Int): String? {
        val caps = try {
            entry.info.getCapabilitiesForType(entry.mime)
        } catch (t: Throwable) {
            return i18n("Failed to read encoder capabilities: ${t.message}", "读取编码器能力失败: ${t.message}")
        }
        if (!caps.colorFormats.contains(CodecCapabilities.COLOR_FormatSurface)) {
            return i18n("Encoder does not support Surface input", "编码器不支持 Surface 输入")
        }
        return checkVideoCaps(caps, width, height, fps, i18n("Encoder", "编码器"))
    }

    private fun doCheckDecoder(entry: CodecEntry, width: Int, height: Int, fps: Int): String? {
        val caps = try {
            entry.info.getCapabilitiesForType(entry.mime)
        } catch (t: Throwable) {
            return i18n("Failed to read decoder capabilities: ${t.message}", "读取解码器能力失败: ${t.message}")
        }
        return checkVideoCaps(caps, width, height, fps, i18n("Decoder", "解码器"))
    }

    private fun checkVideoCaps(
        caps: CodecCapabilities,
        width: Int,
        height: Int,
        fps: Int,
        role: String
    ): String? {
        val vc = caps.videoCapabilities
            ?: return i18n("$role has no video capability info", "${role}无视频能力信息")
        val sizeOk = runCatching { vc.isSizeSupported(width, height) }.getOrDefault(false)
        if (!sizeOk) {
            return i18n(
                "$role does not support resolution ${width}x${height}",
                "${role}不支持分辨率 ${width}x${height}"
            )
        }
        val rateOk = runCatching { vc.areSizeAndRateSupported(width, height, fps.toDouble()) }.getOrDefault(false)
        if (!rateOk) {
            return i18n(
                "$role does not support ${width}x${height}@${fps}fps",
                "${role}不支持 ${width}x${height}@${fps}fps"
            )
        }
        return null
    }

    /** 找一个能够生成该规格测试片源的编码器（优先硬件） */
    fun findClipEncoder(kind: CodecKind, width: Int, height: Int, fps: Int): CodecEntry? =
        listOf(Impl.HARDWARE, Impl.SOFTWARE).asSequence()
            .mapNotNull { findEncoder(kind, it) }
            .firstOrNull { checkEncoder(it, width, height, fps) == null }

    fun validate(case: TestCase): CaseSupport {
        return when (case.mode) {
            Mode.ENCODE -> validateEncode(case)
            Mode.DECODE -> validateDecode(case)
            Mode.END_TO_END -> validateEndToEnd(case)
        }
    }

    private fun noCodecReason(role: String, case: TestCase): String = i18n(
        "No ${case.impl.enLabel} ${case.codec.label} $role on device",
        "设备无${case.impl.zhLabel}${case.codec.label}$role"
    )

    private fun validateEncode(case: TestCase): CaseSupport {
        val enc = findEncoder(case.codec, case.impl)
            ?: return CaseSupport(false, noCodecReason(i18n("encoder", "编码器"), case))
        val reason = checkEncoder(enc, case.width, case.height, case.fps)
        return if (reason != null) CaseSupport(false, reason, encoder = enc) else CaseSupport(true, encoder = enc)
    }

    private fun validateDecode(case: TestCase): CaseSupport {
        val dec = findDecoder(case.codec, case.impl)
            ?: return CaseSupport(false, noCodecReason(i18n("decoder", "解码器"), case))
        val decReason = checkDecoder(dec, case.width, case.height, case.fps)
        if (decReason != null) return CaseSupport(false, decReason, decoder = dec)
        val clipEnc = findClipEncoder(case.codec, case.width, case.height, case.fps)
            ?: return CaseSupport(
                false,
                i18n("No encoder available to generate a test clip for this spec", "无可用编码器生成该规格测试片源"),
                decoder = dec
            )
        return CaseSupport(true, encoder = clipEnc, decoder = dec)
    }

    private fun validateEndToEnd(case: TestCase): CaseSupport {
        val enc = findEncoder(case.codec, case.impl)
            ?: return CaseSupport(false, noCodecReason(i18n("encoder", "编码器"), case))
        val encReason = checkEncoder(enc, case.width, case.height, case.fps)
        if (encReason != null) return CaseSupport(false, encReason, encoder = enc)
        val dec = findDecoder(case.codec, case.impl)
            ?: return CaseSupport(false, noCodecReason(i18n("decoder", "解码器"), case), encoder = enc)
        val decReason = checkDecoder(dec, case.width, case.height, case.fps)
        if (decReason != null) return CaseSupport(false, decReason, encoder = enc, decoder = dec)
        return CaseSupport(true, encoder = enc, decoder = dec)
    }

    /** 自动码率：约 0.08 bit/pixel，并按编码器 bitrateRange 夹取 */
    fun autoBitrate(width: Int, height: Int, fps: Int, entry: CodecEntry?): Int {
        var bitrate = (width.toLong() * height.toLong() * fps.toLong() * 0.08).toInt()
        if (entry != null) {
            runCatching {
                val range = entry.info.getCapabilitiesForType(entry.mime).videoCapabilities.bitrateRange
                bitrate = bitrate.coerceIn(range.lower, range.upper)
            }
        }
        return bitrate.coerceAtLeast(200_000)
    }
}
