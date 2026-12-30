package com.lantai.reader.net

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import com.lantai.reader.MainActivity
import com.lantai.reader.R
import com.lantai.reader.common.t
import com.lantai.reader.components.CoverCache
import com.lantai.reader.model.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class TtsForegroundService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private var session: MediaSession? = null
    private var cover: Bitmap? = null
    private var coverId: String = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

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
        initSession()
    }

    private fun initSession() {
        if (session != null) return
        try {
            val s = MediaSession(this, "LantaiTts")
            s.setSessionActivity(openIntent())
            s.setPlaybackToLocal(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            s.setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    TtsService.resume()
                }

                override fun onPause() {
                    TtsService.pause()
                }

                override fun onStop() {
                    TtsService.stop()
                }

                override fun onSkipToNext() {
                    TtsService.next()
                }

                override fun onSkipToPrevious() {
                    TtsService.prev()
                }

                override fun onSeekTo(pos: Long) {
                    TtsService.seekMs(pos)
                }
            })
            s.isActive = true
            session = s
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
        initSession()
        playing = TtsService.playing()
        syncCover()
        syncSession()
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } catch (e: Throwable) {
            stopSelf()
            return START_NOT_STICKY
        }
        active = true
        return START_NOT_STICKY
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun syncCover() {
        val id = Store.readerBookId
        if (id.isEmpty() || id == coverId) return
        coverId = id
        scope.launch {
            val bmp = try {
                CoverCache.own(id, 240)
            } catch (e: Throwable) {
                null
            }
            if (coverId != id) {
                bmp?.recycle()
                return@launch
            }
            val old = cover
            cover = bmp
            old?.recycle()
            val s = self ?: return@launch
            s.syncSession()
            try {
                s.getSystemService(NotificationManager::class.java).notify(NOTIF_ID, s.build())
            } catch (e: Throwable) {
            }
        }
    }

    private fun syncSession() {
        val s = session ?: return
        try {
            val b = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, if (titleText.isNotEmpty()) titleText else getString(R.string.app_name))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, if (sub.isNotEmpty()) sub else getString(R.string.app_name))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, TtsService.totalMs())
            val c = cover
            if (c != null) {
                b.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, c)
                b.putBitmap(MediaMetadata.METADATA_KEY_ART, c)
            }
            s.setMetadata(b.build())
            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SEEK_TO
            val st = PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (TtsService.playing()) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    TtsService.positionMs(),
                    if (TtsService.playing()) 1f else 0f
                )
                .build()
            s.setPlaybackState(st)
        } catch (e: Throwable) {
        }
    }

    private fun act(action: String): PendingIntent = PendingIntent.getService(
        this,
        action.hashCode(),
        Intent(this, TtsForegroundService::class.java).setAction(action),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun icon(res: Int): Icon = Icon.createWithResource(this, res)

    private fun build(): Notification {
        val subText = if (sub.isNotEmpty()) {
            if (total > 0) "$sub · ${idx + 1}/$total" else sub
        } else {
            t("朗读") + if (total > 0) " · ${idx + 1}/$total" else ""
        }
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (titleText.isNotEmpty()) titleText else getString(R.string.app_name))
            .setContentText(subText)
            .setContentIntent(openIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        cover?.let { b.setLargeIcon(it) }
        b.addAction(Notification.Action.Builder(icon(android.R.drawable.ic_media_previous), t("上一段"), act(ACT_PREV)).build())
        b.addAction(
            Notification.Action.Builder(
                icon(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
                if (playing) t("暂停") else t("播放"),
                act(ACT_TOGGLE)
            ).build()
        )
        b.addAction(Notification.Action.Builder(icon(android.R.drawable.ic_media_next), t("下一段"), act(ACT_NEXT)).build())
        b.addAction(Notification.Action.Builder(icon(android.R.drawable.ic_menu_close_clear_cancel), t("停止"), act(ACT_STOP)).build())
        b.setStyle(
            Notification.MediaStyle()
                .setMediaSession(session?.sessionToken)
                .setShowActionsInCompactView(0, 1, 2)
        )
        return b.build()
    }

    override fun onDestroy() {
        active = false
        self = null
        try {
            session?.isActive = false
            session?.release()
        } catch (e: Throwable) {
        }
        session = null
        scope.cancel()
        val c = cover
        cover = null
        coverId = ""
        try {
            c?.recycle()
        } catch (e: Throwable) {
        }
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
                s.syncCover()
                s.syncSession()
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
