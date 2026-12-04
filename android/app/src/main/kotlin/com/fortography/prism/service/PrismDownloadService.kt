package com.fortography.prism.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.fortography.prism.MainActivity
import com.fortography.prism.PrismApp
import com.fortography.prism.bridge.PrismCoreEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class PrismDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as PrismApp
        acquireLocks()

        val initialNotification = buildActiveNotification(
            activeCount = 0,
            totalSpeedBps = 0uL,
            progressPercent = 0,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                initialNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotification)
        }

        serviceScope.launch {
            app.bridge.snapshot.collectLatest { snap ->
                val active = snap.tasks.filter { it.status == "downloading" }
                if (active.isEmpty()) {
                    releaseLocks()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                val totalSpeed = active.sumOf { it.speedBps }
                val totalBytes = active.sumOf { it.totalBytes }
                val doneBytes = active.sumOf { it.downloadedBytes }
                val pct = if (totalBytes > 0uL) ((doneBytes.toDouble() / totalBytes.toDouble()) * 100).toInt().coerceIn(0, 100) else 0

                val nm = getSystemService(android.app.NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, buildActiveNotification(active.size, totalSpeed, pct))
            }
        }

        serviceScope.launch {
            app.bridge.events.collectLatest { evt ->
                if (evt is PrismCoreEvent.Completed) {
                    val nm = getSystemService(android.app.NotificationManager::class.java)
                    val doneNotification = NotificationCompat.Builder(this@PrismDownloadService, PrismApp.CHANNEL_COMPLETE)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(evt.filename)
                        .setContentText("下载完成 · 已保存至 ${evt.savePath}")
                        .setAutoCancel(true)
                        .build()
                    nm.notify(evt.taskId.hashCode(), doneNotification)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_ALL) {
            val app = application as PrismApp
            serviceScope.launch {
                app.bridge.pauseAllActive()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildActiveNotification(
        activeCount: Int,
        totalSpeedBps: ULong,
        progressPercent: Int,
    ): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pauseIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PrismDownloadService::class.java).setAction(ACTION_PAUSE_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val speedText = formatSpeed(totalSpeedBps)

        return NotificationCompat.Builder(this, PrismApp.CHANNEL_ACTIVE)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Prism 正在加速下载 ($activeCount 个任务)")
            .setContentText("$speedText · 总进度 $progressPercent%")
            .setProgress(100, progressPercent, progressPercent == 0 && activeCount > 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(launchIntent)
            .addAction(android.R.drawable.ic_media_pause, "全部暂停", pauseIntent)
            .build()
    }

    private fun acquireLocks() {
        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Prism::DownloadWakeLock").apply {
            setReferenceCounted(false)
            acquire(60 * 60 * 1000L)
        }
        val wm = applicationContext.getSystemService(WifiManager::class.java)
        wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Prism::WifiLock").apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        if (wakeLock?.isHeld == true) wakeLock?.release()
        if (wifiLock?.isHeld == true) wifiLock?.release()
    }

    private fun formatSpeed(bps: ULong): String {
        val v = bps.toDouble()
        return when {
            v >= 1024 * 1024 -> String.format("%.2f MB/s", v / (1024 * 1024))
            v >= 1024 -> String.format("%.1f KB/s", v / 1024)
            else -> "$bps B/s"
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_PAUSE_ALL = "com.fortography.prism.ACTION_PAUSE_ALL"

        fun ensureRunning(context: Context) {
            val intent = Intent(context, PrismDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
