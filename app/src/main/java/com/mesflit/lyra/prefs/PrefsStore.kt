package com.mesflit.lyra.prefs

import android.content.Context
import android.content.SharedPreferences

class PrefsStore(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("lyra_prefs", Context.MODE_PRIVATE)

    // Mode: "youtube" or "music"
    var lastMode: String
        get() = sp.getString(KEY_LAST_MODE, MODE_YOUTUBE) ?: MODE_YOUTUBE
        set(value) = sp.edit().putString(KEY_LAST_MODE, value).apply()

    // Theme: "amoled", "dark", "light", "system"
    var themeMode: String
        get() = sp.getString(KEY_THEME, THEME_AMOLED) ?: THEME_AMOLED
        set(value) = sp.edit().putString(KEY_THEME, value).apply()

    var languageCode: String
        get() = sp.getString(KEY_LANGUAGE, "system") ?: "system"
        set(value) = sp.edit().putString(KEY_LANGUAGE, value).apply()

    // Ad & Cookie Blocking
    var adBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_AD_BLOCK, true)
        set(value) = sp.edit().putBoolean(KEY_AD_BLOCK, value).apply()

    var cookieConsentBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_COOKIE_CONSENT_BLOCK, true)
        set(value) = sp.edit().putBoolean(KEY_COOKIE_CONSENT_BLOCK, value).apply()

    var trackerBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_TRACKER_BLOCK, true)
        set(value) = sp.edit().putBoolean(KEY_TRACKER_BLOCK, value).apply()

    // Premium Playback Features
    var backgroundPlayEnabled: Boolean
        get() = sp.getBoolean(KEY_BACKGROUND_PLAY, true)
        set(value) = sp.edit().putBoolean(KEY_BACKGROUND_PLAY, value).apply()

    var pipAutoEnterEnabled: Boolean
        get() = sp.getBoolean(KEY_PIP_AUTO, true)
        set(value) = sp.edit().putBoolean(KEY_PIP_AUTO, value).apply()

    var audioOnlyEnabled: Boolean
        get() = sp.getBoolean(KEY_AUDIO_ONLY, false)
        set(value) = sp.edit().putBoolean(KEY_AUDIO_ONLY, value).apply()

    var loopPlaybackEnabled: Boolean
        get() = sp.getBoolean(KEY_LOOP_PLAYBACK, false)
        set(value) = sp.edit().putBoolean(KEY_LOOP_PLAYBACK, value).apply()

    var defaultPlaybackSpeed: Float
        get() = sp.getFloat(KEY_PLAYBACK_SPEED, 1.0f).coerceIn(0.5f, 3.0f)
        set(value) = sp.edit().putFloat(KEY_PLAYBACK_SPEED, value.coerceIn(0.5f, 3.0f)).apply()

    var autoLandscapeFullscreen: Boolean
        get() = sp.getBoolean(KEY_AUTO_LANDSCAPE, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_LANDSCAPE, value).apply()

    var musicDesktopLayout: Boolean
        get() = sp.getBoolean(KEY_MUSIC_DESKTOP, true)
        set(value) = sp.edit().putBoolean(KEY_MUSIC_DESKTOP, value).apply()

    // SponsorBlock
    var sponsorBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_SB_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_SB_ENABLED, value).apply()

    var sbSkipSponsor: Boolean
        get() = sp.getBoolean(KEY_SB_SPONSOR, true)
        set(value) = sp.edit().putBoolean(KEY_SB_SPONSOR, value).apply()

    var sbSkipSelfPromo: Boolean
        get() = sp.getBoolean(KEY_SB_SELFPROMO, true)
        set(value) = sp.edit().putBoolean(KEY_SB_SELFPROMO, value).apply()

    var sbSkipInteraction: Boolean
        get() = sp.getBoolean(KEY_SB_INTERACTION, true)
        set(value) = sp.edit().putBoolean(KEY_SB_INTERACTION, value).apply()

    var sbSkipIntro: Boolean
        get() = sp.getBoolean(KEY_SB_INTRO, false)
        set(value) = sp.edit().putBoolean(KEY_SB_INTRO, value).apply()

    var sbSkipOutro: Boolean
        get() = sp.getBoolean(KEY_SB_OUTRO, false)
        set(value) = sp.edit().putBoolean(KEY_SB_OUTRO, value).apply()

    var sbSkipMusicOfftopic: Boolean
        get() = sp.getBoolean(KEY_SB_MUSIC_OFFTOPIC, true)
        set(value) = sp.edit().putBoolean(KEY_SB_MUSIC_OFFTOPIC, value).apply()

    fun activeSponsorCategories(): List<String> {
        val list = ArrayList<String>(6)
        if (sbSkipSponsor) list.add("sponsor")
        if (sbSkipSelfPromo) list.add("selfpromo")
        if (sbSkipInteraction) list.add("interaction")
        if (sbSkipIntro) list.add("intro")
        if (sbSkipOutro) list.add("outro")
        if (sbSkipMusicOfftopic) list.add("music_offtopic")
        return list
    }

    // Return YouTube Dislike
    var returnDislikeEnabled: Boolean
        get() = sp.getBoolean(KEY_RYD_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_RYD_ENABLED, value).apply()

    // Distraction-Free & Cosmetic Controls
    var hideShortsEnabled: Boolean
        get() = sp.getBoolean(KEY_HIDE_SHORTS, false)
        set(value) = sp.edit().putBoolean(KEY_HIDE_SHORTS, value).apply()

    var redirectShortsToWatch: Boolean
        get() = sp.getBoolean(KEY_REDIRECT_SHORTS, true)
        set(value) = sp.edit().putBoolean(KEY_REDIRECT_SHORTS, value).apply()

    var hideCommentsEnabled: Boolean
        get() = sp.getBoolean(KEY_HIDE_COMMENTS, false)
        set(value) = sp.edit().putBoolean(KEY_HIDE_COMMENTS, value).apply()

    var hideEndCardsEnabled: Boolean
        get() = sp.getBoolean(KEY_HIDE_ENDCARDS, false)
        set(value) = sp.edit().putBoolean(KEY_HIDE_ENDCARDS, value).apply()

    var amoledWebCssEnabled: Boolean
        get() = sp.getBoolean(KEY_AMOLED_CSS, true)
        set(value) = sp.edit().putBoolean(KEY_AMOLED_CSS, value).apply()

    // Live Shield Statistics
    var adsBlockedCount: Long
        get() = sp.getLong(KEY_STAT_ADS, 0L)
        private set(value) = sp.edit().putLong(KEY_STAT_ADS, value).apply()

    var trackersBlockedCount: Long
        get() = sp.getLong(KEY_STAT_TRACKERS, 0L)
        private set(value) = sp.edit().putLong(KEY_STAT_TRACKERS, value).apply()

    var sponsorsSkippedCount: Long
        get() = sp.getLong(KEY_STAT_SPONSORS, 0L)
        private set(value) = sp.edit().putLong(KEY_STAT_SPONSORS, value).apply()

    var secondsSavedTotal: Long
        get() = sp.getLong(KEY_STAT_SECONDS, 0L)
        private set(value) = sp.edit().putLong(KEY_STAT_SECONDS, value).apply()

    @Synchronized
    fun incrementAdsBlocked(delta: Long = 1L) {
        if (delta <= 0L) return
        adsBlockedCount = adsBlockedCount + delta
    }

    @Synchronized
    fun incrementTrackersBlocked(delta: Long = 1L) {
        if (delta <= 0L) return
        trackersBlockedCount = trackersBlockedCount + delta
    }

    @Synchronized
    fun recordSponsorSkipped(savedSeconds: Int) {
        sponsorsSkippedCount = sponsorsSkippedCount + 1L
        if (savedSeconds > 0) {
            secondsSavedTotal = secondsSavedTotal + savedSeconds.toLong()
        }
    }

    @Synchronized
    fun resetStats() {
        sp.edit()
            .putLong(KEY_STAT_ADS, 0L)
            .putLong(KEY_STAT_TRACKERS, 0L)
            .putLong(KEY_STAT_SPONSORS, 0L)
            .putLong(KEY_STAT_SECONDS, 0L)
            .apply()
    }

    companion object {
        const val MODE_YOUTUBE = "youtube"
        const val MODE_MUSIC = "music"

        const val THEME_AMOLED = "amoled"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"

        private const val KEY_LAST_MODE = "last_mode"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LANGUAGE = "language_code"

        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_COOKIE_CONSENT_BLOCK = "cookie_consent_block"
        private const val KEY_TRACKER_BLOCK = "tracker_block_enabled"

        private const val KEY_BACKGROUND_PLAY = "background_play"
        private const val KEY_PIP_AUTO = "pip_auto_enter"
        private const val KEY_AUDIO_ONLY = "audio_only"
        private const val KEY_LOOP_PLAYBACK = "loop_playback"
        private const val KEY_PLAYBACK_SPEED = "default_speed"
        private const val KEY_AUTO_LANDSCAPE = "auto_landscape_fs"
        private const val KEY_MUSIC_DESKTOP = "music_desktop_layout"

        private const val KEY_SB_ENABLED = "sb_enabled"
        private const val KEY_SB_SPONSOR = "sb_sponsor"
        private const val KEY_SB_SELFPROMO = "sb_selfpromo"
        private const val KEY_SB_INTERACTION = "sb_interaction"
        private const val KEY_SB_INTRO = "sb_intro"
        private const val KEY_SB_OUTRO = "sb_outro"
        private const val KEY_SB_MUSIC_OFFTOPIC = "sb_music_offtopic"

        private const val KEY_RYD_ENABLED = "ryd_enabled"

        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_REDIRECT_SHORTS = "redirect_shorts"
        private const val KEY_HIDE_COMMENTS = "hide_comments"
        private const val KEY_HIDE_ENDCARDS = "hide_endcards"
        private const val KEY_AMOLED_CSS = "amoled_web_css"

        private const val KEY_STAT_ADS = "stat_ads_blocked"
        private const val KEY_STAT_TRACKERS = "stat_trackers_blocked"
        private const val KEY_STAT_SPONSORS = "stat_sponsors_skipped"
        private const val KEY_STAT_SECONDS = "stat_seconds_saved"
    }
}
