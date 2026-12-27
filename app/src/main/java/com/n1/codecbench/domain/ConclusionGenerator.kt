package com.n1.codecbench.domain

import com.n1.codecbench.util.i18n
import com.n1.codecbench.util.isZhLang

object ConclusionGenerator {

    fun generate(results: List<CaseResult>, config: TestConfig, device: DeviceInfo): List<String> {
        val out = ArrayList<String>()
        val ok = results.filter { it.ok && it.stats != null && (it.stats?.avgMs ?: 0.0) > 0.0 }
        val skipped = results.filter { it.skipped }
        val failed = results.filter { !it.skipped && it.error != null }

        out += i18n(
            "[Summary] ${results.size} cases: ${ok.size} succeeded, ${skipped.size} skipped, ${failed.size} failed. Device: ${device.manufacturer} ${device.model} (${device.socManufacturer} ${device.socModel}), Android ${device.androidRelease} (SDK ${device.sdkInt}).",
            "【汇总】共 ${results.size} 个用例：成功 ${ok.size}，跳过 ${skipped.size}，失败 ${failed.size}。测试设备：${device.manufacturer} ${device.model}（${device.socManufacturer} ${device.socModel}），Android ${device.androidRelease}（SDK ${device.sdkInt}）。"
        )
        if (ok.isEmpty()) {
            out += i18n(
                "[Conclusion] No valid performance data was collected, so comparison conclusions cannot be generated. See skip/failure reasons.",
                "【结论】没有采集到有效性能数据，无法生成对比结论；请查看跳过/失败原因。"
            )
            appendSkips(out, skipped, failed)
            return out
        }

        // 1. Fastest per group
        val fastest = ArrayList<String>()
        val byGroup = ok.groupBy { listOf(it.testCase.mode, it.testCase.codec, it.testCase.resLabel, it.testCase.orientation, it.testCase.fps) }
        for ((_, list) in byGroup) {
            if (list.size < 2) continue
            val best = list.minByOrNull { it.stats?.avgMs ?: Double.MAX_VALUE } ?: continue
            val s = best.stats ?: continue
            fastest += i18n(
                "[Fastest] ${groupLabel(best.testCase)}: ${best.testCase.implRoleLabel} avg ${s.avgMs.fmt(2)} ms/frame (P90 ${s.p90Ms.fmt(2)} ms, throughput ${s.throughputFps.fmt(1)} fps, first frame ${s.firstFrameMs.fmt(1)} ms)",
                "【最快】${groupLabel(best.testCase)}：${best.testCase.implRoleLabel} 平均 ${s.avgMs.fmt(2)} ms/帧（P90 ${s.p90Ms.fmt(2)} ms，吞吐 ${s.throughputFps.fmt(1)} fps，首帧 ${s.firstFrameMs.fmt(1)} ms）"
            )
        }
        addLimited(out, fastest, 30)

        // 2. Hardware vs Software
        val hwSw = ArrayList<String>()
        for ((_, list) in byGroup) {
            val hw = list.firstOrNull { it.testCase.impl == Impl.HARDWARE } ?: continue
            val sw = list.firstOrNull { it.testCase.impl == Impl.SOFTWARE } ?: continue
            val h = hw.stats ?: continue
            val s = sw.stats ?: continue
            val latRatio = if (h.avgMs > 0) s.avgMs / h.avgMs else 0.0
            val tpRatio = if (h.throughputFps > 0) s.throughputFps / h.throughputFps else 0.0
            hwSw += i18n(
                "[HW vs SW] ${groupLabel(hw.testCase)}: ${hw.testCase.implRoleLabel} avg ${h.avgMs.fmt(2)} ms / ${h.throughputFps.fmt(1)} fps vs ${sw.testCase.implRoleLabel} avg ${s.avgMs.fmt(2)} ms / ${s.throughputFps.fmt(1)} fps; SW/HW latency ratio ${latRatio.fmt(2)}x, SW/HW throughput ratio ${tpRatio.fmt(2)}x",
                "【硬 vs 软】${groupLabel(hw.testCase)}：${hw.testCase.implRoleLabel} 平均 ${h.avgMs.fmt(2)} ms / ${h.throughputFps.fmt(1)} fps vs ${sw.testCase.implRoleLabel} 平均 ${s.avgMs.fmt(2)} ms / ${s.throughputFps.fmt(1)} fps，软/硬延迟比 ${latRatio.fmt(2)}×，软/硬吞吐比 ${tpRatio.fmt(2)}×"
            )
        }
        addLimited(out, hwSw, 30)

        // 3. Codec comparison
        val codecCmp = ArrayList<String>()
        val codecGroups = ok.groupBy { listOf(it.testCase.mode, it.testCase.impl, it.testCase.resLabel, it.testCase.orientation, it.testCase.fps) }
        for ((_, list) in codecGroups) {
            if (list.map { it.testCase.codec }.distinct().size < 2) continue
            val sorted = list.sortedBy { it.stats?.avgMs ?: Double.MAX_VALUE }
            val best = sorted.first()
            val bs = best.stats ?: continue
            val others = sorted.drop(1).joinToString(if (isZhLang) "；" else "; ") { r ->
                val rs = r.stats ?: return@joinToString ""
                val ratio = if (bs.avgMs > 0) (rs.avgMs / bs.avgMs).fmt(2) else "-"
                i18n(
                    "${r.testCase.codec.label} ${rs.avgMs.fmt(2)} ms (${ratio}x)",
                    "${r.testCase.codec.label} ${rs.avgMs.fmt(2)} ms（${ratio}×）"
                )
            }
            codecCmp += i18n(
                "[Codec Comparison] ${best.testCase.mode.label} · ${best.testCase.implRoleLabel} · ${best.testCase.resLabel}${best.testCase.orientation.label}@${best.testCase.fps}fps: ${best.testCase.codec.label} is fastest at ${bs.avgMs.fmt(2)} ms/frame; $others",
                "【编码格式对比】${best.testCase.mode.label} · ${best.testCase.implRoleLabel} · ${best.testCase.resLabel}${best.testCase.orientation.label}@${best.testCase.fps}fps：${best.testCase.codec.label} 最快 ${bs.avgMs.fmt(2)} ms/帧；$others"
            )
        }
        addLimited(out, codecCmp, 24)

        // 4. Real-time capability
        val pass = ok.filter { (it.stats?.throughputFps ?: 0.0) >= it.testCase.fps }
        val fail = ok.filter { (it.stats?.throughputFps ?: 0.0) < it.testCase.fps }
        out += i18n(
            "[Realtime] Among successful cases, ${pass.size} meet the target frame rate and ${fail.size} fall short.",
            "【实时性】成功用例中吞吐 ≥ 目标帧率的有 ${pass.size} 项，未达标 ${fail.size} 项。"
        )
        if (fail.isNotEmpty()) {
            val detail = fail.take(10).joinToString(if (isZhLang) "；" else "; ") { r ->
                i18n(
                    "${r.testCase.displayName} (${r.stats?.throughputFps?.fmt(1)} < ${r.testCase.fps} fps)",
                    "${r.testCase.displayName}（${r.stats?.throughputFps?.fmt(1)} < ${r.testCase.fps} fps）"
                )
            }
            val more = if (fail.size > 10) i18n(" ... ${fail.size - 10} more", " …等共 ${fail.size} 项") else ""
            out += i18n("[Below Target] ", "【未达目标帧率】") + detail + more
        }

        // 5. Resolution scaling
        val scaling = ArrayList<String>()
        val resGroups = ok.groupBy { listOf(it.testCase.mode, it.testCase.codec, it.testCase.impl, it.testCase.orientation, it.testCase.fps) }
        for ((_, list) in resGroups) {
            val sorted = list.distinctBy { it.testCase.resLabel }
                .sortedBy { it.testCase.width.toLong() * it.testCase.height.toLong() }
            if (sorted.size < 2) continue
            val sep = i18n(" → ", " → ")
            val parts = sorted.joinToString(sep) { r -> "${r.testCase.resLabel} ${r.stats?.avgMs?.fmt(2)} ms" }
            val first = sorted.first().stats?.avgMs ?: 0.0
            val last = sorted.last().stats?.avgMs ?: 0.0
            val head = sorted.first().testCase
            val ratio = if (first > 0) (last / first).fmt(2) else "-"
            scaling += i18n(
                "[Resolution Scaling] ${head.mode.label} · ${head.codec.label} · ${head.implRoleLabel} · ${head.orientation.label}@${head.fps}fps: $parts (max/min = ${ratio}x)",
                "【分辨率扩展】${head.mode.label} · ${head.codec.label} · ${head.implRoleLabel} · ${head.orientation.label}@${head.fps}fps：$parts（最大/最小 = ${ratio}×）"
            )
        }
        addLimited(out, scaling, 20)

        // 6. Landscape vs Portrait
        val orientGroups = ok.groupBy { listOf(it.testCase.mode, it.testCase.codec, it.testCase.impl, it.testCase.resLabel, it.testCase.fps) }
        val ratios = ArrayList<Double>()
        for ((_, list) in orientGroups) {
            val l = list.firstOrNull { it.testCase.orientation == Orientation.LANDSCAPE } ?: continue
            val p = list.firstOrNull { it.testCase.orientation == Orientation.PORTRAIT } ?: continue
            val ls = l.stats?.avgMs ?: continue
            val ps = p.stats?.avgMs ?: continue
            if (ls > 0) ratios += ps / ls
        }
        if (ratios.isNotEmpty()) {
            out += i18n(
                "[Landscape vs Portrait] ${ratios.size} matched pairs: portrait/landscape avg latency ratio ${(ratios.sum() / ratios.size).fmt(2)}x (range ${ratios.min().fmt(2)}x ~ ${ratios.max().fmt(2)}x).",
                "【横竖屏】共 ${ratios.size} 组同规格横/竖屏对比：竖屏/横屏平均延迟比 ${(ratios.sum() / ratios.size).fmt(2)}×（范围 ${ratios.min().fmt(2)}× ~ ${ratios.max().fmt(2)}×）。"
            )
        }

        // 7. Stability and thermal
        val unstable = ArrayList<String>()
        for (r in ok) {
            val s = r.stats ?: continue
            val p99Ratio = if (s.avgMs > 0) s.p99Ms / s.avgMs else 0.0
            val repeats = r.repeatAvgLatencyMs
            val drift = if (repeats.size >= 2) {
                val mean = repeats.average()
                if (mean > 0) (repeats.max() - repeats.min()) / mean else 0.0
            } else 0.0
            if (p99Ratio > 2.5 || drift > 0.25) {
                unstable += i18n(
                    "${r.testCase.displayName} (P99/avg ${p99Ratio.fmt(2)}x, run drift ${(drift * 100).fmt(0)}%)",
                    "${r.testCase.displayName}（P99/均值 ${p99Ratio.fmt(2)}×，轮间漂移 ${(drift * 100).fmt(0)}%）"
                )
            }
        }
        if (unstable.isNotEmpty()) {
            val sep = i18n("; ", "；")
            val more = if (unstable.size > 8) i18n(" ... ${unstable.size - 8} more", " …等共 ${unstable.size} 项") else ""
            out += i18n("[Stability Warning] ", "【稳定性告警】") + unstable.take(8).joinToString(sep) + more +
                i18n("; may be affected by scheduling, thermal throttling or background load.", "；可能受调度、降频或后台干扰影响。")
        }

        val hot = ok.filter { it.thermalEnd >= 3 || (it.batteryTempC ?: 0.0) >= 45.0 }
        if (hot.isNotEmpty()) {
            out += i18n(
                "[Thermal Warning] ${hot.size} cases reached SEVERE thermal status or battery temperature >= 45C; results may be throttled, re-test after cooling.",
                "【温度告警】有 ${hot.size} 项测试期间热状态达到 SEVERE 或电池温度 ≥45℃，结果可能受降频影响，建议冷却后复测。"
            )
        } else {
            val maxTemp = results.mapNotNull { it.batteryTempC }.maxOrNull()
            if (maxTemp != null) {
                out += i18n(
                    "[Temperature] Max battery temperature during test: ${maxTemp.fmt(1)}C; thermal status never reached SEVERE.",
                    "【温度】测试期间电池温度最高 ${maxTemp.fmt(1)}℃，热状态未达到 SEVERE。"
                )
            }
        }

        // 8. Recommendations (1080p@30 and 4K@30 for each mode)
        val recs = ArrayList<String>()
        for (mode in listOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END)) {
            for ((resLabel, fps) in listOf("1080p" to 30, "4K" to 30)) {
                val cands = ok.filter { it.testCase.mode == mode && it.testCase.resLabel == resLabel && it.testCase.fps == fps }
                if (cands.isEmpty()) continue
                val best = cands.minByOrNull { it.stats?.avgMs ?: Double.MAX_VALUE } ?: continue
                val s = best.stats ?: continue
                val realtime = if (s.throughputFps >= fps) {
                    i18n("meets real-time ${fps}fps", "满足实时 ${fps}fps")
                } else {
                    i18n("below real-time ${fps}fps", "低于实时 ${fps}fps")
                }
                recs += i18n(
                    "[Recommendation] ${resLabel}@${fps}fps ${mode.label}: ${best.testCase.codec.label} ${best.testCase.implRoleLabel} (${best.testCase.orientation.label}) avg ${s.avgMs.fmt(2)} ms/frame, throughput ${s.throughputFps.fmt(1)} fps, $realtime",
                    "【建议】${resLabel}@${fps}fps ${mode.label}：${best.testCase.codec.label} ${best.testCase.implRoleLabel}（${best.testCase.orientation.label}）平均 ${s.avgMs.fmt(2)} ms/帧，吞吐 ${s.throughputFps.fmt(1)} fps，$realtime"
                )
            }
        }
        addLimited(out, recs, 12)

