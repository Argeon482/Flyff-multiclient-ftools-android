package com.example.sessiondeck

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
import com.example.R
import com.example.ShizuMacroApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Minimized Keep-Alive Foreground Service (`foregroundServiceType="dataSync"`):
 * - Holds PARTIAL_WAKE_LOCK and low-latency WifiLock while party slots are running.
 * - Executes a 5-second coroutine pump calling `window.__sdNativeKeepAlivePump()` on every active
 *   WebView in the singleton [SessionDeckPool], waking Chromium's main thread even when the Activity
 *   is stopped or behind Dual Flyff.
 */
class SessionDeckKeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pumpJob: Job? = null
    private var notificationJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val deckPool: SessionDeckPool
        get() = (application as ShizuMacroApp).sessionDeckPool

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                deckPool.stopAllSlots()
                deckPool.setKeepAliveServiceRunning(false)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_SERVICE -> {
                deckPool.setKeepAliveServiceRunning(false)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val notification = buildNotification(deckPool.state.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireLocks()
        deckPool.setKeepAliveServiceRunning(true)
        startPumpLoop()
        observeNotificationUpdates()

        return START_STICKY
    }

    override fun onDestroy() {
        pumpJob?.cancel()
        pumpJob = null
        notificationJob?.cancel()
        notificationJob = null
        releaseLocks()
        deckPool.setKeepAliveServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startPumpLoop() {
        if (pumpJob?.isActive == true) return
        pumpJob = serviceScope.launch {
            while (isActive) {
                delay(SessionDeckConstants.KEEP_ALIVE_PUMP_INTERVAL_MS)
                val state = deckPool.state.value
                if (state.activeCount == 0 && state.thermal.pausedByThermalSlots.isEmpty()) {
                    stopSelf()
                    break
                }
                deckPool.pumpAllActiveSlots()
            }
        }
    }

    private fun observeNotificationUpdates() {
        if (notificationJob?.isActive == true) return
        notificationJob = serviceScope.launch {
            deckPool.state.collect { st ->
                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                mgr.notify(NOTIFICATION_ID, buildNotification(st))
            }
        }
    }

    private fun acquireLocks() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlyffFtools:SessionDeckKeepAlive").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(12L * 60L * 60L * 1000L)
            }
        } catch (_: Throwable) {
        }

        try {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "FlyffFtools:SessionDeckWifi").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseLocks() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {
        }
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Throwable) {
        }
        wakeLock = null
        wifiLock = null
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.party_deck_keepalive_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.party_deck_keepalive_channel_desc)
                setShowBadge(false)
            }
            mgr.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(state: SessionDeckState): Notification {
        val openIntent = Intent(this, SessionDeckActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, SessionDeckKeepAliveService::class.java).apply {
            action = ACTION_STOP_ALL
        }
        val stopPending = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val tempText = if (state.thermal.batteryTempC > 5f) {
            String.format(Locale.US, "%.1f°C", state.thermal.batteryTempC)
        } else {
            "--°C"
        }
        val content = "${state.onlineCount}/${state.activeCount} WS live (${state.activeCount}/6 slots) · $tempText · ${state.effectiveCooling.preset.shortLabel}"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.party_deck_keepalive_title))
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.party_deck_stop_all), stopPending)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "flyff_session_deck_keepalive"
        private const val NOTIFICATION_ID = 4206
        const val ACTION_START = "com.example.sessiondeck.ACTION_START"
        const val ACTION_STOP_SERVICE = "com.example.sessiondeck.ACTION_STOP_SERVICE"
        const val ACTION_STOP_ALL = "com.example.sessiondeck.ACTION_STOP_ALL"

        fun start(context: Context) {
            val intent = Intent(context, SessionDeckKeepAliveService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, SessionDeckKeepAliveService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            runCatching { context.startService(intent) }
        }
    }
}
