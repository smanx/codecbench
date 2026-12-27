package com.n1.codecbench.util

import android.os.Build
import java.io.File

/**
 * 进程 CPU 时间采样（毫秒）。
 * API 26+ 使用 Process.getElapsedCpuTime()；低版本读取 /proc/self/stat 的 utime+stime 兜底。
 */
object CpuSampler {

    fun processCpuMs(): Long {
        if (Build.VERSION.SDK_INT >= 26) {
            val v = runCatching { android.os.Process.getElapsedCpuTime() }.getOrNull()
            if (v != null) return v
        }
        return fromProc()
    }

    private fun fromProc(): Long = runCatching {
        val stat = File("/proc/self/stat").readText()
        val close = stat.lastIndexOf(')')
        if (close < 0) return@runCatching 0L
        // comm 字段之后：state 为第 3 个字段，utime/stime 为第 14/15 个字段 → 下标 11/12
        val parts = stat.substring(close + 2).trim().split(Regex("\\s+"))
        val utime = parts[11].toLong()
        val stime = parts[12].toLong()
        // Linux/Android 时钟滴答通常为 100Hz（10ms）
        (utime + stime) * 10L
    }.getOrDefault(0L)
}
