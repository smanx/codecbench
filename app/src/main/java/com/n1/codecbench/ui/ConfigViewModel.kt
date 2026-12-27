package com.n1.codecbench.ui

import com.n1.codecbench.util.i18n
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import com.n1.codecbench.codec.CapabilityValidator
import com.n1.codecbench.codec.CaseSupport
import com.n1.codecbench.codec.CodecCatalog
import com.n1.codecbench.data.ClipRepository
import com.n1.codecbench.domain.ClipKey
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.domain.Mode
import com.n1.codecbench.domain.Orientation
import com.n1.codecbench.domain.TestCase
import com.n1.codecbench.domain.TestConfig
import com.n1.codecbench.domain.TestMatrixBuilder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

data class ConfigUiState(
    val config: TestConfig = TestConfig(),
    val deviceName: String = "",
    val socName: String = "",
    val codecLines: List<String> = emptyList(),
    val cases: List<TestCase> = emptyList(),
    val supports: Map<TestCase, CaseSupport> = emptyMap(),
    val supportedCount: Int = 0,
    val skippedCount: Int = 0,
    val missingClips: Int = 0,
    val estimatedSec: Long = 0L,
    val bitrateText: String = ""
)

class ConfigViewModel(app: Application) : AndroidViewModel(app) {

    private val catalog = CodecCatalog()
    private val validator = CapabilityValidator(catalog)
    private val prefs = app.getSharedPreferences("codecbench", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _ui = MutableStateFlow(ConfigUiState())
    val ui: StateFlow<ConfigUiState> = _ui.asStateFlow()

    init {
        val saved = runCatching {
            prefs.getString("config", null)?.let { json.decodeFromString(TestConfig.serializer(), it) }
        }.getOrNull()
        val initial = saved ?: TestConfig()
        val soc = if (Build.VERSION.SDK_INT >= 31) {
            "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
        } else Build.HARDWARE
        _ui.value = ConfigUiState(
            config = initial,
            deviceName = "${Build.MANUFACTURER} ${Build.MODEL}",
            socName = "$soc · Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}",
            codecLines = buildCodecLines(),
            bitrateText = initial.fixedBitrateBps?.let { (it / 1_000_000.0).toString() }.orEmpty()
        )
        recompute(_ui.value)
    }

    private fun buildCodecLines(): List<String> {
        fun name(kind: CodecKind, encoder: Boolean, impl: Impl): String =
            catalog.find(kind, encoder, impl)?.name ?: i18n("none", "无")
        return CodecKind.entries.map { kind ->
            i18n(
                "${kind.label}: Dec[HW ${name(kind, false, Impl.HARDWARE)} | SW ${name(kind, false, Impl.SOFTWARE)}] Enc[HW ${name(kind, true, Impl.HARDWARE)} | SW ${name(kind, true, Impl.SOFTWARE)}]",
                "${kind.label}: 解[硬 ${name(kind, false, Impl.HARDWARE)} | 软 ${name(kind, false, Impl.SOFTWARE)}] 编[硬 ${name(kind, true, Impl.HARDWARE)} | 软 ${name(kind, true, Impl.SOFTWARE)}]"
            )
        }
    }

    private fun recompute(state: ConfigUiState) {
        val cfg = state.config
        val cases = TestMatrixBuilder.build(cfg)
        val supports = cases.associateWith { validator.validate(it) }
        val supported = supports.count { it.value.supported }
        val skipped = cases.size - supported
        val clipRepo = ClipRepository(getApplication())
        val missing = HashSet<ClipKey>()
        for (case in cases) {
            if (case.mode != Mode.DECODE) continue
            val sup = supports[case] ?: continue
            if (!sup.supported) continue
            val enc = sup.encoder ?: continue
            val bitrate = cfg.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, enc)
            if (clipRepo.find(case.codec, case.width, case.height, case.fps, cfg.durationSec, bitrate) == null) {
                missing.add(ClipKey(case.codec, case.width, case.height, case.fps))
            }
        }
        val genSec = missing.size * (cfg.durationSec + 3)
        val perCaseSec = cfg.warmupSec + cfg.repeats * (cfg.durationSec * 2 + 2) + cfg.coolDownSec + 2
        val estimated = genSec + supported * perCaseSec
        _ui.value = state.copy(
            cases = cases,
            supports = supports,
            supportedCount = supported,
            skippedCount = skipped,
            missingClips = missing.size,
            estimatedSec = estimated.toLong()
        )
    }

