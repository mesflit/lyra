package com.mesflit.lyra.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.SurfaceHolder
import com.mesflit.lyra.LyraApp
import com.mesflit.lyra.data.InnerTubeClient
import com.mesflit.lyra.data.SponsorBlockClient
import com.mesflit.lyra.data.StreamResolver
import com.mesflit.lyra.data.WatchHistoryReporter
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.model.ResolvedStreams
import com.mesflit.lyra.model.SponsorSegment
import com.mesflit.lyra.prefs.PrefsStore
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * 100% Native Android MediaPlayer + SurfaceHolder playback engine (zero WebView, zero ExoPlayer).
 * Features exact per-stream User-Agent propagation, automatic multi-client failover on stream error,
 * HLS Video+Audio and pure-Audio AAC HLS playback, seamless background playback, SponsorBlock,
 * Sleep Timer, AudioFocus, and automatic YouTube / YouTube Music Radio queues.
 */
object NativeMediaPlayerEngine {

    interface Listener {
        fun onSnapshotChanged(snapshot: PlayerSnapshot) {}
        fun onVideoSizeChanged(width: Int, height: Int) {}
        fun onQueueUpdated(queue: List<MediaItem>, currentIndex: Int) {}
        fun onSponsorSkipped(category: String, savedSeconds: Int) {}
        fun onSleepTimerChanged(remainingMinutes: Int) {}
        fun onSleepTimerFinished() {}
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newFixedThreadPool(3)
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val loadGeneration = AtomicInteger(0)

    private var appContext: Context? = null
    private var prefs: PrefsStore? = null
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private var noisyRegistered = false

    private var mediaPlayer: MediaPlayer? = null
    private var currentHolder: SurfaceHolder? = null
    private var attachedPlayer: MediaPlayer? = null
    private var attachedHolder: SurfaceHolder? = null
    private var isPrepared = false

    private val standardQualities = setOf(
        "auto", "audio",
        "144p", "240p", "360p", "480p",
        "720p", "720p60", "1080p", "1080p60",
        "1440p", "1440p60", "2160p", "2160p60"
    )

    private fun normalizeQuality(raw: String): String {
        val q = raw.trim().lowercase()
        return if (standardQualities.contains(q)) q else "auto"
    }

    @Volatile
    var snapshot: PlayerSnapshot = PlayerSnapshot()
        private set

    @Volatile
    var resolvedStreams: ResolvedStreams? = null
        private set

    @Volatile
    var videoWidth: Int = 0
        private set

    @Volatile
    var videoHeight: Int = 0
        private set

    private val queue = ArrayList<MediaItem>()
    private var queueIndex: Int = -1

    private val failedSources = HashSet<String>()

    @Volatile
    private var sponsorSegments: List<SponsorSegment> = emptyList()
    private val skippedSegmentKeys = HashSet<String>()

    private var sleepEndTimeMs: Long = 0L
    private var sleepEndOfTrack: Boolean = false

