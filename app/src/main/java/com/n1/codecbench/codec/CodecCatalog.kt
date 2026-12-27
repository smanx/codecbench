package com.n1.codecbench.codec

import android.media.MediaCodecInfo
import android.media.MediaCodecInfo.CodecCapabilities
import android.media.MediaCodecList
import android.os.Build
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.CodecSummary
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.util.i18n

class CodecEntry(
    val name: String,
    val mime: String,
    val kind: CodecKind,
    val isEncoder: Boolean,
    val impl: Impl,
    val info: MediaCodecInfo
)

class CodecCatalog {

    val entries: List<CodecEntry> = scan()

    private fun scan(): List<CodecEntry> {
        val result = ArrayList<CodecEntry>()
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val infos = runCatching { list.codecInfos }.getOrDefault(emptyArray())
        for (info in infos) {
            if (info.name.contains(".secure", ignoreCase = true)) continue
            val types = runCatching { info.supportedTypes }.getOrDefault(emptyArray())
            for (type in types) {
                val kind = CodecKind.fromMime(type) ?: continue
                val impl = classify(info)
                result += CodecEntry(info.name, type, kind, info.isEncoder, impl, info)
            }
        }
        return result.distinctBy { it.name to it.mime }
            .sortedWith(compareBy({ it.kind.ordinal }, { it.isEncoder }, { it.impl.ordinal }, { it.name }))
    }

    private fun classify(info: MediaCodecInfo): Impl {
        if (Build.VERSION.SDK_INT >= 29) {
            if (info.isHardwareAccelerated) return Impl.HARDWARE
            if (info.isSoftwareOnly) return Impl.SOFTWARE
        }
        val n = info.name.lowercase()
        return if (n.startsWith("c2.android.") || n.startsWith("omx.google.") ||
            n.contains("ffmpeg") || n.contains(".sw.")
        ) Impl.SOFTWARE else Impl.HARDWARE
    }

    fun find(kind: CodecKind, isEncoder: Boolean, impl: Impl): CodecEntry? =
        entries.filter { it.kind == kind && it.isEncoder == isEncoder && it.impl == impl }
            .sortedWith(compareBy({ preference(it.name) }, { it.name }))
            .firstOrNull()

    private fun preference(name: String): Int = when {
        name.startsWith("c2.") -> 0
        name.startsWith("OMX.") -> 1
        else -> 2
    }

    fun summaries(): List<CodecSummary> = entries.map { e ->
        CodecSummary(
            name = e.name,
            mime = e.mime,
            kind = e.kind,
            isEncoder = e.isEncoder,
            impl = e.impl,
            detail = describe(e)
        )
    }

    private fun describe(e: CodecEntry): String = runCatching {
        val caps = e.info.getCapabilitiesForType(e.mime)
        val vc = caps.videoCapabilities
        val w = vc.supportedWidths.upper
        val h = vc.supportedHeights.upper
        val rates = vc.supportedFrameRates
        val rateText = if (rates.upper >= 1000) i18n("high-fps", "高帧率") else "${rates.lower}-${rates.upper}fps"
        val surface = if (e.isEncoder && caps.colorFormats.contains(CodecCapabilities.COLOR_FormatSurface)) ", Surface" else ""
        "≤${w}x${h}, $rateText$surface"
    }.getOrDefault("")
}
