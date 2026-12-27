package com.mesflit.lyra.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * Process-wide coordinator bridging WebView playback controls with MediaPlaybackService,
 * AudioFocus, noisy audio output (headphone unplug) auto-pause, and Sleep Timer countdown.
 */
object MediaPlaybackController {

    interface CommandListener {
        fun onMediaCommand(command: String)
        fun onSleepTimerTick(remainingMinutes: Int)
        fun onSleepTimerFinished()
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var currentState: MediaState = MediaState()
        private set

    @Volatile
    private var commandListener: CommandListener? = null

    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var noisyReceiverRegistered = false
    private var appContext: Context? = null

    // Sleep timer state
    private var sleepEndTimeMs: Long = 0L
    private var sleepEndOfTrack: Boolean = false

    private val sleepTicker = object : Runnable {
        override fun run() {
            if (sleepEndTimeMs <= 0L) return
            val remainingMs = sleepEndTimeMs - System.currentTimeMillis()
            if (remainingMs <= 0L) {
                sleepEndTimeMs = 0L
                dispatchCommand("pause")
                commandListener?.onSleepTimerTick(0)
                commandListener?.onSleepTimerFinished()
            } else {
                val mins = ((remainingMs + 59_999L) / 60_000L).toInt()
                commandListener?.onSleepTimerTick(mins)
                mainHandler.postDelayed(this, 15_000L)
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                dispatchCommand("pause")
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                dispatchCommand("pause")
            }
        }
    }

    fun attach(context: Context, listener: CommandListener) {
        val ctx = context.applicationContext
        appContext = ctx
        commandListener = listener
        if (audioManager == null) {
            audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }
        if (!noisyReceiverRegistered) {
            try {
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(noisyReceiver, filter)
                }
                noisyReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }
    }

    fun detach(listener: CommandListener) {
        if (commandListener === listener) {
            commandListener = null
        }
    }

    fun updateState(context: Context, state: MediaState, backgroundEnabled: Boolean) {
        val wasPlaying = currentState.isPlaying
        currentState = state

        if (state.isPlaying && !wasPlaying) {
            requestAudioFocus()
        } else if (!state.isPlaying && wasPlaying) {
            abandonAudioFocus()
        }

        if (backgroundEnabled && (state.isPlaying || state.title.isNotBlank())) {
            MediaPlaybackService.startOrUpdate(context, state)
        } else if (!backgroundEnabled) {
            MediaPlaybackService.stop(context)
        }
    }

    fun dispatchCommand(command: String) {
        mainHandler.post {
            commandListener?.onMediaCommand(command)
        }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        mainHandler.removeCallbacks(sleepTicker)
        sleepEndOfTrack = false
        if (minutes <= 0) {
            sleepEndTimeMs = 0L
            commandListener?.onSleepTimerTick(0)
            return
        }
        sleepEndTimeMs = System.currentTimeMillis() + minutes * 60_000L
        commandListener?.onSleepTimerTick(minutes)
        mainHandler.postDelayed(sleepTicker, 15_000L)
    }

    fun setSleepTimerEndOfTrack() {
        mainHandler.removeCallbacks(sleepTicker)
        sleepEndTimeMs = 0L
        sleepEndOfTrack = true
        dispatchCommand("endOfTrackPause")
        commandListener?.onSleepTimerTick(-1)
    }

    fun getSleepTimerRemainingMinutes(): Int {
        if (sleepEndOfTrack) return -1
        if (sleepEndTimeMs <= 0L) return 0
        val rem = sleepEndTimeMs - System.currentTimeMillis()
        return if (rem <= 0L) 0 else ((rem + 59_999L) / 60_000L).toInt()
    }

    fun stopAll(context: Context) {
        mainHandler.removeCallbacks(sleepTicker)
        sleepEndTimeMs = 0L
        sleepEndOfTrack = false
        dispatchCommand("pause")
        abandonAudioFocus()
        MediaPlaybackService.stop(context)
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build().also { focusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
        } catch (_: Throwable) {
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusChangeListener)
            }
        } catch (_: Throwable) {
        }
    }
}
