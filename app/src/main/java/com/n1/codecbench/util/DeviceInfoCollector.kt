package com.n1.codecbench.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.n1.codecbench.codec.CodecCatalog
import com.n1.codecbench.domain.DeviceInfo

object DeviceInfoCollector {

    fun collect(context: Context, catalog: CodecCatalog): DeviceInfo {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo()
        runCatching { am?.getMemoryInfo(mem) }
        val socManufacturer = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MANUFACTURER else Build.HARDWARE
        val socModel = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.HARDWARE
        return DeviceInfo(
            model = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            socManufacturer = socManufacturer,
            socModel = socModel,
            androidRelease = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            abi = Build.SUPPORTED_ABIS.joinToString(","),
            fingerprint = Build.FINGERPRINT,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            totalRamMb = mem.totalMem / (1024 * 1024),
            batteryTempC = batteryTempC(context),
            thermalStatus = thermalStatus(context),
            codecs = catalog.summaries()
        )
    }

    fun thermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.currentThermalStatus
        }.getOrDefault(0)
    }

    fun batteryTempC(context: Context): Double? {
        return runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val t = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) ?: Int.MIN_VALUE
            if (t > -1000) t / 10.0 else null
        }.getOrNull()
    }
}
