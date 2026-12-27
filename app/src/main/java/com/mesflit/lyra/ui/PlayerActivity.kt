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
 * - YouTube Video mode: 16:9 SurfaceView with working HLS resolution selector (1080p/720p/480p/360p/240p),
 *   double-tap seek, PiP, fullscreen landscape, clean channel row, RYD likes/dislikes, Save to Playlist, Up Next.
 * - YouTube Music / Song mode: Iconic Song|Video top switcher pill, large centered square Album Art,
 *   ambient dark backdrop, tactile circular Play/Pause transport controls, and Endless Radio queue.
 */
class PlayerActivity : BaseActivity(), SurfaceHolder.Callback, NativeMediaPlayerEngine.Listener {

    private lateinit var rootLayout: LinearLayout
    private lateinit var musicTopBar: LinearLayout
    private lateinit var pillSongMode: TextView
    private lateinit var pillVideoMode: TextView

    private lateinit var stageContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var artworkContainer: FrameLayout
    private lateinit var artworkCover: ImageView
    private lateinit var overlayControls: FrameLayout
    private lateinit var bufferingBar: ProgressBar
    private lateinit var errorText: TextView
    private lateinit var sponsorToast: TextView

    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnFullscreen: ImageButton
    private lateinit var seekBar: SeekBar
    private lateinit var timeLabel: TextView
    private lateinit var qualityBadge: TextView

    private lateinit var detailsScroll: ScrollView
    private lateinit var titleView: TextView
    private lateinit var channelAvatar: TextView
    private lateinit var authorView: TextView
    private lateinit var votesView: TextView
    private lateinit var btnFavorite: ImageButton
    private lateinit var speedPill: TextView
    private lateinit var loopPill: TextView
    private lateinit var sleepPill: TextView
    private lateinit var qualityActionPill: TextView
    private lateinit var queueContainer: LinearLayout

