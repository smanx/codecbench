package com.n1.codecbench.domain

import com.n1.codecbench.util.i18n
import kotlinx.serialization.Serializable

@Serializable
enum class Mode(val enLabel: String, val zhLabel: String) {
    ENCODE("Encode", "编码"),
    DECODE("Decode", "解码"),
    END_TO_END("End-to-End", "端到端");

    val label: String get() = i18n(enLabel, zhLabel)
}

@Serializable
enum class CodecKind(val mime: String, val label: String, val short: String) {
    H264("video/avc", "H.264", "H264"),
    H265("video/hevc", "H.265", "H265"),
    VP9("video/x-vnd.on2.vp9", "VP9", "VP9"),
    AV1("video/av01", "AV1", "AV1");

    companion object {
        fun fromMime(mime: String): CodecKind? = entries.firstOrNull { it.mime == mime }
    }
}

@Serializable
enum class Impl(val enLabel: String, val zhLabel: String) {
    HARDWARE("Hardware", "硬件"),
    SOFTWARE("Software", "软件");

    val label: String get() = i18n(enLabel, zhLabel)
}

@Serializable
enum class Orientation(val enLabel: String, val zhLabel: String) {
    LANDSCAPE("Landscape", "横屏"),
    PORTRAIT("Portrait", "竖屏");

    val label: String get() = i18n(enLabel, zhLabel)
}

@Serializable
enum class OutputMode {
    SURFACE,
    BYTE_BUFFER;

    val label: String get() = when (this) {
        SURFACE -> "Surface"
        BYTE_BUFFER -> "ByteBuffer"
    }
}

/** 标准分辨率（长边 x 短边），竖屏时宽高互换。 */
data class ResDef(val label: String, val shortSide: Int, val longSide: Int)

val RESOLUTIONS: List<ResDef> = listOf(
    ResDef("480p", 480, 848),
    ResDef("720p", 720, 1280),
    ResDef("1080p", 1080, 1920),
    ResDef("1440p", 1440, 2560),
    ResDef("4K", 2160, 3840)
)

val FPS_OPTIONS: List<Int> = listOf(24, 30, 60, 120)

fun resolveSize(res: ResDef, orientation: Orientation): Pair<Int, Int> =
    if (orientation == Orientation.LANDSCAPE) {
        res.longSide to res.shortSide
    } else {
        res.shortSide to res.longSide
    }

fun <T> Set<T>.toggle(value: T): Set<T> = if (value in this) this - value else this + value

@Serializable
data class TestCase(
    val codec: CodecKind,
    val impl: Impl,
    val mode: Mode,
    val resLabel: String,
    val orientation: Orientation,
    val width: Int,
    val height: Int,
    val fps: Int
) {
    val displayName: String
        get() = "${mode.label} · ${codec.label} · ${impl.label} · ${resLabel}${orientation.label} ${width}x${height}@${fps}fps"

    /** Encoder/decoder role label: Encode -> HW/SW Enc, Decode -> HW/SW Dec, End-to-End -> HW/SW E2E */
    val implRoleLabel: String
        get() = when (mode) {
            Mode.ENCODE -> if (impl == Impl.HARDWARE) i18n("HW Enc", "硬编") else i18n("SW Enc", "软编")
            Mode.DECODE -> if (impl == Impl.HARDWARE) i18n("HW Dec", "硬解") else i18n("SW Dec", "软解")
            Mode.END_TO_END -> if (impl == Impl.HARDWARE) i18n("HW E2E", "硬端") else i18n("SW E2E", "软端")
        }
}

@Serializable
data class TestConfig(
    val modes: Set<Mode> = setOf(Mode.DECODE),
    val codecs: Set<CodecKind> = setOf(CodecKind.H264, CodecKind.H265),
    val resolutions: Set<String> = setOf("1080p"),
    val orientations: Set<Orientation> = setOf(Orientation.LANDSCAPE, Orientation.PORTRAIT),
    val fpsSet: Set<Int> = setOf(30),
    val impls: Set<Impl> = setOf(Impl.HARDWARE, Impl.SOFTWARE),
    val durationSec: Int = 3,
    val warmupSec: Int = 1,
    val repeats: Int = 3,
    val fixedBitrateBps: Int? = null,
    val iFrameIntervalSec: Int = 1,
    val outputMode: OutputMode = OutputMode.SURFACE,
    val coolDownSec: Int = 2
)

