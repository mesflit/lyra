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
import android.media.AudioManager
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
import com.mesflit.lyra.data.InnerTubeClient
import com.mesflit.lyra.model.CaptionCue
import com.mesflit.lyra.model.CaptionTrack
import com.mesflit.lyra.model.CommentItem
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.player.AudioFxController
import com.mesflit.lyra.player.NativeMediaPlayerEngine
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Dual-personality Native Player faithfully styled after modern YouTube & YouTube Music:
 * - YouTube Video Mode: Edge-to-edge video stage (smart vertical 9:16 portrait sizing & NEVER forces
 *   landscape for vertical videos!), live Closed Captions (CC), Ambient Mode top glow, real circular
 *   channel logo, Subscribe pill, RYD Like/Dislike counts, Swipe Brightness/Volume, Description & Comments,
 *   and full-width 16:9 Up Next video feed cards with channel logos.
 * - YouTube Music / Song Mode: Full-bleed top album art hero fading seamlessly into a dynamically extracted
 *   dark ambient color backdrop, floating [Song | Video] icon pill over top edge, Title/Artist over bottom fade,
 *   joined Like|Dislike + Lyrics + Comments pill bar, slim white SeekBar, full transport bar
 *   (Shuffle | Prev | 66dp White Play Circle | Next | Repeat), and bottom Up-Next Queue sheet with filter chips.
 */
class PlayerActivity : BaseActivity(), SurfaceHolder.Callback, NativeMediaPlayerEngine.Listener {

    private lateinit var rootLayout: LinearLayout

    // Video Mode Top Bar (compact; hidden in Music full-bleed mode & fullscreen)
    private lateinit var videoTopBar: LinearLayout

    // Video Stage (shown ONLY in Video mode)
    private lateinit var stageContainer: FrameLayout
    private lateinit var surfaceView: SurfaceView
    private lateinit var captionOverlay: TextView
    private lateinit var overlayControls: FrameLayout
    private lateinit var videoBufferingBar: ProgressBar
    private lateinit var videoErrorText: TextView
    private lateinit var sponsorToast: TextView
    private lateinit var videoPlayPauseBtn: ImageButton
    private lateinit var btnFullscreen: ImageButton
    private lateinit var btnCaptions: ImageButton
    private lateinit var videoSeekBar: SeekBar
    private lateinit var videoTimeLabel: TextView
    private lateinit var qualityBadge: TextView

    // Shared Scroll Container
    private lateinit var detailsScroll: ScrollView
    private lateinit var detailsCol: LinearLayout

    // ---- A. YouTube Music Full-Bleed Song Deck ----
    private lateinit var musicDeck: LinearLayout
    private lateinit var musicArtHero: FrameLayout
    private lateinit var musicArtworkCover: ImageView
    private lateinit var musicHeroFade: View
    private lateinit var musicBufferingBar: ProgressBar
    private lateinit var musicErrorText: TextView
    private lateinit var musicTitleView: TextView
    private lateinit var musicArtistView: TextView
    private lateinit var musicLikeBtn: LinearLayout
    private lateinit var musicLikeIcon: ImageView
    private lateinit var musicLikeCount: TextView
    private lateinit var musicDislikeCount: TextView
    private lateinit var musicLyricsPill: TextView
    private lateinit var musicCommentsPill: TextView
    private lateinit var musicSeekBar: SeekBar
    private lateinit var musicElapsedLabel: TextView
    private lateinit var musicDurationLabel: TextView
    private lateinit var musicShuffleBtn: ImageButton
    private lateinit var musicPlayPauseBtn: ImageButton
    private lateinit var musicLoopBtn: ImageButton
    private lateinit var musicMixTitle: TextView
    private lateinit var musicFilterRow: LinearLayout

    // ---- B. YouTube Video Details Card ----
    private lateinit var videoDetailsCard: LinearLayout
    private lateinit var videoTitleView: TextView
    private lateinit var videoMetaView: TextView
    private lateinit var channelAvatarImg: ImageView
    private lateinit var channelAvatarFallback: TextView
    private lateinit var subscribeBtn: TextView
    private lateinit var videoLikeIcon: ImageView
    private lateinit var videoLikeCount: TextView
    private lateinit var videoDislikeCount: TextView
    private lateinit var videoQualityPill: TextView
    private lateinit var videoSpeedPill: TextView
    private lateinit var videoEqPill: TextView
    private lateinit var videoDescBtn: TextView
    private lateinit var videoCommentsBtn: TextView

    // Shared Expandable Info Card (Lyrics / Description / Comments) & Up Next Queue
    private lateinit var infoPanelCard: LinearLayout
    private lateinit var queueContainer: LinearLayout

    private var isFullscreen = false
    private var isVerticalVideo = false
    private var appliedModeSong: Boolean? = null
    private var appliedModeFs: Boolean? = null
    private var lastUiTitle = ""
    private var lastUiMeta = ""
    private var lastUiQuality = ""
    private var lastUiPlaying: Boolean? = null
    private var lastUiBuffering: Boolean? = null
    private var lastUiFavVideoId = ""
    private var lastUiFavState: Boolean? = null
    private var isSeeking = false
    private var currentAmbientColor = Color.parseColor("#1B1620")
    private var lastMetaVideoId = ""
    private var lastLoadedArtUrl = ""
    private var isChannelSubscribed = false
    private var activeInfoPanel: String = "" // "", "lyrics", "desc", "comments"
    private var activeQueueFilter: Int = 0
    private var cachedLyricsVideoId = ""
    private var cachedLyricsText = ""
    private var cachedCommentsVideoId = ""
    private var cachedComments: List<CommentItem> = emptyList()
    private var cachedCaptionTracks: List<CaptionTrack> = emptyList()
    private var activeCaptionCues: List<CaptionCue> = emptyList()
    private var captionsEnabled = false
    private var pipReceiverRegistered = false

    private var swipeStartY = 0f
    private var swipeStartX = 0f
    private var swipeMode = 0 // 0=none, 1=brightness, 2=volume
    private var swipeStartVal = 0f

    private val ioExecutor = Executors.newFixedThreadPool(2)

