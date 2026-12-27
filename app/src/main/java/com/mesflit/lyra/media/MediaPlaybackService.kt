package com.mesflit.lyra.media

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import com.mesflit.lyra.LyraApp
import com.mesflit.lyra.R
import com.mesflit.lyra.ui.MainActivity
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Pure Platform-SDK media playback foreground service using android.media.session.MediaSession
 * and Notification.MediaStyle for lock-screen, notification shade, and Bluetooth headset controls.
 */
class MediaPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private val artworkExecutor = Executors.newSingleThreadExecutor()

    private val artworkCache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > 8
        }
    }

    @Volatile
    private var lastArtworkUrl: String = ""

    @Volatile
    private var currentBitmap: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        initMediaSession()
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "LyraMediaSession")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() {
                MediaPlaybackController.dispatchCommand("play")
            }

            override fun onPause() {
                MediaPlaybackController.dispatchCommand("pause")
            }

            override fun onSkipToNext() {
                MediaPlaybackController.dispatchCommand("next")
            }

            override fun onSkipToPrevious() {
                MediaPlaybackController.dispatchCommand("prev")
            }

            override fun onSeekTo(pos: Long) {
                MediaPlaybackController.dispatchCommand("seek:$pos")
            }

            override fun onStop() {
                MediaPlaybackController.stopAll(this@MediaPlaybackService)
            }
        })
        session.isActive = true
        mediaSession = session
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                MediaPlaybackController.dispatchCommand("toggle")
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                MediaPlaybackController.dispatchCommand("next")
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                MediaPlaybackController.dispatchCommand("prev")
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                MediaPlaybackController.dispatchCommand("pause")
                stopSelfSafe()
                return START_NOT_STICKY
            }
        }

        val state = MediaPlaybackController.currentState
        if (state.artworkUrl.isNotBlank() && state.artworkUrl != lastArtworkUrl) {
            lastArtworkUrl = state.artworkUrl
            loadArtworkAsync(state.artworkUrl)
        }
        updateMediaSessionAndNotification(state)
        return START_NOT_STICKY
    }

    private fun loadArtworkAsync(url: String) {
        synchronized(artworkCache) {
            artworkCache[url]?.let {
                currentBitmap = it
                return
            }
        }
        artworkExecutor.execute {
            val bmp = try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 5000
                    readTimeout = 5000
                    instanceFollowRedirects = true
                }
                try {
                    if (conn.responseCode == 200) {
                        BitmapFactory.decodeStream(conn.inputStream)
                    } else null
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                synchronized(artworkCache) {
                    artworkCache[url] = bmp
                }
                if (lastArtworkUrl == url) {
                    currentBitmap = bmp
                    updateMediaSessionAndNotification(MediaPlaybackController.currentState)
                }
            }
        }
    }

    private fun updateMediaSessionAndNotification(state: MediaState) {
        val title = state.title.ifBlank {
            if (state.isMusic) getString(R.string.mode_music) else getString(R.string.mode_youtube)
        }
        val artist = state.artist.ifBlank { getString(R.string.app_name) }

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
                    if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    state.positionMs,
                    if (state.isPlaying) 1.0f else 0f
                )
                .build()
            session.setPlaybackState(pbState)

            val metaBuilder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs)
            currentBitmap?.let {
                metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it)
            }
            session.setMetadata(metaBuilder.build())
        }

        val notification = buildNotification(title, artist, state.isPlaying, session)
        try {
            if (state.isPlaying) {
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
                // Keep notification visible in paused state without locking foreground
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
        val openIntent = Intent(this, MainActivity::class.java).apply {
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

        fun startOrUpdate(context: Context, state: MediaState) {
            val intent = Intent(context, MediaPlaybackService::class.java).setAction(ACTION_UPDATE)
            try {
                if (state.isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Throwable) {
                // Gracefully ignore background FGS start restriction on Android 12+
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
