package com.n1.codecbench.domain

import com.n1.codecbench.util.i18n
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

object Statistics {

    fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val rank = p / 100.0 * (sorted.size - 1)
        val lo = floor(rank).toInt().coerceIn(0, sorted.size - 1)
        val hi = ceil(rank).toInt().coerceIn(0, sorted.size - 1)
        val w = rank - lo
        return sorted[lo] * (1.0 - w) + sorted[hi] * w
    }

    fun summarize(
        samples: List<Double>,
        throughputFps: Double,
        firstFrameMs: Double,
        initMs: Double
    ): Stats {
        val sorted = samples.sorted()
        val avg = if (sorted.isEmpty()) 0.0 else sorted.sum() / sorted.size
        val variance = if (sorted.isEmpty()) 0.0 else sorted.sumOf { (it - avg) * (it - avg) } / sorted.size
        val p50 = percentile(sorted, 50.0)
        val p90 = percentile(sorted, 90.0)
        val p99 = percentile(sorted, 99.0)
        val max = sorted.lastOrNull() ?: 0.0
        return Stats(
            avgMs = avg,
            p50Ms = p50,
            p90Ms = p90,
            p99Ms = p99,
            maxMs = max,
            stdMs = sqrt(variance),
            throughputFps = throughputFps,
            firstFrameMs = firstFrameMs,
            initMs = initMs
        )
    }
}

fun Double.fmt(digits: Int = 2): String = String.format(Locale.US, "%.${digits}f", this)

fun Int.fmtInt(): String = this.toString()

fun round3(v: Double): Double = Math.round(v * 1000.0) / 1000.0

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return when {
        h > 0 -> String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else -> String.format(Locale.US, "%d:%02d", m, s)
    }
}

fun thermalLabel(status: Int): String = when (status) {
    0 -> i18n("NONE", "正常")
    1 -> i18n("LIGHT", "轻微")
    2 -> i18n("MODERATE", "中等")
    3 -> i18n("SEVERE", "严重")
    4 -> i18n("CRITICAL", "危急")
    5 -> i18n("EMERGENCY", "紧急")
    6 -> i18n("SHUTDOWN", "关机")
    else -> "UNKNOWN($status)"
}
