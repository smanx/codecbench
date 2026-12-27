package com.n1.codecbench.service

import com.n1.codecbench.util.i18n
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.n1.codecbench.engine.BenchmarkController
import com.n1.codecbench.domain.TestConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json

class BenchmarkService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, i18n("Codec benchmark", "编解码基准测试"), NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(i18n("Codec benchmark running…", "编解码基准测试运行中…")), type)
        } catch (t: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        val configJson = intent?.getStringExtra(EXTRA_CONFIG)
        if (configJson != null) {
            val config = runCatching {
                Json { ignoreUnknownKeys = true }.decodeFromString(TestConfig.serializer(), configJson)
            }.getOrNull()
            if (config != null) {
                acquireWakeLock()
                BenchmarkController.start(applicationContext, config)
                watchState()
            } else {
                stopSelfSafely()
            }
        } else if (BenchmarkController.state.value.status != BenchmarkController.Status.RUNNING) {
            stopSelfSafely()
        }
        return START_NOT_STICKY
    }

    private fun watchState() {
        collectJob?.cancel()
        collectJob = scope.launch {
            BenchmarkController.state.collect { st ->
                when (st.status) {
                    BenchmarkController.Status.RUNNING -> {
                        val text = listOf(st.phase, if (st.total > 0) "${st.done}/${st.total}" else "").filter { it.isNotBlank() }.joinToString(" ")
                        runCatching {
                            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                            nm.notify(NOTIF_ID, buildNotification(text.ifBlank { i18n("Running…", "运行中…") }))
                        }
                    }
                    BenchmarkController.Status.DONE,
                    BenchmarkController.Status.CANCELLED,
                    BenchmarkController.Status.ERROR -> stopSelfSafely()
                    else -> Unit
                }
            }
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CodecBench:benchmark").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60 * 1000L)
        }
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("CodecBench")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()

    private fun stopSelfSafely() {
        if (stopping) return
        stopping = true
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        stopping = true
        collectJob?.cancel()
        scope.cancel()
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "codecbench_bench"
        private const val NOTIF_ID = 1001
        const val EXTRA_CONFIG = "config"

        fun start(context: Context, config: TestConfig) {
            val json = Json { encodeDefaults = true }.encodeToString(TestConfig.serializer(), config)
            val intent = Intent(context, BenchmarkService::class.java).putExtra(EXTRA_CONFIG, json)
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