    private var isFullscreen = false
    private var isSeeking = false
    private var lastRydVideoId = ""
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
            musicTopBar.visibility = View.GONE
            detailsScroll.visibility = View.GONE
            overlayControls.visibility = View.GONE
            sponsorToast.visibility = View.GONE
            stageContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } else {
            val snap = NativeMediaPlayerEngine.snapshot
            applyStageLayout(isFullscreen, snap.isAudioOnly)
            musicTopBar.visibility = if (isFullscreen) View.GONE else View.VISIBLE
            detailsScroll.visibility = if (isFullscreen) View.GONE else View.VISIBLE
            overlayControls.visibility = View.VISIBLE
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

        // Top Bar with Iconic YouTube Music Song | Video Switcher
        musicTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setBackgroundColor(palette.bg)
        }
        musicTopBar.addView(
            makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), palette.textPrimary, sizeDp = 40, padDp = 9) {
                finish()
            }
        )
        musicTopBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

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
        musicTopBar.addView(switcherGroup)

        musicTopBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        musicTopBar.addView(
            makeIconButton(R.drawable.ic_pip, getString(R.string.quick_pip), palette.textPrimary, sizeDp = 40, padDp = 9) {
                enterPipSafe()
            }
        )
        rootLayout.addView(musicTopBar)

        // Stage Container (16:9 Video Surface OR Centered Square Music Album Art)
        stageContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        applyStageLayout(false, false)

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@PlayerActivity)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        stageContainer.addView(surfaceView)

        artworkContainer = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#2A0C1B"), Color.parseColor("#0A0A0E"))
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        artworkCover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#141822"))
            elevation = dpF(10f)
            layoutParams = FrameLayout.LayoutParams(dp(232), dp(232), Gravity.CENTER)
        }
        artworkContainer.addView(artworkCover)
        stageContainer.addView(artworkContainer)

        val gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (NativeMediaPlayerEngine.snapshot.isAudioOnly) return true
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

        // Player Overlay Controls
        overlayControls = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#55000000"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        // Top right quality pill inside video overlay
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

        // Center Transport Controls
        val centerControls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        centerControls.addView(
            makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), Color.WHITE, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playPrevious()
                scheduleOverlayAutoHide()
            }
        )
        btnPlayPause = makeIconButton(
            R.drawable.ic_pause,
            getString(R.string.cd_pause),
            Color.BLACK,
            bgColor = Color.WHITE,
            borderColor = Color.TRANSPARENT,
            sizeDp = 58,
            padDp = 13
        ) {
            NativeMediaPlayerEngine.togglePlayPause()
            scheduleOverlayAutoHide()
        }.apply {
            background = UiDrawables.clickableCard(Color.WHITE, Color.TRANSPARENT, palette.ripple, dpF(29f), 0)
            (layoutParams as LinearLayout.LayoutParams).setMargins(dp(20), 0, dp(20), 0)
        }
        centerControls.addView(btnPlayPause)
        centerControls.addView(
            makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), Color.WHITE, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playNext()
                scheduleOverlayAutoHide()
            }
        )
        overlayControls.addView(centerControls)

        // Bottom SeekBar Row
        val bottomOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(8), dp(8))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        timeLabel = TextView(this).apply {
            text = "0:00 / 0:00"
            textSize = 11.5f
            setTextColor(Color.WHITE)
        }
        bottomOverlay.addView(timeLabel)

        seekBar = SeekBar(this).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val dur = NativeMediaPlayerEngine.snapshot.durationMs
                        val target = (dur * progress) / 1000L
                        timeLabel.text = "${formatMs(target)} / ${formatMs(dur)}"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { isSeeking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    isSeeking = false
                    val dur = NativeMediaPlayerEngine.snapshot.durationMs
                    NativeMediaPlayerEngine.seekTo((dur * (sb?.progress ?: 0)) / 1000L)
                    scheduleOverlayAutoHide()
                }
            })
        }
        bottomOverlay.addView(seekBar)

        btnFullscreen = makeIconButton(R.drawable.ic_fullscreen, getString(R.string.cd_fullscreen), Color.WHITE, sizeDp = 36, padDp = 7) {
            toggleFullscreen(!isFullscreen)
        }
        bottomOverlay.addView(btnFullscreen)
        overlayControls.addView(bottomOverlay)
        stageContainer.addView(overlayControls)

        bufferingBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(42), dp(42), Gravity.CENTER)
        }
        stageContainer.addView(bufferingBar)

        errorText = TextView(this).apply {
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
        stageContainer.addView(errorText)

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

        // Details, Action Pills & Queue Scroll Area
        detailsScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        val detailsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        titleView = TextView(this).apply {
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
        }
        detailsCol.addView(titleView)

        // Clean YouTube Channel Row (NO internal source tags like IOS_PRODUCER!)
        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(12))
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

        authorView = TextView(this).apply {
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        channelRow.addView(authorView)

        votesView = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = UiDrawables.card(palette.surfaceElevated, palette.border, dpF(16f), dp(1))
            visibility = View.GONE
        }
        channelRow.addView(votesView)
        detailsCol.addView(channelRow)

        // Scrollable YouTube-style Action Pills Row (Quality, Favorite, Playlist, Speed, Loop, Sleep, Share)
        val pillsScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(12))
        }
        val actionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        btnFavorite = makeIconButton(
            R.drawable.ic_favorite_border,
            getString(R.string.cd_favorite),
            palette.textPrimary,
            bgColor = palette.surfaceElevated,
            borderColor = palette.border,
            sizeDp = 38,
            padDp = 8
        ) {
            val item = NativeMediaPlayerEngine.snapshot.item ?: return@makeIconButton
            val added = prefs.toggleFavorite(item)
            updateFavoriteButton(item.videoId)
            showToastPill(getString(if (added) R.string.toast_fav_added else R.string.toast_fav_removed))
        }
        actionsRow.addView(btnFavorite, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) })

        actionsRow.addView(
            makeIconButton(
                R.drawable.ic_playlist_add,
                getString(R.string.action_add_to_playlist),
                palette.textPrimary,
                bgColor = palette.surfaceElevated,
                borderColor = palette.border,
                sizeDp = 38,
                padDp = 8
            ) {
                NativeMediaPlayerEngine.snapshot.item?.let { showAddToPlaylistDialog(it) }
            },
            LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(8) }
        )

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
                R.drawable.ic_share,
                getString(R.string.quick_share_url),
                palette.textPrimary,
                bgColor = palette.surfaceElevated,
                borderColor = palette.border,
                sizeDp = 38,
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

        // Up Next / Radio Queue
        detailsCol.addView(makeSectionLabel(getString(R.string.sec_up_next)))
        queueContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        detailsCol.addView(queueContainer)

        detailsScroll.addView(detailsCol)
        rootLayout.addView(detailsScroll)
        setContentView(rootLayout)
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

    private fun applyStageLayout(fullscreen: Boolean, isAudioOnly: Boolean) {
        if (fullscreen) {
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else if (isAudioOnly) {
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(310))
        } else {
            val screenW = resources.displayMetrics.widthPixels
            val h = (screenW * 9f / 16f).toInt().coerceIn(dp(205), dp(340))
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
        }
    }

    private fun toggleFullscreen(enter: Boolean) {
        isFullscreen = enter
        val snap = NativeMediaPlayerEngine.snapshot
        applyStageLayout(enter, snap.isAudioOnly)
        musicTopBar.visibility = if (enter) View.GONE else View.VISIBLE
        detailsScroll.visibility = if (enter) View.GONE else View.VISIBLE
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
        titleView.text = item?.title?.ifBlank { item.videoId } ?: getString(R.string.app_name)

        // Clean channel/artist name ONLY — zero internal source tags!
        val cleanAuthor = item?.author.orEmpty()
        authorView.text = cleanAuthor
        channelAvatar.text = cleanAuthor.firstOrNull()?.uppercaseChar()?.toString() ?: "L"

        qualityBadge.text = snapshot.activeQuality
        qualityActionPill.text = "${getString(R.string.quality_label)}: ${snapshot.activeQuality}"
        btnPlayPause.setImageResource(if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        bufferingBar.visibility = if (snapshot.isBuffering) View.VISIBLE else View.GONE

        // Update Song | Video segmented toggle visual
        val isSong = snapshot.isAudioOnly
        pillSongMode.background = if (isSong) UiDrawables.card(Color.WHITE, Color.TRANSPARENT, dpF(14f), 0) else null
        pillSongMode.setTextColor(if (isSong) Color.BLACK else palette.textSecondary)
        pillVideoMode.background = if (!isSong) UiDrawables.card(Color.WHITE, Color.TRANSPARENT, dpF(14f), 0) else null
        pillVideoMode.setTextColor(if (!isSong) Color.BLACK else palette.textSecondary)

        if (!isInPictureInPictureMode && !isFullscreen) {
            applyStageLayout(false, isSong)
        }

        if (isSong) {
            surfaceView.visibility = View.INVISIBLE
            artworkContainer.visibility = View.VISIBLE
            overlayControls.visibility = View.VISIBLE
            overlayControls.setBackgroundColor(Color.parseColor("#33000000"))
            btnFullscreen.visibility = View.GONE
            item?.thumbnailUrl?.let { ImageLoader.loadInto(artworkCover, it) }
        } else {
            artworkContainer.visibility = View.GONE
            surfaceView.visibility = View.VISIBLE
            overlayControls.setBackgroundColor(Color.parseColor("#55000000"))
            btnFullscreen.visibility = View.VISIBLE
            NativeMediaPlayerEngine.attachSurface(surfaceView.holder)
        }

        if (snapshot.errorMessage != null) {
            errorText.text = "${snapshot.errorMessage}\n${getString(R.string.tap_to_retry)}"
            errorText.visibility = View.VISIBLE
        } else {
            errorText.visibility = View.GONE
        }

        if (!isSeeking) {
            timeLabel.text = "${formatMs(snapshot.positionMs)} / ${formatMs(snapshot.durationMs)}"
            val prog = if (snapshot.durationMs > 0L) {
                ((snapshot.positionMs * 1000L) / snapshot.durationMs).toInt().coerceIn(0, 1000)
            } else 0
            seekBar.progress = prog
        }

        updatePills(snapshot)

        if (item != null) {
            updateFavoriteButton(item.videoId)
            if (prefs.returnDislikeEnabled && item.videoId != lastRydVideoId) {
                lastRydVideoId = item.videoId
                votesView.visibility = View.GONE
                ioExecutor.execute {
                    val votes = DislikeClient.fetchVotes(item.videoId)
                    mainHandler.post {
                        if (votes != null && NativeMediaPlayerEngine.snapshot.item?.videoId == item.videoId) {
                            votesView.text = if (votes.likes.isNotBlank()) "👍 ${votes.likes}  •  👎 ${votes.dislikes}" else "👎 ${votes.dislikes}"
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
                    if (item.isMusic) dp(52) else dp(84),
                    if (item.isMusic) dp(52) else dp(48)
                ).apply { marginEnd = dp(10) }
            }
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

    private fun updateFavoriteButton(videoId: String) {
        val fav = prefs.isFavorite(videoId)
        btnFavorite.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
        btnFavorite.setColorFilter(if (fav) palette.accentYoutube else palette.textPrimary, PorterDuff.Mode.SRC_IN)
    }

    private fun updatePills(snap: PlayerSnapshot) {
        speedPill.text = if (snap.playbackSpeed == snap.playbackSpeed.toInt().toFloat()) "${snap.playbackSpeed.toInt()}.0x" else "${snap.playbackSpeed}x"
        loopPill.setTextColor(if (snap.isLooping) palette.accentShield else palette.textPrimary)
        val rem = NativeMediaPlayerEngine.getSleepTimerRemainingMinutes()
        sleepPill.text = when {
            rem == -1 -> getString(R.string.sleep_end_of_track)
            rem > 0 -> "${rem}m"
            else -> getString(R.string.quick_sleep_timer)
        }
        sleepPill.setTextColor(if (rem != 0) palette.accentMusic else palette.textPrimary)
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
