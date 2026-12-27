package com.mesflit.lyra.ui

import android.app.AlertDialog
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.Rational
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.data.DislikeClient
import com.mesflit.lyra.data.ImageLoader
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.player.NativeMediaPlayerEngine
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Dual-personality Native Player:
 * - YouTube Video mode: 16:9 SurfaceView with auto-hide overlay, YouTube Crimson (#FF0033) SeekBar,
 *   real HLS resolution picker (1080p/720p/480p/360p/240p/144p), double-tap seek, PiP, fullscreen,
 *   clean channel row, RYD likes/dislikes, Save to Playlist, and Up Next.
 * - YouTube Music / Song mode: Clean unobstructed rounded square Album Art (zero overlapping buttons!),
 *   Title/Artist/Heart/Playlist row underneath, crisp White SeekBar with split timestamps, dedicated
 *   bottom Transport Bar (Loop, Prev, 64dp White Play Circle, Next, Sleep), and Endless Radio queue.
 */
class PlayerActivity : BaseActivity(), SurfaceHolder.Callback, NativeMediaPlayerEngine.Listener {

    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var pillSongMode: TextView
    private lateinit var pillVideoMode: TextView
    private lateinit var btnPip: ImageButton

    // Video Stage (shown ONLY in Video mode)
    private lateinit var stageContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var overlayControls: FrameLayout
    private lateinit var videoBufferingBar: ProgressBar
    private lateinit var videoErrorText: TextView
    private lateinit var sponsorToast: TextView
    private lateinit var videoPlayPauseBtn: ImageButton
    private lateinit var btnFullscreen: ImageButton
    private lateinit var videoSeekBar: SeekBar
    private lateinit var videoTimeLabel: TextView
    private lateinit var qualityBadge: TextView

    // Shared Scroll Area
    private lateinit var detailsScroll: ScrollView
    private lateinit var detailsCol: LinearLayout

    // Dedicated Music / Song Deck (shown ONLY in Song/Audio mode — zero overlap on Album Art!)
    private lateinit var musicDeck: LinearLayout
    private lateinit var musicArtworkCover: ImageView
    private lateinit var musicBufferingBar: ProgressBar
    private lateinit var musicErrorText: TextView
    private lateinit var musicTitleView: TextView
    private lateinit var musicArtistView: TextView
    private lateinit var musicFavBtn: ImageButton
    private lateinit var musicSeekBar: SeekBar
    private lateinit var musicElapsedLabel: TextView
    private lateinit var musicDurationLabel: TextView
    private lateinit var musicPlayPauseBtn: ImageButton
    private lateinit var musicLoopBtn: ImageButton
    private lateinit var musicSleepBadge: TextView

    // Video Details Header (shown ONLY in Video mode)
    private lateinit var videoDetailsHeader: LinearLayout
    private lateinit var videoTitleView: TextView
    private lateinit var channelAvatar: TextView
    private lateinit var videoAuthorView: TextView
    private lateinit var votesView: TextView
    private lateinit var videoFavBtn: ImageButton

    // Shared Action Pills & Up Next Queue
    private lateinit var speedPill: TextView
    private lateinit var loopPill: TextView
    private lateinit var sleepPill: TextView
    private lateinit var qualityActionPill: TextView
    private lateinit var queueContainer: LinearLayout

    private var isFullscreen = false
    private var isSeeking = false
    private var lastRydVideoId = ""
    private var lastLoadedArtUrl = ""
    private var pipReceiverRegistered = false

    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val autoHideOverlay = Runnable {
        if (NativeMediaPlayerEngine.snapshot.isPlaying && !NativeMediaPlayerEngine.snapshot.isAudioOnly) {
            overlayControls.visibility = View.GONE
        }
    }

    private val hideToast = Runnable {
        sponsorToast.visibility = View.GONE
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE -> NativeMediaPlayerEngine.togglePlayPause()
                ACTION_PIP_NEXT -> NativeMediaPlayerEngine.playNext()
                ACTION_PIP_PREV -> NativeMediaPlayerEngine.playPrevious()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeMediaPlayerEngine.init(this)
        applySystemBarStyle(true)
        registerPipReceiver()
        buildUi()
        NativeMediaPlayerEngine.addListener(this)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        val snap = NativeMediaPlayerEngine.snapshot
        if (prefs.pipAutoEnterEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            snap.isPlaying &&
            !snap.isAudioOnly
        ) {
            enterPipSafe()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) {
            topBar.visibility = View.GONE
            detailsScroll.visibility = View.GONE
            overlayControls.visibility = View.GONE
            sponsorToast.visibility = View.GONE
            stageContainer.visibility = View.VISIBLE
            stageContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } else {
            val snap = NativeMediaPlayerEngine.snapshot
            applyModeLayout(snap.isAudioOnly, isFullscreen)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (isFullscreen) {
            toggleFullscreen(false)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(autoHideOverlay)
        mainHandler.removeCallbacks(hideToast)
        NativeMediaPlayerEngine.removeListener(this)
        NativeMediaPlayerEngine.detachSurface(surfaceView.holder)
        if (pipReceiverRegistered) {
            try {
                unregisterReceiver(pipReceiver)
            } catch (_: Throwable) {
            }
            pipReceiverRegistered = false
        }
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildUi() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(rootLayout, applyTop = true, applyBottom = true)

        // 1. Top Bar with Back + Song | Video Switcher + PiP
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(palette.bg)
        }
        topBar.addView(
            makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), palette.textPrimary, sizeDp = 40, padDp = 9) {
                finish()
            }
        )
        topBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        val switcherGroup = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = UiDrawables.card(palette.surfaceElevated, palette.border, dpF(18f), dp(1))
        }
        pillSongMode = TextView(this).apply {
            text = getString(R.string.player_mode_song)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener {
                if (!NativeMediaPlayerEngine.snapshot.isAudioOnly) {
                    NativeMediaPlayerEngine.setAudioOnly(true)
                }
            }
        }
        pillVideoMode = TextView(this).apply {
            text = getString(R.string.player_mode_video)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(16), dp(6), dp(16), dp(6))
            setOnClickListener {
                if (NativeMediaPlayerEngine.snapshot.isAudioOnly) {
                    NativeMediaPlayerEngine.setAudioOnly(false)
                }
            }
        }
        switcherGroup.addView(pillSongMode)
        switcherGroup.addView(pillVideoMode)
        topBar.addView(switcherGroup)

        topBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        btnPip = makeIconButton(R.drawable.ic_pip, getString(R.string.quick_pip), palette.textPrimary, sizeDp = 40, padDp = 9) {
            enterPipSafe()
        }
        topBar.addView(btnPip)
        rootLayout.addView(topBar)

        // 2. Video Stage Container (16:9 SurfaceView + Video Overlay — hidden in Song mode!)
        stageContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        applyVideoStageHeight(false)

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@PlayerActivity)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        stageContainer.addView(surfaceView)

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val show = overlayControls.visibility != View.VISIBLE
                overlayControls.visibility = if (show) View.VISIBLE else View.GONE
                if (show) scheduleOverlayAutoHide()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val width = stageContainer.width.coerceAtLeast(1)
                if (e.x < width * 0.45f) {
                    NativeMediaPlayerEngine.seekBy(-10_000L)
                    showToastPill("-10s")
                } else {
                    NativeMediaPlayerEngine.seekBy(10_000L)
                    showToastPill("+10s")
                }
                return true
            }
        })
        stageContainer.setOnTouchListener { _, event ->
            gestureDetector.onTouchEvent(event)
            true
        }

        overlayControls = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#55000000"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        topOverlay.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        qualityBadge = TextView(this).apply {
            text = "Auto"
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = UiDrawables.clickableCard(
                Color.parseColor("#99000000"),
                Color.parseColor("#66FFFFFF"),
                palette.ripple,
                dpF(12f),
                dp(1)
            )
            setOnClickListener { showQualityPicker() }
        }
        topOverlay.addView(qualityBadge)
        overlayControls.addView(topOverlay)

        val centerControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        centerControls.addView(
            makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), Color.WHITE, sizeDp = 46, padDp = 10) {
                NativeMediaPlayerEngine.playPrevious()
                scheduleOverlayAutoHide()
            }
        )
        videoPlayPauseBtn = makeIconButton(
            R.drawable.ic_pause,
            getString(R.string.cd_pause),
            Color.BLACK,
            bgColor = Color.WHITE,
            borderColor = Color.TRANSPARENT,
            sizeDp = 56,
            padDp = 13
        ) {
            NativeMediaPlayerEngine.togglePlayPause()
            scheduleOverlayAutoHide()
        }.apply {
            background = UiDrawables.clickableCard(Color.WHITE, Color.TRANSPARENT, palette.ripple, dpF(28f), 0)
            (layoutParams as LinearLayout.LayoutParams).setMargins(dp(20), 0, dp(20), 0)
        }
        centerControls.addView(videoPlayPauseBtn)
        centerControls.addView(
            makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), Color.WHITE, sizeDp = 46, padDp = 10) {
                NativeMediaPlayerEngine.playNext()
                scheduleOverlayAutoHide()
            }
        )
        overlayControls.addView(centerControls)

        val bottomOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(8), dp(8))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        videoTimeLabel = TextView(this).apply {
            text = "0:00 / 0:00"
            textSize = 11.5f
            setTextColor(Color.WHITE)
        }
        bottomOverlay.addView(videoTimeLabel)

        videoSeekBar = SeekBar(this).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(4)
            }
            setOnSeekBarChangeListener(createSeekListener())
        }
        tintSeekBar(videoSeekBar, palette.accentYoutube, Color.parseColor("#66FFFFFF"))
        bottomOverlay.addView(videoSeekBar)

        btnFullscreen = makeIconButton(R.drawable.ic_fullscreen, getString(R.string.cd_fullscreen), Color.WHITE, sizeDp = 36, padDp = 7) {
            toggleFullscreen(!isFullscreen)
        }
        bottomOverlay.addView(btnFullscreen)
        overlayControls.addView(bottomOverlay)
        stageContainer.addView(overlayControls)

        videoBufferingBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        }
        stageContainer.addView(videoBufferingBar)

        videoErrorText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#CC111111"))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            setOnClickListener {
                NativeMediaPlayerEngine.snapshot.item?.let { item ->
                    NativeMediaPlayerEngine.playItem(this@PlayerActivity, item)
                }
            }
        }
        stageContainer.addView(videoErrorText)

        sponsorToast = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = UiDrawables.card(Color.parseColor("#DD0F172A"), palette.accentShield, dpF(16f), dp(1))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(12)
            }
        }
        stageContainer.addView(sponsorToast)
        rootLayout.addView(stageContainer)

        // 3. Main Scroll Content (Houses clean Music Deck in Song mode OR Video Details in Video mode + Shared Pills & Up Next)
        detailsScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        detailsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(28))
        }

        // ---- A. Authentic YouTube Music Song Deck (zero controls overlapping artwork!) ----
        musicDeck = buildMusicDeck()
        detailsCol.addView(musicDeck)

        // ---- B. YouTube Video Details Header ----
        videoDetailsHeader = buildVideoDetailsHeader()
        detailsCol.addView(videoDetailsHeader)

        // ---- C. Scrollable Action Pills Row (Quality, Speed, Loop, Sleep, Share) ----
        val pillsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(4), 0, dp(12))
        }
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        qualityActionPill = makeControlPill("${getString(R.string.quality_label)}: Auto") { showQualityPicker() }
        actionsRow.addView(qualityActionPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })

        speedPill = makeControlPill("1.0x") { showSpeedPicker() }
        actionsRow.addView(speedPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })

        loopPill = makeControlPill(getString(R.string.quick_loop)) {
            val next = !NativeMediaPlayerEngine.snapshot.isLooping
            NativeMediaPlayerEngine.setLooping(next)
            updatePills(NativeMediaPlayerEngine.snapshot)
        }
        actionsRow.addView(loopPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })

        sleepPill = makeControlPill(getString(R.string.quick_sleep_timer)) { showSleepPicker() }
        actionsRow.addView(sleepPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(8) })

        actionsRow.addView(
            makeIconButton(
                R.drawable.ic_playlist_add,
                getString(R.string.action_add_to_playlist),
                palette.textPrimary,
                bgColor = palette.surfaceElevated,
                borderColor = palette.border,
                sizeDp = 36,
                padDp = 8
            ) {
                NativeMediaPlayerEngine.snapshot.item?.let { showAddToPlaylistDialog(it) }
            },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) }
        )

        actionsRow.addView(
            makeIconButton(
                R.drawable.ic_share,
                getString(R.string.quick_share_url),
                palette.textPrimary,
                bgColor = palette.surfaceElevated,
                borderColor = palette.border,
                sizeDp = 36,
                padDp = 8
            ) {
                val item = NativeMediaPlayerEngine.snapshot.item ?: return@makeIconButton
                val prefix = if (item.isMusic) "https://music.youtube.com/watch?v=" else "https://youtu.be/"
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$prefix${item.videoId}"), getString(R.string.quick_share_url)))
                } catch (_: Throwable) {
                }
            }
        )
        pillsScroll.addView(actionsRow)
        detailsCol.addView(pillsScroll)

        // ---- D. Up Next / Radio Queue ----
        detailsCol.addView(makeSectionLabel(getString(R.string.sec_up_next)))
        queueContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        detailsCol.addView(queueContainer)

        detailsScroll.addView(detailsCol)
        rootLayout.addView(detailsScroll)
        setContentView(rootLayout)
    }

    private fun buildMusicDeck(): LinearLayout {
        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            setPadding(dp(4), dp(8), dp(4), dp(12))
        }

        // Unobstructed Centered Rounded Square Album Art
        val artSize = (resources.displayMetrics.widthPixels - dp(80)).coerceIn(dp(220), dp(300))
        val artBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(artSize, artSize).apply {
                bottomMargin = dp(20)
            }
        }
        musicArtworkCover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(palette.surfaceElevated)
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        roundCorners(musicArtworkCover, 14f)
        artBox.addView(musicArtworkCover)

        musicBufferingBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
        }
        artBox.addView(musicBufferingBar)
        deck.addView(artBox)

        musicErrorText = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.danger)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(10))
            visibility = View.GONE
            setOnClickListener {
                NativeMediaPlayerEngine.snapshot.item?.let { item ->
                    NativeMediaPlayerEngine.playItem(this@PlayerActivity, item)
                }
            }
        }
        deck.addView(musicErrorText)

        // Title + Artist + Favorite Heart Row
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        musicTitleView = TextView(this).apply {
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        musicArtistView = TextView(this).apply {
            textSize = 14.5f
            setTextColor(palette.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        titleCol.addView(musicTitleView)
        titleCol.addView(musicArtistView)
        titleRow.addView(titleCol)

        musicFavBtn = makeIconButton(
            R.drawable.ic_favorite_border,
            getString(R.string.cd_favorite),
            palette.textPrimary,
            sizeDp = 42,
            padDp = 9
        ) {
            toggleFavoriteCurrent()
        }
        titleRow.addView(musicFavBtn)
        deck.addView(titleRow)

        // Crisp White Music SeekBar + Split Timestamps Underneath
        musicSeekBar = SeekBar(this).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(createSeekListener())
        }
        tintSeekBar(
            musicSeekBar,
            if (palette.isDark) Color.WHITE else Color.parseColor("#111827"),
            if (palette.isDark) Color.parseColor("#44FFFFFF") else Color.parseColor("#33000000")
        )
        deck.addView(musicSeekBar)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), 0, dp(4), dp(14))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        musicElapsedLabel = TextView(this).apply {
            text = "0:00"
            textSize = 12f
            setTextColor(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        musicDurationLabel = TextView(this).apply {
            text = "0:00"
            textSize = 12f
            gravity = Gravity.END
            setTextColor(palette.textSecondary)
        }
        timeRow.addView(musicElapsedLabel)
        timeRow.addView(musicDurationLabel)
        deck.addView(timeRow)

        // Authentic YouTube Music Transport Row: Loop | Prev | 64dp White Play Circle | Next | Sleep
        val transportRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }
        musicLoopBtn = makeIconButton(R.drawable.ic_loop, getString(R.string.quick_loop), palette.textSecondary, sizeDp = 42, padDp = 10) {
            val next = !NativeMediaPlayerEngine.snapshot.isLooping
            NativeMediaPlayerEngine.setLooping(next)
            updatePills(NativeMediaPlayerEngine.snapshot)
        }
        transportRow.addView(musicLoopBtn)
        transportRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        transportRow.addView(
            makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), palette.textPrimary, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playPrevious()
            }
        )
        val circleBg = if (palette.isDark) Color.WHITE else Color.parseColor("#111827")
        val circleFg = if (palette.isDark) Color.BLACK else Color.WHITE
        musicPlayPauseBtn = makeIconButton(
            R.drawable.ic_pause,
            getString(R.string.cd_pause),
            circleFg,
            bgColor = circleBg,
            sizeDp = 64,
            padDp = 15
        ) {
            NativeMediaPlayerEngine.togglePlayPause()
        }.apply {
            background = UiDrawables.clickableCard(circleBg, Color.TRANSPARENT, palette.ripple, dpF(32f), 0)
            (layoutParams as LinearLayout.LayoutParams).setMargins(dp(18), 0, dp(18), 0)
        }
        transportRow.addView(musicPlayPauseBtn)

        transportRow.addView(
            makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), palette.textPrimary, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playNext()
            }
        )
        transportRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        musicSleepBadge = TextView(this).apply {
            text = "⏱"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(palette.textSecondary)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(21f), 0)
            setOnClickListener { showSleepPicker() }
        }
        transportRow.addView(musicSleepBadge)
        deck.addView(transportRow)

        return deck
    }

    private fun buildVideoDetailsHeader(): LinearLayout {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        videoTitleView = TextView(this).apply {
            textSize = 17.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, dp(4), 0, 0)
        }
        header.addView(videoTitleView)

        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        channelAvatar = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = UiDrawables.card(palette.accentYoutube, Color.TRANSPARENT, dpF(17f), 0)
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        }
        channelRow.addView(channelAvatar)

        videoAuthorView = TextView(this).apply {
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        channelRow.addView(videoAuthorView)

        votesView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = UiDrawables.card(palette.surfaceElevated, palette.border, dpF(16f), dp(1))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8)
            }
        }
        channelRow.addView(votesView)

        videoFavBtn = makeIconButton(
            R.drawable.ic_favorite_border,
            getString(R.string.cd_favorite),
            palette.textPrimary,
            bgColor = palette.surfaceElevated,
            borderColor = palette.border,
            sizeDp = 36,
            padDp = 8
        ) {
            toggleFavoriteCurrent()
        }
        channelRow.addView(videoFavBtn)
        header.addView(channelRow)
        return header
    }

    private fun createSeekListener(): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val dur = NativeMediaPlayerEngine.snapshot.durationMs
                    val target = (dur * progress) / 1000L
                    videoTimeLabel.text = "${formatMs(target)} / ${formatMs(dur)}"
                    musicElapsedLabel.text = formatMs(target)
                    musicDurationLabel.text = formatMs(dur)
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { isSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                isSeeking = false
                val dur = NativeMediaPlayerEngine.snapshot.durationMs
                NativeMediaPlayerEngine.seekTo((dur * (sb?.progress ?: 0)) / 1000L)
                scheduleOverlayAutoHide()
            }
        }
    }

    private fun toggleFavoriteCurrent() {
        val item = NativeMediaPlayerEngine.snapshot.item ?: return
        val added = prefs.toggleFavorite(item)
        updateFavoriteButtons(item.videoId)
        Toast.makeText(this, if (added) R.string.toast_fav_added else R.string.toast_fav_removed, Toast.LENGTH_SHORT).show()
    }

    private fun makeControlPill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(palette.textPrimary)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = UiDrawables.clickableCard(palette.surfaceElevated, palette.border, palette.ripple, dpF(18f), dp(1))
        setOnClickListener { onClick() }
    }

    private fun applyVideoStageHeight(fullscreen: Boolean) {
        if (fullscreen) {
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else {
            val screenW = resources.displayMetrics.widthPixels
            val h = (screenW * 9f / 16f).toInt().coerceIn(dp(205), dp(340))
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
        }
    }

    private fun applyModeLayout(isSong: Boolean, fullscreen: Boolean) {
        if (fullscreen && !isSong) {
            topBar.visibility = View.GONE
            detailsScroll.visibility = View.GONE
            stageContainer.visibility = View.VISIBLE
            applyVideoStageHeight(true)
            return
        }

        topBar.visibility = View.VISIBLE
        detailsScroll.visibility = View.VISIBLE

        if (isSong) {
            stageContainer.visibility = View.GONE
            musicDeck.visibility = View.VISIBLE
            videoDetailsHeader.visibility = View.GONE
            btnPip.visibility = View.INVISIBLE
            rootLayout.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    if (palette.isDark) Color.parseColor("#240B17") else Color.parseColor("#F5E8F0"),
                    palette.bg,
                    palette.bg
                )
            )
            topBar.setBackgroundColor(Color.TRANSPARENT)
        } else {
            stageContainer.visibility = View.VISIBLE
            applyVideoStageHeight(false)
            musicDeck.visibility = View.GONE
            videoDetailsHeader.visibility = View.VISIBLE
            btnPip.visibility = View.VISIBLE
            rootLayout.setBackgroundColor(palette.bg)
            topBar.setBackgroundColor(palette.bg)
            NativeMediaPlayerEngine.attachSurface(surfaceView.holder)
        }
    }

    private fun toggleFullscreen(enter: Boolean) {
        isFullscreen = enter
        applyModeLayout(NativeMediaPlayerEngine.snapshot.isAudioOnly, enter)
        if (prefs.autoLandscapeFullscreen) {
            requestedOrientation = if (enter) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        applyImmersiveBars(enter)
    }

    private fun applyImmersiveBars(enable: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctrl = window.insetsController ?: return
                if (enable) {
                    ctrl.hide(WindowInsets.Type.systemBars())
                    ctrl.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    ctrl.show(WindowInsets.Type.systemBars())
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (enable) {
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                } else {
                    View.SYSTEM_UI_FLAG_VISIBLE
                }
            }
        } catch (_: Throwable) {
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = NativeMediaPlayerEngine.attachSurface(holder)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        fitSurfaceAspect(NativeMediaPlayerEngine.videoWidth, NativeMediaPlayerEngine.videoHeight)
    override fun surfaceDestroyed(holder: SurfaceHolder) = NativeMediaPlayerEngine.detachSurface(holder)
    override fun onVideoSizeChanged(width: Int, height: Int) = fitSurfaceAspect(width, height)

    private fun fitSurfaceAspect(videoW: Int, videoH: Int) {
        if (videoW <= 0 || videoH <= 0) return
        stageContainer.post {
            val cw = stageContainer.width
            val ch = stageContainer.height
            if (cw <= 0 || ch <= 0) return@post
            val videoAspect = videoW.toFloat() / videoH.toFloat()
            val stageAspect = cw.toFloat() / ch.toFloat()
            val targetW: Int
            val targetH: Int
            if (videoAspect > stageAspect) {
                targetW = cw; targetH = (cw / videoAspect).toInt()
            } else {
                targetH = ch; targetW = (ch * videoAspect).toInt()
            }
            surfaceView.layoutParams = FrameLayout.LayoutParams(targetW, targetH, Gravity.CENTER)
        }
    }

    override fun onSnapshotChanged(snapshot: PlayerSnapshot) {
        val item = snapshot.item
        val cleanTitle = item?.title?.ifBlank { item.videoId } ?: getString(R.string.app_name)
        val cleanAuthor = item?.author.orEmpty()

        videoTitleView.text = cleanTitle
        videoAuthorView.text = cleanAuthor
        channelAvatar.text = cleanAuthor.firstOrNull()?.uppercaseChar()?.toString() ?: "L"

        musicTitleView.text = cleanTitle
        musicArtistView.text = cleanAuthor.ifBlank { item?.subtitle.orEmpty() }

        qualityBadge.text = snapshot.activeQuality
        qualityActionPill.text = "${getString(R.string.quality_label)}: ${snapshot.activeQuality}"

        val playIcon = if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        videoPlayPauseBtn.setImageResource(playIcon)
        musicPlayPauseBtn.setImageResource(playIcon)

        val bufVis = if (snapshot.isBuffering) View.VISIBLE else View.GONE
        videoBufferingBar.visibility = bufVis
        musicBufferingBar.visibility = bufVis

        // Song | Video top switcher styling
        val isSong = snapshot.isAudioOnly
        pillSongMode.background = if (isSong) UiDrawables.card(Color.WHITE, Color.TRANSPARENT, dpF(14f), 0) else null
        pillSongMode.setTextColor(if (isSong) Color.BLACK else palette.textSecondary)
        pillVideoMode.background = if (!isSong) UiDrawables.card(Color.WHITE, Color.TRANSPARENT, dpF(14f), 0) else null
        pillVideoMode.setTextColor(if (!isSong) Color.BLACK else palette.textSecondary)

        if (!isInPictureInPictureMode) {
            applyModeLayout(isSong, isFullscreen)
        }

        if (isSong && item != null && item.thumbnailUrl.isNotBlank() && item.thumbnailUrl != lastLoadedArtUrl) {
            lastLoadedArtUrl = item.thumbnailUrl
            ImageLoader.loadInto(musicArtworkCover, item.thumbnailUrl)
        }

        if (snapshot.errorMessage != null) {
            val errMsg = "${snapshot.errorMessage}\n${getString(R.string.tap_to_retry)}"
            videoErrorText.text = errMsg
            videoErrorText.visibility = View.VISIBLE
            musicErrorText.text = errMsg
            musicErrorText.visibility = View.VISIBLE
        } else {
            videoErrorText.visibility = View.GONE
            musicErrorText.visibility = View.GONE
        }

        if (!isSeeking) {
            videoTimeLabel.text = "${formatMs(snapshot.positionMs)} / ${formatMs(snapshot.durationMs)}"
            musicElapsedLabel.text = formatMs(snapshot.positionMs)
            musicDurationLabel.text = formatMs(snapshot.durationMs)
            val prog = if (snapshot.durationMs > 0L) {
                ((snapshot.positionMs * 1000L) / snapshot.durationMs).toInt().coerceIn(0, 1000)
            } else 0
            videoSeekBar.progress = prog
            musicSeekBar.progress = prog
        }

        updatePills(snapshot)

        if (item != null) {
            updateFavoriteButtons(item.videoId)
            if (prefs.returnDislikeEnabled && item.videoId != lastRydVideoId) {
                lastRydVideoId = item.videoId
                votesView.visibility = View.GONE
                ioExecutor.execute {
                    val votes = DislikeClient.fetchVotes(item.videoId)
                    mainHandler.post {
                        if (votes != null && NativeMediaPlayerEngine.snapshot.item?.videoId == item.videoId) {
                            votesView.text = if (votes.likes.isNotBlank()) "👍 ${votes.likes} • 👎 ${votes.dislikes}" else "👎 ${votes.dislikes}"
                            votesView.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
    }

    override fun onQueueUpdated(queue: List<MediaItem>, currentIndex: Int) {
        queueContainer.removeAllViews()
        queue.forEachIndexed { idx, item ->
            val isCurrent = idx == currentIndex
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                }
                background = UiDrawables.clickableCard(
                    bgColor = if (isCurrent) palette.surfaceElevated else Color.TRANSPARENT,
                    borderColor = if (isCurrent) palette.accentYoutube else Color.TRANSPARENT,
                    rippleColor = palette.ripple,
                    radiusPx = dpF(10f),
                    strokePx = if (isCurrent) dp(1) else 0
                )
                setOnClickListener { NativeMediaPlayerEngine.playQueueIndex(idx) }
            }
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(palette.surface)
                layoutParams = LinearLayout.LayoutParams(
                    if (item.isMusic) dp(50) else dp(88),
                    if (item.isMusic) dp(50) else dp(50)
                ).apply { marginEnd = dp(10) }
            }
            roundCorners(thumb, 6f)
            ImageLoader.loadInto(thumb, item.thumbnailUrl)
            row.addView(thumb)

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = item.title
                textSize = 13.5f
                typeface = Typeface.create("sans-serif-medium", if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (isCurrent) palette.accentYoutube else palette.textPrimary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(TextView(this).apply {
                text = listOf(item.author, item.durationText).filter { it.isNotBlank() }.joinToString(" • ")
                textSize = 12f
                setTextColor(palette.textSecondary)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(col)
            queueContainer.addView(row)
        }
    }

    override fun onSponsorSkipped(category: String, savedSeconds: Int) {
        val catLabel = when (category) {
            "selfpromo" -> getString(R.string.sb_cat_selfpromo)
            "interaction" -> getString(R.string.sb_cat_interaction)
            "intro" -> getString(R.string.sb_cat_intro)
            "outro" -> getString(R.string.sb_cat_outro)
            "music_offtopic" -> getString(R.string.sb_cat_music_offtopic)
            else -> getString(R.string.sb_cat_sponsor)
        }
        showToastPill(getString(R.string.toast_sponsor_skipped, catLabel, savedSeconds))
    }

    override fun onSleepTimerChanged(remainingMinutes: Int) = updatePills(NativeMediaPlayerEngine.snapshot)
    override fun onSleepTimerFinished() = showToastPill(getString(R.string.sleep_timer_finished))

    private fun updateFavoriteButtons(videoId: String) {
        val fav = prefs.isFavorite(videoId)
        val icon = if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        val tint = if (fav) palette.accentYoutube else palette.textPrimary
        videoFavBtn.setImageResource(icon)
        videoFavBtn.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
        musicFavBtn.setImageResource(icon)
        musicFavBtn.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
    }

    private fun updatePills(snap: PlayerSnapshot) {
        speedPill.text = if (snap.playbackSpeed == snap.playbackSpeed.toInt().toFloat()) "${snap.playbackSpeed.toInt()}.0x" else "${snap.playbackSpeed}x"
        loopPill.setTextColor(if (snap.isLooping) palette.accentShield else palette.textPrimary)
        musicLoopBtn.setColorFilter(if (snap.isLooping) palette.accentShield else palette.textSecondary, PorterDuff.Mode.SRC_IN)
        val rem = NativeMediaPlayerEngine.getSleepTimerRemainingMinutes()
        sleepPill.text = when {
            rem == -1 -> getString(R.string.sleep_end_of_track)
            rem > 0 -> "${rem}m"
            else -> getString(R.string.quick_sleep_timer)
        }
        sleepPill.setTextColor(if (rem != 0) palette.accentMusic else palette.textPrimary)
        musicSleepBadge.text = when {
            rem == -1 -> "1x"
            rem > 0 -> "${rem}m"
            else -> "⏱"
        }
        musicSleepBadge.setTextColor(if (rem != 0) palette.accentMusic else palette.textSecondary)
    }

    private fun showQualityPicker() {
        val streams = NativeMediaPlayerEngine.resolvedStreams
        val labels = ArrayList<String>()
        val keys = ArrayList<String>()
        labels.add("${getString(R.string.state_auto)} (Best)")
        keys.add("auto")
        if (streams != null) {
            val seen = HashSet<String>()
            for (f in streams.videoFormats) {
                if (seen.add(f.qualityLabel)) {
                    labels.add(f.qualityLabel)
                    keys.add(f.qualityLabel)
                }
            }
        }
        labels.add(getString(R.string.pref_audio_only))
        keys.add("audio")

        val activeQ = NativeMediaPlayerEngine.snapshot.activeQuality
        val checkedIdx = keys.indexOfFirst { it.equals(activeQ, ignoreCase = true) }.let {
            if (it >= 0) it else if (NativeMediaPlayerEngine.snapshot.isAudioOnly) keys.lastIndex else 0
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.pref_quality)
            .setSingleChoiceItems(labels.toTypedArray(), checkedIdx) { dlg, which ->
                NativeMediaPlayerEngine.setQuality(keys[which])
                showToastPill("${getString(R.string.quality_label)}: ${labels[which]}")
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showAddToPlaylistDialog(item: MediaItem) {
        val pls = prefs.getPlaylists()
        val names = ArrayList<String>()
        names.add("+ ${getString(R.string.action_new_playlist)}")
        pls.forEach { names.add("${it.name} (${it.items.size})") }
        AlertDialog.Builder(this)
            .setTitle(R.string.action_add_to_playlist)
            .setItems(names.toTypedArray()) { _, which ->
                if (which == 0) {
                    val input = EditText(this).apply { hint = getString(R.string.playlist_name_hint); isSingleLine = true }
                    AlertDialog.Builder(this)
                        .setTitle(R.string.action_new_playlist)
                        .setView(input)
                        .setPositiveButton(R.string.action_save) { _, _ ->
                            val n = input.text?.toString().orEmpty().trim()
                            if (n.isNotBlank()) {
                                val pl = prefs.createPlaylist(n)
                                prefs.addItemToPlaylist(pl.id, item)
                                showToastPill(getString(R.string.toast_added_to_playlist, pl.name))
                            }
                        }
                        .setNegativeButton(R.string.action_cancel, null)
                        .show()
                } else {
                    val pl = pls[which - 1]
                    prefs.addItemToPlaylist(pl.id, item)
                    showToastPill(getString(R.string.toast_added_to_playlist, pl.name))
                }
            }
            .show()
    }

    private fun showSpeedPicker() {
        val labels = arrayOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "1.75x", "2.0x", "2.5x", "3.0x")
        val vals = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
        AlertDialog.Builder(this)
            .setTitle(R.string.quick_speed)
            .setItems(labels) { _, which -> NativeMediaPlayerEngine.setPlaybackSpeed(vals[which]) }
            .show()
    }

    private fun showSleepPicker() {
        val options = arrayOf(getString(R.string.state_off), "15 min", "30 min", "45 min", "60 min", getString(R.string.sleep_end_of_track))
        AlertDialog.Builder(this)
            .setTitle(R.string.quick_sleep_timer)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> NativeMediaPlayerEngine.setSleepTimerMinutes(0)
                    1 -> NativeMediaPlayerEngine.setSleepTimerMinutes(15)
                    2 -> NativeMediaPlayerEngine.setSleepTimerMinutes(30)
                    3 -> NativeMediaPlayerEngine.setSleepTimerMinutes(45)
                    4 -> NativeMediaPlayerEngine.setSleepTimerMinutes(60)
                    5 -> NativeMediaPlayerEngine.setSleepTimerEndOfTrack()
                }
            }
            .show()
    }

    private fun enterPipSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, R.string.pip_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val playing = NativeMediaPlayerEngine.snapshot.isPlaying
            val actions = listOf(
                pipAction(R.drawable.ic_prev, getString(R.string.cd_prev), ACTION_PIP_PREV, 301),
                pipAction(if (playing) R.drawable.ic_pause else R.drawable.ic_play, getString(if (playing) R.string.cd_pause else R.string.cd_play), ACTION_PIP_TOGGLE, 302),
                pipAction(R.drawable.ic_next, getString(R.string.cd_next), ACTION_PIP_NEXT, 303)
            )
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).setActions(actions).build())
        } catch (_: Throwable) {
        }
    }

    private fun pipAction(iconRes: Int, title: String, action: String, req: Int): RemoteAction {
        val pi = PendingIntent.getBroadcast(this, req, Intent(action).setPackage(packageName), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
    }

    private fun registerPipReceiver() {
        if (pipReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_TOGGLE); addAction(ACTION_PIP_NEXT); addAction(ACTION_PIP_PREV)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(pipReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(pipReceiver, filter)
            }
            pipReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun scheduleOverlayAutoHide() {
        mainHandler.removeCallbacks(autoHideOverlay)
        mainHandler.postDelayed(autoHideOverlay, 3500L)
    }

    private fun showToastPill(msg: String) {
        if (NativeMediaPlayerEngine.snapshot.isAudioOnly) {
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        mainHandler.removeCallbacks(hideToast)
        sponsorToast.text = msg
        sponsorToast.visibility = View.VISIBLE
        mainHandler.postDelayed(hideToast, 2400L)
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0L) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        else String.format(Locale.US, "%d:%02d", mins, secs)
    }

    companion object {
        private const val ACTION_PIP_TOGGLE = "com.mesflit.lyra.NATIVE_PIP_TOGGLE"
        private const val ACTION_PIP_NEXT = "com.mesflit.lyra.NATIVE_PIP_NEXT"
        private const val ACTION_PIP_PREV = "com.mesflit.lyra.NATIVE_PIP_PREV"
    }
}
