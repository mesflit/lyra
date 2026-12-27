package com.mesflit.lyra.ui

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.mesflit.lyra.BuildConfig
import com.mesflit.lyra.R

class AboutActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarStyle(palette.isDark)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        root.addView(makeSimpleTopBar(getString(R.string.about_title)) { finish() })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(32))
        }

        body.addView(ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
        })

        body.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            textSize = 24f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            setPadding(0, dp(12), 0, dp(4))
        })

        body.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} • com.mesflit.lyra"
            textSize = 13f
            setTextColor(palette.textSecondary)
        })

        body.addView(TextView(this).apply {
            text = getString(R.string.about_summary_native)
            textSize = 14f
            setTextColor(palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(16), dp(8), dp(20))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            background = UiDrawables.card(palette.surface, palette.border, dpF(14f), dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        card.addView(infoLine(getString(R.string.about_license_label), "GNU GPL v3.0"))
        card.addView(infoLine(getString(R.string.about_stack_label), "100% Native Kotlin • Zero WebView • Zero Dependencies (MediaPlayer + SurfaceView + InnerTube)"))
        card.addView(infoLine(getString(R.string.about_apis_label), "YouTube InnerTube • SponsorBlock (SHA-256) • Return YouTube Dislike"))
        body.addView(card)

        body.addView(TextView(this).apply {
            text = getString(R.string.action_check_update)
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(18) }
            background = UiDrawables.clickableCard(
                (palette.accentShield and 0x00FFFFFF) or 0x33000000,
                palette.accentShield,
                palette.ripple,
                dpF(12f),
                dp(1)
            )
            setOnClickListener { checkForUpdates() }
        })

        body.addView(TextView(this).apply {
            text = getString(R.string.about_source_btn)
            textSize = 14.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(12), dp(20), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            background = UiDrawables.clickableCard(palette.surfaceElevated, palette.border, palette.ripple, dpF(12f), dp(1))
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/mesflit/lyra")))
                } catch (_: Throwable) {
                }
            }
        })

        scroll.addView(body)
        root.addView(scroll)
        setContentView(root)
    }

    private fun checkForUpdates() {
        android.widget.Toast.makeText(this, R.string.update_checking, android.widget.Toast.LENGTH_SHORT).show()
        java.util.concurrent.Executors.newSingleThreadExecutor().execute {
            try {
                val resp = com.mesflit.lyra.data.HttpClient.get(
                    "https://api.github.com/repos/mesflit/lyra/releases/latest",
                    mapOf("User-Agent" to "Lyra-Android/${BuildConfig.VERSION_NAME}", "Accept" to "application/vnd.github+json"),
                    timeoutMs = 7000
                )
                if (resp.code == 200) {
                    val obj = org.json.JSONObject(resp.body)
                    val tag = obj.optString("tag_name").trim()
                    val htmlUrl = obj.optString("html_url", "https://github.com/mesflit/lyra/releases")
                    val latestClean = tag.removePrefix("v")
                    val currentClean = BuildConfig.VERSION_NAME.removePrefix("v")
                    mainHandler.post {
                        if (latestClean.isNotBlank() && latestClean != currentClean) {
                            android.app.AlertDialog.Builder(this)
                                .setTitle(getString(R.string.update_available, tag))
                                .setMessage(obj.optString("body").take(500))
                                .setPositiveButton(R.string.action_download) { _, _ ->
                                    try {
                                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(htmlUrl)))
                                    } catch (_: Throwable) {
                                    }
                                }
                                .setNegativeButton(R.string.action_close, null)
                                .show()
                        } else {
                            android.widget.Toast.makeText(
                                this,
                                getString(R.string.update_up_to_date, "v$currentClean"),
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun infoLine(label: String, value: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(6), 0, dp(6))
        addView(TextView(this@AboutActivity).apply {
            text = label
            textSize = 12f
            setTextColor(palette.textSecondary)
        })
        addView(TextView(this@AboutActivity).apply {
            text = value
            textSize = 14f
            setTextColor(palette.textPrimary)
            setPadding(0, dp(2), 0, 0)
        })
    }
}
