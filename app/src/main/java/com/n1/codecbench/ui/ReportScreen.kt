package com.n1.codecbench.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.n1.codecbench.data.ExportFormat
import com.n1.codecbench.data.ReportExporter
import com.n1.codecbench.domain.CaseResult
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.domain.fmt
import com.n1.codecbench.domain.thermalLabel
import com.n1.codecbench.util.Sharing
import com.n1.codecbench.util.i18n
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportScreen(reportId: String, onBack: () -> Unit) {
    val vm: ReportViewModel = viewModel()
    val report by vm.report.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportInfo by remember { mutableStateOf("") }

    LaunchedEffect(reportId) { vm.load(reportId) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(i18n("Test Report", "测试报告")) },
                navigationIcon = { TextButton(onClick = onBack) { Text(i18n("Back", "返回")) } }
            )
        }
    ) { padding ->
        val r = report
        if (r == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            Column(
                Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SectionCard(i18n("Report Info", "报告信息")) {
                    Text(r.id, fontWeight = FontWeight.SemiBold)
                    Text(i18n("Time: ${timeText(r.startedAt)} ~ ${timeText(r.finishedAt)}", "时间: ${timeText(r.startedAt)} ~ ${timeText(r.finishedAt)}"), fontSize = 12.sp)
                    Text(i18n("Device: ${r.device.manufacturer} ${r.device.model} / ${r.device.socManufacturer} ${r.device.socModel}", "设备: ${r.device.manufacturer} ${r.device.model} / ${r.device.socManufacturer} ${r.device.socModel}"), fontSize = 12.sp)
                    Text(
                        i18n(
                            "System: Android ${r.device.androidRelease} (SDK ${r.device.sdkInt}) · ${r.device.abi} · ${r.device.cpuCores} cores · ${r.device.totalRamMb} MB",
                            "系统: Android ${r.device.androidRelease} (SDK ${r.device.sdkInt}) · ${r.device.abi} · ${r.device.cpuCores} 核 · ${r.device.totalRamMb} MB"
                        ),
                        fontSize = 12.sp
                    )
                    Text(
                        i18n(
                            "App: ${r.appVersion} · Battery: ${r.device.batteryTempC?.let { "${it.fmt(1)}℃" } ?: "Unknown"} · Thermal: ${thermalLabel(r.device.thermalStatus)}",
                            "App: ${r.appVersion} · 电池温度: ${r.device.batteryTempC?.let { "${it.fmt(1)}℃" } ?: "未知"} · 热状态: ${thermalLabel(r.device.thermalStatus)}"
                        ),
                        fontSize = 12.sp
                    )
                    val okCount = r.results.count { it.ok }
                    val skipCount = r.results.count { it.skipped }
                    val failCount = r.results.count { !it.skipped && it.error != null }
                    Text(i18n("Cases: $okCount succeeded / $skipCount skipped / $failCount failed", "用例: 成功 $okCount / 跳过 $skipCount / 失败 $failCount"), fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = {
                            scope.launch {
                                val files = withContext(Dispatchers.IO) { ReportExporter.exportAll(context, r) }
                                exportInfo = i18n("Exported ${files.size} files to ${files.firstOrNull()?.parentFile?.absolutePath}", "已导出 ${files.size} 个文件到 ${files.firstOrNull()?.parentFile?.absolutePath}")
                                Sharing.shareFiles(context, files)
                            }
                        }) { Text(i18n("Export All & Share", "导出全部并分享")) }
                        ExportFormat.entries.forEach { fmt ->
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val f = withContext(Dispatchers.IO) { ReportExporter.export(context, r, fmt) }
                                    exportInfo = i18n("Exported: ${f.absolutePath}", "已导出: ${f.absolutePath}")
                                    Sharing.shareFiles(context, listOf(f))
                                }
                            }) { Text(fmt.label) }
                        }
                    }
                    if (exportInfo.isNotBlank()) {
                        Text(exportInfo, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                SectionCard(i18n("Automatic Conclusions", "自动结论")) {
                    r.conclusions.forEach { line ->
                        val isRecommendation = line.startsWith("【建议】") || line.startsWith("[Recommendation]")
                        val isWarning = line.startsWith("【稳定性告警】") || line.startsWith("【温度告警】") ||
                            line.startsWith("【未达目标帧率】") || line.startsWith("【失败") ||
                            line.startsWith("【跳过") || line.startsWith("[Stability Warning]") ||
                            line.startsWith("[Thermal Warning]") || line.startsWith("[Below Target]") ||
                            line.startsWith("[Failed") || line.startsWith("[Skipped")
                        val color = when {
                            isRecommendation -> MaterialTheme.colorScheme.primary
                            isWarning -> MaterialTheme.colorScheme.error
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                        Text(
                            "• $line",
                            fontSize = 13.sp,
                            color = color,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }

                SectionCard(i18n("Average Latency Comparison (ms/frame, lower is better)", "平均延迟对比（ms/帧，越短越好）")) {
                    LatencyBars(r.results)
                }

                SectionCard(i18n("Detailed Results", "结果明细")) {
                    Text(
                        i18n(
                            "Swipe horizontally to see all columns; Avg is the per-frame latency measured with target-fps pacing.",
                            "横向滑动查看全部列；平均列为「按目标帧率节拍」测得的单帧延迟。"
                        ),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    ResultsTable(r.results)
                }

                SectionCard(i18n("Test Configuration", "测试配置")) {
                    val c = r.config
                    Text(i18n("Modes: ${c.modes.joinToString("/") { it.label }}", "模式: ${c.modes.joinToString("/") { it.label }}"), fontSize = 13.sp)
                    Text(i18n("Codecs: ${c.codecs.joinToString("/") { it.label }}", "格式: ${c.codecs.joinToString("/") { it.label }}"), fontSize = 13.sp)
                    Text(i18n("Resolutions: ${c.resolutions.joinToString("/")} · Orientation: ${c.orientations.joinToString("/") { it.label }} · FPS: ${c.fpsSet.sorted().joinToString("/")}fps", "分辨率: ${c.resolutions.joinToString("/")} · 方向: ${c.orientations.joinToString("/") { it.label }} · 帧率: ${c.fpsSet.sorted().joinToString("/")}fps"), fontSize = 13.sp)
                    Text(i18n("Impl: ${c.impls.joinToString("/") { it.label }} · Decoder output: ${c.outputMode.label}", "实现: ${c.impls.joinToString("/") { it.label }} · 解码输出: ${c.outputMode.label}"), fontSize = 13.sp)
                    Text(
                        i18n(
                            "Clip ${c.durationSec}s · Warmup ${c.warmupSec}s · Repeats ${c.repeats} · Cooldown ${c.coolDownSec}s · I-frame ${c.iFrameIntervalSec}s · Bitrate ${c.fixedBitrateBps?.let { "${it / 1000}kbps" } ?: "auto"}",
                            "单轮 ${c.durationSec}s · 预热 ${c.warmupSec}s · 重复 ${c.repeats} 轮 · 降温 ${c.coolDownSec}s · I帧间隔 ${c.iFrameIntervalSec}s · 码率 ${c.fixedBitrateBps?.let { "${it / 1000}kbps" } ?: "自动"}"
                        ),
                        fontSize = 13.sp
                    )
                    if (r.clips.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text(i18n("Test clips used:", "使用的测试片源:"), fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        r.clips.forEach { clip ->
                            Text(
                                i18n(
                                    "• ${clip.displayName}, encoder=${clip.encoderName} (${if (clip.encoderIsHardware) "Hardware" else "Software"}), ${clip.frameCount} frames",
                                    "• ${clip.displayName}，编码器=${clip.encoderName}（${if (clip.encoderIsHardware) "硬件" else "软件"}），${clip.frameCount} 帧"
                                ),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun LatencyBars(results: List<CaseResult>) {
    val ok = results.filter { it.ok && it.stats != null }.sortedBy { it.stats?.avgMs ?: 0.0 }
    if (ok.isEmpty()) {
        Text(i18n("No successful case data", "无成功用例数据"), fontSize = 12.sp)
        return
    }
    val maxAvg = (ok.maxOfOrNull { it.stats?.avgMs ?: 0.0 } ?: 0.0).coerceAtLeast(0.001)
    val shown = ok.take(30)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        shown.forEach { r ->
            val s = r.stats ?: return@forEach
            val sw = r.testCase.impl == Impl.SOFTWARE
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.testCase.displayName,
                    Modifier.weight(1f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    Modifier
                        .width(110.dp)
                        .height(10.dp)
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth((s.avgMs / maxAvg).toFloat().coerceIn(0.02f, 1f))
                            .height(10.dp)
                            .background(
                                if (sw) Color(0xFFE07B00) else MaterialTheme.colorScheme.primary,
                                RoundedCornerShape(4.dp)
                            )
                    )
                }
                Text(
                    " ${s.avgMs.fmt(2)} ms",
                    Modifier.width(68.dp),
                    fontSize = 11.sp,
                    textAlign = TextAlign.End
                )
            }
        }
        if (ok.size > shown.size) {
            Text(
                i18n(
                    "Showing the ${shown.size}/${ok.size} lowest-latency cases; orange = software, blue = hardware",
                    "仅显示平均延迟最低的 ${shown.size}/${ok.size} 项；橙色=软件实现，蓝色=硬件实现"
                ),
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(i18n("Orange = software, blue = hardware", "橙色=软件实现，蓝色=硬件实现"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ResultsTable(results: List<CaseResult>) {
    val widths = listOf(48.dp, 50.dp, 54.dp, 46.dp, 96.dp, 42.dp, 44.dp, 64.dp, 64.dp, 64.dp, 64.dp, 64.dp, 72.dp, 60.dp, 50.dp, 180.dp)
    val headers = listOf(
        i18n("Status", "状态"), i18n("Mode", "模式"), i18n("Codec", "格式"), i18n("Impl", "实现"),
        i18n("Resolution", "分辨率"), i18n("Orientation", "方向"), i18n("FPS", "帧率"),
        i18n("Avg ms", "平均ms"), "P90", "P99", i18n("Max", "最大"), i18n("StdDev", "标准差"),
        i18n("Throughput fps", "吞吐fps"), i18n("First ms", "首帧ms"), "CPU%", i18n("Note", "备注")
    )
    Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
        Row(Modifier.background(MaterialTheme.colorScheme.primaryContainer)) {
            headers.forEachIndexed { i, h -> TableCell(h, widths[i], bold = true) }
        }
        results.forEachIndexed { idx, r ->
            val s = r.stats
            val note = when {
                r.skipped -> i18n("Skipped: ", "跳过: ") + r.skipReason.orEmpty()
                r.error != null -> i18n("Failed: ", "失败: ") + r.error
                r.droppedFrames > 0 -> i18n("Dropped ${r.droppedFrames}", "丢帧 ${r.droppedFrames}")
                else -> listOfNotNull(
                    r.encoderName?.let { "enc:$it" },
                    r.decoderName?.let { "dec:$it" }
                ).joinToString(" ")
            }
            val cells = listOf(
                when {
                    r.skipped -> i18n("Skipped", "跳过")
                    r.error != null -> i18n("Failed", "失败")
                    else -> i18n("OK", "成功")
                },
                r.testCase.mode.label,
                r.testCase.codec.label,
                r.testCase.implRoleLabel,
                "${r.testCase.resLabel} ${r.testCase.width}x${r.testCase.height}",
                r.testCase.orientation.label,
                "${r.testCase.fps}",
                s?.avgMs?.fmt(3) ?: "-",
                s?.p90Ms?.fmt(3) ?: "-",
                s?.p99Ms?.fmt(3) ?: "-",
                s?.maxMs?.fmt(3) ?: "-",
                s?.stdMs?.fmt(3) ?: "-",
                s?.throughputFps?.fmt(2) ?: "-",
                s?.firstFrameMs?.fmt(2) ?: "-",
                r.cpuPercent.fmt(1),
                note
            )
            val rowColor = if (idx % 2 == 0) Color.Transparent else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
            Row(Modifier.background(rowColor)) {
                cells.forEachIndexed { i, cell ->
                    val textColor = when {
                        r.skipped -> MaterialTheme.colorScheme.onSurfaceVariant
                        r.error != null && i == 0 -> MaterialTheme.colorScheme.error
                        else -> Color.Unspecified
                    }
                    TableCell(cell, widths[i], color = textColor)
                }
            }
        }
    }
}

@Composable
private fun TableCell(text: String, width: Dp, bold: Boolean = false, color: Color = Color.Unspecified) {
    Text(
        text = text,
        modifier = Modifier.width(width).padding(horizontal = 4.dp, vertical = 3.dp),
        fontSize = 10.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        color = color
    )
}

private fun timeText(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))
