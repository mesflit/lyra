package com.mesflit.lyra.player

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.mesflit.lyra.LyraApp
import com.mesflit.lyra.R
import com.mesflit.lyra.data.ImageLoader
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.ui.PlayerActivity
import java.util.concurrent.Executors

/**
 * Pure Platform-SDK foreground service for background & screen-off playback using
 * android.media.session.MediaSession and Notification.MediaStyle.
 */
class MediaPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private val artworkExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var lastArtworkUrl: String = ""

    @Volatile
    private var currentBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        NativeMediaPlayerEngine.init(this)
        initMediaSession()
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "LyraNativeMediaSession")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = NativeMediaPlayerEngine.play()
            override fun onPause() = NativeMediaPlayerEngine.pause()
            override fun onSkipToNext() {
                NativeMediaPlayerEngine.playNext()
            }
            override fun onSkipToPrevious() {
                NativeMediaPlayerEngine.playPrevious()
            }
            override fun onSeekTo(pos: Long) = NativeMediaPlayerEngine.seekTo(pos)
            override fun onStop() = NativeMediaPlayerEngine.stopAndRelease()
        })
        session.isActive = true
        mediaSession = session
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                NativeMediaPlayerEngine.togglePlayPause()
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                NativeMediaPlayerEngine.playNext()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                NativeMediaPlayerEngine.playPrevious()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                NativeMediaPlayerEngine.stopAndRelease()
                stopSelfSafe()
                return START_NOT_STICKY
            }
        }

        val state = NativeMediaPlayerEngine.snapshot
        val artUrl = state.item?.thumbnailUrl.orEmpty()
        if (artUrl.isNotBlank() && artUrl != lastArtworkUrl) {
            lastArtworkUrl = artUrl
            currentBitmap = ImageLoader.getCached(artUrl)
            if (currentBitmap == null) {
                artworkExecutor.execute {
                    val bmp = ImageLoader.downloadBitmapSync(artUrl)
                    if (bmp != null && lastArtworkUrl == artUrl) {
                        currentBitmap = bmp
                        updateMediaSessionAndNotification(NativeMediaPlayerEngine.snapshot)
                    }
                }
            }
        }
        updateMediaSessionAndNotification(state)
        return START_NOT_STICKY
    }

    private fun updateMediaSessionAndNotification(state: PlayerSnapshot) {
        val item = state.item
        val title = item?.title?.ifBlank { getString(R.string.app_name) } ?: getString(R.string.app_name)
        val artist = item?.author?.ifBlank { getString(R.string.app_name) } ?: getString(R.string.app_name)

        val session = mediaSession
        if (session != null) {
            val pbState = PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or
                        PlaybackState.ACTION_PAUSE or
                        PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_SKIP_TO_NEXT or
                        PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_SEEK_TO or
                        PlaybackState.ACTION_STOP
                )
                .setState(
                    when {
                        state.isBuffering -> PlaybackState.STATE_BUFFERING
                        state.isPlaying -> PlaybackState.STATE_PLAYING
                        else -> PlaybackState.STATE_PAUSED
                    },
                    state.positionMs,
                    if (state.isPlaying) state.playbackSpeed else 0f
                )
                .build()
            session.setPlaybackState(pbState)

            val meta = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            currentBitmap?.let { meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
            session.setMetadata(meta.build())
        }

        val notification = buildNotification(title, artist, state.isPlaying, session)
        try {
            if (state.isPlaying || state.isBuffering) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                } else {
                    @Suppress("DEPRECATION")
                    stopForeground(false)
                }
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(NOTIFICATION_ID, notification)
            }
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(
        title: String,
        artist: String,
        isPlaying: Boolean,
        session: MediaSession?
    ): Notification {
        val openIntent = Intent(this, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            100,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val prevAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_prev),
            getString(R.string.cd_prev),
            serviceActionPi(ACTION_PREV, 101)
        ).build()

        val playPauseAction = Notification.Action.Builder(
            Icon.createWithResource(this, if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
            getString(if (isPlaying) R.string.cd_pause else R.string.cd_play),
            serviceActionPi(ACTION_TOGGLE, 102)
        ).build()

        val nextAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_next),
            getString(R.string.cd_next),
            serviceActionPi(ACTION_NEXT, 103)
        ).build()

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_close),
            getString(R.string.cd_stop),
            serviceActionPi(ACTION_STOP, 104)
        ).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, LyraApp.CHANNEL_PLAYBACK)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val mediaStyle = Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2)
        if (session != null) {
            mediaStyle.setMediaSession(session.sessionToken)
        }

        builder
            .setSmallIcon(R.drawable.ic_music)
            .setContentTitle(title)
            .setContentText(artist)
            .setContentIntent(contentPi)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(isPlaying)
            .setShowWhen(false)
            .addAction(prevAction)
            .addAction(playPauseAction)
            .addAction(nextAction)
            .addAction(stopAction)
            .setStyle(mediaStyle)

        currentBitmap?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    private fun serviceActionPi(action: String, reqCode: Int): PendingIntent {
        val intent = Intent(this, MediaPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopSelfSafe() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Throwable) {
        }
        stopSelf()
    }

    override fun onDestroy() {
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Throwable) {
        }
        artworkExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val NOTIFICATION_ID = 7001
        private const val ACTION_UPDATE = "com.mesflit.lyra.MEDIA_UPDATE"
        private const val ACTION_TOGGLE = "com.mesflit.lyra.MEDIA_TOGGLE"
        private const val ACTION_NEXT = "com.mesflit.lyra.MEDIA_NEXT"
        private const val ACTION_PREV = "com.mesflit.lyra.MEDIA_PREV"
        private const val ACTION_STOP = "com.mesflit.lyra.MEDIA_STOP"

        fun startOrUpdate(context: Context, state: PlayerSnapshot) {
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_UPDATE)
            try {
                if ((state.isPlaying || state.isBuffering) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, MediaPlaybackService::class.java))
            } catch (_: Throwable) {
            }
        }
    }
}
