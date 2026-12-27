package com.mesflit.lyra.prefs

import android.content.Context
import android.content.SharedPreferences
import com.mesflit.lyra.model.AccountProfile
import com.mesflit.lyra.model.MediaItem
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {

    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("lyra_native_prefs", Context.MODE_PRIVATE)

    // Mode: "youtube", "music", "library"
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

    // Ad, Cookie & Tracker Protection (zero WebView / zero tracking by architecture)
    var adBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_AD_BLOCK, true)
        set(value) = sp.edit().putBoolean(KEY_AD_BLOCK, value).apply()

    var strictCookieBlockEnabled: Boolean
        get() = sp.getBoolean(KEY_COOKIE_BLOCK, true)
        set(value) = sp.edit().putBoolean(KEY_COOKIE_BLOCK, value).apply()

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

    var preferredQuality: String
        get() = sp.getString(KEY_QUALITY, "auto") ?: "auto"
        set(value) = sp.edit().putString(KEY_QUALITY, value).apply()

    var autoLandscapeFullscreen: Boolean
        get() = sp.getBoolean(KEY_AUTO_LANDSCAPE, true)
        set(value) = sp.edit().putBoolean(KEY_AUTO_LANDSCAPE, value).apply()

    var hideShortsEnabled: Boolean
        get() = sp.getBoolean(KEY_HIDE_SHORTS, false)
        set(value) = sp.edit().putBoolean(KEY_HIDE_SHORTS, value).apply()

    var returnDislikeEnabled: Boolean
        get() = sp.getBoolean(KEY_RYD_ENABLED, true)
        set(value) = sp.edit().putBoolean(KEY_RYD_ENABLED, value).apply()

    var syncWatchHistoryEnabled: Boolean
        get() = sp.getBoolean(KEY_SYNC_WATCH_HISTORY, true)
        set(value) = sp.edit().putBoolean(KEY_SYNC_WATCH_HISTORY, value).apply()

    var resumePlaybackEnabled: Boolean
        get() = sp.getBoolean(KEY_RESUME_PLAYBACK, true)
        set(value) = sp.edit().putBoolean(KEY_RESUME_PLAYBACK, value).apply()

    var eqPreset: String
        get() = sp.getString(KEY_EQ_PRESET, "flat") ?: "flat"
        set(value) = sp.edit().putString(KEY_EQ_PRESET, value).apply()

    var fallbackInstanceUrl: String
        get() = sp.getString(KEY_FALLBACK_URL, "") ?: ""
        set(value) = sp.edit().putString(KEY_FALLBACK_URL, value.trim()).apply()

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

    // Google Account (100% WebView-Free Auth)
    var authMethod: String
        get() = sp.getString(KEY_AUTH_METHOD, "") ?: ""
        set(value) = sp.edit().putString(KEY_AUTH_METHOD, value).apply()

    var authCookieHeader: String
        get() = sp.getString(KEY_AUTH_COOKIE, "") ?: ""
        set(value) = sp.edit().putString(KEY_AUTH_COOKIE, value).apply()

    var authSapisid: String
        get() = sp.getString(KEY_AUTH_SAPISID, "") ?: ""
        set(value) = sp.edit().putString(KEY_AUTH_SAPISID, value).apply()

    var oauthAccessToken: String
        get() = sp.getString(KEY_OAUTH_ACCESS, "") ?: ""
        set(value) = sp.edit().putString(KEY_OAUTH_ACCESS, value).apply()

    var oauthRefreshToken: String
        get() = sp.getString(KEY_OAUTH_REFRESH, "") ?: ""
        set(value) = sp.edit().putString(KEY_OAUTH_REFRESH, value).apply()

    var oauthExpiresAtMs: Long
        get() = sp.getLong(KEY_OAUTH_EXPIRES, 0L)
        set(value) = sp.edit().putLong(KEY_OAUTH_EXPIRES, value).apply()

    var oauthClientId: String
        get() = sp.getString(KEY_OAUTH_CLIENT_ID, "") ?: ""
        set(value) = sp.edit().putString(KEY_OAUTH_CLIENT_ID, value.trim()).apply()

    var oauthClientSecret: String
        get() = sp.getString(KEY_OAUTH_CLIENT_SECRET, "") ?: ""
        set(value) = sp.edit().putString(KEY_OAUTH_CLIENT_SECRET, value.trim()).apply()

    var accountDisplayName: String
        get() = sp.getString(KEY_ACCOUNT_NAME, "") ?: ""
        set(value) = sp.edit().putString(KEY_ACCOUNT_NAME, value).apply()

    var accountHandle: String
        get() = sp.getString(KEY_ACCOUNT_HANDLE, "") ?: ""
        set(value) = sp.edit().putString(KEY_ACCOUNT_HANDLE, value).apply()

    var accountAvatarUrl: String
        get() = sp.getString(KEY_ACCOUNT_AVATAR, "") ?: ""
        set(value) = sp.edit().putString(KEY_ACCOUNT_AVATAR, value).apply()

    var brandPageId: String
        get() = sp.getString(KEY_BRAND_PAGE_ID, "") ?: ""
        set(value) = sp.edit().putString(KEY_BRAND_PAGE_ID, value.trim()).apply()

    var strippedTrackerCookiesCount: Int
        get() = sp.getInt(KEY_STRIPPED_COOKIES, 0)
        set(value) = sp.edit().putInt(KEY_STRIPPED_COOKIES, value).apply()

    fun getAccountProfile(): AccountProfile {
        val signedIn = (authMethod == AUTH_COOKIE && authSapisid.isNotBlank() && authCookieHeader.isNotBlank()) ||
            (authMethod == AUTH_OAUTH && (oauthAccessToken.isNotBlank() || oauthRefreshToken.isNotBlank()))
        return AccountProfile(
            signedIn = signedIn,
            authMethod = authMethod,
            displayName = accountDisplayName,
            handle = accountHandle,
            avatarUrl = accountAvatarUrl,
            strippedTrackersCount = strippedTrackerCookiesCount
        )
    }

    fun clearAccount() {
        sp.edit()
            .remove(KEY_AUTH_METHOD)
            .remove(KEY_AUTH_COOKIE)
            .remove(KEY_AUTH_SAPISID)
            .remove(KEY_OAUTH_ACCESS)
            .remove(KEY_OAUTH_REFRESH)
            .remove(KEY_OAUTH_EXPIRES)
            .remove(KEY_ACCOUNT_NAME)
            .remove(KEY_ACCOUNT_HANDLE)
            .remove(KEY_ACCOUNT_AVATAR)
            .remove(KEY_BRAND_PAGE_ID)
            .remove(KEY_STRIPPED_COOKIES)
            .apply()
    }

    // Local Favorites & Playback History (Works offline & in guest mode!)
    fun getFavorites(): List<MediaItem> = parseMediaList(sp.getString(KEY_FAVORITES, "[]") ?: "[]")

    fun isFavorite(videoId: String): Boolean = getFavorites().any { it.videoId == videoId }

    @Synchronized
    fun toggleFavorite(item: MediaItem): Boolean {
        val list = getFavorites().toMutableList()
        val idx = list.indexOfFirst { it.videoId == item.videoId }
        val added: Boolean
        if (idx >= 0) {
            list.removeAt(idx)
            added = false
        } else {
            list.add(0, item)
            if (list.size > 200) list.subList(200, list.size).clear()
            added = true
        }
        sp.edit().putString(KEY_FAVORITES, serializeMediaList(list)).apply()
        return added
    }

    fun getHistory(): List<MediaItem> = parseMediaList(sp.getString(KEY_HISTORY, "[]") ?: "[]")

    @Synchronized
    fun recordHistory(item: MediaItem) {
        val list = getHistory().toMutableList()
        list.removeAll { it.videoId == item.videoId }
        list.add(0, item)
        if (list.size > 100) list.subList(100, list.size).clear()
        sp.edit().putString(KEY_HISTORY, serializeMediaList(list)).apply()
    }

    fun clearHistory() {
        sp.edit().putString(KEY_HISTORY, "[]").remove(KEY_RESUME_MAP).apply()
    }

    // Resume Playback Position (remembers timestamp for videos > 90s)
    fun getResumePosition(videoId: String): Long {
        if (!resumePlaybackEnabled || videoId.isBlank()) return 0L
        return try {
            val map = JSONObject(sp.getString(KEY_RESUME_MAP, "{}") ?: "{}")
            map.optLong(videoId, 0L)
        } catch (_: Throwable) {
            0L
        }
    }

    @Synchronized
    fun saveResumePosition(videoId: String, positionMs: Long, durationMs: Long) {
        if (!resumePlaybackEnabled || videoId.isBlank() || durationMs < 90_000L) return
        try {
            val map = JSONObject(sp.getString(KEY_RESUME_MAP, "{}") ?: "{}")
            val pct = positionMs.toDouble() / durationMs.toDouble()
            if (positionMs < 8_000L || pct >= 0.93) {
                map.remove(videoId)
            } else {
                map.put(videoId, positionMs)
                if (map.length() > 50) {
                    val firstKey = map.keys().next()
                    map.remove(firstKey)
                }
            }
            sp.edit().putString(KEY_RESUME_MAP, map.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    // Custom User Playlists
    fun getPlaylists(): List<com.mesflit.lyra.model.UserPlaylist> {
        return try {
            val arr = JSONArray(sp.getString(KEY_PLAYLISTS, "[]") ?: "[]")
            val out = ArrayList<com.mesflit.lyra.model.UserPlaylist>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                val name = o.optString("name")
                if (id.isBlank() || name.isBlank()) continue
                val items = parseMediaList(o.optJSONArray("items")?.toString() ?: "[]")
                out.add(com.mesflit.lyra.model.UserPlaylist(id, name, items))
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @Synchronized
    fun createPlaylist(name: String): com.mesflit.lyra.model.UserPlaylist {
        val clean = name.trim().ifBlank { "Playlist" }
        val pl = com.mesflit.lyra.model.UserPlaylist("pl_${System.currentTimeMillis()}", clean, emptyList())
        val list = getPlaylists().toMutableList()
        list.add(0, pl)
        savePlaylists(list)
        return pl
    }

    @Synchronized
    fun deletePlaylist(playlistId: String) {
        val list = getPlaylists().filterNot { it.id == playlistId }
        savePlaylists(list)
    }

    @Synchronized
    fun addItemToPlaylist(playlistId: String, item: MediaItem): Boolean {
        val list = getPlaylists().toMutableList()
        val idx = list.indexOfFirst { it.id == playlistId }
        if (idx < 0) return false
        val pl = list[idx]
        if (pl.items.any { it.videoId == item.videoId }) return false
        list[idx] = pl.copy(items = listOf(item) + pl.items)
        savePlaylists(list)
        return true
    }

    private fun savePlaylists(list: List<com.mesflit.lyra.model.UserPlaylist>) {
        val arr = JSONArray()
        for (pl in list) {
            arr.put(JSONObject().apply {
                put("id", pl.id)
                put("name", pl.name)
                put("items", JSONArray(serializeMediaList(pl.items)))
            })
        }
        sp.edit().putString(KEY_PLAYLISTS, arr.toString()).apply()
    }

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
        if (delta > 0L) adsBlockedCount = adsBlockedCount + delta
    }

    @Synchronized
    fun incrementTrackersBlocked(delta: Long = 1L) {
        if (delta > 0L) trackersBlockedCount = trackersBlockedCount + delta
    }

    @Synchronized
    fun recordSponsorSkipped(savedSeconds: Int) {
        sponsorsSkippedCount = sponsorsSkippedCount + 1L
        if (savedSeconds > 0) secondsSavedTotal = secondsSavedTotal + savedSeconds.toLong()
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

    private fun serializeMediaList(items: List<MediaItem>): String {
        val arr = JSONArray()
        for (it in items) {
            arr.put(JSONObject().apply {
                put("id", it.videoId)
                put("t", it.title)
                put("a", it.author)
                put("s", it.subtitle)
                put("d", it.durationText)
                put("th", it.thumbnailUrl)
                put("av", it.channelAvatarUrl)
                put("m", it.isMusic)
            })
        }
        return arr.toString()
    }

    private fun parseMediaList(json: String): List<MediaItem> {
        return try {
            val arr = JSONArray(json)
            val out = ArrayList<MediaItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isBlank()) continue
                out.add(
                    MediaItem(
                        videoId = id,
                        title = o.optString("t"),
                        author = o.optString("a"),
                        subtitle = o.optString("s"),
                        durationText = o.optString("d"),
                        thumbnailUrl = o.optString("th", "https://i.ytimg.com/vi/$id/hqdefault.jpg"),
                        channelAvatarUrl = o.optString("av", ""),
                        isMusic = o.optBoolean("m", false)
                    )
                )
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    companion object {
        const val MODE_YOUTUBE = "youtube"
        const val MODE_MUSIC = "music"
        const val MODE_LIBRARY = "library"

        const val THEME_AMOLED = "amoled"
        const val THEME_DARK = "dark"
        const val THEME_LIGHT = "light"
        const val THEME_SYSTEM = "system"

        const val AUTH_COOKIE = "cookie"
        const val AUTH_OAUTH = "oauth"

        private const val KEY_LAST_MODE = "last_mode"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_LANGUAGE = "language_code"

        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_COOKIE_BLOCK = "strict_cookie_block"

        private const val KEY_BACKGROUND_PLAY = "background_play"
        private const val KEY_PIP_AUTO = "pip_auto_enter"
        private const val KEY_AUDIO_ONLY = "audio_only"
        private const val KEY_LOOP_PLAYBACK = "loop_playback"
        private const val KEY_PLAYBACK_SPEED = "default_speed"
        private const val KEY_QUALITY = "preferred_quality"
        private const val KEY_AUTO_LANDSCAPE = "auto_landscape_fs"
        private const val KEY_HIDE_SHORTS = "hide_shorts"
        private const val KEY_RYD_ENABLED = "ryd_enabled"
        private const val KEY_SYNC_WATCH_HISTORY = "sync_watch_history"
        private const val KEY_RESUME_PLAYBACK = "resume_playback"
        private const val KEY_EQ_PRESET = "eq_preset"
        private const val KEY_RESUME_MAP = "resume_positions_json"
        private const val KEY_FALLBACK_URL = "fallback_instance_url"

        private const val KEY_SB_ENABLED = "sb_enabled"
        private const val KEY_SB_SPONSOR = "sb_sponsor"
        private const val KEY_SB_SELFPROMO = "sb_selfpromo"
        private const val KEY_SB_INTERACTION = "sb_interaction"
        private const val KEY_SB_INTRO = "sb_intro"
        private const val KEY_SB_OUTRO = "sb_outro"
        private const val KEY_SB_MUSIC_OFFTOPIC = "sb_music_offtopic"

        private const val KEY_AUTH_METHOD = "auth_method"
        private const val KEY_AUTH_COOKIE = "auth_cookie_header"
        private const val KEY_AUTH_SAPISID = "auth_sapisid"
        private const val KEY_OAUTH_ACCESS = "oauth_access"
        private const val KEY_OAUTH_REFRESH = "oauth_refresh"
        private const val KEY_OAUTH_EXPIRES = "oauth_expires"
        private const val KEY_OAUTH_CLIENT_ID = "oauth_client_id"
        private const val KEY_OAUTH_CLIENT_SECRET = "oauth_client_secret"
        private const val KEY_ACCOUNT_NAME = "account_name"
        private const val KEY_ACCOUNT_HANDLE = "account_handle"
        private const val KEY_ACCOUNT_AVATAR = "account_avatar"
        private const val KEY_BRAND_PAGE_ID = "brand_page_id"
        private const val KEY_STRIPPED_COOKIES = "stripped_cookies"

        private const val KEY_FAVORITES = "local_favorites"
        private const val KEY_HISTORY = "local_history"
        private const val KEY_PLAYLISTS = "local_playlists"

        private const val KEY_STAT_ADS = "stat_ads_blocked"
        private const val KEY_STAT_TRACKERS = "stat_trackers_blocked"
        private const val KEY_STAT_SPONSORS = "stat_sponsors_skipped"
        private const val KEY_STAT_SECONDS = "stat_seconds_saved"
    }
}
