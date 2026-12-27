package com.mesflit.lyra.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.mesflit.lyra.R
import com.mesflit.lyra.engine.CookiePrivacyManager
import com.mesflit.lyra.prefs.PrefsStore

class SettingsActivity : BaseActivity() {

    private lateinit var contentList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySystemBarStyle(palette.isDark)
        buildUi()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        applyRootInsetsPadding(root, applyTop = true, applyBottom = true)

        root.addView(makeSimpleTopBar(getString(R.string.settings_title)) { finish() })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }

        contentList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(28))
        }
        populateSettings()
        scroll.addView(contentList)
        root.addView(scroll)
        setContentView(root)
    }

    private fun populateSettings() {
        contentList.removeAllViews()

        // Shield Live Stats Card
        contentList.addView(makeSectionLabel(getString(R.string.sec_shield_stats)))
        contentList.addView(buildStatsCard())

        // Ad, Cookie & Tracker Protection
        contentList.addView(makeSectionLabel(getString(R.string.sec_ad_cookie)))
        contentList.addView(makeCardContainer().apply {
            addView(makeSwitchRow(
                title = getString(R.string.pref_ad_block),
                subtitle = getString(R.string.pref_ad_block_desc),
                checked = prefs.adBlockEnabled
            ) { prefs.adBlockEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_cookie_block),
                subtitle = getString(R.string.pref_cookie_block_desc),
                checked = prefs.cookieConsentBlockEnabled
            ) {
                prefs.cookieConsentBlockEnabled = it
                CookiePrivacyManager.applyEssentialConsentCookie(it)
            })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_tracker_block),
                subtitle = getString(R.string.pref_tracker_block_desc),
                checked = prefs.trackerBlockEnabled
            ) { prefs.trackerBlockEnabled = it })
        })

        // Premium Playback Features
        contentList.addView(makeSectionLabel(getString(R.string.sec_premium)))
        contentList.addView(makeCardContainer().apply {
            addView(makeSwitchRow(
                title = getString(R.string.pref_bg_play),
                subtitle = getString(R.string.pref_bg_play_desc),
                checked = prefs.backgroundPlayEnabled
            ) { prefs.backgroundPlayEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_pip_auto),
                subtitle = getString(R.string.pref_pip_auto_desc),
                checked = prefs.pipAutoEnterEnabled
            ) { prefs.pipAutoEnterEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_audio_only),
                subtitle = getString(R.string.pref_audio_only_desc),
                checked = prefs.audioOnlyEnabled
            ) { prefs.audioOnlyEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_auto_landscape),
                subtitle = getString(R.string.pref_auto_landscape_desc),
                checked = prefs.autoLandscapeFullscreen
            ) { prefs.autoLandscapeFullscreen = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_music_desktop),
                subtitle = getString(R.string.pref_music_desktop_desc),
                checked = prefs.musicDesktopLayout
            ) { prefs.musicDesktopLayout = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_ryd),
                subtitle = getString(R.string.pref_ryd_desc),
                checked = prefs.returnDislikeEnabled
            ) { prefs.returnDislikeEnabled = it })
        })

        // SponsorBlock
        contentList.addView(makeSectionLabel(getString(R.string.sec_sponsorblock)))
        contentList.addView(makeCardContainer().apply {
            addView(makeSwitchRow(
                title = getString(R.string.pref_sb_enable),
                subtitle = getString(R.string.pref_sb_enable_desc),
                checked = prefs.sponsorBlockEnabled
            ) { prefs.sponsorBlockEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_sponsor), null, prefs.sbSkipSponsor) {
                prefs.sbSkipSponsor = it
            })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_selfpromo), null, prefs.sbSkipSelfPromo) {
                prefs.sbSkipSelfPromo = it
            })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_interaction), null, prefs.sbSkipInteraction) {
                prefs.sbSkipInteraction = it
            })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_intro), null, prefs.sbSkipIntro) {
                prefs.sbSkipIntro = it
            })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_outro), null, prefs.sbSkipOutro) {
                prefs.sbSkipOutro = it
            })
            addView(makeDivider())
            addView(makeSwitchRow(getString(R.string.sb_cat_music_offtopic), null, prefs.sbSkipMusicOfftopic) {
                prefs.sbSkipMusicOfftopic = it
            })
        })

        // Interface & Distraction Control
        contentList.addView(makeSectionLabel(getString(R.string.sec_interface)))
        contentList.addView(makeCardContainer().apply {
            addView(makeActionRow(
                title = getString(R.string.pref_theme),
                value = themeLabel(prefs.themeMode)
            ) { showThemePicker() })
            addView(makeDivider())
            addView(makeActionRow(
                title = getString(R.string.pref_language),
                value = LocaleHelper.supportedLanguages.firstOrNull { it.first == prefs.languageCode }?.second
                    ?: "System Default"
            ) { showLanguagePicker() })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_amoled_css),
                subtitle = getString(R.string.pref_amoled_css_desc),
                checked = prefs.amoledWebCssEnabled
            ) { prefs.amoledWebCssEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_hide_shorts),
                subtitle = getString(R.string.pref_hide_shorts_desc),
                checked = prefs.hideShortsEnabled
            ) { prefs.hideShortsEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_redirect_shorts),
                subtitle = getString(R.string.pref_redirect_shorts_desc),
                checked = prefs.redirectShortsToWatch
            ) { prefs.redirectShortsToWatch = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_hide_comments),
                subtitle = null,
                checked = prefs.hideCommentsEnabled
            ) { prefs.hideCommentsEnabled = it })
            addView(makeDivider())
            addView(makeSwitchRow(
                title = getString(R.string.pref_hide_endcards),
                subtitle = null,
                checked = prefs.hideEndCardsEnabled
            ) { prefs.hideEndCardsEnabled = it })
        })

        // Google Account & Cookie Privacy
        contentList.addView(makeSectionLabel(getString(R.string.sec_account_privacy)))
        val signedIn = CookiePrivacyManager.isSignedInToGoogle()
        contentList.addView(makeCardContainer().apply {
            addView(makeActionRow(
                title = if (signedIn) getString(R.string.account_switch_or_manage)
                else getString(R.string.account_sign_in_google),
                value = getString(if (signedIn) R.string.account_status_signed_in else R.string.account_status_guest),
                valueColor = if (signedIn) palette.accentShield else palette.textSecondary
            ) {
                MainActivity.pendingSignInRedirect = true
                finish()
            })
            addView(makeDivider())
            addView(makeActionRow(
                title = getString(R.string.pref_purge_trackers),
                value = getString(R.string.pref_purge_trackers_hint)
            ) {
                val purged = CookiePrivacyManager.purgeTrackerCookiesKeepAuth(prefs.cookieConsentBlockEnabled)
                Toast.makeText(
                    this@SettingsActivity,
                    getString(R.string.toast_trackers_purged, purged),
                    Toast.LENGTH_SHORT
                ).show()
            })
            addView(makeDivider())
            addView(makeActionRow(
                title = getString(R.string.pref_sign_out_clear),
                value = getString(R.string.pref_sign_out_clear_hint),
                titleColor = palette.danger
            ) {
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(R.string.pref_sign_out_clear)
                    .setMessage(R.string.confirm_clear_all_cookies)
                    .setPositiveButton(R.string.action_clear) { _, _ ->
                        CookiePrivacyManager.clearAllCookiesAndSignOut(prefs.cookieConsentBlockEnabled) {
                            mainHandler.post {
                                MainActivity.pendingReloadAfterCookieAction = true
                                Toast.makeText(
                                    this@SettingsActivity,
                                    R.string.toast_cookies_cleared,
                                    Toast.LENGTH_SHORT
                                ).show()
                                populateSettings()
                            }
                        }
                    }
                    .setNegativeButton(R.string.action_cancel, null)
                    .show()
            })
            addView(makeDivider())
            addView(makeActionRow(
                title = getString(R.string.pref_reset_stats),
                value = ""
            ) {
                prefs.resetStats()
                populateSettings()
                Toast.makeText(this@SettingsActivity, R.string.toast_stats_reset, Toast.LENGTH_SHORT).show()
            })
        })

        // About
        contentList.addView(makeSectionLabel(getString(R.string.sec_about)))
        contentList.addView(makeCardContainer().apply {
            addView(makeActionRow(
                title = getString(R.string.about_title),
                value = "v${com.mesflit.lyra.BuildConfig.VERSION_NAME}"
            ) {
                startActivity(Intent(this@SettingsActivity, AboutActivity::class.java))
            })
        })
    }

    private fun buildStatsCard(): LinearLayout {
        val card = makeCardContainer()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(14), dp(12), dp(14))
        }
        row.addView(makeStatCol(prefs.adsBlockedCount.toString(), getString(R.string.stat_ads), palette.accentYoutube))
        row.addView(makeStatCol(prefs.trackersBlockedCount.toString(), getString(R.string.stat_trackers), palette.accentMusic))
        row.addView(makeStatCol(prefs.sponsorsSkippedCount.toString(), getString(R.string.stat_sponsors), palette.accentShield))
        row.addView(makeStatCol(formatSavedTime(prefs.secondsSavedTotal), getString(R.string.stat_time_saved), palette.textPrimary))
        card.addView(row)
        return card
    }

    private fun makeStatCol(value: String, label: String, color: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@SettingsActivity).apply {
                text = value
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(color)
                gravity = Gravity.CENTER
            })
            addView(TextView(this@SettingsActivity).apply {
                text = label
                textSize = 11f
                setTextColor(palette.textSecondary)
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            })
        }
    }

    private fun makeCardContainer(): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiDrawables.card(
                bgColor = palette.surface,
                borderColor = palette.border,
                radiusPx = dpF(14f),
                strokePx = dp(1)
            )
        }
    }

    private fun makeDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            marginStart = dp(14)
            marginEnd = dp(14)
        }
        setBackgroundColor(palette.border)
    }

    private fun makeSwitchRow(
        title: String,
        subtitle: String?,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { sw.toggle() }

            val textCol = LinearLayout(this@SettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
                addView(TextView(this@SettingsActivity).apply {
                    text = title
                    textSize = 15f
                    setTextColor(palette.textPrimary)
                })
                if (!subtitle.isNullOrBlank()) {
                    addView(TextView(this@SettingsActivity).apply {
                        text = subtitle
                        textSize = 12.5f
                        setTextColor(palette.textSecondary)
                        setPadding(0, dp(2), 0, 0)
                    })
                }
            }
            addView(textCol)
            addView(sw)
        }
    }

    private fun makeActionRow(
        title: String,
        value: String,
        titleColor: Int = palette.textPrimary,
        valueColor: Int = palette.textSecondary,
        onClick: () -> Unit
    ): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = UiDrawables.clickableCard(
                bgColor = android.graphics.Color.TRANSPARENT,
                borderColor = android.graphics.Color.TRANSPARENT,
                rippleColor = palette.ripple,
                radiusPx = dpF(12f),
                strokePx = 0
            )
            setOnClickListener { onClick() }

            addView(TextView(this@SettingsActivity).apply {
                text = title
                textSize = 15f
                setTextColor(titleColor)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            })
            if (value.isNotBlank()) {
                addView(TextView(this@SettingsActivity).apply {
                    text = value
                    textSize = 13f
                    setTextColor(valueColor)
                })
            }
        }
    }

    private fun showThemePicker() {
        val codes = arrayOf(
            PrefsStore.THEME_AMOLED,
            PrefsStore.THEME_DARK,
            PrefsStore.THEME_LIGHT,
            PrefsStore.THEME_SYSTEM
        )
        val labels = codes.map { themeLabel(it) }.toTypedArray()
        val currentIdx = codes.indexOf(prefs.themeMode).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_theme)
            .setSingleChoiceItems(labels, currentIdx) { dlg, idx ->
                prefs.themeMode = codes[idx]
                dlg.dismiss()
                recreate()
            }
            .show()
    }

    private fun showLanguagePicker() {
        val langs = LocaleHelper.supportedLanguages
        val labels = langs.map { it.second }.toTypedArray()
        val currentIdx = langs.indexOfFirst { it.first == prefs.languageCode }.coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_language)
            .setSingleChoiceItems(labels, currentIdx) { dlg, idx ->
                prefs.languageCode = langs[idx].first
                dlg.dismiss()
                recreate()
            }
            .show()
    }

    private fun themeLabel(mode: String): String = when (mode) {
        PrefsStore.THEME_AMOLED -> getString(R.string.theme_amoled)
        PrefsStore.THEME_DARK -> getString(R.string.theme_dark)
        PrefsStore.THEME_LIGHT -> getString(R.string.theme_light)
        else -> getString(R.string.theme_system)
    }

    private fun formatSavedTime(totalSec: Long): String {
        return when {
            totalSec >= 3600L -> "${totalSec / 3600}h ${(totalSec % 3600) / 60}m"
            totalSec >= 60L -> "${totalSec / 60}m ${totalSec % 60}s"
            else -> "${totalSec}s"
        }
    }
}