    private var currentCpn: String = ""
    private var playbackReportedVideoId: String = ""
    private var lastReportedWatchSec: Double = 0.0
    private var lastWatchtimePingMs: Long = 0L
    private var lastResumeSavedMs: Long = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pause()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try {
                    mediaPlayer?.setVolume(0.25f, 0.25f)
                } catch (_: Throwable) {
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try {
                    mediaPlayer?.setVolume(1f, 1f)
                } catch (_: Throwable) {
                }
            }
        }
    }

    private val progressTicker = object : Runnable {
        override fun run() {
            val mp = mediaPlayer
            if (mp != null && isPrepared) {
                try {
                    val pos = mp.currentPosition.toLong().coerceAtLeast(0L)
                    val mpDur = mp.duration.toLong()
                    val fallbackDur = (resolvedStreams?.durationSec ?: 0L) * 1000L
                    val dur = when {
                        mpDur > 0L -> mpDur
                        fallbackDur > 0L -> fallbackDur
                        else -> snapshot.durationMs
                    }
                    val playing = mp.isPlaying
                    if (playing) {
                        checkSponsorBlock(pos)
                        val now = System.currentTimeMillis()
                        val item = snapshot.item
                        if (item != null && !item.isMusic && !item.isShort && now - lastResumeSavedMs >= 5000L) {
                            lastResumeSavedMs = now
                            prefs?.saveResumePosition(item.videoId, pos, dur)
                        }
                        if (now - lastWatchtimePingMs >= 30_000L) {
                            flushWatchtimeAsync(isPlaying = true, isFinal = false)
                        }
                    }
                    updateSnapshot(
                        snapshot.copy(
                            isPlaying = playing,
                            positionMs = pos,
                            durationMs = dur
                        ),
                        notifyService = false
                    )
                } catch (_: Throwable) {
                }
            }
            if (sleepEndTimeMs > 0L) {
                val rem = sleepEndTimeMs - System.currentTimeMillis()
                if (rem <= 0L) {
                    sleepEndTimeMs = 0L
                    pause()
                    listeners.forEach { it.onSleepTimerChanged(0); it.onSleepTimerFinished() }
                }
            }
            if (mediaPlayer != null) {
                mainHandler.postDelayed(this, 500L)
            }
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (appContext != null) return
        appContext = ctx
        prefs = (ctx as? LyraApp)?.prefs ?: PrefsStore(ctx)
        audioManager = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (!noisyRegistered) {
            try {
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(noisyReceiver, filter)
                }
                noisyRegistered = true
            } catch (_: Throwable) {
            }
        }
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onSnapshotChanged(snapshot)
        listener.onQueueUpdated(getQueueCopy(), queueIndex)
        if (videoWidth > 0 && videoHeight > 0) {
            listener.onVideoSizeChanged(videoWidth, videoHeight)
        }
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun getQueueCopy(): List<MediaItem> = synchronized(queue) { queue.toList() }

    fun attachSurface(holder: SurfaceHolder?) {
        currentHolder = holder
        val mp = mediaPlayer ?: return
        try {
            if (holder != null && holder.surface?.isValid == true && !snapshot.isAudioOnly) {
                if (attachedPlayer === mp && attachedHolder === holder) return
                mp.setDisplay(holder)
                mp.setScreenOnWhilePlaying(true)
                attachedPlayer = mp
                attachedHolder = holder
            } else {
                if (attachedPlayer === mp && attachedHolder == null) return
                mp.setDisplay(null)
                attachedPlayer = mp
                attachedHolder = null
            }
        } catch (_: Throwable) {
        }
    }

    fun detachSurface(holder: SurfaceHolder?) {
        if (currentHolder === holder) {
            currentHolder = null
            attachedHolder = null
            attachedPlayer = null
            try {
                mediaPlayer?.setDisplay(null)
            } catch (_: Throwable) {
            }
        }
    }

    fun playItem(
        context: Context,
        item: MediaItem,
        newQueue: List<MediaItem>? = null,
        forceAudioOnly: Boolean? = null
    ) {
        init(context)
        val p = prefs ?: return

        synchronized(queue) {
            if (newQueue != null && newQueue.isNotEmpty()) {
                queue.clear()
                queue.addAll(newQueue)
                queueIndex = queue.indexOfFirst { it.videoId == item.videoId }.let {
                    if (it >= 0) it else {
                        queue.add(0, item)
                        0
                    }
                }
            } else {
                val existing = queue.indexOfFirst { it.videoId == item.videoId }
                if (existing >= 0) {
                    queueIndex = existing
                } else {
                    queue.clear()
                    queue.add(item)
                    queueIndex = 0
                }
            }
        }
        notifyQueueListeners()

        val audioOnly = forceAudioOnly ?: (item.isMusic || p.audioOnlyEnabled)
        flushWatchtimeAsync(isPlaying = false, isFinal = true)
        p.recordHistory(item)
        failedSources.clear()
        val resumeMs = if (!item.isMusic && !item.isShort) p.getResumePosition(item.videoId) else 0L
        startLoad(item, audioOnly, seekToMs = resumeMs, preferredQuality = p.preferredQuality, isFailover = false)
    }

    fun playQueueIndex(index: Int) {
        val target = synchronized(queue) {
            if (index in queue.indices) {
                queueIndex = index
                queue[index]
            } else null
        } ?: return
        val p = prefs ?: return
        notifyQueueListeners()
        flushWatchtimeAsync(isPlaying = false, isFinal = true)
        p.recordHistory(target)
        failedSources.clear()
        val audioOnly = target.isMusic || p.audioOnlyEnabled
        val resumeMs = if (!target.isMusic && !target.isShort) p.getResumePosition(target.videoId) else 0L
        startLoad(target, audioOnly, seekToMs = resumeMs, preferredQuality = p.preferredQuality, isFailover = false)
    }

    fun playNext(): Boolean {
        val nextIdx = synchronized(queue) {
            if (queueIndex + 1 in queue.indices) queueIndex + 1 else -1
        }
        if (nextIdx >= 0) {
            playQueueIndex(nextIdx)
            return true
        }
        return false
    }

    fun playPrevious(): Boolean {
        if (snapshot.positionMs > 4000L) {
            seekTo(0L)
            return true
        }
        val prevIdx = synchronized(queue) {
            if (queueIndex - 1 in queue.indices) queueIndex - 1 else -1
        }
        if (prevIdx >= 0) {
            playQueueIndex(prevIdx)
            return true
        }
        seekTo(0L)
        return true
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            if (mp.isPlaying) pause() else play()
        } catch (_: Throwable) {
        }
    }

    fun play() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            requestAudioFocus()
            mp.start()
            applyPlaybackSpeed(snapshot.playbackSpeed)
            updateSnapshot(snapshot.copy(isPlaying = true), notifyService = true)
        } catch (_: Throwable) {
        }
    }

    fun pause() {
        val mp = mediaPlayer ?: return
        try {
            if (mp.isPlaying) mp.pause()
            abandonAudioFocus()
            snapshot.item?.let { item ->
                if (!item.isMusic && !item.isShort) {
                    prefs?.saveResumePosition(item.videoId, snapshot.positionMs, snapshot.durationMs)
                }
            }
            flushWatchtimeAsync(isPlaying = false, isFinal = false)
            updateSnapshot(snapshot.copy(isPlaying = false), notifyService = true)
        } catch (_: Throwable) {
        }
    }

    fun seekTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            val clamped = positionMs.coerceIn(0L, snapshot.durationMs.coerceAtLeast(1L))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(clamped, MediaPlayer.SEEK_CLOSEST_SYNC)
            } else {
                mp.seekTo(clamped.toInt())
            }
            updateSnapshot(snapshot.copy(positionMs = clamped), notifyService = true)
        } catch (_: Throwable) {
        }
    }

    fun seekBy(deltaMs: Long) = seekTo(snapshot.positionMs + deltaMs)

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.5f, 3.0f)
        prefs?.defaultPlaybackSpeed = clamped
        applyPlaybackSpeed(clamped)
        updateSnapshot(snapshot.copy(playbackSpeed = clamped), notifyService = true)
    }

    fun setLooping(loop: Boolean) {
        prefs?.loopPlaybackEnabled = loop
        try {
            mediaPlayer?.isLooping = loop
        } catch (_: Throwable) {
        }
        updateSnapshot(snapshot.copy(isLooping = loop), notifyService = false)
    }

    fun setEqPreset(preset: String) {
        prefs?.eqPreset = preset
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            try {
                AudioFxController.applyToSession(mp.audioSessionId, preset)
            } catch (_: Throwable) {
            }
        }
    }

    fun toggleShuffle() {
        val next = !snapshot.isShuffled
        if (next) {
            synchronized(queue) {
                if (queueIndex in queue.indices && queue.size > queueIndex + 2) {
                    val tail = queue.subList(queueIndex + 1, queue.size)
                    tail.shuffle()
                }
            }
            notifyQueueListeners()
        }
        updateSnapshot(snapshot.copy(isShuffled = next), notifyService = false)
    }

    private fun resolvePlaybackUrl(format: com.mesflit.lyra.model.StreamFormat): String {
        val m3u8 = format.hlsVariantM3u8
        if (!m3u8.isNullOrBlank()) {
            LocalHlsServer.hostPlaylist(m3u8)?.let { return it }
        }
        return format.url
    }

    fun setAudioOnly(audioOnly: Boolean) {
        prefs?.audioOnlyEnabled = audioOnly
        val item = snapshot.item ?: return
        val streams = resolvedStreams ?: return
        val resumeMs = snapshot.positionMs
        val gen = loadGeneration.get()
        if (audioOnly && streams.hlsAudioUrl.isNullOrBlank() && !streams.hlsUrl.isNullOrBlank()) {
            ioExecutor.execute {
                val enriched = StreamResolver.enrichHlsVariants(streams)
                if (loadGeneration.get() != gen) return@execute
                resolvedStreams = enriched
                val fmt = enriched.pickBestAudio() ?: return@execute
                val url = resolvePlaybackUrl(fmt)
                mainHandler.post {
                    if (loadGeneration.get() == gen) {
                        prepareMediaPlayer(
                            item = item,
                            streamUrl = url,
                            userAgent = fmt.userAgent.ifBlank { enriched.userAgent },
                            qualityLabel = "Audio",
                            audioOnly = true,
                            seekToMs = resumeMs,
                            gen = gen
                        )
                    }
                }
            }
            return
        }
        val format = if (audioOnly) streams.pickBestAudio() else streams.pickBestVideo(prefs?.preferredQuality ?: "auto")
        if (format != null) {
            prepareMediaPlayer(
                item = item,
                streamUrl = resolvePlaybackUrl(format),
                userAgent = format.userAgent.ifBlank { streams.userAgent },
                qualityLabel = if (audioOnly) "Audio" else format.qualityLabel,
                audioOnly = audioOnly,
                seekToMs = resumeMs,
                gen = gen
            )
        }
    }

    fun setQuality(quality: String) {
        val normQuality = normalizeQuality(quality)
        prefs?.preferredQuality = normQuality
        val item = snapshot.item ?: return
        val streams = resolvedStreams ?: return
        val resumeMs = snapshot.positionMs
        if (normQuality == "audio") {
            setAudioOnly(true)
            return
        }
        prefs?.audioOnlyEnabled = false
        val gen = loadGeneration.get()
        if (normQuality != "auto" && streams.videoFormats.isEmpty() && !streams.hlsUrl.isNullOrBlank()) {
            ioExecutor.execute {
                val enriched = StreamResolver.enrichHlsVariants(streams)
                if (loadGeneration.get() != gen) return@execute
                resolvedStreams = enriched
                val fmt = enriched.pickBestVideo(normQuality) ?: return@execute
                val url = resolvePlaybackUrl(fmt)
                mainHandler.post {
                    if (loadGeneration.get() == gen) {
                        prepareMediaPlayer(
                            item = item,
                            streamUrl = url,
                            userAgent = fmt.userAgent.ifBlank { enriched.userAgent },
                            qualityLabel = fmt.qualityLabel,
                            audioOnly = false,
                            seekToMs = resumeMs,
                            gen = gen
                        )
                    }
                }
            }
            return
        }
        val format = streams.pickBestVideo(normQuality) ?: return
        prepareMediaPlayer(
            item = item,
            streamUrl = resolvePlaybackUrl(format),
            userAgent = format.userAgent.ifBlank { streams.userAgent },
            qualityLabel = format.qualityLabel,
            audioOnly = false,
            seekToMs = resumeMs,
            gen = gen
        )
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepEndOfTrack = false
        sleepEndTimeMs = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        listeners.forEach { it.onSleepTimerChanged(minutes) }
    }

    fun setSleepTimerEndOfTrack() {
        sleepEndTimeMs = 0L
        sleepEndOfTrack = true
        listeners.forEach { it.onSleepTimerChanged(-1) }
    }

    fun getSleepTimerRemainingMinutes(): Int {
        if (sleepEndOfTrack) return -1
        if (sleepEndTimeMs <= 0L) return 0
        val rem = sleepEndTimeMs - System.currentTimeMillis()
        return if (rem <= 0L) 0 else ((rem + 59_999L) / 60_000L).toInt()
    }

    fun stopAndRelease() {
        snapshot.item?.let { item ->
            if (!item.isMusic && !item.isShort) {
                prefs?.saveResumePosition(item.videoId, snapshot.positionMs, snapshot.durationMs)
            }
        }
        flushWatchtimeAsync(isPlaying = false, isFinal = true)
        playbackReportedVideoId = ""
        loadGeneration.incrementAndGet()
        mainHandler.removeCallbacks(progressTicker)
        releasePlayerInternal()
        abandonAudioFocus()
        sleepEndTimeMs = 0L
        sleepEndOfTrack = false
        updateSnapshot(PlayerSnapshot(), notifyService = false)
        appContext?.let { MediaPlaybackService.stop(it) }
    }

    private fun startLoad(
        item: MediaItem,
        audioOnly: Boolean,
        seekToMs: Long,
        preferredQuality: String,
        isFailover: Boolean
    ) {
        val gen = loadGeneration.incrementAndGet()
        val p = prefs ?: return
        val safeQuality = normalizeQuality(preferredQuality)
        if (safeQuality != preferredQuality && p.preferredQuality == preferredQuality) {
            p.preferredQuality = safeQuality
        }

        if (!isFailover) {
            sponsorSegments = emptyList()
            skippedSegmentKeys.clear()
        }
        resolvedStreams = null
        videoWidth = 0
        videoHeight = 0

        releasePlayerInternal()
        updateSnapshot(
            PlayerSnapshot(
                item = item,
                isPlaying = false,
                isBuffering = true,
                isAudioOnly = audioOnly,
                positionMs = seekToMs,
                durationMs = 0L,
                activeQuality = if (audioOnly) "Audio" else if (safeQuality == "auto") "Auto" else safeQuality,
                playbackSpeed = p.defaultPlaybackSpeed,
                isLooping = p.loopPlaybackEnabled,
                errorMessage = null,
                queueSize = synchronized(queue) { queue.size },
                queueIndex = queueIndex
            ),
            notifyService = true
        )

        val skipCopy = synchronized(failedSources) { failedSources.toSet() }
        // Fast-path: for Auto Video, start HLS immediately without waiting on master .m3u8 download!
        val needHlsParseNow = audioOnly || !safeQuality.equals("auto", ignoreCase = true)

        // 1. Resolve stream URLs natively with failover skip list
        ioExecutor.execute {
            val result = StreamResolver.resolve(
                prefs = p,
                videoId = item.videoId,
                preferMusic = item.isMusic || audioOnly,
                skipSources = skipCopy,
                parseHlsNow = needHlsParseNow
            )
            if (loadGeneration.get() != gen) return@execute

            result.onSuccess { streams ->
                resolvedStreams = streams
                val enrichedItem = item.copy(
                    title = item.title.ifBlank { streams.title },
                    author = item.author.ifBlank { streams.author },
                    thumbnailUrl = item.thumbnailUrl.ifBlank { streams.thumbnailUrl }
                )
                val chosen = if (audioOnly) {
                    streams.pickBestAudio()
                } else {
                    streams.pickBestVideo(safeQuality) ?: streams.pickBestAudio()
                }
                if (chosen == null) {
                    tryFailoverOrError(enrichedItem, audioOnly, seekToMs, safeQuality, gen, "No playable format")
                    return@onSuccess
                }
                val effectiveAudioOnly = audioOnly || chosen.isAudioOnly
                val qLabel = if (effectiveAudioOnly) "Audio" else chosen.qualityLabel
                val effectiveUa = chosen.userAgent.ifBlank { streams.userAgent }
                val effectiveUrl = resolvePlaybackUrl(chosen)
                mainHandler.post {
                    if (loadGeneration.get() == gen) {
                        prepareMediaPlayer(
                            item = enrichedItem,
                            streamUrl = effectiveUrl,
                            userAgent = effectiveUa,
                            qualityLabel = qLabel,
                            audioOnly = effectiveAudioOnly,
                            seekToMs = seekToMs,
                            gen = gen
                        )
                    }
                }
                // Populate per-resolution HLS variants (1080p/720p/etc.) + pure AAC URI in parallel
                if (!needHlsParseNow && !streams.hlsUrl.isNullOrBlank() && streams.videoFormats.isEmpty()) {
                    ioExecutor.execute {
                        val enriched = StreamResolver.enrichHlsVariants(streams)
                        if (loadGeneration.get() == gen) {
                            resolvedStreams = enriched
                        }
                    }
                }
            }.onFailure { err ->
                mainHandler.post {
                    if (loadGeneration.get() == gen) {
                        updateSnapshot(
                            snapshot.copy(
                                isBuffering = false,
                                isPlaying = false,
                                errorMessage = err.message ?: "Stream unavailable"
                            ),
                            notifyService = false
                        )
                    }
                }
            }
        }

        if (!isFailover) {
            if (p.sponsorBlockEnabled) {
                val cats = p.activeSponsorCategories()
                if (cats.isNotEmpty()) {
                    ioExecutor.execute {
                        val segs = SponsorBlockClient.fetchSegments(item.videoId, cats)
                        if (loadGeneration.get() == gen) {
                            sponsorSegments = segs
                        }
                    }
                }
            }

            val shouldLoadUpNext = synchronized(queue) { queue.size <= 1 || queueIndex >= queue.size - 1 }
            if (shouldLoadUpNext) {
                ioExecutor.execute {
                    val upNext = InnerTubeClient.fetchUpNext(p, item.videoId, item.isMusic)
                    if (upNext.isNotEmpty()) {
                        synchronized(queue) {
                            val existingIds = queue.map { it.videoId }.toHashSet()
                            for (nextItem in upNext) {
                                if (existingIds.add(nextItem.videoId)) {
                                    queue.add(nextItem)
                                }
                            }
                        }
                        mainHandler.post {
                            notifyQueueListeners()
                            updateSnapshot(
                                snapshot.copy(
                                    queueSize = synchronized(queue) { queue.size },
                                    queueIndex = queueIndex
                                ),
                                notifyService = false
                            )
                            preResolveNextInQueue()
                        }
                    }
                }
            }
        }
    }

    private fun preResolveNextInQueue() {
        val p = prefs ?: return
        val next = synchronized(queue) {
            if (queueIndex + 1 in queue.indices) queue[queueIndex + 1] else null
        } ?: return
        StreamResolver.preResolveAsync(p, next.videoId, preferMusic = next.isMusic || p.audioOnlyEnabled)
    }

    private fun tryFailoverOrError(
        item: MediaItem,
        audioOnly: Boolean,
        seekToMs: Long,
        preferredQuality: String,
        gen: Int,
        reason: String
    ) {
        val currentSource = resolvedStreams?.sourceName
        val canRetry = if (!currentSource.isNullOrBlank()) {
            synchronized(failedSources) {
                failedSources.add(currentSource)
                failedSources.size < 6
            }
        } else false

        mainHandler.post {
            if (loadGeneration.get() != gen) return@post
            if (canRetry) {
                startLoad(item, audioOnly, seekToMs, preferredQuality, isFailover = true)
            } else {
                updateSnapshot(
                    snapshot.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = reason
                    ),
                    notifyService = true
                )
            }
        }
    }

    private fun prepareMediaPlayer(
        item: MediaItem,
        streamUrl: String,
        userAgent: String,
        qualityLabel: String,
        audioOnly: Boolean,
        seekToMs: Long,
        gen: Int
    ) {
        releasePlayerInternal()
        isPrepared = false
        val p = prefs

        updateSnapshot(
            snapshot.copy(
                item = item,
                isBuffering = true,
                isAudioOnly = audioOnly,
                activeQuality = qualityLabel,
                errorMessage = null
            ),
            notifyService = true
        )

        val mp = MediaPlayer()
        mediaPlayer = mp

        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(if (audioOnly) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build()
            )

            val holder = currentHolder
            if (!audioOnly && holder != null && holder.surface?.isValid == true) {
                try {
                    mp.setDisplay(holder)
                    mp.setScreenOnWhilePlaying(true)
                    attachedPlayer = mp
                    attachedHolder = holder
                } catch (_: Throwable) {
                }
            }

            mp.setOnVideoSizeChangedListener { _, w, h ->
                if (w > 0 && h > 0) {
                    videoWidth = w
                    videoHeight = h
                    mainHandler.post {
                        listeners.forEach { it.onVideoSizeChanged(w, h) }
                    }
                }
            }

            mp.setOnPreparedListener { preparedMp ->
                if (loadGeneration.get() != gen) {
                    try {
                        preparedMp.release()
                    } catch (_: Throwable) {
                    }
                    return@setOnPreparedListener
                }
                isPrepared = true
                // Attach surface only if not already attached to this MediaPlayer & holder
                val latestHolder = currentHolder
                if (!audioOnly && latestHolder != null && latestHolder.surface?.isValid == true) {
                    try {
                        if (attachedPlayer !== preparedMp || attachedHolder !== latestHolder) {
                            preparedMp.setDisplay(latestHolder)
                            attachedPlayer = preparedMp
                            attachedHolder = latestHolder
                        }
                        preparedMp.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                        preparedMp.setScreenOnWhilePlaying(true)
                    } catch (_: Throwable) {
                    }
                }
                val pw = preparedMp.videoWidth
                val ph = preparedMp.videoHeight
                if (pw > 0 && ph > 0) {
                    videoWidth = pw
                    videoHeight = ph
                    mainHandler.post {
                        listeners.forEach { it.onVideoSizeChanged(pw, ph) }
                    }
                }
                preparedMp.isLooping = p?.loopPlaybackEnabled ?: false
                if (seekToMs > 0L) {
                    try {
                        preparedMp.seekTo(seekToMs.toInt())
                    } catch (_: Throwable) {
                    }
                }
                requestAudioFocus()
                preparedMp.start()
                applyPlaybackSpeed(p?.defaultPlaybackSpeed ?: 1.0f)
                try {
                    AudioFxController.applyToSession(preparedMp.audioSessionId, p?.eqPreset ?: AudioFxController.PRESET_FLAT)
                } catch (_: Throwable) {
                }

                val mpDur = preparedMp.duration.toLong()
                val dur = if (mpDur > 0L) mpDur else (resolvedStreams?.durationSec ?: 0L) * 1000L
                updateSnapshot(
                    snapshot.copy(
                        item = item,
                        isPlaying = true,
                        isBuffering = false,
                        isAudioOnly = audioOnly,
                        durationMs = dur,
                        positionMs = seekToMs,
                        activeQuality = qualityLabel,
                        errorMessage = null
                    ),
                    notifyService = true
                )
                // Report playback start to Google Watch/Music History (only if signed in & enabled)
                if (playbackReportedVideoId != item.videoId) {
                    playbackReportedVideoId = item.videoId
                    currentCpn = WatchHistoryReporter.generateCpn()
                    lastReportedWatchSec = seekToMs / 1000.0
                    lastWatchtimePingMs = System.currentTimeMillis()
                    val pbUrl = resolvedStreams?.playbackTrackingUrl.orEmpty()
                    val cpnSnap = currentCpn
                    val isMus = item.isMusic || audioOnly
                    if (p != null && pbUrl.isNotBlank()) {
                        ioExecutor.execute {
                            WatchHistoryReporter.reportPlaybackStart(p, pbUrl, cpnSnap, isMus)
                        }
                    }
                }
                mainHandler.removeCallbacks(progressTicker)
                mainHandler.postDelayed(progressTicker, 500L)
                preResolveNextInQueue()
            }

            mp.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> {
                        updateSnapshot(snapshot.copy(isBuffering = true), notifyService = false)
                    }
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> {
                        updateSnapshot(snapshot.copy(isBuffering = false), notifyService = false)
                    }
                }
                false
            }

            mp.setOnCompletionListener {
                if (loadGeneration.get() != gen) return@setOnCompletionListener
                snapshot.item?.let { doneItem ->
                    if (!doneItem.isMusic && !doneItem.isShort) {
                        p?.saveResumePosition(doneItem.videoId, snapshot.durationMs, snapshot.durationMs)
                    }
                }
                flushWatchtimeAsync(isPlaying = false, isFinal = true)
                if (sleepEndOfTrack) {
                    sleepEndOfTrack = false
                    updateSnapshot(snapshot.copy(isPlaying = false), notifyService = true)
                    listeners.forEach { it.onSleepTimerChanged(0); it.onSleepTimerFinished() }
                    return@setOnCompletionListener
                }
                if (p?.loopPlaybackEnabled == true) {
                    seekTo(0L)
                    play()
                } else if (!playNext()) {
                    updateSnapshot(snapshot.copy(isPlaying = false), notifyService = true)
                }
            }

            mp.setOnErrorListener { _, what, extra ->
                if (loadGeneration.get() != gen) return@setOnErrorListener true
                isPrepared = false
                // If localhost single-quality HLS failed, fall back instantly to direct YouTube HTTPS HLS (Auto)
                val directHls = resolvedStreams?.hlsUrl
                if (!audioOnly && streamUrl.startsWith("http://127.0.0.1") && !directHls.isNullOrBlank()) {
                    prepareMediaPlayer(
                        item = item,
                        streamUrl = directHls,
                        userAgent = userAgent,
                        qualityLabel = "Auto",
                        audioOnly = false,
                        seekToMs = seekToMs,
                        gen = gen
                    )
                    return@setOnErrorListener true
                }
                // Otherwise failover to the next direct YouTube InnerTube client!
                tryFailoverOrError(
                    item = item,
                    audioOnly = audioOnly,
                    seekToMs = seekToMs,
                    preferredQuality = p?.preferredQuality ?: "auto",
                    gen = gen,
                    reason = "Playback error ($what/$extra)"
                )
                true
            }

            val ctx = appContext
            if (ctx != null && userAgent.isNotBlank()) {
                val headers = mapOf("User-Agent" to userAgent)
                mp.setDataSource(ctx, Uri.parse(streamUrl), headers)
            } else {
                mp.setDataSource(streamUrl)
            }
            mp.prepareAsync()
        } catch (t: Throwable) {
            releasePlayerInternal()
            val directHls = resolvedStreams?.hlsUrl
            if (!audioOnly && streamUrl.startsWith("http://127.0.0.1") && !directHls.isNullOrBlank()) {
                prepareMediaPlayer(
                    item = item,
                    streamUrl = directHls,
                    userAgent = userAgent,
                    qualityLabel = "Auto",
                    audioOnly = false,
                    seekToMs = seekToMs,
                    gen = gen
                )
                return
            }
            tryFailoverOrError(
                item = item,
                audioOnly = audioOnly,
                seekToMs = seekToMs,
                preferredQuality = p?.preferredQuality ?: "auto",
                gen = gen,
                reason = t.message ?: "Failed to prepare stream"
            )
        }
    }

    private fun flushWatchtimeAsync(isPlaying: Boolean, isFinal: Boolean) {
        val p = prefs ?: return
        val streams = resolvedStreams ?: return
        val wtUrl = streams.watchtimeTrackingUrl
        val cpn = currentCpn
        val item = snapshot.item ?: return
        if (wtUrl.isBlank() || cpn.isBlank()) return
        val curSec = snapshot.positionMs / 1000.0
        val st = lastReportedWatchSec.coerceAtMost(curSec)
        if (curSec - st < 1.0 && !isFinal) return
        lastReportedWatchSec = curSec
        lastWatchtimePingMs = System.currentTimeMillis()
        val durSec = if (snapshot.durationMs > 0L) snapshot.durationMs / 1000L else streams.durationSec
        val isMus = item.isMusic || snapshot.isAudioOnly
        ioExecutor.execute {
            WatchHistoryReporter.reportWatchtime(
                prefs = p,
                watchtimeUrl = wtUrl,
                cpn = cpn,
                startSec = st,
                endSec = curSec,
                durationSec = durSec,
                isMusic = isMus,
                isPlaying = isPlaying,
                isFinal = isFinal
            )
        }
    }

    private fun checkSponsorBlock(positionMs: Long) {
        val segs = sponsorSegments
        if (segs.isEmpty()) return
        val sec = positionMs / 1000.0
        for (seg in segs) {
            val key = "${seg.startSec}:${seg.endSec}"
            if (!skippedSegmentKeys.contains(key) && sec >= seg.startSec && sec < seg.endSec - 0.35) {
                skippedSegmentKeys.add(key)
                val saved = (seg.endSec - sec).toInt().coerceAtLeast(1)
                seekTo((seg.endSec * 1000.0).toLong())
                prefs?.recordSponsorSkipped(saved)
                mainHandler.post {
                    listeners.forEach { it.onSponsorSkipped(seg.category, saved) }
                }
                break
            }
        }
    }

    private fun applyPlaybackSpeed(speed: Float) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        try {
            val params = mp.playbackParams
            params.speed = speed
            mp.playbackParams = params
        } catch (_: Throwable) {
        }
    }

    private fun releasePlayerInternal() {
        isPrepared = false
        attachedPlayer = null
        attachedHolder = null
        AudioFxController.release()
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            try {
                mp.setDisplay(null)
            } catch (_: Throwable) {
            }
            try {
                mp.stop()
            } catch (_: Throwable) {
            }
            try {
                mp.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun updateSnapshot(next: PlayerSnapshot, notifyService: Boolean) {
        snapshot = next
        mainHandler.post {
            listeners.forEach { it.onSnapshotChanged(next) }
        }
        if (notifyService) {
            val ctx = appContext ?: return
            val bgAllowed = prefs?.backgroundPlayEnabled ?: true
            if (bgAllowed && next.item != null) {
                MediaPlaybackService.startOrUpdate(ctx, next)
            } else if (!bgAllowed) {
                MediaPlaybackService.stop(ctx)
            }
        }
    }

    private fun notifyQueueListeners() {
        val copy = getQueueCopy()
        val idx = queueIndex
        mainHandler.post {
            listeners.forEach { it.onQueueUpdated(copy, idx) }
        }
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
                    .setOnAudioFocusChangeListener(focusListener)
                    .build().also { focusRequest = it }
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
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
                am.abandonAudioFocus(focusListener)
            }
        } catch (_: Throwable) {
        }
    }
}
