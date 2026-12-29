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
        self = this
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
        when (intent?.action) {
            ACT_TOGGLE -> TtsService.toggle()
            ACT_PREV -> TtsService.prev()
            ACT_NEXT -> TtsService.next()
            ACT_STOP -> {
                TtsService.stop()
                return START_NOT_STICKY
            }
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        active = true
        return START_NOT_STICKY
    }

    private fun build(): android.app.Notification {
        val subText = if (sub.isNotEmpty()) {
            if (total > 0) "$sub · ${idx + 1}/$total" else sub
        } else {
            t("朗读") + if (total > 0) " · ${idx + 1}/$total" else ""
        }
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (titleText.isNotEmpty()) titleText else getString(R.string.app_name))
            .setContentText(subText)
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
        b.addAction(android.R.drawable.ic_media_previous, t("上一段"), act(ACT_PREV))
        b.addAction(
            if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
            if (playing) t("暂停") else t("播放"),
            act(ACT_TOGGLE)
        )
        b.addAction(android.R.drawable.ic_media_next, t("下一段"), act(ACT_NEXT))
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, t("停止"), act(ACT_STOP))
        return b.build()
    }

    private fun act(action: String): PendingIntent = PendingIntent.getService(
        this,
        action.hashCode(),
        Intent(this, TtsForegroundService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    override fun onDestroy() {
        active = false
        self = null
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
        private var self: TtsForegroundService? = null
        private const val CHANNEL = "lantai_tts"
        private const val NOTIF_ID = 7301
        private const val ACT_TOGGLE = "lantai.tts.toggle"
        private const val ACT_PREV = "lantai.tts.prev"
        private const val ACT_NEXT = "lantai.tts.next"
        private const val ACT_STOP = "lantai.tts.stop"
        private var titleText = ""
        private var sub = ""
        private var idx = 0
        private var total = 0
        private var playing = false

        fun start(ctx: Context, title: String = "", sub: String = "") {
            titleText = title
            this.sub = sub
            if (active) {
                refresh(ctx, title, sub, idx, total, playing)
                return
            }
            try {
                ctx.startForegroundService(Intent(ctx, TtsForegroundService::class.java))
            } catch (e: Throwable) {
            }
        }

        fun refresh(ctx: Context, title: String, sub: String, idx: Int, total: Int, playing: Boolean) {
            this.titleText = title
            this.sub = sub
            this.idx = idx
            this.total = total
            this.playing = playing
            val s = self ?: return
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_ID, s.build())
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
