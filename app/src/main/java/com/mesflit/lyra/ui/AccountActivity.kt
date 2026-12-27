package com.mesflit.lyra.ui

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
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
 * Native Google Account & Cookie Privacy Manager.
 * Primary flow launches ephemeral GoogleSignInActivity (one-shot WebView torn down & wiped immediately
 * upon login), keeping 100% of Lyra's main UI and player completely WebView-free.
 */
class AccountActivity : BaseActivity() {

    private lateinit var content: LinearLayout
    private val ioExecutor = Executors.newSingleThreadExecutor()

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

    override fun onResume() {
        super.onResume()
        if (::content.isInitialized) render()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun render() {
        content.removeAllViews()
        val profile = prefs.getAccountProfile()

        // Account Status Card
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
                    append("SAPISIDHASH")
                    if (profile.strippedTrackersCount > 0) {
                        append("\n").append(getString(R.string.account_stripped_note, profile.strippedTrackersCount))
                    }
                }
            } else {
                getString(R.string.account_ephemeral_login_desc)
            }
            textSize = 13f
            setTextColor(palette.textSecondary)
            setPadding(0, dp(6), 0, 0)
        })

        // Primary One-Tap Google Sign-In Button (Ephemeral Login WebView -> Immediate Teardown)
        val signInBtn = makeButton(
            label = if (profile.signedIn) getString(R.string.account_switch_google) else getString(R.string.account_sign_in_google),
            accentColor = palette.accentShield
        ) {
            startActivity(Intent(this, GoogleSignInActivity::class.java))
        }
        (signInBtn.layoutParams as LinearLayout.LayoutParams).topMargin = dp(14)
        statusCard.addView(signInBtn)

        if (profile.signedIn) {
            val brandBtn = makeButton(getString(R.string.account_switch_channel), palette.accentMusic) {
                Toast.makeText(this, R.string.loading_text, Toast.LENGTH_SHORT).show()
                ioExecutor.execute {
                    val channels = GoogleAuthManager.fetchBrandChannels(prefs)
                    mainHandler.post {
                        if (channels.isEmpty()) {
                            Toast.makeText(this, R.string.account_no_extra_channels, Toast.LENGTH_SHORT).show()
                        } else {
                            val labels = channels.map { ch ->
                                val tag = if (ch.pageId == prefs.brandPageId) " ✓" else ""
                                val sub = if (ch.handle.isNotBlank()) " (${ch.handle})" else ""
                                "${ch.name}$sub$tag"
                            }.toTypedArray()
                            android.app.AlertDialog.Builder(this)
                                .setTitle(R.string.account_switch_channel)
                                .setItems(labels) { _, which ->
                                    val chosen = channels[which]
                                    prefs.brandPageId = chosen.pageId
                                    if (chosen.name.isNotBlank()) prefs.accountDisplayName = chosen.name
                                    if (chosen.handle.isNotBlank()) prefs.accountHandle = chosen.handle
                                    Toast.makeText(this, chosen.name, Toast.LENGTH_SHORT).show()
                                    render()
                                }
                                .setNegativeButton(R.string.action_cancel, null)
                                .show()
                        }
                    }
                }
            }
            (brandBtn.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            statusCard.addView(brandBtn)

            val signOutBtn = makeButton(getString(R.string.account_sign_out), palette.danger) {
                prefs.clearAccount()
                Toast.makeText(this, R.string.toast_signed_out, Toast.LENGTH_SHORT).show()
                render()
            }
            (signOutBtn.layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            statusCard.addView(signOutBtn)
        }
        content.addView(statusCard)

        // Optional Manual Cookie Import (Power Users)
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
            minLines = 2
            maxLines = 4
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = UiDrawables.card(palette.bg, palette.border, dpF(10f), dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
        }
        cookieCard.addView(cookieInput)

        val btnVerify = makeButton(getString(R.string.account_verify_import), palette.accentMusic) {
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
