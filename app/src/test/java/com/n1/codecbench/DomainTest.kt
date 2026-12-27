package com.n1.codecbench

import com.n1.codecbench.data.ExportFormat
import com.n1.codecbench.data.ReportExporter
import com.n1.codecbench.domain.CaseResult
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.ConclusionGenerator
import com.n1.codecbench.domain.DeviceInfo
import com.n1.codecbench.domain.Impl
import com.n1.codecbench.domain.Mode
import com.n1.codecbench.domain.Orientation
import com.n1.codecbench.domain.RunReport
import com.n1.codecbench.domain.Stats
import com.n1.codecbench.domain.Statistics
import com.n1.codecbench.domain.TestCase
import com.n1.codecbench.domain.TestConfig
import com.n1.codecbench.domain.TestMatrixBuilder
import com.n1.codecbench.util.Lang
import com.n1.codecbench.util.LanguageManager
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class DomainTest {

    private val device = DeviceInfo(
        model = "TestPhone",
        manufacturer = "TestCorp",
        socManufacturer = "TestSoC",
        socModel = "T1",
        androidRelease = "14",
        sdkInt = 34,
        abi = "arm64-v8a",
        fingerprint = "test",
        cpuCores = 8,
        totalRamMb = 8000,
        batteryTempC = 35.0,
        thermalStatus = 0,
        codecs = emptyList()
    )

    private val config = TestConfig(
        modes = setOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END),
        codecs = setOf(CodecKind.H264, CodecKind.H265),
        resolutions = setOf("1080p"),
        orientations = setOf(Orientation.LANDSCAPE, Orientation.PORTRAIT),
        fpsSet = setOf(30),
        impls = setOf(Impl.HARDWARE, Impl.SOFTWARE)
    )

    @Test
    fun matrixBuildsExpectedCasesAndSwapsPortraitSize() {
        val cfg = TestConfig(
            modes = setOf(Mode.ENCODE, Mode.DECODE),
            codecs = setOf(CodecKind.H264),
            resolutions = setOf("1080p"),
            orientations = setOf(Orientation.LANDSCAPE, Orientation.PORTRAIT),
            fpsSet = setOf(30),
            impls = setOf(Impl.HARDWARE, Impl.SOFTWARE)
        )
        val cases = TestMatrixBuilder.build(cfg)
        assertEquals(8, cases.size)
        val portrait = cases.first {
            it.orientation == Orientation.PORTRAIT && it.mode == Mode.ENCODE && it.impl == Impl.HARDWARE
        }
        assertEquals(1080, portrait.width)
        assertEquals(1920, portrait.height)
        val landscape = cases.first {
            it.orientation == Orientation.LANDSCAPE && it.mode == Mode.ENCODE && it.impl == Impl.HARDWARE
        }
        assertEquals(1920, landscape.width)
        assertEquals(1080, landscape.height)
    }

    @Test
    fun statisticsAreCorrect() {
        val stats = Statistics.summarize(
            samples = listOf(5.0, 1.0, 3.0, 2.0, 4.0),
            throughputFps = 60.0,
            firstFrameMs = 12.5,
            initMs = 3.0
        )
        assertEquals(3.0, stats.avgMs, 1e-9)
        assertEquals(3.0, stats.p50Ms, 1e-9)
        assertEquals(4.96, stats.p99Ms, 1e-9)
        assertEquals(5.0, stats.maxMs, 1e-9)
        assertEquals(1.4142, stats.stdMs, 1e-3)
        assertEquals(60.0, stats.throughputFps, 1e-9)
        assertEquals(12.5, stats.firstFrameMs, 1e-9)
    }

    private fun stats(avg: Double, tp: Double) = Stats(
        avgMs = avg,
        p50Ms = avg,
        p90Ms = avg * 1.1,
        p99Ms = avg * 1.2,
        maxMs = avg * 1.5,
        stdMs = avg * 0.1,
        throughputFps = tp,
        firstFrameMs = 30.0,
        initMs = 8.0
    )

    private fun case(
        mode: Mode,
        codec: CodecKind,
        impl: Impl,
        width: Int,
        height: Int,
        orientation: Orientation,
        resLabel: String = "1080p"
    ) = TestCase(codec, impl, mode, resLabel, orientation, width, height, 30)

    @Test
    fun languageDetection() {
        assertTrue(LanguageManager.isChineseLocale(Locale("zh", "CN")))
        assertTrue(LanguageManager.isChineseLocale(Locale("zh", "TW")))
        assertTrue(LanguageManager.isChineseLocale(Locale("zh", "")))
        assertTrue(LanguageManager.isChineseLocale(Locale.Builder().setLanguage("zh").setScript("Hans").build()))
        assertTrue(LanguageManager.isChineseLocale(Locale("en", "CN")))
        assertFalse(LanguageManager.isChineseLocale(Locale.US))
        assertFalse(LanguageManager.isChineseLocale(Locale.UK))
        assertFalse(LanguageManager.isChineseLocale(Locale.JAPAN))
    }

    @Test
    fun reportConclusionsAndAllExportFormats() {
        LanguageManager.setForTest(Lang.ZH)
        val hw = case(Mode.DECODE, CodecKind.H264, Impl.HARDWARE, 1920, 1080, Orientation.LANDSCAPE)
        val sw = case(Mode.DECODE, CodecKind.H264, Impl.SOFTWARE, 1920, 1080, Orientation.LANDSCAPE)
        val h265 = case(Mode.DECODE, CodecKind.H265, Impl.HARDWARE, 1080, 1920, Orientation.PORTRAIT)
        val skipped = case(Mode.DECODE, CodecKind.H265, Impl.SOFTWARE, 1080, 1920, Orientation.PORTRAIT)
        val enc = case(Mode.ENCODE, CodecKind.H264, Impl.HARDWARE, 1920, 1080, Orientation.LANDSCAPE)
        val failed = case(Mode.END_TO_END, CodecKind.H264, Impl.HARDWARE, 1920, 1080, Orientation.LANDSCAPE)

        val results = listOf(
            CaseResult(
                testCase = hw,
                decoderName = "c2.test.h264.decoder",
                stats = stats(2.0, 400.0),
                frameCount = 90,
                cpuPercent = 25.0,
                thermalEnd = 0,
                batteryTempC = 36.0,
                repeatAvgLatencyMs = listOf(2.1, 2.0, 1.9),
                repeatThroughputFps = listOf(395.0, 400.0, 405.0)
            ),
            CaseResult(
                testCase = sw,
                decoderName = "c2.android.avc.decoder",
                stats = stats(20.0, 60.0),
                frameCount = 90,
                cpuPercent = 180.0,
                thermalEnd = 1,
                batteryTempC = 38.0,
                repeatAvgLatencyMs = listOf(19.0, 20.0, 21.0),
                repeatThroughputFps = listOf(59.0, 60.0, 61.0)
            ),
            CaseResult(
                testCase = h265,
                decoderName = "c2.test.hevc.decoder",
                stats = stats(3.0, 300.0),
                frameCount = 90,
                cpuPercent = 30.0
            ),
            CaseResult(
                testCase = skipped,
                skipped = true,
                skipReason = "设备不支持, \"HEVC 软解\""
            ),
            CaseResult(
                testCase = enc,
                encoderName = "c2.test.h264.encoder",
                stats = stats(5.0, 180.0),
                frameCount = 90,
                cpuPercent = 40.0
            ),
            CaseResult(
                testCase = failed,
                error = "端到端超时 (180000 ms)"
            )
        )

        val conclusions = ConclusionGenerator.generate(results, config, device)
        assertTrue(conclusions.isNotEmpty())
        assertTrue(conclusions.any { it.contains("【硬 vs 软】") })
        assertTrue(conclusions.any { it.contains("【跳过 1 项】") })
        assertTrue(conclusions.any { it.contains("【失败 1 项】") })
        assertTrue(conclusions.any { it.contains("【建议】") })
        assertTrue(conclusions.any { it.contains("【实时性】") })

        val report = RunReport(
            id = "run_test_001",
            startedAt = 1_700_000_000_000L,
            finishedAt = 1_700_000_100_000L,
            device = device,
            config = config,
            clips = emptyList(),
            results = results,
            conclusions = conclusions,
            appVersion = "1.0.0"
        )

        val md = ReportExporter.render(report, ExportFormat.MARKDOWN)
        assertTrue(md.contains("# CodecBench 编解码性能测试报告"))
        assertTrue(md.contains("## 自动结论"))
        assertTrue(md.contains("| 状态 |"))
        assertTrue(md.contains("c2.test.h264.decoder"))

        val csv = ReportExporter.render(report, ExportFormat.CSV)
        val lines = csv.trim().lines()
        assertEquals(1 + results.size, lines.size)
        assertTrue(csv.contains("\"设备不支持, \"\"HEVC 软解\"\"\""))

        val html = ReportExporter.render(report, ExportFormat.HTML)
        assertTrue(html.contains("<!DOCTYPE html>"))
        assertTrue(html.contains("<table>"))
        assertTrue(html.contains("平均延迟对比"))

        val json = ReportExporter.render(report, ExportFormat.JSON)
        val decoded = Json { ignoreUnknownKeys = true }.decodeFromString(RunReport.serializer(), json)
        assertEquals(report.id, decoded.id)
        assertEquals(results.size, decoded.results.size)
        assertEquals(report.conclusions, decoded.conclusions)
    }

    @Test
    fun englishConclusionsAndExportsByDefault() {
        LanguageManager.setForTest(Lang.EN)
        val hw = case(Mode.DECODE, CodecKind.H264, Impl.HARDWARE, 1920, 1080, Orientation.LANDSCAPE)
        val sw = case(Mode.DECODE, CodecKind.H264, Impl.SOFTWARE, 1920, 1080, Orientation.LANDSCAPE)
        val results = listOf(
            CaseResult(testCase = hw, decoderName = "c2.test.h264.decoder", stats = stats(2.0, 400.0), frameCount = 90),
            CaseResult(testCase = sw, decoderName = "c2.android.avc.decoder", stats = stats(20.0, 60.0), frameCount = 90)
        )
        val conclusions = ConclusionGenerator.generate(results, config, device)
        assertTrue(conclusions.any { it.startsWith("[Summary]") })
        assertTrue(conclusions.any { it.startsWith("[HW vs SW]") })
        assertTrue(conclusions.any { it.startsWith("[Realtime]") })
        assertTrue(conclusions.any { it.startsWith("[Recommendation]") })
        assertTrue(conclusions.none { it.contains("【") })

        val report = RunReport(
            id = "run_test_en",
            startedAt = 1_700_000_000_000L,
            finishedAt = 1_700_000_100_000L,
            device = device,
            config = config,
            results = results,
            conclusions = conclusions,
            appVersion = "1.2.0"
        )
        val md = ReportExporter.render(report, ExportFormat.MARKDOWN)
        assertTrue(md.contains("# CodecBench Codec & Media Benchmark Report"))
        assertTrue(md.contains("## Automatic Conclusions"))
        assertTrue(md.contains("| Status |"))
        val html = ReportExporter.render(report, ExportFormat.HTML)
        assertTrue(html.contains("lang=\"en\""))
        assertTrue(html.contains("Average Latency Comparison"))
        assertTrue(html.contains("Detailed Results"))
    }
}