    private val avatarColors = intArrayOf(
        Color.parseColor("#E11D48"),
        Color.parseColor("#7C3AED"),
        Color.parseColor("#2563EB"),
        Color.parseColor("#059669"),
        Color.parseColor("#D97706"),
        Color.parseColor("#0891B2")
    )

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
            videoTopBar.visibility = View.GONE
            detailsScroll.visibility = View.GONE
            overlayControls.visibility = View.GONE
            sponsorToast.visibility = View.GONE
            stageContainer.visibility = View.VISIBLE
            stageContainer.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        } else {
            appliedModeSong = null
            appliedModeFs = null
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
            setBackgroundColor(Color.BLACK)
        }
        applyRootInsetsPadding(rootLayout, applyTop = true, applyBottom = true)

        // 1. Compact Video Mode Top Bar (Back | [Song | Video] | PiP | More)
        videoTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(4), dp(6), dp(4))
            setBackgroundColor(Color.BLACK)
        }
        videoTopBar.addView(
            makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), Color.WHITE, sizeDp = 38, padDp = 8) {
                finish()
            }
        )
        videoTopBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        videoTopBar.addView(buildModeSwitcherPill(isSongSelected = false))
        videoTopBar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        videoTopBar.addView(
            makeIconButton(R.drawable.ic_pip, getString(R.string.quick_pip), Color.WHITE, sizeDp = 38, padDp = 8) {
                enterPipSafe()
            }
        )
        rootLayout.addView(videoTopBar)

        // 2. Video Stage Container (16:9 OR Tall Portrait for Vertical Videos!)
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

        // Crisp YouTube Closed Captions (CC) Subtitle Overlay
        captionOverlay = TextView(this).apply {
            textSize = 13.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = UiDrawables.card(Color.parseColor("#BF000000"), Color.TRANSPARENT, dpF(5f), 0)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(16), 0, dp(16), dp(42))
            }
        }
        stageContainer.addView(captionOverlay)

        // Touch gestures: Tap overlay, Double-tap -10s/+10s, Vertical swipe Brightness (left) / Volume (right)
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
            val w = stageContainer.width.coerceAtLeast(1)
            val h = stageContainer.height.coerceAtLeast(1)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    swipeStartX = event.x; swipeStartY = event.y; swipeMode = 0
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = swipeStartY - event.y
                    val dx = kotlin.math.abs(event.x - swipeStartX)
                    if (swipeMode == 0 && kotlin.math.abs(dy) > dp(22) && kotlin.math.abs(dy) > dx * 1.4f) {
                        if (swipeStartX < w * 0.5f) {
                            swipeMode = 1
                            val cur = window.attributes.screenBrightness
                            swipeStartVal = if (cur < 0f) 0.5f else cur
                        } else {
                            swipeMode = 2
                            val am = getSystemService(AUDIO_SERVICE) as? AudioManager
                            val maxV = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                            val curV = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7
                            swipeStartVal = curV.toFloat() / maxV.toFloat()
                        }
                        swipeStartY = event.y
                    }
                    if (swipeMode == 1) {
                        val delta = (swipeStartY - event.y) / (h * 0.75f)
                        val next = (swipeStartVal + delta).coerceIn(0.05f, 1.0f)
                        val lp = window.attributes
                        lp.screenBrightness = next
                        window.attributes = lp
                        showToastPill("${getString(R.string.gesture_brightness)}: ${(next * 100).toInt()}%")
                    } else if (swipeMode == 2) {
                        val am = getSystemService(AUDIO_SERVICE) as? AudioManager
                        if (am != null) {
                            val maxV = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                            val delta = (swipeStartY - event.y) / (h * 0.75f)
                            val nextFrac = (swipeStartVal + delta).coerceIn(0f, 1f)
                            val target = (nextFrac * maxV).toInt().coerceIn(0, maxV)
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
                            showToastPill("${getString(R.string.gesture_volume)}: ${(nextFrac * 100).toInt()}%")
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> swipeMode = 0
            }
            true
        }

        // Video Overlay Controls
        overlayControls = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#55000000"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }

        val topOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(10), dp(4))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        topOverlay.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        btnCaptions = makeIconButton(R.drawable.ic_captions, getString(R.string.captions_label), Color.WHITE, sizeDp = 34, padDp = 6) {
            showCaptionsPicker()
        }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
        }
        topOverlay.addView(btnCaptions)

        qualityBadge = TextView(this).apply {
            text = "Auto"
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = UiDrawables.clickableCard(
                Color.parseColor("#99000000"), Color.parseColor("#66FFFFFF"), palette.ripple, dpF(12f), dp(1)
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
            makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), Color.WHITE, sizeDp = 44, padDp = 9) {
                NativeMediaPlayerEngine.playPrevious(); scheduleOverlayAutoHide()
            }
        )
        videoPlayPauseBtn = makeIconButton(
            R.drawable.ic_pause, getString(R.string.cd_pause), Color.BLACK, bgColor = Color.WHITE, sizeDp = 54, padDp = 12
        ) {
            NativeMediaPlayerEngine.togglePlayPause(); scheduleOverlayAutoHide()
        }.apply {
            background = UiDrawables.clickableCard(Color.WHITE, Color.TRANSPARENT, palette.ripple, dpF(27f), 0)
            (layoutParams as LinearLayout.LayoutParams).setMargins(dp(20), 0, dp(20), 0)
        }
        centerControls.addView(videoPlayPauseBtn)
        centerControls.addView(
            makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), Color.WHITE, sizeDp = 44, padDp = 9) {
                NativeMediaPlayerEngine.playNext(); scheduleOverlayAutoHide()
            }
        )
        overlayControls.addView(centerControls)

        val bottomOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(8), dp(6))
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
                marginStart = dp(8); marginEnd = dp(4)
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
                NativeMediaPlayerEngine.snapshot.item?.let { NativeMediaPlayerEngine.playItem(this@PlayerActivity, it) }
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

        // 3. Main Scroll Content (Full-Bleed Music Deck OR YouTube Video Details + Info Card + Queue)
        detailsScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        detailsCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(28))
        }

        // A. Full-Bleed YouTube Music Deck (Screenshots 1 & 2)
        musicDeck = buildMusicDeck()
        detailsCol.addView(musicDeck)

        // B. YouTube Video Details Card with Ambient Glow (Screenshot 3)
        videoDetailsCard = buildVideoDetailsCard()
        detailsCol.addView(videoDetailsCard)

        // C. Expandable Lyrics / Description / Comments Card
        infoPanelCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = UiDrawables.card(Color.parseColor("#18181D"), Color.parseColor("#2A2A32"), dpF(12f), dp(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                setMargins(dp(14), dp(6), dp(14), dp(10))
            }
        }
        detailsCol.addView(infoPanelCard)

        // D. Up Next / Queue Container (Full-bleed 16:9 cards in Video mode; sleek 48dp song rows in Music mode!)
        queueContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        detailsCol.addView(queueContainer)

        detailsScroll.addView(detailsCol)
        rootLayout.addView(detailsScroll)
        setContentView(rootLayout)
    }

    /**
     * Compact iconic [🎧 | 📺] Song/Video toggle pill matching Screenshots 1 & 2.
     */
    private fun buildModeSwitcherPill(isSongSelected: Boolean): LinearLayout {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = UiDrawables.card(Color.parseColor("#66000000"), Color.parseColor("#33FFFFFF"), dpF(18f), dp(1))
        }
        val btnSong = ImageView(this).apply {
            setImageResource(R.drawable.ic_headphones)
            setColorFilter(if (isSongSelected) Color.WHITE else Color.parseColor("#B3FFFFFF"), PorterDuff.Mode.SRC_IN)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(30))
            if (isSongSelected) {
                background = UiDrawables.card(Color.parseColor("#44FFFFFF"), Color.TRANSPARENT, dpF(15f), 0)
            }
            setOnClickListener {
                if (!NativeMediaPlayerEngine.snapshot.isAudioOnly) NativeMediaPlayerEngine.setAudioOnly(true)
            }
        }
        val btnVid = ImageView(this).apply {
            setImageResource(R.drawable.ic_youtube)
            setColorFilter(if (!isSongSelected) Color.WHITE else Color.parseColor("#B3FFFFFF"), PorterDuff.Mode.SRC_IN)
            setPadding(dp(11), dp(5), dp(11), dp(5))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(30))
            if (!isSongSelected) {
                background = UiDrawables.card(Color.parseColor("#44FFFFFF"), Color.TRANSPARENT, dpF(15f), 0)
            }
            setOnClickListener {
                if (NativeMediaPlayerEngine.snapshot.isAudioOnly) NativeMediaPlayerEngine.setAudioOnly(false)
            }
        }
        pill.addView(btnSong)
        pill.addView(btnVid)
        return pill
    }

    /**
     * Full-bleed edge-to-edge YouTube Music Song Player matching Screenshots 1 & 2!
     */
    private fun buildMusicDeck(): LinearLayout {
        val deck = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // 1. Full-Bleed Edge-to-Edge Album Art Hero with Floating Top Bar & Bottom Fade
        val heroHeight = (resources.displayMetrics.heightPixels * 0.45f).toInt().coerceIn(dp(300), dp(420))
        musicArtHero = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heroHeight)
        }
        musicArtworkCover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#18141E"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        musicArtHero.addView(musicArtworkCover)

        // Subtle top vignette for crisp white icons
        musicArtHero.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#88000000"), Color.TRANSPARENT)
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(80), Gravity.TOP)
        })

        // Smooth bottom fade into dynamic ambient backdrop color
        musicHeroFade = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(155), Gravity.BOTTOM)
        }
        musicArtHero.addView(musicHeroFade)

        // Floating Top Bar inside Hero: Back | [🎧 | 📺] | EQ/Tune | More (⋮)
        val floatingTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(6))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        floatingTop.addView(
            makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), Color.WHITE, sizeDp = 40, padDp = 9) { finish() }
        )
        floatingTop.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        floatingTop.addView(buildModeSwitcherPill(isSongSelected = true))
        floatingTop.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        floatingTop.addView(
            makeIconButton(R.drawable.ic_tune, getString(R.string.pref_equalizer), Color.WHITE, sizeDp = 38, padDp = 8) {
                showEqPicker()
            }
        )
        floatingTop.addView(
            makeIconButton(R.drawable.ic_more, "More", Color.WHITE, sizeDp = 38, padDp = 8) {
                showMusicMoreMenu()
            }
        )
        musicArtHero.addView(floatingTop)

        musicBufferingBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
        }
        musicArtHero.addView(musicBufferingBar)

        // Title + Artist anchored cleanly at bottom of Hero fade (exact Screenshot 1 & 2 look!)
        val titleOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(12))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        musicTitleView = TextView(this).apply {
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        musicArtistView = TextView(this).apply {
            textSize = 14.5f
            setTextColor(Color.parseColor("#D4D4D8"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }
        titleOverlay.addView(musicTitleView)
        titleOverlay.addView(musicArtistView)
        musicArtHero.addView(titleOverlay)
        deck.addView(musicArtHero)

        musicErrorText = TextView(this).apply {
            textSize = 13f
            setTextColor(palette.danger)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(6), dp(16), dp(6))
            visibility = View.GONE
            setOnClickListener {
                NativeMediaPlayerEngine.snapshot.item?.let { NativeMediaPlayerEngine.playItem(this@PlayerActivity, it) }
            }
        }
        deck.addView(musicErrorText)

        // 2. Horizontal Action Pills Row (Screenshot 2: [👍 30 B | 👎 333] [Şarkı Sözleri] [Yorumlar] [Paylaş])
        val pillScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(16), dp(4), dp(16), dp(12))
        }
        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Joined Like | Dislike translucent pill
        musicLikeBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = UiDrawables.clickableCard(Color.parseColor("#24FFFFFF"), Color.TRANSPARENT, palette.ripple, dpF(20f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(10) }
            setOnClickListener { toggleFavoriteCurrent() }
        }
        musicLikeIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_thumb_up)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
        }
        musicLikeCount = TextView(this).apply {
            text = "Beğen"
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#33FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(16)).apply { setMargins(dp(10), 0, dp(10), 0) }
        }
        val dislikeIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_thumb_down)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(5) }
        }
        musicDislikeCount = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#E4E4E7"))
        }
        musicLikeBtn.addView(musicLikeIcon)
        musicLikeBtn.addView(musicLikeCount)
        musicLikeBtn.addView(divider)
        musicLikeBtn.addView(dislikeIcon)
        musicLikeBtn.addView(musicDislikeCount)
        pillRow.addView(musicLikeBtn)

        musicLyricsPill = makeGlassPill(getString(R.string.sec_lyrics)) { toggleInfoPanel("lyrics") }
        pillRow.addView(musicLyricsPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(10) })

        musicCommentsPill = makeGlassPill(getString(R.string.sec_comments)) { toggleInfoPanel("comments") }
        pillRow.addView(musicCommentsPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(10) })

        pillRow.addView(
            makeGlassPill(getString(R.string.action_add_to_playlist)) {
                NativeMediaPlayerEngine.snapshot.item?.let { showAddToPlaylistDialog(it) }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(10) }
        )

        pillRow.addView(
            makeGlassPill(getString(R.string.quick_share_url)) { shareCurrentItem() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36))
        )
        pillScroll.addView(pillRow)
        deck.addView(pillScroll)

        // 3. Slim Pure-White SeekBar + Split Timestamps
        val seekWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(10))
        }
        musicSeekBar = SeekBar(this).apply {
            max = 1000
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnSeekBarChangeListener(createSeekListener())
        }
        tintSeekBar(musicSeekBar, Color.WHITE, Color.parseColor("#3DFFFFFF"))
        seekWrap.addView(musicSeekBar)

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), 0, dp(8), 0)
        }
        musicElapsedLabel = TextView(this).apply {
            text = "0:00"; textSize = 11.5f; setTextColor(Color.parseColor("#B3FFFFFF"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        musicDurationLabel = TextView(this).apply {
            text = "0:00"; textSize = 11.5f; setTextColor(Color.parseColor("#B3FFFFFF")); gravity = Gravity.END
        }
        timeRow.addView(musicElapsedLabel)
        timeRow.addView(musicDurationLabel)
        seekWrap.addView(timeRow)
        deck.addView(seekWrap)

        // 4. Iconic Full-Width Transport Row: Shuffle | Prev | 66dp Pure White Play Circle | Next | Repeat
        val transport = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(18))
        }
        musicShuffleBtn = makeIconButton(R.drawable.ic_shuffle, "Shuffle", Color.WHITE, sizeDp = 42, padDp = 10) {
            NativeMediaPlayerEngine.toggleShuffle()
        }
        transport.addView(musicShuffleBtn)
        transport.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        transport.addView(
            makeIconButton(R.drawable.ic_prev, getString(R.string.cd_prev), Color.WHITE, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playPrevious()
            }
        )
        musicPlayPauseBtn = makeIconButton(
            R.drawable.ic_pause, getString(R.string.cd_pause), Color.BLACK, bgColor = Color.WHITE, sizeDp = 66, padDp = 15
        ) {
            NativeMediaPlayerEngine.togglePlayPause()
        }.apply {
            background = UiDrawables.clickableCard(Color.WHITE, Color.TRANSPARENT, palette.ripple, dpF(33f), 0)
            (layoutParams as LinearLayout.LayoutParams).setMargins(dp(18), 0, dp(18), 0)
        }
        transport.addView(musicPlayPauseBtn)
        transport.addView(
            makeIconButton(R.drawable.ic_next, getString(R.string.cd_next), Color.WHITE, sizeDp = 48, padDp = 10) {
                NativeMediaPlayerEngine.playNext()
            }
        )
        transport.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })
        musicLoopBtn = makeIconButton(R.drawable.ic_loop, getString(R.string.quick_loop), Color.WHITE, sizeDp = 42, padDp = 10) {
            val next = !NativeMediaPlayerEngine.snapshot.isLooping
            NativeMediaPlayerEngine.setLooping(next)
            updatePills(NativeMediaPlayerEngine.snapshot)
        }
        transport.addView(musicLoopBtn)
        deck.addView(transport)

        // 5. Bottom Up-Next Sheet Header (Handle + Mix Title + Queue Filter Chips matching Screenshot 1!)
        val handleWrap = FrameLayout(this).apply {
            setPadding(0, dp(4), 0, dp(8))
        }
        handleWrap.addView(View(this).apply {
            background = UiDrawables.card(Color.parseColor("#55FFFFFF"), Color.TRANSPARENT, dpF(2f), 0)
            layoutParams = FrameLayout.LayoutParams(dp(36), dp(4), Gravity.CENTER)
        })
        deck.addView(handleWrap)

        val mixHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(2), dp(12), dp(8))
        }
        musicMixTitle = TextView(this).apply {
            text = getString(R.string.sec_up_next)
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        }
        mixHeader.addView(musicMixTitle)
        mixHeader.addView(
            makeIconButton(R.drawable.ic_playlist_add, getString(R.string.action_add_to_playlist), Color.WHITE, sizeDp = 36, padDp = 7) {
                NativeMediaPlayerEngine.snapshot.item?.let { showAddToPlaylistDialog(it) }
            }
        )
        deck.addView(mixHeader)

        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(dp(16), 0, dp(16), dp(8))
        }
        musicFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        rebuildQueueFilterChips()
        filterScroll.addView(musicFilterRow)
        deck.addView(filterScroll)

        return deck
    }

    private fun rebuildQueueFilterChips() {
        musicFilterRow.removeAllViews()
        val labels = listOf(
            getString(R.string.chip_all),
            getString(R.string.queue_filter_familiar),
            getString(R.string.queue_filter_popular),
            getString(R.string.queue_filter_discover)
        )
        labels.forEachIndexed { idx, lbl ->
            val sel = idx == activeQueueFilter
            val chip = TextView(this).apply {
                text = lbl
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", if (sel) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (sel) Color.BLACK else Color.WHITE)
                setPadding(dp(13), dp(6), dp(13), dp(6))
                background = UiDrawables.clickableCard(
                    if (sel) Color.WHITE else Color.parseColor("#24FFFFFF"),
                    Color.TRANSPARENT,
                    palette.ripple,
                    dpF(8f),
                    0
                )
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    activeQueueFilter = idx
                    rebuildQueueFilterChips()
                    if (idx > 0) NativeMediaPlayerEngine.toggleShuffle()
                }
            }
            musicFilterRow.addView(chip)
        }
    }

    /**
     * Authentic YouTube Video Details Card with Ambient Mode glow & REAL Circular Channel Logo (Screenshot 3!)
     */
    private fun buildVideoDetailsCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }

        videoTitleView = TextView(this).apply {
            textSize = 17.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        card.addView(videoTitleView)

        videoMetaView = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor("#B3FFFFFF"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(10))
            setOnClickListener { toggleInfoPanel("desc") }
        }
        card.addView(videoMetaView)

        // Single-Row Channel Logo + Subscribe + Like/Dislike + Share + More (exact Screenshot 3 layout!)
        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val (avBox, avImg, avFallback) = createCircularAvatar(36)
        (avBox.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(10)
        channelAvatarImg = avImg
        channelAvatarFallback = avFallback
        channelRow.addView(avBox)

        subscribeBtn = TextView(this).apply {
            text = getString(R.string.action_subscribe)
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener { toggleSubscribeChannel() }
        }
        updateSubscribeButton()
        channelRow.addView(subscribeBtn)

        channelRow.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, dp(1), 1f) })

        // Compact Like + Dislike buttons
        val likeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = UiDrawables.clickableCard(Color.TRANSPARENT, Color.TRANSPARENT, palette.ripple, dpF(10f), 0)
            setOnClickListener { toggleFavoriteCurrent() }
        }
        videoLikeIcon = ImageView(this).apply {
            setImageResource(R.drawable.ic_thumb_up)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        }
        videoLikeCount = TextView(this).apply {
            text = ""; textSize = 10.5f; setTextColor(Color.parseColor("#D4D4D8"))
        }
        likeBox.addView(videoLikeIcon)
        likeBox.addView(videoLikeCount)
        channelRow.addView(likeBox)

        val dislikeBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        dislikeBox.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_thumb_down)
            setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
        })
        videoDislikeCount = TextView(this).apply {
            text = ""; textSize = 10.5f; setTextColor(Color.parseColor("#D4D4D8"))
        }
        dislikeBox.addView(videoDislikeCount)
        channelRow.addView(dislikeBox)

        channelRow.addView(
            makeIconButton(R.drawable.ic_share, getString(R.string.quick_share_url), Color.WHITE, sizeDp = 36, padDp = 8) {
                shareCurrentItem()
            }
        )
        channelRow.addView(
            makeIconButton(R.drawable.ic_more, "More", Color.WHITE, sizeDp = 36, padDp = 8) {
                showMusicMoreMenu()
            }
        )
        card.addView(channelRow)

        // Compact Scrollable Utility Pills (Quality, Speed, EQ, CC, Comments, Description, Watch Later)
        val utilScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(4))
        }
        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        videoCommentsBtn = makeGlassPill(getString(R.string.sec_comments)) { toggleInfoPanel("comments") }
        utilRow.addView(videoCommentsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) })

        videoDescBtn = makeGlassPill(getString(R.string.sec_description)) { toggleInfoPanel("desc") }
        utilRow.addView(videoDescBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) })

        videoQualityPill = makeGlassPill("${getString(R.string.quality_label)}: Auto") { showQualityPicker() }
        utilRow.addView(videoQualityPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) })

        videoSpeedPill = makeGlassPill("1.0x") { showSpeedPicker() }
        utilRow.addView(videoSpeedPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) })

        videoEqPill = makeGlassPill("EQ") { showEqPicker() }
        utilRow.addView(videoEqPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) })

        utilRow.addView(
            makeGlassPill("CC") { showCaptionsPicker() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(8) }
        )
        utilRow.addView(
            makeGlassPill(getString(R.string.action_watch_later)) { saveCurrentToWatchLater() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
        )
        utilScroll.addView(utilRow)
        card.addView(utilScroll)

        return card
    }

    private fun makeGlassPill(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12.5f
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(Color.WHITE)
        setPadding(dp(13), dp(5), dp(13), dp(5))
        background = UiDrawables.clickableCard(Color.parseColor("#24FFFFFF"), Color.TRANSPARENT, palette.ripple, dpF(18f), 0)
        setOnClickListener { onClick() }
    }

    private fun applyMusicAmbientColor(ambient: Int) {
        currentAmbientColor = ambient
        val darkBottom = Color.rgb(
            (Color.red(ambient) * 0.55f).toInt().coerceAtLeast(10),
            (Color.green(ambient) * 0.55f).toInt().coerceAtLeast(10),
            (Color.blue(ambient) * 0.55f).toInt().coerceAtLeast(12)
        )
        musicHeroFade.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.TRANSPARENT, (ambient and 0x00FFFFFF) or 0xAA000000.toInt(), ambient)
        )
        if (NativeMediaPlayerEngine.snapshot.isAudioOnly) {
            rootLayout.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ambient, darkBottom, Color.parseColor("#0D0C10"))
            )
        } else {
            videoDetailsCard.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ambient, Color.BLACK)
            )
        }
    }

    // ---- Vertical Video Smart Sizing & Orientation (NEVER forces landscape on 9:16!) ----

    private fun applyVideoStageHeight(fullscreen: Boolean) {
        if (fullscreen) {
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else if (isVerticalVideo) {
            val screenH = resources.displayMetrics.heightPixels
            val tallH = (screenH * 0.56f).toInt().coerceIn(dp(340), dp(520))
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tallH)
        } else {
            val screenW = resources.displayMetrics.widthPixels
            val h = (screenW * 9f / 16f).toInt().coerceIn(dp(205), dp(340))
            stageContainer.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h)
        }
    }

    private fun applyModeLayout(isSong: Boolean, fullscreen: Boolean) {
        appliedModeSong = isSong
        appliedModeFs = fullscreen
        if (fullscreen && !isSong) {
            videoTopBar.visibility = View.GONE
            detailsScroll.visibility = View.GONE
            stageContainer.visibility = View.VISIBLE
            applyVideoStageHeight(true)
            return
        }

        detailsScroll.visibility = View.VISIBLE

        if (isSong) {
            videoTopBar.visibility = View.GONE
            stageContainer.visibility = View.GONE
            musicDeck.visibility = View.VISIBLE
            videoDetailsCard.visibility = View.GONE
            applyMusicAmbientColor(currentAmbientColor)
        } else {
            videoTopBar.visibility = View.VISIBLE
            stageContainer.visibility = View.VISIBLE
            applyVideoStageHeight(false)
            musicDeck.visibility = View.GONE
            videoDetailsCard.visibility = View.VISIBLE
            rootLayout.setBackgroundColor(Color.BLACK)
            NativeMediaPlayerEngine.attachSurface(surfaceView.holder)
        }
    }

    private fun toggleFullscreen(enter: Boolean) {
        isFullscreen = enter
        applyModeLayout(NativeMediaPlayerEngine.snapshot.isAudioOnly, enter)
        if (enter) {
            if (isVerticalVideo) {
                // Keep vertical 9:16 videos upright in portrait fullscreen!
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else if (prefs.autoLandscapeFullscreen) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        applyImmersiveBars(enter)
        fitSurfaceAspect(NativeMediaPlayerEngine.videoWidth, NativeMediaPlayerEngine.videoHeight)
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
        val vertical = videoH > videoW
        if (vertical != isVerticalVideo) {
            isVerticalVideo = vertical
            if (!isInPictureInPictureMode && !NativeMediaPlayerEngine.snapshot.isAudioOnly) {
                applyVideoStageHeight(isFullscreen)
            }
        }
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

    // ---- Snapshot & Live Captions Updates ----

    override fun onSnapshotChanged(snapshot: PlayerSnapshot) {
        val item = snapshot.item
        val cleanTitle = item?.title?.ifBlank { item.videoId } ?: getString(R.string.app_name)
        val cleanAuthor = item?.author.orEmpty()
        val isSong = snapshot.isAudioOnly

        if (cleanTitle != lastUiTitle) {
            lastUiTitle = cleanTitle
            videoTitleView.text = cleanTitle
            musicTitleView.text = cleanTitle
            musicMixTitle.text = if (cleanTitle.isNotBlank()) "$cleanTitle Mix" else getString(R.string.sec_up_next)
        }
        val metaLine = buildString {
            if (cleanAuthor.isNotBlank()) append(cleanAuthor)
            if (!item?.subtitle.isNullOrBlank()) {
                if (isNotEmpty()) append(" • ")
                append(item?.subtitle)
            }
            if (isNotEmpty()) append(" • ")
            append(getString(R.string.more_info))
        }
        if (metaLine != lastUiMeta) {
            lastUiMeta = metaLine
            videoMetaView.text = metaLine
            musicArtistView.text = cleanAuthor.ifBlank { item?.subtitle.orEmpty() }
        }

        if (snapshot.activeQuality != lastUiQuality) {
            lastUiQuality = snapshot.activeQuality
            qualityBadge.text = snapshot.activeQuality
            videoQualityPill.text = "${getString(R.string.quality_label)}: ${snapshot.activeQuality}"
        }

        if (snapshot.isPlaying != lastUiPlaying) {
            lastUiPlaying = snapshot.isPlaying
            val playIcon = if (snapshot.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
            videoPlayPauseBtn.setImageResource(playIcon)
            musicPlayPauseBtn.setImageResource(playIcon)
        }

        if (snapshot.isBuffering != lastUiBuffering) {
            lastUiBuffering = snapshot.isBuffering
            val bufVis = if (snapshot.isBuffering) View.VISIBLE else View.GONE
            videoBufferingBar.visibility = bufVis
            musicBufferingBar.visibility = bufVis
        }

        if (!isInPictureInPictureMode && (isSong != appliedModeSong || isFullscreen != appliedModeFs)) {
            applyModeLayout(isSong, isFullscreen)
        }

        // Load artwork + extract dynamic Ambient Mode / Music backdrop tint!
        if (item != null && item.thumbnailUrl.isNotBlank() && item.thumbnailUrl != lastLoadedArtUrl) {
            lastLoadedArtUrl = item.thumbnailUrl
            ImageLoader.loadIntoWithAmbient(musicArtworkCover, item.thumbnailUrl) { ambient ->
                applyMusicAmbientColor(ambient)
            }
        }

        if (snapshot.errorMessage != null) {
            val errMsg = "${snapshot.errorMessage}\n${getString(R.string.tap_to_retry)}"
            videoErrorText.text = errMsg
            videoErrorText.visibility = View.VISIBLE
            musicErrorText.text = errMsg
            musicErrorText.visibility = View.VISIBLE
        } else {
            if (videoErrorText.visibility != View.GONE) videoErrorText.visibility = View.GONE
            if (musicErrorText.visibility != View.GONE) musicErrorText.visibility = View.GONE
        }

        if (!isSeeking) {
            val dur = snapshot.durationMs
            val pos = snapshot.positionMs
            if (isSong) {
                musicElapsedLabel.text = formatMs(pos)
                musicDurationLabel.text = formatMs(dur)
            } else {
                videoTimeLabel.text = "${formatMs(pos)} / ${formatMs(dur)}"
            }
            val prog = if (dur > 0L) ((pos * 1000L) / dur).toInt().coerceIn(0, 1000) else 0
            if (isSong) {
                if (musicSeekBar.progress != prog) musicSeekBar.progress = prog
            } else {
                if (videoSeekBar.progress != prog) videoSeekBar.progress = prog
            }
        }

        // Sync live Closed Captions overlay
        if (captionsEnabled && !isSong && activeCaptionCues.isNotEmpty()) {
            val pos = snapshot.positionMs
            val cue = activeCaptionCues.firstOrNull { pos in it.startMs..it.endMs }
            if (cue != null) {
                if (captionOverlay.text != cue.text) captionOverlay.text = cue.text
                if (captionOverlay.visibility != View.VISIBLE) captionOverlay.visibility = View.VISIBLE
            } else if (captionOverlay.visibility != View.GONE) {
                captionOverlay.visibility = View.GONE
            }
        } else if (captionOverlay.visibility != View.GONE) {
            captionOverlay.visibility = View.GONE
        }

        updatePills(snapshot)

        if (item != null) {
            val fav = prefs.isFavorite(item.videoId)
            if (item.videoId != lastUiFavVideoId || fav != lastUiFavState) {
                lastUiFavVideoId = item.videoId
                lastUiFavState = fav
                updateFavoriteButtons(item.videoId)
            }
            if (item.videoId != lastMetaVideoId) {
                lastMetaVideoId = item.videoId
                isVerticalVideo = item.isShort
                isChannelSubscribed = false
                updateSubscribeButton()
                cachedCaptionTracks = emptyList()
                activeCaptionCues = emptyList()
                captionsEnabled = false
                btnCaptions.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
                if (activeInfoPanel.isNotEmpty()) {
                    activeInfoPanel = ""
                    infoPanelCard.visibility = View.GONE
                }

                // Bind channel avatar immediately if present, otherwise fetch from /next owner info
                val cIdx = kotlin.math.abs(cleanAuthor.hashCode()) % avatarColors.size
                bindCircularAvatar(channelAvatarImg, channelAvatarFallback, item.channelAvatarUrl, cleanAuthor, avatarColors[cIdx])
                if (item.channelAvatarUrl.isBlank()) {
                    val vid = item.videoId
                    ioExecutor.execute {
                        val (avUrl, _) = InnerTubeClient.fetchVideoOwnerInfo(prefs, vid)
                        if (avUrl.isNotBlank()) {
                            mainHandler.post {
                                if (NativeMediaPlayerEngine.snapshot.item?.videoId == vid) {
                                    bindCircularAvatar(channelAvatarImg, channelAvatarFallback, avUrl, cleanAuthor, avatarColors[cIdx])
                                }
                            }
                        }
                    }
                }

                // Return YouTube Dislike likes & dislikes counts
                musicLikeCount.text = "Beğen"
                musicDislikeCount.text = ""
                videoLikeCount.text = ""
                videoDislikeCount.text = ""
                if (prefs.returnDislikeEnabled) {
                    val vid = item.videoId
                    ioExecutor.execute {
                        val votes = DislikeClient.fetchVotes(vid)
                        mainHandler.post {
                            if (votes != null && NativeMediaPlayerEngine.snapshot.item?.videoId == vid) {
                                musicLikeCount.text = votes.likes.ifBlank { "Beğen" }
                                musicDislikeCount.text = votes.dislikes
                                videoLikeCount.text = votes.likes
                                videoDislikeCount.text = votes.dislikes
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Renders Up Next Queue:
     * - In Music mode: sleek 48dp square song rows matching Screenshot 1!
     * - In Video mode: full-bleed 16:9 video feed cards with real circular channel logos matching Screenshot 3!
     */
    override fun onQueueUpdated(queue: List<MediaItem>, currentIndex: Int) {
        queueContainer.removeAllViews()
        val isSong = NativeMediaPlayerEngine.snapshot.isAudioOnly

        if (isSong) {
            queue.forEachIndexed { idx, item ->
                val isCurrent = idx == currentIndex
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(8), dp(14), dp(8))
                    background = UiDrawables.clickableCard(
                        if (isCurrent) Color.parseColor("#1FFFFFFF") else Color.TRANSPARENT,
                        Color.TRANSPARENT, palette.ripple, dpF(8f), 0
                    )
                    setOnClickListener { NativeMediaPlayerEngine.playQueueIndex(idx) }
                }
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(Color.parseColor("#1E1E24"))
                    layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) }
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
                    textSize = 14.5f
                    typeface = Typeface.create("sans-serif-medium", if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(Color.WHITE)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(this).apply {
                    text = listOf(item.author, item.durationText).filter { it.isNotBlank() }.joinToString(" • ")
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#A1A1AA"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                row.addView(col)
                queueContainer.addView(row)
            }
        } else {
            // Full-bleed 16:9 YouTube Up Next Cards with REAL Circular Channel Logos (Screenshot 3!)
            val thumbH = (resources.displayMetrics.widthPixels * 9f / 16f).toInt().coerceIn(dp(190), dp(255))
            queue.forEachIndexed { idx, item ->
                if (idx == currentIndex) return@forEachIndexed
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(4), 0, dp(16))
                    setOnClickListener { NativeMediaPlayerEngine.playQueueIndex(idx) }
                }
                val thumbBox = FrameLayout(this).apply {
                    setBackgroundColor(Color.parseColor("#18181D"))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, thumbH)
                }
                val thumb = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                ImageLoader.loadInto(thumb, item.thumbnailUrl)
                thumbBox.addView(thumb)
                if (item.durationText.isNotBlank()) {
                    thumbBox.addView(TextView(this).apply {
                        text = item.durationText
                        textSize = 11.5f
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        setPadding(dp(6), dp(2), dp(6), dp(2))
                        background = UiDrawables.card(Color.parseColor("#CC000000"), Color.TRANSPARENT, dpF(4f), 0)
                        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
                            setMargins(0, 0, dp(8), dp(8))
                        }
                    })
                }
                card.addView(thumbBox)

                val info = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    setPadding(dp(12), dp(10), dp(12), 0)
                }
                val (avBox, avImg, avFb) = createCircularAvatar(34)
                (avBox.layoutParams as LinearLayout.LayoutParams).apply { marginEnd = dp(10); topMargin = dp(2) }
                val cIdx = kotlin.math.abs(item.author.hashCode()) % avatarColors.size
                bindCircularAvatar(avImg, avFb, item.channelAvatarUrl, item.author, avatarColors[cIdx])
                info.addView(avBox)

                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = item.title
                    textSize = 14.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(Color.WHITE)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                col.addView(TextView(this).apply {
                    text = listOf(item.author, item.subtitle).filter { it.isNotBlank() }.joinToString(" • ")
                    textSize = 12f
                    setTextColor(Color.parseColor("#A1A1AA"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })
                info.addView(col)
                card.addView(info)
                queueContainer.addView(card)
            }
        }
    }

    // ---- Actions & Pickers ----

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
        val snap = NativeMediaPlayerEngine.snapshot
        val item = snap.item ?: return
        val added = prefs.toggleFavorite(item)
        updateFavoriteButtons(item.videoId)
        if (prefs.getAccountProfile().signedIn) {
            ioExecutor.execute { InnerTubeClient.setVideoLike(prefs, item.videoId, added, item.isMusic || snap.isAudioOnly) }
        }
        Toast.makeText(this, if (added) R.string.toast_fav_added else R.string.toast_fav_removed, Toast.LENGTH_SHORT).show()
    }

    private fun toggleSubscribeChannel() {
        val chId = NativeMediaPlayerEngine.resolvedStreams?.channelId.orEmpty()
        if (!prefs.getAccountProfile().signedIn) {
            Toast.makeText(this, R.string.toast_signin_required, Toast.LENGTH_SHORT).show()
            return
        }
        if (chId.isBlank()) return
        val nextSub = !isChannelSubscribed
        isChannelSubscribed = nextSub
        updateSubscribeButton()
        ioExecutor.execute {
            val ok = InnerTubeClient.setChannelSubscription(prefs, chId, nextSub)
            mainHandler.post {
                if (!ok) {
                    isChannelSubscribed = !nextSub
                    updateSubscribeButton()
                } else {
                    showToastPill(getString(if (nextSub) R.string.action_subscribed else R.string.action_subscribe))
                }
            }
        }
    }

    private fun updateSubscribeButton() {
        if (!::subscribeBtn.isInitialized) return
        subscribeBtn.text = getString(if (isChannelSubscribed) R.string.action_subscribed else R.string.action_subscribe)
        if (isChannelSubscribed) {
            subscribeBtn.setTextColor(Color.WHITE)
            subscribeBtn.background = UiDrawables.clickableCard(Color.parseColor("#26FFFFFF"), Color.TRANSPARENT, palette.ripple, dpF(18f), 0)
        } else {
            subscribeBtn.setTextColor(Color.BLACK)
            subscribeBtn.background = UiDrawables.clickableCard(Color.WHITE, Color.TRANSPARENT, palette.ripple, dpF(18f), 0)
        }
    }

    private fun saveCurrentToWatchLater() {
        val item = NativeMediaPlayerEngine.snapshot.item ?: return
        if (!prefs.getAccountProfile().signedIn) {
            Toast.makeText(this, R.string.toast_signin_required, Toast.LENGTH_SHORT).show()
            return
        }
        ioExecutor.execute {
            val ok = InnerTubeClient.addToWatchLater(prefs, item.videoId)
            mainHandler.post {
                Toast.makeText(this, if (ok) R.string.toast_added_watch_later else R.string.empty_feed, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun shareCurrentItem() {
        val item = NativeMediaPlayerEngine.snapshot.item ?: return
        val prefix = if (item.isMusic) "https://music.youtube.com/watch?v=" else "https://youtu.be/"
        try {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "$prefix${item.videoId}"), getString(R.string.quick_share_url)))
        } catch (_: Throwable) {
        }
    }

    private fun showMusicMoreMenu() {
        val options = arrayOf(
            "${getString(R.string.quality_label)}: ${NativeMediaPlayerEngine.snapshot.activeQuality}",
            "${getString(R.string.quick_speed)}: ${NativeMediaPlayerEngine.snapshot.playbackSpeed}x",
            "${getString(R.string.pref_equalizer)}: ${prefs.eqPreset.uppercase(Locale.US)}",
            getString(R.string.quick_sleep_timer),
            getString(R.string.action_watch_later),
            getString(R.string.action_add_to_playlist),
            getString(R.string.quick_share_url)
        )
        AlertDialog.Builder(this)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showQualityPicker()
                    1 -> showSpeedPicker()
                    2 -> showEqPicker()
                    3 -> showSleepPicker()
                    4 -> saveCurrentToWatchLater()
                    5 -> NativeMediaPlayerEngine.snapshot.item?.let { showAddToPlaylistDialog(it) }
                    6 -> shareCurrentItem()
                }
            }
            .show()
    }

    private fun showCaptionsPicker() {
        val item = NativeMediaPlayerEngine.snapshot.item ?: return
        if (cachedCaptionTracks.isNotEmpty()) {
            presentCaptionsDialog(cachedCaptionTracks)
            return
        }
        Toast.makeText(this, R.string.loading_text, Toast.LENGTH_SHORT).show()
        val vid = item.videoId
        ioExecutor.execute {
            val tracks = InnerTubeClient.fetchCaptionTracks(vid)
            mainHandler.post {
                if (NativeMediaPlayerEngine.snapshot.item?.videoId != vid) return@post
                cachedCaptionTracks = tracks
                if (tracks.isEmpty()) {
                    Toast.makeText(this, R.string.captions_none, Toast.LENGTH_SHORT).show()
                } else {
                    presentCaptionsDialog(tracks)
                }
            }
        }
    }

    private fun presentCaptionsDialog(tracks: List<CaptionTrack>) {
        val labels = ArrayList<String>()
        labels.add(getString(R.string.captions_off))
        tracks.forEach { labels.add("${it.label} (${it.languageCode})") }
        AlertDialog.Builder(this)
            .setTitle(R.string.captions_label)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == 0) {
                    captionsEnabled = false
                    activeCaptionCues = emptyList()
                    captionOverlay.visibility = View.GONE
                    btnCaptions.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)
                } else {
                    val track = tracks[which - 1]
                    Toast.makeText(this, R.string.loading_text, Toast.LENGTH_SHORT).show()
                    ioExecutor.execute {
                        val cues = InnerTubeClient.fetchCaptionCues(track.baseUrl)
                        mainHandler.post {
                            activeCaptionCues = cues
                            captionsEnabled = cues.isNotEmpty()
                            btnCaptions.setColorFilter(
                                if (captionsEnabled) palette.accentYoutube else Color.WHITE,
                                PorterDuff.Mode.SRC_IN
                            )
                            showToastPill("CC: ${track.label}")
                        }
                    }
                }
            }
            .show()
    }

    private fun toggleInfoPanel(panel: String) {
        if (activeInfoPanel == panel) {
            activeInfoPanel = ""
            infoPanelCard.visibility = View.GONE
            return
        }
        activeInfoPanel = panel
        infoPanelCard.removeAllViews()
        infoPanelCard.visibility = View.VISIBLE

        val item = NativeMediaPlayerEngine.snapshot.item ?: return
        when (panel) {
            "desc" -> {
                val desc = NativeMediaPlayerEngine.resolvedStreams?.description.orEmpty().trim()
                infoPanelCard.addView(TextView(this).apply {
                    text = desc.ifBlank { getString(R.string.empty_feed) }
                    textSize = 13.5f
                    setTextColor(Color.WHITE)
                    setTextIsSelectable(true)
                })
            }
            "lyrics" -> {
                if (cachedLyricsVideoId == item.videoId) {
                    renderLyricsText(cachedLyricsText)
                } else {
                    infoPanelCard.addView(makePanelHint(getString(R.string.loading_text)))
                    val vid = item.videoId
                    ioExecutor.execute {
                        val lyrics = InnerTubeClient.fetchMusicLyrics(prefs, vid)
                        mainHandler.post {
                            cachedLyricsVideoId = vid
                            cachedLyricsText = lyrics
                            if (activeInfoPanel == "lyrics" && NativeMediaPlayerEngine.snapshot.item?.videoId == vid) {
                                renderLyricsText(lyrics)
                            }
                        }
                    }
                }
            }
            "comments" -> {
                if (cachedCommentsVideoId == item.videoId) {
                    renderCommentsList(cachedComments)
                } else {
                    infoPanelCard.addView(makePanelHint(getString(R.string.loading_text)))
                    val vid = item.videoId
                    ioExecutor.execute {
                        val list = InnerTubeClient.fetchVideoComments(prefs, vid)
                        mainHandler.post {
                            cachedCommentsVideoId = vid
                            cachedComments = list
                            if (activeInfoPanel == "comments" && NativeMediaPlayerEngine.snapshot.item?.videoId == vid) {
                                renderCommentsList(list)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun renderLyricsText(text: String) {
        infoPanelCard.removeAllViews()
        infoPanelCard.addView(TextView(this).apply {
            this.text = text.ifBlank { getString(R.string.lyrics_unavailable) }
            textSize = 15f
            setLineSpacing(dpF(5f), 1.0f)
            setTextColor(if (text.isBlank()) Color.parseColor("#A1A1AA") else Color.WHITE)
            setTextIsSelectable(true)
        })
    }

    private fun renderCommentsList(comments: List<CommentItem>) {
        infoPanelCard.removeAllViews()
        if (comments.isEmpty()) {
            infoPanelCard.addView(makePanelHint(getString(R.string.comments_empty)))
            return
        }
        for (c in comments) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(10))
            }
            val meta = listOf(c.author, c.publishedTime, if (c.likes.isNotBlank()) "👍 ${c.likes}" else "")
                .filter { it.isNotBlank() }.joinToString(" • ")
            box.addView(TextView(this).apply {
                text = meta; textSize = 12f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(Color.parseColor("#A1A1AA"))
            })
            box.addView(TextView(this).apply {
                text = c.text; textSize = 13.5f; setTextColor(Color.WHITE)
                setPadding(0, dp(3), 0, 0)
            })
            infoPanelCard.addView(box)
            infoPanelCard.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                setBackgroundColor(Color.parseColor("#22FFFFFF"))
            })
        }
    }

    private fun makePanelHint(msg: String): TextView = TextView(this).apply {
        text = msg; textSize = 13.5f; setTextColor(Color.parseColor("#A1A1AA"))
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
        val tint = if (fav) palette.accentYoutube else Color.WHITE
        videoLikeIcon.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
        musicLikeIcon.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
    }

    private fun updatePills(snap: PlayerSnapshot) {
        videoSpeedPill.text = if (snap.playbackSpeed == snap.playbackSpeed.toInt().toFloat()) "${snap.playbackSpeed.toInt()}.0x" else "${snap.playbackSpeed}x"
        val eqActive = prefs.eqPreset != AudioFxController.PRESET_FLAT
        videoEqPill.text = if (eqActive) "EQ • ${prefs.eqPreset.uppercase(Locale.US)}" else "EQ"
        videoEqPill.setTextColor(if (eqActive) palette.accentMusic else Color.WHITE)
        musicLoopBtn.setColorFilter(if (snap.isLooping) palette.accentShield else Color.WHITE, PorterDuff.Mode.SRC_IN)
        musicShuffleBtn.setColorFilter(if (snap.isShuffled) palette.accentShield else Color.WHITE, PorterDuff.Mode.SRC_IN)
    }

    private fun showEqPicker() {
        val codes = arrayOf(
            AudioFxController.PRESET_FLAT, AudioFxController.PRESET_BASS, AudioFxController.PRESET_POP,
            AudioFxController.PRESET_ROCK, AudioFxController.PRESET_VOCAL, AudioFxController.PRESET_NIGHT
        )
        val labels = arrayOf(
            getString(R.string.eq_flat), getString(R.string.eq_bass), getString(R.string.eq_pop),
            getString(R.string.eq_rock), getString(R.string.eq_vocal), getString(R.string.eq_night)
        )
        val idx = codes.indexOf(prefs.eqPreset).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_equalizer)
            .setSingleChoiceItems(labels, idx) { dlg, which ->
                NativeMediaPlayerEngine.setEqPreset(codes[which])
                updatePills(NativeMediaPlayerEngine.snapshot)
                showToastPill("EQ: ${labels[which]}")
                dlg.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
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
                    labels.add(f.qualityLabel); keys.add(f.qualityLabel)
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
            val aspect = if (isVerticalVideo) Rational(9, 16) else Rational(16, 9)
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(aspect).setActions(actions).build())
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
