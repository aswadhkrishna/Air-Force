package com.airforce.boost.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.airforce.boost.AirForceApp
import com.airforce.boost.MainActivity
import com.airforce.boost.model.TelemetrySnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class TelemetryWatchService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerStarted = false

    private val app: AirForceApp
        get() = application as AirForceApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                app.repository.stopDiagnosticWatchAndAnalyze(fromService = true)
                stopCleanly()
                return START_NOT_STICKY
            }
            else -> {
                ensureNotificationChannel()
                val initialNotif = buildNotification(app.repository.telemetry.value)
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotif, fgsType)
                app.repository.ensureWatchLoopRunning()
                startObserversIfNeeded()
                return START_NOT_STICKY
            }
        }
    }

    private fun startObserversIfNeeded() {
        if (observerStarted) return
        observerStarted = true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        serviceScope.launch {
            app.repository.telemetry.collectLatest { snap ->
                if (app.repository.isWatching.value) {
                    nm.notify(NOTIFICATION_ID, buildNotification(snap))
                }
            }
        }
        serviceScope.launch {
            app.repository.isWatching.collectLatest { watching ->
                if (!watching) {
                    stopCleanly()
                }
            }
        }
    }

    private fun stopCleanly() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (app.repository.isWatching.value) {
            app.repository.stopDiagnosticWatchAndAnalyze(fromService = true)
        }
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Live Telemetry Watch",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows active 5-second telemetry monitoring status"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(snap: TelemetrySnapshot): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            1,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, TelemetryWatchService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val cpuText = snap.cpuTempC?.let { "${it}°C" } ?: "--"
        val skinText = snap.skinTempC?.let { "${it}°C" } ?: "--"
        val pingText = snap.pingMs?.let { "${it}ms" } ?: "--"
        val content = "CPU $cpuText • Skin $skinText • Ping $pingText"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Air-Force Telemetry Watch Active")
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.airforce.boost.action.START_WATCH"
        const val ACTION_STOP = "com.airforce.boost.action.STOP_WATCH"
        private const val CHANNEL_ID = "airforce_telemetry_watch"
        private const val NOTIFICATION_ID = 7001
    }
}
