package com.mesflit.lyra

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.mesflit.lyra.data.StreamResolver
import com.mesflit.lyra.data.YouTubeCryptoBridge
import com.mesflit.lyra.prefs.PrefsStore

class LyraApp : Application() {

    lateinit var prefs: PrefsStore
        private set

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsStore(this)
        createNotificationChannel()
        YouTubeCryptoBridge.init(this)
        StreamResolver.warmUp()
        YouTubeCryptoBridge.warmUpAsync()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_PLAYBACK,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_PLAYBACK = "lyra_media_playback"
    }
}