    fun updateConfig(transform: (TestConfig) -> TestConfig) {
        val newConfig = transform(_ui.value.config)
        prefs.edit().putString("config", json.encodeToString(TestConfig.serializer(), newConfig)).apply()
        val next = _ui.value.copy(config = newConfig)
        _ui.value = next
        recompute(next)
    }

    fun setBitrateText(text: String) {
        val cleaned = text.filter { ch -> ch.isDigit() || ch == '.' }.take(6)
        val bps = cleaned.toDoubleOrNull()?.let { if (it > 0.0) (it * 1_000_000).toInt() else null }
        updateConfig { it.copy(fixedBitrateBps = bps) }
        _ui.value = _ui.value.copy(bitrateText = cleaned)
    }

    /** 切换语言后刷新缓存的本地化文案与能力校验原因 */
    fun onLanguageChanged() {
        val next = _ui.value.copy(codecLines = buildCodecLines())
        _ui.value = next
        recompute(next)
    }

    fun applyPreset(preset: Preset) {
        val cfg = when (preset) {
            Preset.QUICK -> TestConfig(
                modes = setOf(Mode.ENCODE, Mode.DECODE),
                codecs = setOf(CodecKind.H264, CodecKind.H265),
                resolutions = setOf("1080p"),
                orientations = setOf(Orientation.LANDSCAPE),
                fpsSet = setOf(30),
                impls = setOf(Impl.HARDWARE, Impl.SOFTWARE),
                durationSec = 2,
                warmupSec = 1,
                repeats = 2,
                coolDownSec = 1
            )
            Preset.STANDARD -> TestConfig(
                modes = setOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END),
                codecs = setOf(CodecKind.H264, CodecKind.H265),
                resolutions = setOf("1080p"),
                orientations = setOf(Orientation.LANDSCAPE, Orientation.PORTRAIT),
                fpsSet = setOf(30),
                impls = setOf(Impl.HARDWARE, Impl.SOFTWARE),
                durationSec = 3,
                warmupSec = 1,
                repeats = 3,
                coolDownSec = 2
            )
            Preset.ALL_CODECS -> TestConfig(
                modes = setOf(Mode.ENCODE, Mode.DECODE),
                codecs = CodecKind.entries.toSet(),
                resolutions = setOf("1080p"),
                orientations = setOf(Orientation.LANDSCAPE),
                fpsSet = setOf(30),
                impls = setOf(Impl.HARDWARE, Impl.SOFTWARE),
                durationSec = 3,
                warmupSec = 1,
                repeats = 2,
                coolDownSec = 2
            )
            Preset.FULL -> TestConfig(
                modes = setOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END),
                codecs = CodecKind.entries.toSet(),
                resolutions = setOf("720p", "1080p", "1440p", "4K"),
                orientations = setOf(Orientation.LANDSCAPE, Orientation.PORTRAIT),
                fpsSet = setOf(30, 60),
                impls = setOf(Impl.HARDWARE, Impl.SOFTWARE),
                durationSec = 3,
                warmupSec = 1,
                repeats = 3,
                coolDownSec = 2
            )
        }
        updateConfig { cfg }
        _ui.value = _ui.value.copy(bitrateText = "")
    }
}

enum class Preset(val enLabel: String, val zhLabel: String) {
    QUICK("Quick check", "快速验证"),
    STANDARD("1080p compare", "1080p 对比"),
    ALL_CODECS("All codecs 1080p", "全格式 1080p"),
    FULL("Full (long)", "全面（耗时长）");

    val label: String get() = i18n(enLabel, zhLabel)
}
