package com.n1.codecbench.data

import android.content.Context
import com.n1.codecbench.domain.CaseResult
import com.n1.codecbench.domain.RunReport
import com.n1.codecbench.domain.fmt
import com.n1.codecbench.domain.thermalLabel
import com.n1.codecbench.util.i18n
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(val ext: String, val label: String, val mime: String) {
    JSON("json", "JSON", "application/json"),
    MARKDOWN("md", "Markdown", "text/markdown"),
    CSV("csv", "CSV", "text/csv"),
    HTML("html", "HTML", "text/html")
}

object ReportExporter {

    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }

    fun exportDir(context: Context): File = File(context.filesDir, "exports").apply { mkdirs() }

    fun export(context: Context, report: RunReport, format: ExportFormat): File {
        val file = File(exportDir(context), "codecbench_${report.id}.${format.ext}")
        file.writeText(render(report, format))
        return file
    }

    fun exportAll(context: Context, report: RunReport): List<File> =
        ExportFormat.entries.map { export(context, report, it) }

    fun render(report: RunReport, format: ExportFormat): String = when (format) {
        ExportFormat.JSON -> renderJson(report)
        ExportFormat.MARKDOWN -> renderMarkdown(report)
        ExportFormat.CSV -> renderCsv(report)
        ExportFormat.HTML -> renderHtml(report)
    }

    private fun renderJson(report: RunReport): String =
        json.encodeToString(RunReport.serializer(), report)

    private fun timeText(millis: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(millis))

    private fun statusText(r: CaseResult): String = when {
        r.skipped -> i18n("Skipped", "跳过")
        r.error != null -> i18n("Failed", "失败")
        else -> i18n("OK", "成功")
    }

    private fun noteText(r: CaseResult): String = when {
        r.skipped -> r.skipReason.orEmpty()
        r.error != null -> r.error.orEmpty()
        r.droppedFrames > 0 -> i18n("dropped ${r.droppedFrames}", "丢帧 ${r.droppedFrames}")
        else -> ""
    }

    private fun codecNames(r: CaseResult): String = listOfNotNull(
        r.encoderName?.let { "enc:$it" },
        r.decoderName?.let { "dec:$it" }
    ).joinToString(" | ")

    private fun implWord(isHardware: Boolean): String =
        if (isHardware) i18n("Hardware", "硬件") else i18n("Software", "软件")

    private fun configBrief(report: RunReport): String {
        val c = report.config
        val bitrate = c.fixedBitrateBps?.let { i18n("${it / 1000}kbps(fixed)", "${it / 1000}kbps(固定)") }
            ?: i18n("auto", "自动")
        return i18n(
            "Modes=${c.modes.joinToString("/") { it.label }}; Codecs=${c.codecs.joinToString("/") { it.label }}; " +
                "Resolutions=${c.resolutions.joinToString("/")}; Orientation=${c.orientations.joinToString("/") { it.label }}; " +
                "FPS=${c.fpsSet.sorted().joinToString("/")}fps; Impl=${c.impls.joinToString("/") { it.label }}; " +
                "Duration=${c.durationSec}s; Warmup=${c.warmupSec}s; Repeats=${c.repeats}; Cooldown=${c.coolDownSec}s; " +
                "I-frame=${c.iFrameIntervalSec}s; Bitrate=$bitrate",
            "模式=${c.modes.joinToString("/") { it.label }}；格式=${c.codecs.joinToString("/") { it.label }}；" +
                "分辨率=${c.resolutions.joinToString("/")}；方向=${c.orientations.joinToString("/") { it.label }}；" +
                "帧率=${c.fpsSet.sorted().joinToString("/")}fps；实现=${c.impls.joinToString("/") { it.label }}；" +
                "单轮时长=${c.durationSec}s；预热=${c.warmupSec}s；重复=${c.repeats}轮；降温间隔=${c.coolDownSec}s；" +
                "I帧间隔=${c.iFrameIntervalSec}s；码率=$bitrate"
        )
    }

    private fun tableHeaders(): List<String> = listOf(
        i18n("Status", "状态"),
        i18n("Mode", "模式"),
        i18n("Codec", "格式"),
        i18n("Impl", "实现"),
        i18n("Resolution", "分辨率"),
        i18n("Orientation", "方向"),
        i18n("FPS", "帧率"),
        i18n("Avg(ms)", "平均(ms)"),
        "P50",
        "P90",
        "P99",
        i18n("Max", "最大"),
        i18n("StdDev", "标准差"),
        i18n("Throughput(fps)", "吞吐(fps)"),
        i18n("FirstFrame(ms)", "首帧(ms)"),
        i18n("Init(ms)", "初始化(ms)"),
        "CPU%",
        i18n("Dropped", "丢帧"),
        i18n("Thermal", "热状态"),
        i18n("Codec(s)", "编码器/解码器"),
        i18n("Note", "备注")
    )

    private fun renderMarkdown(report: RunReport): String = buildString {
        appendLine("# CodecBench " + i18n("Codec & Media Benchmark Report", "编解码性能测试报告"))
        appendLine()
        appendLine("- " + i18n("Report ID", "报告 ID") + ": `${report.id}`")
        appendLine("- " + i18n("Time", "测试时间") + ": ${timeText(report.startedAt)} ~ ${timeText(report.finishedAt)}")
        appendLine("- " + i18n("Device", "设备") + ": ${report.device.manufacturer} ${report.device.model}")
        appendLine("- SoC: ${report.device.socManufacturer} ${report.device.socModel}")
        appendLine("- " + i18n("System", "系统") + ": Android ${report.device.androidRelease} (SDK ${report.device.sdkInt}), ABI ${report.device.abi}")
        appendLine("- " + i18n("CPU cores", "CPU 核数") + ": ${report.device.cpuCores}, " + i18n("RAM", "内存") + ": ${report.device.totalRamMb} MB")
        appendLine("- " + i18n("App version", "App 版本") + ": ${report.appVersion}")
        appendLine(
            "- " + i18n("Battery temp", "电池温度") + ": " +
                (report.device.batteryTempC?.let { "${it.fmt(1)}℃" } ?: i18n("Unknown", "未知")) +
                ", " + i18n("Thermal status", "热状态") + ": ${thermalLabel(report.device.thermalStatus)}"
        )
        appendLine()
        appendLine("## " + i18n("Test Configuration", "测试配置"))
        appendLine()
        appendLine(configBrief(report))
        appendLine()
        appendLine("## " + i18n("Automatic Conclusions", "自动结论"))
        appendLine()
        report.conclusions.forEach { appendLine("- ${mdEscape(it)}") }
        appendLine()
        appendLine("## " + i18n("Detailed Results", "结果明细"))
        appendLine()
        val headers = tableHeaders()
        appendLine("| " + headers.joinToString(" | ") { mdEscape(it) } + " |")
        appendLine("|" + headers.joinToString("|") { "---" } + "|")
        report.results.forEach { r ->
            val s = r.stats
            val cells = listOf(
                statusText(r),
                r.testCase.mode.label,
                r.testCase.codec.label,
                r.testCase.implRoleLabel,
                "${r.testCase.resLabel} ${r.testCase.width}x${r.testCase.height}",
                r.testCase.orientation.label,
                "${r.testCase.fps}",
                s?.avgMs?.fmt(3) ?: "-",
                s?.p50Ms?.fmt(3) ?: "-",
                s?.p90Ms?.fmt(3) ?: "-",
                s?.p99Ms?.fmt(3) ?: "-",
                s?.maxMs?.fmt(3) ?: "-",
                s?.stdMs?.fmt(3) ?: "-",
                s?.throughputFps?.fmt(2) ?: "-",
                s?.firstFrameMs?.fmt(2) ?: "-",
                s?.initMs?.fmt(2) ?: "-",
                r.cpuPercent.fmt(1),
                "${r.droppedFrames}",
                thermalLabel(r.thermalEnd),
                codecNames(r),
                noteText(r)
            )
            appendLine("| " + cells.joinToString(" | ") { mdEscape(it) } + " |")
        }
        appendLine()
        if (report.clips.isNotEmpty()) {
            appendLine("## " + i18n("Test Clips Used", "使用的测试片源"))
            appendLine()
            report.clips.forEach { clip ->
                appendLine(
                    i18n(
                        "- ${clip.displayName}, encoder=${clip.encoderName} (${implWord(clip.encoderIsHardware)}), frames=${clip.frameCount}",
                        "- ${clip.displayName}，编码器=${clip.encoderName}（${implWord(clip.encoderIsHardware)}），帧数=${clip.frameCount}"
                    )
                )
            }
            appendLine()
        }
    }

    private fun renderCsv(report: RunReport): String {
        val header = listOf(
            "report_id", "started_at", "device", "soc", "android", "app_version",
            "mode", "codec", "impl", "resolution", "orientation", "width", "height", "fps",
            "encoder_codec", "decoder_codec", "status", "skip_reason", "error",
            "avg_ms", "p50_ms", "p90_ms", "p99_ms", "max_ms", "std_ms", "throughput_fps",
            "first_frame_ms", "init_ms", "cpu_percent", "dropped_frames", "frames",
            "thermal_start", "thermal_end", "battery_temp_c"
        )
        val sb = StringBuilder()
        sb.appendLine(header.joinToString(",") { csvEscape(it) })
        report.results.forEach { r ->
            val s = r.stats
            val row = listOf(
                report.id, timeText(report.startedAt), "${report.device.manufacturer} ${report.device.model}",
                "${report.device.socManufacturer} ${report.device.socModel}", report.device.androidRelease, report.appVersion,
                r.testCase.mode.enLabel, r.testCase.codec.short, r.testCase.impl.enLabel,
                r.testCase.resLabel, r.testCase.orientation.enLabel,
                "${r.testCase.width}", "${r.testCase.height}", "${r.testCase.fps}",
                r.encoderName.orEmpty(), r.decoderName.orEmpty(), statusText(r),
                r.skipReason.orEmpty(), r.error.orEmpty(),
                s?.avgMs?.fmt(3) ?: "", s?.p50Ms?.fmt(3) ?: "", s?.p90Ms?.fmt(3) ?: "", s?.p99Ms?.fmt(3) ?: "",
                s?.maxMs?.fmt(3) ?: "", s?.stdMs?.fmt(3) ?: "", s?.throughputFps?.fmt(2) ?: "",
                s?.firstFrameMs?.fmt(2) ?: "", s?.initMs?.fmt(2) ?: "", r.cpuPercent.fmt(1),
                "${r.droppedFrames}", "${r.frameCount}",
                "${r.thermalStart}", "${r.thermalEnd}", r.batteryTempC?.fmt(1) ?: ""
            )
            sb.appendLine(row.joinToString(",") { csvEscape(it) })
        }
        return sb.toString()
    }

    private fun renderHtml(report: RunReport): String {
        val okResults = report.results.filter { it.ok && it.stats != null }
        val maxAvg = okResults.maxOfOrNull { it.stats?.avgMs ?: 0.0 } ?: 1.0
        return buildString {
            appendLine("<!DOCTYPE html><html lang=\"${i18n("en", "zh")}\"><head><meta charset=\"utf-8\">")
            appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            appendLine("<title>CodecBench ${i18n("Report", "报告")} ${htmlEscape(report.id)}</title>")
            appendLine("<style>")
            appendLine("body{font-family:system-ui,-apple-system,sans-serif;margin:16px;background:#f7f8fa;color:#1a1c1e}")
            appendLine("h1{font-size:22px}h2{font-size:17px;margin-top:24px;color:#0061a4}")
            appendLine(".card{background:#fff;border-radius:12px;padding:14px 16px;margin:12px 0;box-shadow:0 1px 3px rgba(0,0,0,.08)}")
            appendLine("table{border-collapse:collapse;width:100%;font-size:12px;background:#fff}")
            appendLine("th,td{border:1px solid #dde1e6;padding:4px 6px;text-align:left;white-space:nowrap}")
            appendLine("th{background:#eef3f8;position:sticky;top:0}")
            appendLine(".scroll{overflow-x:auto;border-radius:8px}")
            appendLine(".bar-row{display:flex;align-items:center;gap:8px;margin:4px 0;font-size:12px}")
            appendLine(".bar-label{width:320px;flex:none;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}")
            appendLine(".bar-track{flex:1;background:#e8edf2;border-radius:4px;height:14px}")
            appendLine(".bar-fill{height:14px;border-radius:4px;background:#0061a4}")
            appendLine(".bar-fill.sw{background:#e07b00}")
            appendLine(".bar-val{width:80px;flex:none;text-align:right}")
            appendLine("li{margin:4px 0;line-height:1.5}")
            appendLine("</style></head><body>")
            appendLine("<h1>CodecBench " + i18n("Codec & Media Benchmark Report", "编解码性能测试报告") + "</h1>")
            appendLine("<div class=\"card\"><b>${htmlEscape(report.id)}</b><br>")
            appendLine(
                i18n("Time", "测试时间") + "：" + htmlEscape(timeText(report.startedAt)) + " ~ " + htmlEscape(timeText(report.finishedAt)) + "<br>"
            )
            appendLine(
                i18n("Device", "设备") + "：" + htmlEscape(report.device.manufacturer) + " " + htmlEscape(report.device.model) +
                    " · SoC：" + htmlEscape(report.device.socManufacturer) + " " + htmlEscape(report.device.socModel) + "<br>"
            )
            appendLine(
                i18n("System", "系统") + "：Android ${htmlEscape(report.device.androidRelease)} (SDK ${report.device.sdkInt}) · ABI ${htmlEscape(report.device.abi)} · " +
                    report.device.cpuCores + " " + i18n("cores", "核") + " · ${report.device.totalRamMb} MB<br>"
            )
            appendLine(
                i18n("App version", "App 版本") + "：" + htmlEscape(report.appVersion) + " · " +
                    i18n("Battery temp", "电池温度") + "：" + (report.device.batteryTempC?.let { "${it.fmt(1)}℃" } ?: i18n("Unknown", "未知")) + " · " +
                    i18n("Thermal status", "热状态") + "：" + htmlEscape(thermalLabel(report.device.thermalStatus)) + "</div>"
            )
            appendLine("<h2>" + i18n("Test Configuration", "测试配置") + "</h2><div class=\"card\">${htmlEscape(configBrief(report))}</div>")
            appendLine("<h2>" + i18n("Automatic Conclusions", "自动结论") + "</h2><div class=\"card\"><ul>")
            report.conclusions.forEach { appendLine("<li>${htmlEscape(it)}</li>") }
            appendLine("</ul></div>")
            appendLine("<h2>" + i18n("Average Latency Comparison (ms/frame)", "平均延迟对比（ms/帧）") + "</h2><div class=\"card\">")
            okResults.sortedBy { it.stats?.avgMs ?: 0.0 }.forEach { r ->
                val avg = r.stats?.avgMs ?: 0.0
                val pct = if (maxAvg > 0) (avg / maxAvg * 100.0).coerceIn(1.0, 100.0) else 0.0
                val sw = r.testCase.impl == com.n1.codecbench.domain.Impl.SOFTWARE
                val label = "${r.testCase.displayName} (${r.stats?.throughputFps?.fmt(1)} fps)"
                appendLine("<div class=\"bar-row\"><div class=\"bar-label\">${htmlEscape(label)}</div><div class=\"bar-track\"><div class=\"bar-fill${if (sw) " sw" else ""}\" style=\"width:${pct.fmt(1)}%\"></div></div><div class=\"bar-val\">${avg.fmt(2)} ms</div></div>")
            }
            if (okResults.isEmpty()) appendLine("<div>" + i18n("No successful case data", "无成功用例数据") + "</div>")
            appendLine("</div>")
            appendLine("<h2>" + i18n("Detailed Results", "结果明细") + "</h2><div class=\"scroll\"><table><thead><tr>")
            tableHeaders().forEach { appendLine("<th>${htmlEscape(it)}</th>") }
            appendLine("</tr></thead><tbody>")
            report.results.forEach { r ->
                val s = r.stats
                val cells = listOf(
                    statusText(r), r.testCase.mode.label, r.testCase.codec.label, r.testCase.implRoleLabel,
                    "${r.testCase.resLabel} ${r.testCase.width}x${r.testCase.height}", r.testCase.orientation.label,
                    "${r.testCase.fps}", s?.avgMs?.fmt(3) ?: "-", s?.p50Ms?.fmt(3) ?: "-", s?.p90Ms?.fmt(3) ?: "-",
                    s?.p99Ms?.fmt(3) ?: "-", s?.maxMs?.fmt(3) ?: "-", s?.stdMs?.fmt(3) ?: "-",
                    s?.throughputFps?.fmt(2) ?: "-", s?.firstFrameMs?.fmt(2) ?: "-", s?.initMs?.fmt(2) ?: "-",
                    r.cpuPercent.fmt(1), "${r.droppedFrames}", thermalLabel(r.thermalEnd), codecNames(r), noteText(r)
                )
                appendLine("<tr>" + cells.joinToString("") { "<td>${htmlEscape(it)}</td>" } + "</tr>")
            }
            appendLine("</tbody></table></div>")
            if (report.clips.isNotEmpty()) {
                appendLine("<h2>" + i18n("Test Clips Used", "使用的测试片源") + "</h2><div class=\"card\"><ul>")
                report.clips.forEach { c ->
                    appendLine(
                        "<li>" + i18n(
                            "${htmlEscape(c.displayName)}, encoder=${htmlEscape(c.encoderName)} (${implWord(c.encoderIsHardware)}), frames=${c.frameCount}",
                            "${htmlEscape(c.displayName)}，编码器=${htmlEscape(c.encoderName)}（${implWord(c.encoderIsHardware)}），帧数=${c.frameCount}"
                        ) + "</li>"
                    )
                }
                appendLine("</ul></div>")
            }
            appendLine("</body></html>")
        }
    }

    private fun csvEscape(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    private fun mdEscape(v: String): String =
        v.replace("\\", "\\\\").replace("|", "\\|").replace("\n", " ")

    private fun htmlEscape(v: String): String =
        v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}
