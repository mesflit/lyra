package com.mesflit.lyra.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.auth.GoogleAuthManager
import java.util.concurrent.Executors

/**
 * 100% WebView-free Google Account sign-in & cookie privacy manager.
 * Supports:
 * 1) Sanitized Browser Session Import (SAPISIDHASH) — strips all ad/tracker cookies automatically.
 * 2) OAuth 2.0 Device Flow (opens https://www.google.com/device in system browser).
 */
class AccountActivity : BaseActivity() {

    private lateinit var content: LinearLayout
    private val ioExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var pollingDevice = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarStyle(palette.isDark)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        root.addView(makeSimpleTopBar(getString(R.string.account_title)) { finish() })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(28))
        }
        scroll.addView(content)
        root.addView(scroll)
        setContentView(root)

        render()
    }

    override fun onDestroy() {
        pollingDevice = false
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun render() {
        content.removeAllViews()
        val profile = prefs.getAccountProfile()

        // Status Card
        val statusCard = makeCard().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        statusCard.addView(TextView(this).apply {
            text = if (profile.signedIn) {
                profile.displayName.ifBlank { getString(R.string.account_status_signed_in) }
            } else {
                getString(R.string.account_status_guest)
            }
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(if (profile.signedIn) palette.accentShield else palette.textPrimary)
        })
        statusCard.addView(TextView(this).apply {
            text = if (profile.signedIn) {
                buildString {
                    if (profile.handle.isNotBlank()) append(profile.handle).append(" • ")
                    append(profile.authMethod.uppercase())
                    if (profile.strippedTrackersCount > 0) {
                        append("\n").append(getString(R.string.account_stripped_note, profile.strippedTrackersCount))
                    }
                }
            } else {
                getString(R.string.account_zero_webview_desc)
            }
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(6), 0, 0)
        })

        if (profile.signedIn) {
            statusCard.addView(makeButton(getString(R.string.account_sign_out), palette.danger) {
                prefs.clearAccount()
                Toast.makeText(this, R.string.toast_signed_out, Toast.LENGTH_SHORT).show()
                render()
            }.apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(14)
            })
        }
        content.addView(statusCard)

        // Method 1: Sanitized Browser Session (SAPISIDHASH)
        content.addView(makeSectionLabel(getString(R.string.account_method_cookie_title)))
        val cookieCard = makeCard().apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        cookieCard.addView(TextView(this).apply {
            text = getString(R.string.account_method_cookie_desc)
            textSize = 13f
            setTextColor(palette.textSecondary)
        })

        val cookieInput = EditText(this).apply {
            hint = "SAPISID=...; SID=...; HSID=...; SSID=...; APISID=..."
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13f
            minLines = 3
            maxLines = 5
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = UiDrawables.card(palette.bg, palette.border, dpF(10f), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        cookieCard.addView(cookieInput)

        val btnVerify = makeButton(getString(R.string.account_verify_import), palette.accentShield) {
            val raw = cookieInput.text?.toString().orEmpty().trim()
            if (raw.isBlank()) {
                Toast.makeText(this, R.string.account_cookie_empty, Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            Toast.makeText(this, R.string.account_verifying, Toast.LENGTH_SHORT).show()
            ioExecutor.execute {
                val res = GoogleAuthManager.importAndVerifyCookieSession(prefs, raw)
                mainHandler.post {
                    res.onSuccess { p ->
                        Toast.makeText(
                            this,
                            getString(R.string.account_import_ok, p.displayName, p.strippedTrackersCount),
                            Toast.LENGTH_LONG
                        ).show()
                        render()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "Verification failed", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        (btnVerify.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        cookieCard.addView(btnVerify)
        content.addView(cookieCard)

        // Method 2: Google OAuth 2.0 Device Flow (System Browser, Zero WebView)
        content.addView(makeSectionLabel(getString(R.string.account_method_oauth_title)))
        val oauthCard = makeCard().apply { setPadding(dp(16), dp(14), dp(16), dp(14)) }
        oauthCard.addView(TextView(this).apply {
            text = getString(R.string.account_method_oauth_desc)
            textSize = 13f
            setTextColor(palette.textSecondary)
        })

        val clientIdInput = EditText(this).apply {
            hint = getString(R.string.account_oauth_client_id_hint)
            setText(prefs.oauthClientId)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13f
            isSingleLine = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = UiDrawables.card(palette.bg, palette.border, dpF(10f), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        oauthCard.addView(clientIdInput)

        val clientSecretInput = EditText(this).apply {
            hint = getString(R.string.account_oauth_client_secret_hint)
            setText(prefs.oauthClientSecret)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13f
            isSingleLine = true
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = UiDrawables.card(palette.bg, palette.border, dpF(10f), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        oauthCard.addView(clientSecretInput)

        val deviceCodeDisplay = TextView(this).apply {
            textSize = 22f
            typeface = Typeface.create("monospace", Typeface.BOLD)
            setTextColor(palette.accentMusic)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, dp(12), 0, dp(6))
        }
        oauthCard.addView(deviceCodeDisplay)

        val btnStartOAuth = makeButton(getString(R.string.account_start_device_flow), palette.accentMusic) {
            val cid = clientIdInput.text?.toString().orEmpty().trim()
            val csec = clientSecretInput.text?.toString().orEmpty().trim()
            if (cid.isBlank()) {
                Toast.makeText(this, R.string.account_oauth_client_id_hint, Toast.LENGTH_SHORT).show()
                return@makeButton
            }
            prefs.oauthClientId = cid
            prefs.oauthClientSecret = csec
            ioExecutor.execute {
                val res = GoogleAuthManager.startOAuthDeviceFlow(cid)
                mainHandler.post {
                    res.onSuccess { session ->
                        deviceCodeDisplay.text = session.userCode
                        deviceCodeDisplay.visibility = View.VISIBLE
                        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Google Device Code", session.userCode))
                        Toast.makeText(
                            this,
                            getString(R.string.account_code_copied, session.userCode),
                            Toast.LENGTH_LONG
                        ).show()
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(session.verificationUrl)))
                        } catch (_: Throwable) {
                        }
                        beginDevicePolling(cid, csec, session.deviceCode, session.intervalSec)
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "OAuth error", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
        (btnStartOAuth.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        oauthCard.addView(btnStartOAuth)
        content.addView(oauthCard)
    }

    private fun beginDevicePolling(cid: String, csec: String, deviceCode: String, intervalSec: Int) {
        pollingDevice = true
        ioExecutor.execute {
            val deadline = System.currentTimeMillis() + 5 * 60_000L
            while (pollingDevice && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(intervalSec * 1000L)
                } catch (_: InterruptedException) {
                    break
                }
                if (!pollingDevice) break
                val status = GoogleAuthManager.pollOAuthDeviceToken(prefs, cid, csec, deviceCode)
                if (status == "ok") {
                    pollingDevice = false
                    mainHandler.post {
                        Toast.makeText(this, R.string.account_status_signed_in, Toast.LENGTH_LONG).show()
                        render()
                    }
                    break
                } else if (status != "pending") {
                    pollingDevice = false
                    mainHandler.post {
                        Toast.makeText(this, "OAuth: $status", Toast.LENGTH_LONG).show()
                    }
                    break
                }
            }
        }
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = UiDrawables.card(palette.surface, palette.border, dpF(14f), dp(1))
    }

    private fun makeButton(label: String, accentColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        setTextColor(palette.textPrimary)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        background = UiDrawables.clickableCard(
            bgColor = (accentColor and 0x00FFFFFF) or 0x33000000,
            borderColor = accentColor,
            rippleColor = palette.ripple,
            radiusPx = dpF(12f),
            strokePx = dp(1)
        )
        setOnClickListener { onClick() }
    }
}