        appendSkips(out, skipped, failed)
        return out
    }

    private fun addLimited(out: MutableList<String>, lines: List<String>, max: Int) {
        if (lines.isEmpty()) return
        out.addAll(lines.take(max))
        if (lines.size > max) {
            out += i18n(
                "... (${lines.size - max} more similar conclusions; see detailed data)",
                "…（同类结论还有 ${lines.size - max} 条，详见明细数据）"
            )
        }
    }

    private fun appendSkips(out: MutableList<String>, skipped: List<CaseResult>, failed: List<CaseResult>) {
        if (skipped.isNotEmpty()) {
            val reasons = skipped.groupingBy { it.skipReason ?: i18n("Unknown reason", "未知原因") }
                .eachCount().entries.sortedByDescending { it.value }
            val sep = i18n("; ", "；")
            out += i18n(
                "[Skipped ${skipped.size}] ",
                "【跳过 ${skipped.size} 项】"
            ) + reasons.take(8).joinToString(sep) { "${it.key} x${it.value}" }
        }
        if (failed.isNotEmpty()) {
            val sep = i18n("; ", "；")
            val colon = i18n(": ", "：")
            out += i18n(
                "[Failed ${failed.size}] ",
                "【失败 ${failed.size} 项】"
            ) + failed.take(8).joinToString(sep) { "${it.testCase.displayName}$colon${it.error}" }
        }
    }

    private fun groupLabel(c: TestCase): String =
        "${c.mode.label} · ${c.codec.label} · ${c.resLabel}${c.orientation.label} ${c.width}x${c.height}@${c.fps}fps"
}
