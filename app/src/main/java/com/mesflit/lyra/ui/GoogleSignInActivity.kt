package com.mesflit.lyra.ui

import android.annotation.SuppressLint
import android.graphics.PorterDuff
import android.os.Bundle
import android.os.Message
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.auth.GoogleAuthManager
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ephemeral, one-shot Google Account sign-in screen.
 * Uses a temporary WebView strictly for Google OAuth sign-in, extracts & sanitizes ONLY the
 * essential SAPISIDHASH auth cookies (stripping all ad/analytics cookies), verifies the profile,
 * and IMMEDIATELY destroys the WebView + wipes all WebView cookies/storage so zero WebView
 * remains anywhere in Lyra's native UI.
 */
class GoogleSignInActivity : BaseActivity() {

    private var loginWebView: WebView? = null
    private lateinit var webHost: FrameLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusBanner: TextView

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val captureStarted = AtomicBoolean(false)
    private val versionTokenRegex = Regex("""Version/\d+\.\d+\s*""")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarStyle(palette.isDark)
        buildUi()
        startCleanLoginSession()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        root.addView(makeSimpleTopBar(getString(R.string.account_signin_webview_title)) {
            teardownAndFinish(canceled = true)
        })

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
            max = 100
            progressDrawable.setColorFilter(palette.accentShield, PorterDuff.Mode.SRC_IN)
        }
        root.addView(progressBar)

        statusBanner = TextView(this).apply {
            text = getString(R.string.account_signin_ephemeral_notice)
            textSize = 12f
            setTextColor(palette.textSecondary)
            setBackgroundColor(palette.surface)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(statusBanner)

        webHost = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(palette.bg)
        }
        root.addView(webHost)

        setContentView(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun startCleanLoginSession() {
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        // Start from a clean ephemeral jar so stale tracker cookies never linger
        cm.removeAllCookies {
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val wv = WebView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                cm.setAcceptThirdPartyCookies(wv, true)
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    allowFileAccess = false
                    allowContentAccess = false
                    setSupportMultipleWindows(true)
                    javaScriptCanOpenWindowsAutomatically = true
                    userAgentString = buildCleanChromeUa()
                }

                wv.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): Boolean {
                        val uri = request?.url ?: return false
                        val scheme = uri.scheme?.lowercase() ?: return true
                        if (scheme != "https" && scheme != "http") return true
                        return false
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        checkForCompletedLogin(url.orEmpty())
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        checkForCompletedLogin(url.orEmpty())
                    }
                }

                wv.webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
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
                        val temp = WebView(this@GoogleSignInActivity).apply {
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    popupView: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    request?.url?.toString()?.let { view?.loadUrl(it) }
                                    popupView?.destroy()
                                    return true
                                }
                            }
                        }
                        transport.webView = temp
                        resultMsg.sendToTarget()
                        return true
                    }
                }

                loginWebView = wv
                webHost.removeAllViews()
                webHost.addView(wv)
                wv.loadUrl(GOOGLE_LOGIN_URL)
            }
        }
    }

    private fun checkForCompletedLogin(currentUrl: String) {
        if (captureStarted.get()) return
        val lower = currentUrl.lowercase()
        val landedOnYouTube = lower.startsWith("https://m.youtube.com") ||
            lower.startsWith("https://www.youtube.com") ||
            lower.startsWith("https://music.youtube.com")
        if (!landedOnYouTube) return

        val cm = CookieManager.getInstance()
        try {
            cm.flush()
        } catch (_: Throwable) {
        }
        val c1 = cm.getCookie("https://m.youtube.com").orEmpty()
        val c2 = cm.getCookie("https://www.youtube.com").orEmpty()
        val c3 = cm.getCookie("https://music.youtube.com").orEmpty()
        val c4 = cm.getCookie("https://youtube.com").orEmpty()
        val combined = listOf(c1, c2, c3, c4).filter { it.isNotBlank() }.joinToString("; ")

        val hasSapisid = combined.contains("SAPISID=") ||
            combined.contains("__Secure-3PAPISID=") ||
            combined.contains("__Secure-1PAPISID=")
        val hasSession = combined.contains("SID=") ||
            combined.contains("__Secure-3PSID=") ||
            combined.contains("__Secure-1PSID=")
        val hasLoginInfo = combined.contains("LOGIN_INFO=")
        if (!hasSapisid || !hasSession || !hasLoginInfo) return

        if (!captureStarted.compareAndSet(false, true)) return

        // Immediately hide & tear down the WebView UI while verifying credentials natively
        statusBanner.text = getString(R.string.account_verifying)
        progressBar.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        destroyAndWipeWebView()

        ioExecutor.execute {
            val result = GoogleAuthManager.importAndVerifyCookieSession(prefs, combined)
            mainHandler.post {
                result.onSuccess { profile ->
                    Toast.makeText(
                        this,
                        getString(R.string.account_import_ok, profile.displayName, profile.strippedTrackersCount),
                        Toast.LENGTH_LONG
                    ).show()
                    setResult(RESULT_OK)
                    finish()
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "Sign-in verification failed", Toast.LENGTH_LONG).show()
                    setResult(RESULT_CANCELED)
                    finish()
                }
            }
        }
    }

    private fun buildCleanChromeUa(): String {
        val raw = runCatching { WebSettings.getDefaultUserAgent(this) }.getOrDefault("")
        if (raw.isBlank()) {
            return "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.6778.200 Mobile Safari/537.36"
        }
        return raw
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace(versionTokenRegex, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    }

    private fun destroyAndWipeWebView() {
        val wv = loginWebView
        loginWebView = null
        if (wv != null) {
            try {
                wv.stopLoading()
                wv.clearHistory()
                wv.clearFormData()
                wv.clearCache(true)
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            } catch (_: Throwable) {
            }
        }
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
            WebStorage.getInstance().deleteAllData()
        } catch (_: Throwable) {
        }
    }

    private fun teardownAndFinish(canceled: Boolean) {
        destroyAndWipeWebView()
        if (canceled) setResult(RESULT_CANCELED)
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = loginWebView
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
            return
        }
        teardownAndFinish(canceled = true)
    }

    override fun onDestroy() {
        destroyAndWipeWebView()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val GOOGLE_LOGIN_URL =
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com"
    }
}
