package com.n1.codecbench.engine

import android.content.Context
import com.n1.codecbench.codec.CapabilityValidator
import com.n1.codecbench.codec.CaseSupport
import com.n1.codecbench.codec.CodecCatalog
import com.n1.codecbench.codec.CodecEntry
import com.n1.codecbench.codec.DecoderEngine
import com.n1.codecbench.codec.EncoderEngine
import com.n1.codecbench.codec.EndToEndEngine
import com.n1.codecbench.codec.VideoGenerator
import com.n1.codecbench.data.ClipRepository
import com.n1.codecbench.data.ReportRepository
import com.n1.codecbench.domain.CaseResult
import com.n1.codecbench.domain.ClipKey
import com.n1.codecbench.domain.ClipMeta
import com.n1.codecbench.domain.CodecKind
import com.n1.codecbench.domain.ConclusionGenerator
import com.n1.codecbench.domain.Mode
import com.n1.codecbench.domain.RunReport
import com.n1.codecbench.domain.Statistics
import com.n1.codecbench.domain.TestCase
import com.n1.codecbench.domain.TestConfig
import com.n1.codecbench.domain.TestMatrixBuilder
import com.n1.codecbench.domain.fmt
import com.n1.codecbench.domain.round3
import com.n1.codecbench.util.CpuSampler
import com.n1.codecbench.util.DeviceInfoCollector
import com.n1.codecbench.util.i18n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

object BenchmarkController {

    enum class Status { IDLE, RUNNING, DONE, CANCELLED, ERROR }

    data class State(
        val status: Status = Status.IDLE,
        val phase: String = "",
        val currentCase: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val startedAt: Long = 0L,
        val finishedAt: Long = 0L,
        val logs: List<String> = emptyList(),
        val reportId: String? = null,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    @Volatile
    private var cancelFlag = false

    fun start(context: Context, config: TestConfig) {
        if (job?.isActive == true) return
        cancelFlag = false
        val app = context.applicationContext
        val startedAt = System.currentTimeMillis()
        _state.value = State(status = Status.RUNNING, phase = i18n("Preparing", "准备测试"), startedAt = startedAt)
        job = scope.launch { runBenchmark(app, config, startedAt) }
    }

    fun cancel() {
        cancelFlag = true
        _state.update { if (it.status == Status.RUNNING) it.copy(phase = i18n("Cancelling…", "正在取消…")) else it }
    }

    fun reset() {
        if (job?.isActive != true) {
            cancelFlag = false
            _state.value = State()
        }
    }

    private fun log(line: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { it.copy(logs = (it.logs + "[$stamp] $line").takeLast(300)) }
    }

    private fun finishCancelled() {
        log(i18n("⏹ Test cancelled", "⏹ 测试已取消"))
        _state.update {
            it.copy(
                status = Status.CANCELLED,
                phase = i18n("Cancelled", "已取消"),
                currentCase = "",
                finishedAt = System.currentTimeMillis()
            )
        }
    }

    private fun appVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.0"
    }.getOrDefault("1.0")

