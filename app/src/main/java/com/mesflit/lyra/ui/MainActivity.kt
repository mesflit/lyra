package com.mesflit.lyra.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.engine.AdBlockEngine
import com.mesflit.lyra.engine.BlockVerdict
import com.mesflit.lyra.engine.CookiePrivacyManager
import com.mesflit.lyra.engine.DislikeClient
import com.mesflit.lyra.engine.ScriptInjector
import com.mesflit.lyra.engine.SponsorBlockClient
import com.mesflit.lyra.engine.UserAgentProvider
import com.mesflit.lyra.media.MediaPlaybackController
import com.mesflit.lyra.media.MediaState
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : BaseActivity(), MediaPlaybackController.CommandListener {

    private lateinit var rootLayout: LinearLayout
    private lateinit var webContainer: FrameLayout
    private lateinit var fullscreenContainer: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var bottomBar: LinearLayout
    private lateinit var toastPill: TextView

    private lateinit var btnTabYoutube: LinearLayout
    private lateinit var btnTabMusic: LinearLayout
    private lateinit var ytTabIcon: ImageView
    private lateinit var ytTabLabel: TextView
    private lateinit var musicTabIcon: ImageView
    private lateinit var musicTabLabel: TextView
    private lateinit var btnAudioOnly: ImageButton
    private lateinit var btnTools: ImageButton

    private var youtubeWebView: LyraWebView? = null
    private var musicWebView: LyraWebView? = null
    private var currentMode: String = PrefsStore.MODE_YOUTUBE

    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var savedOrientation: Int = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    private val bgExecutor = Executors.newFixedThreadPool(2)
    private var lastAppliedTheme: String = ""
    private var lastAppliedLanguage: String = ""
    private var lastMusicDesktop: Boolean = true
    private var notifPermissionRequested = false
    private var pipReceiverRegistered = false

    private val hideToastRunnable = Runnable {
        toastPill.animate().alpha(0f).setDuration(220).withEndAction {
            toastPill.visibility = View.GONE
        }.start()
    }

    private val pipActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_PIP_TOGGLE -> MediaPlaybackController.dispatchCommand("toggle")
                ACTION_PIP_NEXT -> MediaPlaybackController.dispatchCommand("next")
                ACTION_PIP_PREV -> MediaPlaybackController.dispatchCommand("prev")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastAppliedTheme = prefs.themeMode
        lastAppliedLanguage = prefs.languageCode
        lastMusicDesktop = prefs.musicDesktopLayout

        CookiePrivacyManager.applyEssentialConsentCookie(prefs.cookieConsentBlockEnabled)
        MediaPlaybackController.attach(this, this)
        registerPipReceiver()

        buildLayout()
        applySystemBarStyle(palette.isDark)

        val routed = resolveIntentTarget(intent)
        if (routed != null) {
            switchMode(routed.first, routed.second)
        } else {
            switchMode(prefs.lastMode, null)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val routed = resolveIntentTarget(intent)
        if (routed != null) {
            switchMode(routed.first, routed.second)
        }
    }

    override fun onResume() {
        super.onResume()
        if (prefs.themeMode != lastAppliedTheme || prefs.languageCode != lastAppliedLanguage) {
            recreate()
            return
        }

        youtubeWebView?.keepAliveInBackground = prefs.backgroundPlayEnabled
        musicWebView?.keepAliveInBackground = prefs.backgroundPlayEnabled

        if (prefs.musicDesktopLayout != lastMusicDesktop) {
            lastMusicDesktop = prefs.musicDesktopLayout
            musicWebView?.let { wv ->
                wv.settings.userAgentString = if (prefs.musicDesktopLayout) {
                    UserAgentProvider.desktopChromeUserAgent(this)
                } else {
                    UserAgentProvider.mobileChromeUserAgent(this)
                }
                wv.reload()
            }
        }

        CookiePrivacyManager.applyEssentialConsentCookie(prefs.cookieConsentBlockEnabled)
        pushLiveConfigToWebViews()
        updateQuickButtonsVisual()

        // Handle sign-in request triggered from SettingsActivity
        if (pendingSignInRedirect) {
            pendingSignInRedirect = false
            openGoogleSignIn()
        }
        if (pendingReloadAfterCookieAction) {
            pendingReloadAfterCookieAction = false
            activeWebView()?.reload()
        }
    }

    override fun onPause() {
        CookiePrivacyManager.flushCookies()
        if (!prefs.backgroundPlayEnabled && !isInPictureInPictureMode) {
            youtubeWebView?.onPause()
            musicWebView?.onPause()
        }
        super.onPause()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (prefs.pipAutoEnterEnabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            currentMode == PrefsStore.MODE_YOUTUBE &&
            MediaPlaybackController.currentState.isPlaying &&
            !prefs.audioOnlyEnabled
        ) {
            enterPipModeSafe()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        bottomBar.visibility = if (isInPictureInPictureMode || customView != null) View.GONE else View.VISIBLE
        if (isInPictureInPictureMode) {
            toastPill.visibility = View.GONE
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (customView != null) {
            exitFullscreen()
            return
        }
        val wv = activeWebView()
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(hideToastRunnable)
        MediaPlaybackController.detach(this)
        if (pipReceiverRegistered) {
            try {
                unregisterReceiver(pipActionReceiver)
            } catch (_: Throwable) {
            }
            pipReceiverRegistered = false
        }
        if (isFinishing && !prefs.backgroundPlayEnabled) {
            MediaPlaybackController.stopAll(this)
        }
        bgExecutor.shutdownNow()
        destroyWebView(youtubeWebView)
        destroyWebView(musicWebView)
        super.onDestroy()
    }

    private fun destroyWebView(wv: WebView?) {
        if (wv == null) return
        try {
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.removeJavascriptInterface("LyraBridge")
            wv.stopLoading()
            wv.destroy()
        } catch (_: Throwable) {
        }
    }

    private fun buildLayout() {
        val outerFrame = FrameLayout(this).apply {
            setBackgroundColor(palette.bg)
        }

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
            max = 100
            visibility = View.GONE
            progressDrawable.setColorFilter(palette.accentYoutube, PorterDuff.Mode.SRC_IN)
        }
        rootLayout.addView(progressBar)

        webContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(palette.bg)
        }

        toastPill = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = UiDrawables.card(
                bgColor = palette.surfaceElevated,
                borderColor = palette.accentShield,
                radiusPx = dpF(20f),
                strokePx = dp(1)
            )
            visibility = View.GONE
            elevation = dpF(6f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = dp(14)
            }
        }

        val contentStack = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(
                webContainer,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            addView(toastPill)
        }
        rootLayout.addView(contentStack)

        // Hairline divider
        rootLayout.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(palette.border)
        })

        // Compact native bottom switcher & quick-tools bar
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52))
        }

        val ytPair = createModeTab(R.drawable.ic_youtube, getString(R.string.mode_youtube)) {
            switchMode(PrefsStore.MODE_YOUTUBE, null)
        }
        btnTabYoutube = ytPair.first
        ytTabIcon = ytPair.second
        ytTabLabel = ytPair.third

        val musicPair = createModeTab(R.drawable.ic_music, getString(R.string.mode_music)) {
            switchMode(PrefsStore.MODE_MUSIC, null)
        }
        btnTabMusic = musicPair.first
        musicTabIcon = musicPair.second
        musicTabLabel = musicPair.third

        bottomBar.addView(btnTabYoutube, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginEnd = dp(4)
        })
        bottomBar.addView(btnTabMusic, LinearLayout.LayoutParams(0, dp(40), 1f).apply {
            marginEnd = dp(6)
        })

        btnAudioOnly = makeIconButton(
            iconRes = R.drawable.ic_headphones,
            contentDesc = getString(R.string.cd_audio_only),
            tintColor = palette.textSecondary,
            sizeDp = 40,
            padDp = 9
        ) {
            prefs.audioOnlyEnabled = !prefs.audioOnlyEnabled
            updateQuickButtonsVisual()
            pushLiveConfigToWebViews()
            showPillToast(
                getString(
                    if (prefs.audioOnlyEnabled) R.string.toast_audio_only_on
                    else R.string.toast_audio_only_off
                )
            )
        }
        bottomBar.addView(btnAudioOnly)

        btnTools = makeIconButton(
            iconRes = R.drawable.ic_tune,
            contentDesc = getString(R.string.cd_quick_tools),
            tintColor = palette.textSecondary,
            sizeDp = 40,
            padDp = 9
        ) {
            showQuickControlsDialog()
        }
        bottomBar.addView(btnTools)

        val btnSettings = makeIconButton(
            iconRes = R.drawable.ic_settings,
            contentDesc = getString(R.string.cd_settings),
            tintColor = palette.textSecondary,
            sizeDp = 40,
            padDp = 9
        ) {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        bottomBar.addView(btnSettings)

        rootLayout.addView(bottomBar)
        applyRootInsetsPadding(rootLayout, applyTop = true, applyBottom = true)

        fullscreenContainer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        outerFrame.addView(rootLayout)
        outerFrame.addView(fullscreenContainer)
        setContentView(outerFrame)
        updateQuickButtonsVisual()
    }

    private fun createModeTab(
        iconRes: Int,
        labelText: String,
        onClick: () -> Unit
    ): Triple<LinearLayout, ImageView, TextView> {
        val icon = ImageView(this).apply {
            setImageResource(iconRes)
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                marginEnd = dp(6)
            }
        }
        val label = TextView(this).apply {
            text = labelText
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            isFocusable = true
            isClickable = true
            addView(icon)
            addView(label)
            setOnClickListener { onClick() }
        }
        return Triple(pill, icon, label)
    }

    private fun updateModeTabsVisual() {
        val ytActive = currentMode == PrefsStore.MODE_YOUTUBE
        val ytAccent = palette.accentYoutube
        val musicAccent = palette.accentMusic

        btnTabYoutube.background = UiDrawables.clickableCard(
            bgColor = if (ytActive) withAlpha(ytAccent, 0x26) else Color.TRANSPARENT,
            borderColor = if (ytActive) withAlpha(ytAccent, 0x80) else Color.TRANSPARENT,
            rippleColor = palette.ripple,
            radiusPx = dpF(12f),
            strokePx = if (ytActive) dp(1) else 0
        )
        ytTabIcon.setColorFilter(if (ytActive) ytAccent else palette.textSecondary, PorterDuff.Mode.SRC_IN)
        ytTabLabel.setTextColor(if (ytActive) palette.textPrimary else palette.textSecondary)

        btnTabMusic.background = UiDrawables.clickableCard(
            bgColor = if (!ytActive) withAlpha(musicAccent, 0x26) else Color.TRANSPARENT,
            borderColor = if (!ytActive) withAlpha(musicAccent, 0x80) else Color.TRANSPARENT,
            rippleColor = palette.ripple,
            radiusPx = dpF(12f),
            strokePx = if (!ytActive) dp(1) else 0
        )
        musicTabIcon.setColorFilter(if (!ytActive) musicAccent else palette.textSecondary, PorterDuff.Mode.SRC_IN)
        musicTabLabel.setTextColor(if (!ytActive) palette.textPrimary else palette.textSecondary)

        progressBar.progressDrawable.setColorFilter(
            if (ytActive) ytAccent else musicAccent,
            PorterDuff.Mode.SRC_IN
        )
    }

    private fun updateQuickButtonsVisual() {
        val audioActive = prefs.audioOnlyEnabled
        btnAudioOnly.setColorFilter(
            if (audioActive) palette.accentShield else palette.textSecondary,
            PorterDuff.Mode.SRC_IN
        )
        val timerActive = MediaPlaybackController.getSleepTimerRemainingMinutes() != 0
        btnTools.setColorFilter(
            if (timerActive || prefs.loopPlaybackEnabled || prefs.defaultPlaybackSpeed != 1.0f) {
                palette.accentMusic
            } else {
                palette.textSecondary
            },
            PorterDuff.Mode.SRC_IN
        )
    }

    private fun switchMode(targetMode: String, explicitUrl: String?) {
        val isMusic = targetMode == PrefsStore.MODE_MUSIC
        val previous = activeWebView()

        // Pause inactive tab when switching modes so audio streams never overlap
        if (targetMode != currentMode && previous != null) {
            previous.evaluateJavascript("if(window.__lyraControl){window.__lyraControl('pause');}", null)
        }

        currentMode = targetMode
        prefs.lastMode = targetMode
        updateModeTabsVisual()

        val targetWebView = if (isMusic) {
            ensureMusicWebView()
        } else {
            ensureYoutubeWebView()
        }

        youtubeWebView?.visibility = if (!isMusic) View.VISIBLE else View.GONE
        musicWebView?.visibility = if (isMusic) View.VISIBLE else View.GONE

        if (!explicitUrl.isNullOrBlank()) {
            targetWebView.loadUrl(explicitUrl)
        } else if (targetWebView.url.isNullOrBlank()) {
            targetWebView.loadUrl(if (isMusic) URL_MUSIC else URL_YOUTUBE)
        } else if (targetMode == currentMode) {
            // Tapping active tab when already visible stays on current page
        }
    }

    private fun activeWebView(): LyraWebView? {
        return if (currentMode == PrefsStore.MODE_MUSIC) musicWebView else youtubeWebView
    }

    private fun ensureYoutubeWebView(): LyraWebView {
        youtubeWebView?.let { return it }
        val wv = createConfiguredWebView(isMusic = false)
        youtubeWebView = wv
        webContainer.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return wv
    }

    private fun ensureMusicWebView(): LyraWebView {
        musicWebView?.let { return it }
        val wv = createConfiguredWebView(isMusic = true)
        musicWebView = wv
        webContainer.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(isMusic: Boolean): LyraWebView {
        val wv = LyraWebView(this).apply {
            keepAliveInBackground = prefs.backgroundPlayEnabled
            setBackgroundColor(palette.bg)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = if (isMusic && prefs.musicDesktopLayout) {
                UserAgentProvider.desktopChromeUserAgent(this@MainActivity)
            } else {
                UserAgentProvider.mobileChromeUserAgent(this@MainActivity)
            }
        }

        wv.addJavascriptInterface(LyraJsBridge(isMusic), "LyraBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                return when (
                    AdBlockEngine.evaluate(
                        uri = uri,
                        adBlockEnabled = prefs.adBlockEnabled,
                        trackerBlockEnabled = prefs.trackerBlockEnabled
                    )
                ) {
                    BlockVerdict.BLOCK_AD -> {
                        prefs.incrementAdsBlocked(1L)
                        AdBlockEngine.emptyBlockedResponse(uri)
                    }
                    BlockVerdict.BLOCK_TRACKER -> {
                        prefs.incrementTrackersBlocked(1L)
                        AdBlockEngine.emptyBlockedResponse(uri)
                    }
                    BlockVerdict.ALLOW -> null
                }
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase() ?: return true

                // Block intent:// "Open in YouTube App" redirects
                if (scheme == "intent" || scheme == "vnd.youtube" || scheme == "vnd.youtube.music") {
                    return true
                }
                if (scheme != "https" && scheme != "http") {
                    return true
                }

                val urlStr = uri.toString()
                val host = uri.host?.lowercase() ?: return false

                // Keep YouTube, YouTube Music, and Google Auth flows inside Lyra
                if (host == "youtube.com" || host.endsWith(".youtube.com") ||
                    host == "youtu.be" ||
                    host == "accounts.google.com" ||
                    host == "myaccount.google.com" ||
                    host == "gds.google.com" ||
                    host == "consent.google.com" ||
                    host == "consent.youtube.com" ||
                    host == "accounts.youtube.com" ||
                    host.endsWith(".google.com") && urlStr.contains("signin", ignoreCase = true)
                ) {
                    // Convert youtu.be/ID into m.youtube.com/watch?v=ID cleanly
                    if (host == "youtu.be") {
                        val normalized = normalizeYouTubeUrl(urlStr)
                        view?.loadUrl(normalized)
                        return true
                    }
                    return false
                }

                // Open external third-party links in system browser safely
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Throwable) {
                }
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (view != null && url != null && !CookiePrivacyManager.isGoogleAuthUrl(url)) {
                    injectScripts(view, isMusic)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (view != null && url != null && !CookiePrivacyManager.isGoogleAuthUrl(url)) {
                    injectScripts(view, isMusic)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                CookiePrivacyManager.flushCookies()
                if (view != null && url != null && !CookiePrivacyManager.isGoogleAuthUrl(url)) {
                    injectScripts(view, isMusic)
                }
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (view !== activeWebView()) return
                if (newProgress in 1..99) {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                } else {
                    progressBar.visibility = View.GONE
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val tempWebView = WebView(this@MainActivity).apply {
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            popupView: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val targetUrl = request?.url?.toString()
                            if (!targetUrl.isNullOrBlank()) {
                                view?.loadUrl(targetUrl)
                            }
                            popupView?.destroy()
                            return true
                        }
                    }
                }
                transport.webView = tempWebView
                resultMsg.sendToTarget()
                return true
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (view == null) {
                    callback?.onCustomViewHidden()
                    return
                }
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                savedOrientation = requestedOrientation

                fullscreenContainer.removeAllViews()
                fullscreenContainer.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenContainer.visibility = View.VISIBLE
                bottomBar.visibility = View.GONE

                if (prefs.autoLandscapeFullscreen) {
                    requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
                setImmersiveSystemBars(true)
            }

            override fun onHideCustomView() {
                exitFullscreen()
            }
        }

        return wv
    }

    private fun injectScripts(webView: WebView, isMusic: Boolean) {
        val script = ScriptInjector.buildBootstrapScript(prefs, isMusic, palette.isDark)
        webView.evaluateJavascript(script, null)
    }

    private fun pushLiveConfigToWebViews() {
        youtubeWebView?.evaluateJavascript(
            ScriptInjector.buildUpdateConfigCall(prefs, isMusic = false, isDarkTheme = palette.isDark),
            null
        )
        musicWebView?.evaluateJavascript(
            ScriptInjector.buildUpdateConfigCall(prefs, isMusic = true, isDarkTheme = palette.isDark),
            null
        )
    }

    private fun exitFullscreen() {
        val view = customView ?: return
        fullscreenContainer.removeView(view)
        fullscreenContainer.visibility = View.GONE
        customView = null
        try {
            customViewCallback?.onCustomViewHidden()
        } catch (_: Throwable) {
        }
        customViewCallback = null
        bottomBar.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        requestedOrientation = savedOrientation
        setImmersiveSystemBars(false)
    }

    private fun setImmersiveSystemBars(immersive: Boolean) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ctrl = window.insetsController ?: return
                if (immersive) {
                    ctrl.hide(WindowInsets.Type.systemBars())
                    ctrl.systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                } else {
                    ctrl.show(WindowInsets.Type.systemBars())
                }
            } else {
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = if (immersive) {
                    View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                } else {
                    View.SYSTEM_UI_FLAG_VISIBLE
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun showQuickControlsDialog() {
        val speedLabels = arrayOf("0.5x", "0.75x", "1.0x", "1.25x", "1.5x", "1.75x", "2.0x", "2.5x", "3.0x")
        val speedValues = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
        val signedIn = CookiePrivacyManager.isSignedInToGoogle()
        val sleepRem = MediaPlaybackController.getSleepTimerRemainingMinutes()
        val sleepDesc = when {
            sleepRem == -1 -> getString(R.string.sleep_end_of_track)
            sleepRem > 0 -> getString(R.string.sleep_minutes_left, sleepRem)
            else -> getString(R.string.state_off)
        }

        val items = mutableListOf(
            "${getString(R.string.quick_speed)}: ${formatSpeed(prefs.defaultPlaybackSpeed)}",
            "${getString(R.string.quick_loop)}: ${getString(if (prefs.loopPlaybackEnabled) R.string.state_on else R.string.state_off)}",
            "${getString(R.string.quick_sleep_timer)}: $sleepDesc",
            getString(R.string.quick_pip),
            if (signedIn) getString(R.string.account_switch_or_manage) else getString(R.string.account_sign_in_google),
            getString(R.string.quick_share_url),
            getString(R.string.quick_reload)
        )

        val shieldSummary = getString(
            R.string.shield_summary_line,
            prefs.adsBlockedCount,
            prefs.trackersBlockedCount,
            prefs.sponsorsSkippedCount
        )

        AlertDialog.Builder(this)
            .setTitle("${getString(R.string.quick_controls_title)}\n$shieldSummary")
            .setItems(items.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        val currentIdx = speedValues.indexOfFirst {
                            kotlin.math.abs(it - prefs.defaultPlaybackSpeed) < 0.05f
                        }.coerceAtLeast(2)
                        AlertDialog.Builder(this)
                            .setTitle(R.string.quick_speed)
                            .setSingleChoiceItems(speedLabels, currentIdx) { dlg, idx ->
                                prefs.defaultPlaybackSpeed = speedValues[idx]
                                pushLiveConfigToWebViews()
                                updateQuickButtonsVisual()
                                showPillToast("${getString(R.string.quick_speed)}: ${speedLabels[idx]}")
                                dlg.dismiss()
                            }
                            .show()
                    }
                    1 -> {
                        prefs.loopPlaybackEnabled = !prefs.loopPlaybackEnabled
                        pushLiveConfigToWebViews()
                        updateQuickButtonsVisual()
                        showPillToast(
                            "${getString(R.string.quick_loop)}: " +
                                getString(if (prefs.loopPlaybackEnabled) R.string.state_on else R.string.state_off)
                        )
                    }
                    2 -> showSleepTimerDialog()
                    3 -> enterPipModeSafe()
                    4 -> openGoogleSignIn()
                    5 -> shareCurrentUrl()
                    6 -> activeWebView()?.reload()
                }
            }
            .setNegativeButton(R.string.action_close, null)
            .show()
    }

    private fun showSleepTimerDialog() {
        val options = arrayOf(
            getString(R.string.state_off),
            "15 min",
            "30 min",
            "45 min",
            "60 min",
            getString(R.string.sleep_end_of_track)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.quick_sleep_timer)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> MediaPlaybackController.setSleepTimerMinutes(0)
                    1 -> MediaPlaybackController.setSleepTimerMinutes(15)
                    2 -> MediaPlaybackController.setSleepTimerMinutes(30)
                    3 -> MediaPlaybackController.setSleepTimerMinutes(45)
                    4 -> MediaPlaybackController.setSleepTimerMinutes(60)
                    5 -> MediaPlaybackController.setSleepTimerEndOfTrack()
                }
                updateQuickButtonsVisual()
                showPillToast("${getString(R.string.quick_sleep_timer)}: ${options[which]}")
            }
            .show()
    }

    private fun openGoogleSignIn() {
        val continueUrl = if (currentMode == PrefsStore.MODE_MUSIC) {
            "https%3A%2F%2Fmusic.youtube.com"
        } else {
            "https%3A%2F%2Fm.youtube.com"
        }
        val signInUrl = "https://accounts.google.com/ServiceLogin?service=youtube&continue=$continueUrl"
        activeWebView()?.loadUrl(signInUrl)
    }

    private fun shareCurrentUrl() {
        val url = activeWebView()?.url ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, getString(R.string.quick_share_url)))
        } catch (_: Throwable) {
        }
    }

    private fun enterPipModeSafe() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, R.string.pip_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val isPlaying = MediaPlaybackController.currentState.isPlaying
            val actions = listOf(
                buildPipAction(R.drawable.ic_prev, getString(R.string.cd_prev), ACTION_PIP_PREV, 201),
                buildPipAction(
                    if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    getString(if (isPlaying) R.string.cd_pause else R.string.cd_play),
                    ACTION_PIP_TOGGLE,
                    202
                ),
                buildPipAction(R.drawable.ic_next, getString(R.string.cd_next), ACTION_PIP_NEXT, 203)
            )
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(16, 9))
                .setActions(actions)
                .build()
            enterPictureInPictureMode(params)
        } catch (_: Throwable) {
        }
    }

    private fun buildPipAction(iconRes: Int, title: String, action: String, reqCode: Int): RemoteAction {
        val intent = Intent(action).setPackage(packageName)
        val pi = PendingIntent.getBroadcast(
            this,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return RemoteAction(Icon.createWithResource(this, iconRes), title, title, pi)
    }

    private fun registerPipReceiver() {
        if (pipReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_PIP_TOGGLE)
            addAction(ACTION_PIP_NEXT)
            addAction(ACTION_PIP_PREV)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(pipActionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(pipActionReceiver, filter)
            }
            pipReceiverRegistered = true
        } catch (_: Throwable) {
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (notifPermissionRequested || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPermissionRequested = true
            try {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 901)
            } catch (_: Throwable) {
            }
        }
    }

    private fun showPillToast(message: String) {
        mainHandler.post {
            mainHandler.removeCallbacks(hideToastRunnable)
            toastPill.text = message
            toastPill.alpha = 1f
            toastPill.visibility = View.VISIBLE
            mainHandler.postDelayed(hideToastRunnable, 2400L)
        }
    }

    override fun onMediaCommand(command: String) {
        val escaped = JSONObject.quote(command)
        activeWebView()?.evaluateJavascript(
            "if(window.__lyraControl){window.__lyraControl($escaped);}",
            null
        )
    }

    override fun onSleepTimerTick(remainingMinutes: Int) {
        mainHandler.post { updateQuickButtonsVisual() }
    }

    override fun onSleepTimerFinished() {
        showPillToast(getString(R.string.sleep_timer_finished))
    }

    private fun resolveIntentTarget(intent: Intent?): Pair<String, String?>? {
        if (intent == null) return null
        when (intent.action) {
            ACTION_OPEN_YOUTUBE -> return PrefsStore.MODE_YOUTUBE to URL_YOUTUBE
            ACTION_OPEN_MUSIC -> return PrefsStore.MODE_MUSIC to URL_MUSIC
            Intent.ACTION_VIEW -> {
                val raw = intent.dataString ?: return null
                return classifyAndNormalizeUrl(raw)
            }
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return null
                val match = Regex("""https?://\S+""").find(text)?.value ?: return null
                return classifyAndNormalizeUrl(match)
            }
        }
        return null
    }

    private fun classifyAndNormalizeUrl(rawUrl: String): Pair<String, String> {
        val lower = rawUrl.lowercase()
        return if (lower.contains("music.youtube.com")) {
            PrefsStore.MODE_MUSIC to rawUrl.replaceFirst("http://", "https://")
        } else {
            PrefsStore.MODE_YOUTUBE to normalizeYouTubeUrl(rawUrl)
        }
    }

    private fun normalizeYouTubeUrl(rawUrl: String): String {
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return URL_YOUTUBE
        val host = uri.host?.lowercase() ?: return URL_YOUTUBE
        if (host == "youtu.be") {
            val vid = uri.pathSegments.firstOrNull()?.takeIf { it.isNotBlank() } ?: return URL_YOUTUBE
            val t = uri.getQueryParameter("t")
            return if (t.isNullOrBlank()) {
                "https://m.youtube.com/watch?v=$vid"
            } else {
                "https://m.youtube.com/watch?v=$vid&t=$t"
            }
        }
        val secure = rawUrl.replaceFirst("http://", "https://")
        return secure.replace("://www.youtube.com", "://m.youtube.com")
            .replace("://youtube.com", "://m.youtube.com")
    }

    private fun formatSpeed(speed: Float): String {
        return if (speed == speed.toInt().toFloat()) "${speed.toInt()}.0x" else "${speed}x"
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)
    }

    inner class LyraJsBridge(private val isMusic: Boolean) {

        @JavascriptInterface
        fun onAdsPruned(count: Int) {
            if (count > 0) {
                prefs.incrementAdsBlocked(count.toLong())
            }
        }

        @JavascriptInterface
        fun onVideoChanged(videoId: String) {
            if (videoId.length < 8) return
            if (prefs.sponsorBlockEnabled) {
                val cats = prefs.activeSponsorCategories()
                if (cats.isNotEmpty()) {
                    bgExecutor.execute {
                        val json = SponsorBlockClient.fetchSegmentsJson(videoId, cats)
                        val qVid = JSONObject.quote(videoId)
                        val qJson = JSONObject.quote(json)
                        mainHandler.post {
                            val target = if (isMusic) musicWebView else youtubeWebView
                            target?.evaluateJavascript(
                                "if(window.__lyraApplySponsorSegments){window.__lyraApplySponsorSegments($qVid,$qJson);}",
                                null
                            )
                        }
                    }
                }
            }
            if (!isMusic && prefs.returnDislikeEnabled) {
                bgExecutor.execute {
                    val label = DislikeClient.fetchDislikeLabel(videoId) ?: return@execute
                    val qVid = JSONObject.quote(videoId)
                    val qLabel = JSONObject.quote(label)
                    mainHandler.post {
                        youtubeWebView?.evaluateJavascript(
                            "if(window.__lyraApplyDislike){window.__lyraApplyDislike($qVid,$qLabel);}",
                            null
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun onSponsorSkipped(category: String, savedSeconds: Int) {
            prefs.recordSponsorSkipped(savedSeconds)
            val catLabel = when (category) {
                "selfpromo" -> getString(R.string.sb_cat_selfpromo)
                "interaction" -> getString(R.string.sb_cat_interaction)
                "intro" -> getString(R.string.sb_cat_intro)
                "outro" -> getString(R.string.sb_cat_outro)
                "music_offtopic" -> getString(R.string.sb_cat_music_offtopic)
                else -> getString(R.string.sb_cat_sponsor)
            }
            showPillToast(getString(R.string.toast_sponsor_skipped, catLabel, savedSeconds))
        }

        @JavascriptInterface
        fun onMediaState(
            videoId: String,
            title: String,
            artist: String,
            artworkUrl: String,
            isPlaying: Boolean,
            positionMs: Long,
            durationMs: Long,
            musicMode: Boolean
        ) {
            if (isPlaying && prefs.backgroundPlayEnabled) {
                mainHandler.post { requestNotificationPermissionIfNeeded() }
            }
            val state = MediaState(
                videoId = videoId,
                title = title,
                artist = artist,
                artworkUrl = artworkUrl,
                isPlaying = isPlaying,
                positionMs = positionMs,
                durationMs = durationMs,
                isMusic = musicMode
            )
            MediaPlaybackController.updateState(this@MainActivity, state, prefs.backgroundPlayEnabled)
        }
    }

    companion object {
        const val URL_YOUTUBE = "https://m.youtube.com"
        const val URL_MUSIC = "https://music.youtube.com"
        const val ACTION_OPEN_YOUTUBE = "com.mesflit.lyra.ACTION_OPEN_YOUTUBE"
        const val ACTION_OPEN_MUSIC = "com.mesflit.lyra.ACTION_OPEN_MUSIC"
        private const val ACTION_PIP_TOGGLE = "com.mesflit.lyra.PIP_TOGGLE"
        private const val ACTION_PIP_NEXT = "com.mesflit.lyra.PIP_NEXT"
        private const val ACTION_PIP_PREV = "com.mesflit.lyra.PIP_PREV"

        @Volatile
        var pendingSignInRedirect: Boolean = false

        @Volatile
        var pendingReloadAfterCookieAction: Boolean = false
    }
}
