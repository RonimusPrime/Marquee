package com.ronimus.marquee.stream

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.ronimus.marquee.MarqueeApp
import com.ronimus.marquee.R

/**
 * Keeps Marquee's process alive while an external player streams from [LocalStreamServer].
 * Without it Android may kill the backgrounded app mid-film (common on low-RAM TV boxes).
 * Stops itself after [IDLE_MS] with no open connections.
 */
class StreamService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val idleCheck = object : Runnable {
        override fun run() {
            val server = (application as MarqueeApp).container.streamServer
            val idleFor = System.currentTimeMillis() - server.lastActivityMs.get()
            if (!server.isServing && idleFor > IDLE_MS) stopSelf() else handler.postDelayed(this, 60_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        handler.removeCallbacks(idleCheck)
        handler.postDelayed(idleCheck, 60_000)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(idleCheck)
        (application as MarqueeApp).container.streamServer.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Streaming to external player", NotificationManager.IMPORTANCE_LOW))
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_stream)
            .setContentTitle("Marquee")
            .setContentText("Streaming from your NAS to an external player")
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "stream"
        private const val NOTIFICATION_ID = 7
        private const val IDLE_MS = 15 * 60_000L
        private const val ACTION_STOP = "stop"

        fun start(context: Context) {
            val i = Intent(context, StreamService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, StreamService::class.java).setAction(ACTION_STOP))
        }
    }
}
