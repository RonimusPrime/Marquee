package com.ronimus.marquee.data

import android.annotation.SuppressLint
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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ronimus.marquee.MainActivity
import com.ronimus.marquee.MarqueeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps downloads going with Marquee in the background or the screen off: a foreground service
 * with a progress notification, holding the CPU and Wi-Fi awake. The copying itself is done by
 * [OfflineStore]; this only keeps the process alive and shows where it's up to. Stops when nothing
 * is left to download.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var watching = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Getting ready…", null), type)
        holdLocks()
        if (!watching) { watching = true; watch() }
        return START_NOT_STICKY
    }

    private fun watch() {
        val store = (application as MarqueeApp).container.offline
        scope.launch {
            combine(store.items, store.status) { items, status -> items to status }.collect { (items, status) ->
                val active = status.filterValues { it.error == null }
                if (active.isEmpty()) {
                    stopSelf()
                    return@collect
                }
                // The one actually moving is the one with progress; the rest are waiting their turn.
                val (key, st) = active.entries.maxByOrNull { it.value.fraction } ?: return@collect
                val label = items[key]?.label ?: "Download"
                val waiting = active.size - 1
                val text = "${(st.fraction * 100).toInt()}%" + if (waiting > 0) " · $waiting more waiting" else ""
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(label, text, st.fraction))
            }
        }
    }

    @SuppressLint("WakelockTimeout") // released in onDestroy, when downloads finish or stop
    private fun holdLocks() {
        if (wake == null) wake = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Marquee:downloads").apply { acquire() }
        if (wifi == null) wifi = runCatching {
            @Suppress("DEPRECATION")
            applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Marquee:downloads").apply { acquire() }
        }.onFailure { Log.w(TAG, "no Wi-Fi lock", it) }.getOrNull()
    }

    /** Android 15 limits how long a data-sync service may run per day; stop cleanly (downloads resume next time). */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground time limit reached; downloads continue next time Marquee is open")
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { if (wake?.isHeld == true) wake?.release() }
        runCatching { if (wifi?.isHeld == true) wifi?.release() }
        super.onDestroy()
    }

    private fun notification(title: String, text: String?, fraction: Float? = null): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(1000, ((fraction ?: 0f) * 1000).toInt(), fraction == null)
            .build()
    }

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_ID = 8

        /** Starts (or nudges) the service. Android may refuse while Marquee is in the background; downloads then run while it's open. */
        fun start(context: Context) {
            runCatching {
                val i = Intent(context, DownloadService::class.java)
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
            }.onFailure { Log.w(TAG, "couldn't start the download service", it) }
        }
    }
}
