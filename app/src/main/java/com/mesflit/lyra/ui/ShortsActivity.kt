package com.mesflit.lyra.ui

import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.data.DislikeClient
import com.mesflit.lyra.model.PlayerSnapshot
import com.mesflit.lyra.player.NativeMediaPlayerEngine
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Full-screen vertical 9:16 YouTube Shorts player with swipe up/down navigation,
 * auto-looping, tap to pause/play, RYD likes/dislikes, favorite, and share.
 */
class ShortsActivity : BaseActivity(), SurfaceHolder.Callback, NativeMediaPlayerEngine.Listener {

    private lateinit var surfaceView: SurfaceView
    private lateinit var bufferingBar: ProgressBar
    private lateinit var titleText: TextView
    private lateinit var authorText: TextView
    private lateinit var votesBadge: TextView
    private lateinit var btnFav: ImageButton
    private lateinit var pauseHint: TextView

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private var lastVotesId = ""
    private var savedLoopPref = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NativeMediaPlayerEngine.init(this)
        savedLoopPref = prefs.loopPlaybackEnabled
        NativeMediaPlayerEngine.setLooping(true)
        applySystemBarStyle(true)
        buildUi()
        NativeMediaPlayerEngine.addListener(this)
    }

    override fun onDestroy() {
        NativeMediaPlayerEngine.setLooping(savedLoopPref)
        NativeMediaPlayerEngine.removeListener(this)
        NativeMediaPlayerEngine.detachSurface(surfaceView.holder)
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        surfaceView = SurfaceView(this).apply {
            holder.addCallback(this@ShortsActivity)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        root.addView(surfaceView)

        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                NativeMediaPlayerEngine.togglePlayPause()
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                val dy = (e2.y - (e1?.y ?: e2.y))
                if (abs(dy) > 90 && abs(velocityY) > 200) {
                    if (dy < 0) {
                        NativeMediaPlayerEngine.playNext()
                    } else {
                        NativeMediaPlayerEngine.playPrevious()
                    }
                    return true
                }
                return false
            }
        })
        root.setOnTouchListener { _, event ->
            detector.onTouchEvent(event)
            true
        }

        // Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        }
        topBar.addView(makeIconButton(R.drawable.ic_back, getString(R.string.cd_back), Color.WHITE, sizeDp = 42, padDp = 9) { finish() })
        topBar.addView(TextView(this).apply {
            text = getString(R.string.tab_shorts)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(6), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(TextView(this).apply {
            text = getString(R.string.shorts_open_full)
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = UiDrawables.clickableCard(Color.parseColor("#66000000"), Color.parseColor("#55FFFFFF"), palette.ripple, dpF(14f), dp(1))
            setOnClickListener {
                startActivity(Intent(this@ShortsActivity, PlayerActivity::class.java))
                finish()
            }
        })
        root.addView(topBar)

        bufferingBar = ProgressBar(this).apply {
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER)
        }
        root.addView(bufferingBar)

        pauseHint = TextView(this).apply {
            text = "❚❚"
            textSize = 36f
            setTextColor(Color.WHITE)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        }
        root.addView(pauseHint)

        // Bottom Gradient Scrim
        root.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#DD000000"))
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220), Gravity.BOTTOM)
        })

        // Right-side vertical Shorts action rail
        val rightRail = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(8), dp(12), dp(26))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        }
        votesBadge = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(8))
        }
        rightRail.addView(votesBadge)

        btnFav = makeIconButton(
            R.drawable.ic_favorite_border,
            getString(R.string.cd_favorite),
            Color.WHITE,
            bgColor = Color.parseColor("#66000000"),
            sizeDp = 46,
            padDp = 11
        ) {
            val item = NativeMediaPlayerEngine.snapshot.item ?: return@makeIconButton
            val added = prefs.toggleFavorite(item)
            updateFavIcon(item.videoId)
            if (prefs.getAccountProfile().signedIn) {
                ioExecutor.execute {
                    com.mesflit.lyra.data.InnerTubeClient.setVideoLike(prefs, item.videoId, added, isMusic = false)
                }
            }
            Toast.makeText(this, if (added) R.string.toast_fav_added else R.string.toast_fav_removed, Toast.LENGTH_SHORT).show()
        }
        rightRail.addView(btnFav, LinearLayout.LayoutParams(dp(46), dp(46)).apply { bottomMargin = dp(12) })

        rightRail.addView(
            makeIconButton(
                R.drawable.ic_share,
                getString(R.string.quick_share_url),
                Color.WHITE,
                bgColor = Color.parseColor("#66000000"),
                sizeDp = 46,
                padDp = 11
            ) {
                val item = NativeMediaPlayerEngine.snapshot.item ?: return@makeIconButton
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://youtube.com/shorts/${item.videoId}"), getString(R.string.quick_share_url)))
                } catch (_: Throwable) {
                }
            },
            LinearLayout.LayoutParams(dp(46), dp(46)).apply { bottomMargin = dp(12) }
        )

        rightRail.addView(
            makeIconButton(
                R.drawable.ic_prev,
                getString(R.string.cd_prev),
                Color.WHITE,
                bgColor = Color.parseColor("#66000000"),
                sizeDp = 42,
                padDp = 9
            ) { NativeMediaPlayerEngine.playPrevious() },
            LinearLayout.LayoutParams(dp(42), dp(42)).apply { bottomMargin = dp(8) }
        )
        rightRail.addView(
            makeIconButton(
                R.drawable.ic_next,
                getString(R.string.cd_next),
                Color.WHITE,
                bgColor = Color.parseColor("#66000000"),
                sizeDp = 42,
                padDp = 9
            ) { NativeMediaPlayerEngine.playNext() }
        )
        root.addView(rightRail)

        // Bottom-left metadata overlay
        val metaCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(78), dp(26))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        }
        authorText = TextView(this).apply {
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleText = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#F3F4F6"))
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, 0)
        }
        metaCol.addView(authorText)
        metaCol.addView(titleText)
        root.addView(metaCol)

        setContentView(root)
    }

    override fun surfaceCreated(holder: SurfaceHolder) = NativeMediaPlayerEngine.attachSurface(holder)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) =
        fitAspect(NativeMediaPlayerEngine.videoWidth, NativeMediaPlayerEngine.videoHeight)
    override fun surfaceDestroyed(holder: SurfaceHolder) = NativeMediaPlayerEngine.detachSurface(holder)
    override fun onVideoSizeChanged(width: Int, height: Int) = fitAspect(width, height)

    private fun fitAspect(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0) return
        surfaceView.post {
            val parent = surfaceView.parent as? View ?: return@post
            val pw = parent.width
            val ph = parent.height
            if (pw <= 0 || ph <= 0) return@post
            val vAspect = vw.toFloat() / vh.toFloat()
            val pAspect = pw.toFloat() / ph.toFloat()
            val tw: Int
            val th: Int
            if (vAspect > pAspect) {
                tw = pw; th = (pw / vAspect).toInt()
            } else {
                th = ph; tw = (ph * vAspect).toInt()
            }
            surfaceView.layoutParams = FrameLayout.LayoutParams(tw, th, Gravity.CENTER)
        }
    }

    override fun onSnapshotChanged(snapshot: PlayerSnapshot) {
        val item = snapshot.item ?: return
        authorText.text = item.author.ifBlank { "Shorts" }
        titleText.text = item.title
        bufferingBar.visibility = if (snapshot.isBuffering) View.VISIBLE else View.GONE
        pauseHint.visibility = if (!snapshot.isPlaying && !snapshot.isBuffering && snapshot.errorMessage == null) View.VISIBLE else View.GONE
        updateFavIcon(item.videoId)

        if (prefs.returnDislikeEnabled && item.videoId != lastVotesId) {
            lastVotesId = item.videoId
            votesBadge.text = ""
            ioExecutor.execute {
                val v = DislikeClient.fetchVotes(item.videoId)
                mainHandler.post {
                    if (v != null && NativeMediaPlayerEngine.snapshot.item?.videoId == item.videoId) {
                        votesBadge.text = buildString {
                            if (v.likes.isNotBlank()) append("👍 ").append(v.likes).append("\n")
                            append("👎 ").append(v.dislikes)
                        }
                    }
                }
            }
        }
    }

    private fun updateFavIcon(videoId: String) {
        val fav = prefs.isFavorite(videoId)
        btnFav.setImageResource(if (fav) R.drawable.ic_favorite else R.drawable.ic_favorite_border)
        btnFav.setColorFilter(if (fav) palette.accentYoutube else Color.WHITE, PorterDuff.Mode.SRC_IN)
    }
}