/** 生成/复用测试片源的唯一键 */
data class ClipKey(val codec: CodecKind, val width: Int, val height: Int, val fps: Int)

@Serializable
data class ClipMeta(
    val codec: CodecKind,
    val width: Int,
    val height: Int,
    val fps: Int,
    val durationSec: Int,
    val bitrateBps: Int,
    val frameCount: Int,
    val path: String,
    val encoderName: String,
    val encoderIsHardware: Boolean,
    val sizeBytes: Long = 0L,
    val createdAt: Long = 0L
) {
    val displayName: String
        get() = "${codec.label} ${width}x${height}@${fps}fps ${durationSec}s ${bitrateBps / 1000}kbps"
}

@Serializable
data class Stats(
    val avgMs: Double,
    val p50Ms: Double,
    val p90Ms: Double,
    val p99Ms: Double,
    val maxMs: Double,
    val stdMs: Double,
    val throughputFps: Double,
    val firstFrameMs: Double,
    val initMs: Double
)

@Serializable
data class CaseResult(
    val testCase: TestCase,
    val encoderName: String? = null,
    val decoderName: String? = null,
    val skipped: Boolean = false,
    val skipReason: String? = null,
    val error: String? = null,
    val stats: Stats? = null,
    val frameCount: Int = 0,
    val droppedFrames: Int = 0,
    val cpuPercent: Double = 0.0,
    val thermalStart: Int = 0,
    val thermalEnd: Int = 0,
    val batteryTempC: Double? = null,
    val latencySamplesMs: List<Double> = emptyList(),
    val repeatAvgLatencyMs: List<Double> = emptyList(),
    val repeatThroughputFps: List<Double> = emptyList()
) {
    val ok: Boolean get() = !skipped && error == null && stats != null
}

@Serializable
data class CodecSummary(
    val name: String,
    val mime: String,
    val kind: CodecKind,
    val isEncoder: Boolean,
    val impl: Impl,
    val detail: String = ""
)

@Serializable
data class DeviceInfo(
    val model: String,
    val manufacturer: String,
    val socManufacturer: String,
    val socModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val abi: String,
    val fingerprint: String,
    val cpuCores: Int,
    val totalRamMb: Long,
    val batteryTempC: Double? = null,
    val thermalStatus: Int = 0,
    val codecs: List<CodecSummary> = emptyList()
)

@Serializable
data class RunReport(
    val id: String,
    val startedAt: Long,
    val finishedAt: Long,
    val device: DeviceInfo,
    val config: TestConfig,
    val clips: List<ClipMeta> = emptyList(),
    val results: List<CaseResult> = emptyList(),
    val conclusions: List<String> = emptyList(),
    val appVersion: String = ""
)

@Serializable
data class ReportSummary(
    val id: String,
    val startedAt: Long,
    val finishedAt: Long,
    val deviceName: String,
    val caseCount: Int,
    val successCount: Int,
    val skippedCount: Int,
    val failedCount: Int,
    val configBrief: String,
    val topConclusion: String = ""
)

fun RunReport.toSummary() = ReportSummary(
    id = id,
    startedAt = startedAt,
    finishedAt = finishedAt,
    deviceName = "${device.manufacturer} ${device.model} (Android ${device.androidRelease})",
    caseCount = results.size,
    successCount = results.count { it.ok },
    skippedCount = results.count { it.skipped },
    failedCount = results.count { !it.skipped && it.error != null },
    configBrief = "${config.modes.joinToString("/") { it.label }} · ${config.codecs.joinToString("/") { it.label }} · ${config.resolutions.joinToString("/")} · ${config.fpsSet.sorted().joinToString("/")}fps · ${config.impls.joinToString("/") { it.label }}",
    topConclusion = conclusions.firstOrNull { it.startsWith("【建议】") || it.startsWith("[Recommendation]") }
        ?: conclusions.firstOrNull().orEmpty()
)