    private suspend fun runBenchmark(app: Context, config: TestConfig, startedAt: Long) {
        try {
            val catalog = CodecCatalog()
            val validator = CapabilityValidator(catalog)
            val clipRepo = ClipRepository(app)
            val device = DeviceInfoCollector.collect(app, catalog)
            val cases = TestMatrixBuilder.build(config)
            val supports = cases.associateWith { validator.validate(it) }

            log(i18n("Device: ${device.manufacturer} ${device.model} / ${device.socManufacturer} ${device.socModel} / Android ${device.androidRelease} (SDK ${device.sdkInt})", "设备: ${device.manufacturer} ${device.model} / ${device.socManufacturer} ${device.socModel} / Android ${device.androidRelease} (SDK ${device.sdkInt})"))
            log(i18n("Codec scan: ${catalog.entries.size} entries", "编解码器扫描: 共 ${catalog.entries.size} 项"))
            log(i18n("Config: modes=${config.modes.joinToString("/") { it.label }}, codecs=${config.codecs.joinToString("/") { it.label }}, resolutions=${config.resolutions.joinToString("/")}, orientations=${config.orientations.joinToString("/") { it.label }}, fps=${config.fpsSet.sorted().joinToString("/")}, impls=${config.impls.joinToString("/") { it.label }}", "配置: 模式=${config.modes.joinToString("/") { it.label }}, 格式=${config.codecs.joinToString("/") { it.label }}, 分辨率=${config.resolutions.joinToString("/")}, 方向=${config.orientations.joinToString("/") { it.label }}, 帧率=${config.fpsSet.sorted().joinToString("/")}, 实现=${config.impls.joinToString("/") { it.label }}"))

            // 预先规划需要生成的测试片源（仅解码用例需要）
            val genTasks = LinkedHashMap<ClipKey, Triple<TestCase, CodecEntry, Int>>()
            for (case in cases) {
                if (case.mode != Mode.DECODE) continue
                val sup = supports[case] ?: continue
                if (!sup.supported) continue
                val enc = sup.encoder ?: continue
                val bitrate = config.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, enc)
                val key = ClipKey(case.codec, case.width, case.height, case.fps)
                if (key !in genTasks && clipRepo.find(case.codec, case.width, case.height, case.fps, config.durationSec, bitrate) == null) {
                    genTasks[key] = Triple(case, enc, bitrate)
                }
            }
            val total = genTasks.size + cases.size
            _state.update { it.copy(total = total, done = 0, phase = i18n("Preparing", "准备测试")) }
            log(i18n("${cases.size} cases (${supports.values.count { it.supported }} supported, ${supports.values.count { !it.supported }} skipped); ${genTasks.size} clips to generate", "用例 ${cases.size} 个（支持 ${supports.values.count { it.supported }}，跳过 ${supports.values.count { !it.supported }}）；待生成片源 ${genTasks.size} 个"))
            log(i18n("Per case: warmup ${config.warmupSec}s + ${config.repeats} runs (throughput + paced latency), clip ${config.durationSec}s, cooldown ${config.coolDownSec}s", "每项: 预热 ${config.warmupSec}s + ${config.repeats} 轮(吞吐+节拍延迟)，单轮 ${config.durationSec}s，用例间降温 ${config.coolDownSec}s"))

            val clipsByKey = HashMap<ClipKey, ClipMeta>()
            val genErrors = HashMap<ClipKey, String>()
            var done = 0

            if (genTasks.isNotEmpty()) {
                val generator = VideoGenerator(validator, clipRepo)
                for ((key, task) in genTasks) {
                    if (cancelFlag) {
                        finishCancelled()
                        return
                    }
                    val (case, enc, bitrate) = task
                    val label = "${case.codec.label} ${key.width}x${key.height}@${key.fps}fps"
                    _state.update { it.copy(phase = i18n("Generating test clips", "生成测试视频"), currentCase = label) }
                    log(i18n("Generating clip: $label (encoder=${enc.name}, ${bitrate / 1000} kbps, ${config.durationSec}s)", "生成片源: $label (编码器=${enc.name}, ${bitrate / 1000} kbps, ${config.durationSec}s)"))
                    runCatching {
                        generator.ensureClip(
                            codec = case.codec,
                            width = key.width,
                            height = key.height,
                            fps = key.fps,
                            durationSec = config.durationSec,
                            fixedBitrateBps = config.fixedBitrateBps,
                            log = { log(it) },
                            isCancelled = { cancelFlag }
                        )
                    }.onSuccess { meta ->
                        clipsByKey[key] = meta
                        log(i18n("Clip ready: $label (${meta.frameCount} frames, ${meta.sizeBytes / 1024} KB)", "片源就绪: $label (${meta.frameCount} 帧, ${meta.sizeBytes / 1024} KB)"))
                    }.onFailure { e ->
                        if (cancelFlag) {
                            finishCancelled()
                            return
                        }
                        genErrors[key] = e.message ?: i18n("Generation failed", "生成失败")
                        log(i18n("✗ Clip generation failed: $label — ${genErrors[key]}", "✗ 片源生成失败: $label — ${genErrors[key]}"))
                    }
                    done++
                    _state.update { it.copy(done = done) }
                }
            }

            val clipsUsed = LinkedHashMap<String, ClipMeta>()
            val results = ArrayList<CaseResult>()
            var executed = 0

            for (case in cases) {
                if (cancelFlag) {
                    finishCancelled()
                    return
                }
                val support = supports[case] ?: CaseSupport(false, i18n("Unknown", "未知"))
                _state.update { it.copy(phase = i18n("Running test cases", "执行测试用例"), currentCase = case.displayName) }
                if (!support.supported) {
                    log(i18n("⏭ Skipped ${case.displayName} — ${support.reason}", "⏭ 跳过 ${case.displayName} — ${support.reason}"))
                    results += CaseResult(testCase = case, skipped = true, skipReason = support.reason)
                    done++
                    _state.update { it.copy(done = done) }
                    continue
                }
                if (executed > 0 && config.coolDownSec > 0) {
                    _state.update { it.copy(phase = i18n("Cooling down ${config.coolDownSec}s", "降温等待 ${config.coolDownSec}s"), currentCase = case.displayName) }
                    for (i in 0 until config.coolDownSec * 10) {
                        if (cancelFlag) break
                        delay(100)
                    }
                }
                if (cancelFlag) {
                    finishCancelled()
                    return
                }
                val bitrate = caseBitrate(case, config, validator, support)
                log(i18n("▶ ${case.displayName}  [bitrate ${bitrate / 1000} kbps]", "▶ ${case.displayName}  [码率 ${bitrate / 1000} kbps]"))
                val thermalStart = DeviceInfoCollector.thermalStatus(app)
                val temp = DeviceInfoCollector.batteryTempC(app)
                val cpuStart = CpuSampler.processCpuMs()
                val wallStartNs = System.nanoTime()
                var result = try {
                    executeCase(app, case, config, support, validator, clipRepo, clipsByKey, genErrors, clipsUsed)
                } catch (t: Throwable) {
                    CaseResult(testCase = case, error = t.message ?: t.javaClass.simpleName)
                }
                val elapsedMs = (System.nanoTime() - wallStartNs) / 1_000_000.0
                val cpuMs = (CpuSampler.processCpuMs() - cpuStart).coerceAtLeast(0L)
                val cpuPct = if (elapsedMs > 0) cpuMs * 100.0 / elapsedMs else 0.0
                val thermalEnd = DeviceInfoCollector.thermalStatus(app)
                result = result.copy(
                    cpuPercent = cpuPct,
                    thermalStart = thermalStart,
                    thermalEnd = thermalEnd,
                    batteryTempC = temp
                )
                if (result.error == i18n("Cancelled", "已取消") || cancelFlag) {
                    finishCancelled()
                    return
                }
                results += result
                if (result.ok) {
                    val s = result.stats!!
                    log(i18n("  ✓ avg ${s.avgMs.fmt(2)} ms/frame, P90 ${s.p90Ms.fmt(2)} ms, P99 ${s.p99Ms.fmt(2)} ms, throughput ${s.throughputFps.fmt(1)} fps, first frame ${s.firstFrameMs.fmt(1)} ms, CPU ${cpuPct.fmt(0)}%", "  ✓ 平均 ${s.avgMs.fmt(2)} ms/帧, P90 ${s.p90Ms.fmt(2)} ms, P99 ${s.p99Ms.fmt(2)} ms, 吞吐 ${s.throughputFps.fmt(1)} fps, 首帧 ${s.firstFrameMs.fmt(1)} ms, CPU ${cpuPct.fmt(0)}%"))
                } else if (result.error != null) {
                    log(i18n("  ✗ Failed: ${result.error}", "  ✗ 失败: ${result.error}"))
                }
                executed++
                done++
                _state.update { it.copy(done = done) }
            }

            if (cancelFlag) {
                finishCancelled()
                return
            }
            _state.update { it.copy(phase = i18n("Generating report", "生成报告"), currentCase = "") }
            val finishedAt = System.currentTimeMillis()
            val conclusions = ConclusionGenerator.generate(results, config, device)
            val reportId = "run_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(startedAt))
            val report = RunReport(
                id = reportId,
                startedAt = startedAt,
                finishedAt = finishedAt,
                device = device,
                config = config,
                clips = clipsUsed.values.toList(),
                results = results,
                conclusions = conclusions,
                appVersion = appVersion(app)
            )
            withContext(Dispatchers.IO) { ReportRepository(app).save(report) }
            log(i18n("✅ Test completed: ${results.count { it.ok }} succeeded / ${results.count { it.skipped }} skipped / ${results.count { !it.skipped && it.error != null }} failed, report ID=$reportId", "✅ 测试完成：成功 ${results.count { it.ok }} / 跳过 ${results.count { it.skipped }} / 失败 ${results.count { !it.skipped && it.error != null }}，报告 ID=$reportId"))
            _state.update {
                it.copy(
                    status = Status.DONE,
                    phase = i18n("Done", "完成"),
                    currentCase = "",
                    done = total,
                    total = total,
                    finishedAt = finishedAt,
                    reportId = reportId
                )
            }
        } catch (t: Throwable) {
            if (cancelFlag) {
                finishCancelled()
                return
            }
            log(i18n("✗ Test error: ${t.message ?: t.javaClass.name}", "✗ 测试异常: ${t.message ?: t.javaClass.name}"))
            _state.update {
                it.copy(
                    status = Status.ERROR,
                    phase = i18n("Error", "出错"),
                    error = t.message ?: t.javaClass.name,
                    finishedAt = System.currentTimeMillis()
                )
            }
        }
    }

    private fun caseBitrate(case: TestCase, config: TestConfig, validator: CapabilityValidator, support: CaseSupport): Int {
        val enc = support.encoder
        return config.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, enc)
    }

    private fun executeCase(
        app: Context,
        case: TestCase,
        config: TestConfig,
        support: CaseSupport,
        validator: CapabilityValidator,
        clipRepo: ClipRepository,
        clipsByKey: Map<ClipKey, ClipMeta>,
        genErrors: Map<ClipKey, String>,
        clipsUsed: MutableMap<String, ClipMeta>
    ): CaseResult {
        val frames = case.fps * config.durationSec
        val warmupFrames = max(1, case.fps * config.warmupSec)
        val timeoutMs = max(120_000L, frames * 2500L)
        val latencySamples = ArrayList<Double>()
        val throughputs = ArrayList<Double>()
        val repeatAvgs = ArrayList<Double>()
        val initList = ArrayList<Double>()
        val firstList = ArrayList<Double>()
        var dropped = 0
        var err: String? = null
        var encName: String? = null
        var decName: String? = null
        var outFrames = frames

        when (case.mode) {
            Mode.ENCODE -> {
                val enc = support.encoder ?: return CaseResult(case, error = i18n("Encoder not found", "未找到编码器"))
                encName = enc.name
                val bitrate = config.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, enc)
                if (config.warmupSec > 0) {
                    val w = EncoderEngine(enc, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec, null)
                        .run(warmupFrames, paced = false, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    if (w.cancelled) return CaseResult(case, encoderName = encName, error = i18n("Cancelled", "已取消"))
                }
                for (r in 1..config.repeats) {
                    if (cancelFlag) return CaseResult(case, encoderName = encName, error = i18n("Cancelled", "已取消"))
                    val tmp = File(app.cacheDir, "enc_bench_${Math.abs(enc.name.hashCode())}_${System.nanoTime()}.mp4")
                    val tr = EncoderEngine(enc, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec, tmp.absolutePath)
                        .run(frames, paced = false, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    runCatching { tmp.delete() }
                    if (tr.cancelled) return CaseResult(case, encoderName = encName, error = i18n("Cancelled", "已取消"))
                    if (tr.error != null) {
                        err = i18n("Throughput phase: ${tr.error}", "吞吐阶段: ${tr.error}")
                        break
                    }
                    if (tr.outputFrames < frames) dropped += frames - tr.outputFrames
                    val lr = EncoderEngine(enc, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec, null)
                        .run(frames, paced = true, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    if (lr.cancelled) return CaseResult(case, encoderName = encName, error = i18n("Cancelled", "已取消"))
                    if (lr.error != null) {
                        err = i18n("Latency phase: ${lr.error}", "延迟阶段: ${lr.error}")
                        break
                    }
                    if (lr.outputFrames < frames) dropped += frames - lr.outputFrames
                    if (tr.throughputFps > 0) throughputs += tr.throughputFps
                    if (lr.latencySamplesMs.isNotEmpty()) {
                        latencySamples += lr.latencySamplesMs
                        repeatAvgs += lr.latencySamplesMs.average()
                    }
                    initList += tr.initMs
                    initList += lr.initMs
                    firstList += tr.firstFrameMs
                    firstList += lr.firstFrameMs
                }
            }

            Mode.DECODE -> {
                val dec = support.decoder ?: return CaseResult(case, error = i18n("Decoder not found", "未找到解码器"))
                decName = dec.name
                val key = ClipKey(case.codec, case.width, case.height, case.fps)
                val clip = clipsByKey[key] ?: run {
                    genErrors[key]?.let { return CaseResult(case, decoderName = dec.name, error = i18n("Test clip generation failed: $it", "测试片源生成失败: $it")) }
                    val bitrate = config.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, support.encoder)
                    clipRepo.find(case.codec, case.width, case.height, case.fps, config.durationSec, bitrate)
                        ?: return CaseResult(case, decoderName = dec.name, error = i18n("Missing test clip", "缺少测试片源"))
                }
                clipsUsed[clip.path] = clip
                outFrames = clip.frameCount
                if (config.warmupSec > 0) {
                    val w = DecoderEngine(dec, clip, config.outputMode)
                        .run(frameLimit = min(clip.frameCount, warmupFrames), paced = false, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    if (w.cancelled) return CaseResult(case, decoderName = decName, error = i18n("Cancelled", "已取消"))
                }
                for (r in 1..config.repeats) {
                    if (cancelFlag) return CaseResult(case, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    val tr = DecoderEngine(dec, clip, config.outputMode)
                        .run(frameLimit = clip.frameCount, paced = false, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    if (tr.cancelled) return CaseResult(case, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    if (tr.error != null) {
                        err = i18n("Throughput phase: ${tr.error}", "吞吐阶段: ${tr.error}")
                        break
                    }
                    if (tr.outputFrames < clip.frameCount) dropped += clip.frameCount - tr.outputFrames
                    val lr = DecoderEngine(dec, clip, config.outputMode)
                        .run(frameLimit = clip.frameCount, paced = true, timeoutMs = timeoutMs, isCancelled = { cancelFlag })
                    if (lr.cancelled) return CaseResult(case, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    if (lr.error != null) {
                        err = i18n("Latency phase: ${lr.error}", "延迟阶段: ${lr.error}")
                        break
                    }
                    if (lr.outputFrames < clip.frameCount) dropped += clip.frameCount - lr.outputFrames
                    if (tr.throughputFps > 0) throughputs += tr.throughputFps
                    if (lr.latencySamplesMs.isNotEmpty()) {
                        latencySamples += lr.latencySamplesMs
                        repeatAvgs += lr.latencySamplesMs.average()
                    }
                    initList += tr.initMs
                    initList += lr.initMs
                    firstList += tr.firstFrameMs
                    firstList += lr.firstFrameMs
                }
            }

            Mode.END_TO_END -> {
                val enc = support.encoder ?: return CaseResult(case, error = i18n("Encoder not found", "未找到编码器"))
                val dec = support.decoder ?: return CaseResult(case, error = i18n("Decoder not found", "未找到解码器"))
                encName = enc.name
                decName = dec.name
                val bitrate = config.fixedBitrateBps ?: validator.autoBitrate(case.width, case.height, case.fps, enc)
                val e2eTimeout = max(180_000L, frames * 3000L)
                if (config.warmupSec > 0) {
                    val w = EndToEndEngine(enc, dec, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec)
                        .run(warmupFrames, paced = false, timeoutMs = e2eTimeout, isCancelled = { cancelFlag })
                    if (w.cancelled) return CaseResult(case, encoderName = encName, decoderName = decName, error = i18n("Cancelled", "已取消"))
                }
                for (r in 1..config.repeats) {
                    if (cancelFlag) return CaseResult(case, encoderName = encName, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    val tr = EndToEndEngine(enc, dec, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec)
                        .run(frames, paced = false, timeoutMs = e2eTimeout, isCancelled = { cancelFlag })
                    if (tr.cancelled) return CaseResult(case, encoderName = encName, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    if (tr.error != null) {
                        err = i18n("Throughput phase: ${tr.error}", "吞吐阶段: ${tr.error}")
                        break
                    }
                    if (tr.outputFrames < frames) dropped += frames - tr.outputFrames
                    val lr = EndToEndEngine(enc, dec, case.width, case.height, case.fps, bitrate, config.iFrameIntervalSec)
                        .run(frames, paced = true, timeoutMs = e2eTimeout, isCancelled = { cancelFlag })
                    if (lr.cancelled) return CaseResult(case, encoderName = encName, decoderName = decName, error = i18n("Cancelled", "已取消"))
                    if (lr.error != null) {
                        err = i18n("Latency phase: ${lr.error}", "延迟阶段: ${lr.error}")
                        break
                    }
                    if (lr.outputFrames < frames) dropped += frames - lr.outputFrames
                    if (tr.throughputFps > 0) throughputs += tr.throughputFps
                    if (lr.latencySamplesMs.isNotEmpty()) {
                        latencySamples += lr.latencySamplesMs
                        repeatAvgs += lr.latencySamplesMs.average()
                    }
                    initList += tr.initMs
                    initList += lr.initMs
                    firstList += tr.firstFrameMs
                    firstList += lr.firstFrameMs
                }
            }
        }

        return aggregate(
            case = case,
            latencySamples = latencySamples,
            throughputs = throughputs,
            repeatAvgs = repeatAvgs,
            initList = initList,
            firstList = firstList,
            encoderName = encName,
            decoderName = decName,
            dropped = dropped,
            errorMsg = err,
            frames = outFrames
        )
    }

    private fun aggregate(
        case: TestCase,
        latencySamples: List<Double>,
        throughputs: List<Double>,
        repeatAvgs: List<Double>,
        initList: List<Double>,
        firstList: List<Double>,
        encoderName: String?,
        decoderName: String?,
        dropped: Int,
        errorMsg: String?,
        frames: Int
    ): CaseResult {
        if (latencySamples.isEmpty()) {
            return CaseResult(
                testCase = case,
                encoderName = encoderName,
                decoderName = decoderName,
                error = errorMsg ?: i18n("No valid latency samples collected", "未采集到有效延迟样本"),
                frameCount = frames,
                droppedFrames = dropped
            )
        }
        val stats = Statistics.summarize(
            samples = latencySamples,
            throughputFps = if (throughputs.isEmpty()) 0.0 else throughputs.average(),
            firstFrameMs = if (firstList.isEmpty()) 0.0 else firstList.average(),
            initMs = if (initList.isEmpty()) 0.0 else initList.average()
        )
        return CaseResult(
            testCase = case,
            encoderName = encoderName,
            decoderName = decoderName,
            error = errorMsg,
            stats = stats,
            frameCount = frames,
            droppedFrames = dropped,
            latencySamplesMs = latencySamples.map { round3(it) },
            repeatAvgLatencyMs = repeatAvgs.map { round3(it) },
            repeatThroughputFps = throughputs.map { round3(it) }
        )
    }
}
