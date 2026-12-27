package com.n1.codecbench.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.FPS_OPTIONS
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.domain.Mode
import com.n1.codecbench.domain.Orientation
import com.n1.codecbench.domain.OutputMode
import com.n1.codecbench.domain.RESOLUTIONS
import com.n1.codecbench.domain.formatDurationMs
import com.n1.codecbench.domain.toggle
import com.n1.codecbench.service.BenchmarkService
import com.n1.codecbench.util.LanguageManager
import com.n1.codecbench.util.i18n

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConfigScreen(
    onStart: () -> Unit,
    onHistory: () -> Unit,
    onVideos: () -> Unit
) {
    val context = LocalContext.current
    val vm: ConfigViewModel = viewModel()
    val ui by vm.ui.collectAsState()
    var showAllCases by remember { mutableStateOf(false) }
    val cfg = ui.config

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(i18n("CodecBench Setup", "CodecBench 测试配置")) },
                actions = {
                    TextButton(onClick = {
                        LanguageManager.toggle(context)
                        vm.onLanguageChanged()
                    }) { Text(if (LanguageManager.isZh) "English" else "中文") }
                    TextButton(onClick = onVideos) { Text(i18n("Videos", "视频")) }
                    TextButton(onClick = onHistory) { Text(i18n("History", "历史")) }
                }
            )
        },
        bottomBar = {
            Surface(shadowElevation = 8.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    val estimate = formatDurationMs(ui.estimatedSec * 1000)
                    Text(
                        i18n(
                            "Cases ${ui.cases.size} (supported ${ui.supportedCount} / skipped ${ui.skippedCount}) · clips to generate ${ui.missingClips} · estimate $estimate",
                            "用例 ${ui.cases.size}（支持 ${ui.supportedCount} / 跳过 ${ui.skippedCount}）· 待生成片源 ${ui.missingClips} · 预计 $estimate"
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(
                        onClick = {
                            BenchmarkService.start(context, ui.config)
                            onStart()
                        },
                        enabled = ui.supportedCount > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(i18n("Start Test (${ui.supportedCount} runnable cases)", "开始测试（${ui.supportedCount} 个可执行用例）"))
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SectionCard(i18n("Device & Codecs", "设备与编解码器")) {
                Text(ui.deviceName, fontWeight = FontWeight.Medium)
                Text(ui.socName, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                ui.codecLines.forEach {
                    Text(
                        it,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 14.sp
                    )
                }
            }

            SectionCard(i18n("Quick Presets", "快速预设")) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Preset.entries.forEach { preset ->
                        OutlinedButton(
                            onClick = { vm.applyPreset(preset) },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text(preset.label, fontSize = 12.sp)
                        }
                    }
                }
                Text(
                    i18n("Presets only prefill the selections below; you can still customize them.", "预设只是快速填入下方勾选，仍可继续自由修改。"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard(i18n("Test Modes (multi-select)", "测试模式（可多选）")) {
                ChipRow(
                    options = listOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END),
                    isSelected = { it in cfg.modes },
                    label = { it.label },
                    onToggle = { m -> vm.updateConfig { it.copy(modes = it.modes.toggle(m)) } }
                )
                Text(
                    i18n(
                        "Encode: encoder only; Decode: decoder only; End-to-End: full encode+decode latency using the same implementation.",
                        "编码：只测编码器；解码：只测解码器；端到端：同一实现的编码+解码全链路延迟。"
                    ),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard(i18n("Codecs", "编码格式")) {
                ChipRow(
                    options = CodecKind.entries,
                    isSelected = { it in cfg.codecs },
                    label = { it.label },
                    onToggle = { c -> vm.updateConfig { it.copy(codecs = it.codecs.toggle(c)) } }
                )
            }

            SectionCard(i18n("Resolutions (long x short)", "分辨率（长边×短边）")) {
                ChipRow(
                    options = RESOLUTIONS,
                    isSelected = { it.label in cfg.resolutions },
                    label = { "${it.label} ${it.longSide}x${it.shortSide}" },
                    onToggle = { r -> vm.updateConfig { it.copy(resolutions = it.resolutions.toggle(r.label)) } }
                )
            }

            SectionCard(i18n("Orientation", "方向")) {
                ChipRow(
                    options = Orientation.entries,
                    isSelected = { it in cfg.orientations },
                    label = { it.label },
                    onToggle = { o -> vm.updateConfig { it.copy(orientations = it.orientations.toggle(o)) } }
                )
                Text(
                    i18n("Portrait swaps width and height automatically (e.g. 1080p portrait = 1080x1920).", "竖屏时自动交换宽高（例如 1080p 竖屏 1080x1920）。"),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard(i18n("Frame Rate", "帧率")) {
                ChipRow(
                    options = FPS_OPTIONS,
                    isSelected = { it in cfg.fpsSet },
                    label = { "${it} fps" },
                    onToggle = { f -> vm.updateConfig { it.copy(fpsSet = it.fpsSet.toggle(f)) } }
                )
            }

            SectionCard(i18n("Implementation", "实现方式")) {
                ChipRow(
                    options = Impl.entries,
                    isSelected = { it in cfg.impls },
                    label = { it.label },
                    onToggle = { i -> vm.updateConfig { it.copy(impls = it.impls.toggle(i)) } }
                )
            }

            SectionCard(i18n("Advanced", "高级参数")) {
                StepperRow(i18n("Clip duration", "单轮时长"), cfg.durationSec, "s", 1, 15) { v ->
                    vm.updateConfig { it.copy(durationSec = v) }
                }
                StepperRow(i18n("Repeats", "重复轮数"), cfg.repeats, i18n("runs", "轮"), 1, 9) { v ->
                    vm.updateConfig { it.copy(repeats = v) }
                }
                StepperRow(i18n("Warmup", "预热时长"), cfg.warmupSec, "s", 0, 5) { v ->
                    vm.updateConfig { it.copy(warmupSec = v) }
                }
                StepperRow(i18n("Cooldown between cases", "用例间降温"), cfg.coolDownSec, "s", 0, 15) { v ->
                    vm.updateConfig { it.copy(coolDownSec = v) }
                }
                StepperRow(i18n("I-frame interval", "I 帧间隔"), cfg.iFrameIntervalSec, "s", 1, 5) { v ->
                    vm.updateConfig { it.copy(iFrameIntervalSec = v) }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(i18n("Fixed bitrate (Mbps, blank = auto)", "固定码率 (Mbps，留空自动)"), Modifier.weight(1f), fontSize = 14.sp)
                    OutlinedTextField(
                        value = ui.bitrateText,
                        onValueChange = vm::setBitrateText,
                        singleLine = true,
                        modifier = Modifier.width(110.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        textStyle = LocalTextStyle.current.copy(fontSize = 14.sp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(i18n("Decoder output", "解码输出方式"), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                ChipRow(
                    options = OutputMode.entries,
                    isSelected = { it == cfg.outputMode },
                    label = { it.label },
                    onToggle = { m -> vm.updateConfig { it.copy(outputMode = m) } }
                )
                Text(
                    i18n(
                        "Each case warms up, then runs an unthrottled throughput phase and a target-fps paced latency phase for N repeats; decoding uses Surface output by default.",
                        "每项测试先预热，再跑「不限速吞吐」+「按目标帧率节拍延迟」两阶段，各重复 N 轮；解码默认 Surface 输出。"
                    ),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            SectionCard(i18n("Cases & Support", "用例与支持情况")) {
                Text(i18n("${ui.cases.size} cases: ${ui.supportedCount} supported, ${ui.skippedCount} skipped", "共 ${ui.cases.size} 个用例：支持 ${ui.supportedCount}，跳过 ${ui.skippedCount}"), fontSize = 14.sp)
                val skippedCases = ui.cases.filter { ui.supports[it]?.supported == false }
                if (skippedCases.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(i18n("Skipped combinations (unsupported / no matching codec):", "将跳过的组合（设备不支持/无对应实现）："), fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                    skippedCases.take(15).forEach { c ->
                        Text(
                            "✗ ${c.displayName} — ${ui.supports[c]?.reason}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (skippedCases.size > 15) {
                        Text(i18n("... and ${skippedCases.size - 15} more", "… 还有 ${skippedCases.size - 15} 项"), fontSize = 11.sp)
                    }
                }
                TextButton(onClick = { showAllCases = !showAllCases }) {
                    Text(if (showAllCases) i18n("Hide all cases", "收起全部用例") else i18n("Show all cases (${ui.cases.size})", "展开全部用例（${ui.cases.size}）"))
                }
                if (showAllCases) {
                    ui.cases.forEach { c ->
                        val s = ui.supports[c]
                        val ok = s?.supported == true
                        Text(
                            "${if (ok) "✓" else "✗"} ${c.displayName}${if (!ok) " — ${s?.reason}" else ""}",
                            fontSize = 11.sp,
                            color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
