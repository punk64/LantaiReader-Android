package com.lantai.reader.net

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.lantai.reader.MainActivity
import com.lantai.reader.R
import com.lantai.reader.common.t

class TtsForegroundService : Service() {
    private var lock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        try {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        } catch (e: Throwable) {
        }
        try {
            val pm = getSystemService(PowerManager::class.java)
            val wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lantai:tts")
            wake.setReferenceCounted(false)
            wake.acquire()
            lock = wake
        } catch (e: Throwable) {
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        active = true
        return START_NOT_STICKY
    }

    private fun build() = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_media_play)
        .setContentTitle(getString(R.string.app_name))
        .setContentText(t("朗读"))
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .build()

    override fun onDestroy() {
        active = false
        val wake = lock
        lock = null
        try {
            if (wake != null && wake.isHeld) wake.release()
        } catch (e: Throwable) {
        }
        try {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        } catch (e: Throwable) {
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile
        private var active = false
        private const val CHANNEL = "lantai_tts"
        private const val NOTIF_ID = 7301

        fun start(ctx: Context) {
            if (active) return
            try {
                ctx.startForegroundService(Intent(ctx, TtsForegroundService::class.java))
            } catch (e: Throwable) {
            }
        }

        fun stop(ctx: Context) {
            active = false
            try {
                ctx.stopService(Intent(ctx, TtsForegroundService::class.java))
            } catch (e: Throwable) {
            }
        }
    }
}
