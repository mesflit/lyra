package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.prefs.PrefsStore
import java.security.SecureRandom
import java.util.Locale

/**
 * Syncs watch & music listening history to the user's signed-in Google Account via YouTube's
 * native playback & watchtime stats endpoints (HTTP 204).
 * Strictly NO-OP in Guest Mode or when disabled in Settings, and sends ZERO tracking cookies.
 */
object WatchHistoryReporter {

    private const val YT_ORIGIN = "https://www.youtube.com"
    private const val YTM_ORIGIN = "https://music.youtube.com"
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val rng = SecureRandom()

    fun generateCpn(): String {
        val sb = StringBuilder(16)
        repeat(16) {
            sb.append(CPN_CHARS[rng.nextInt(CPN_CHARS.length)])
        }
        return sb.toString()
    }

    fun reportPlaybackStart(
        prefs: PrefsStore,
        playbackUrl: String,
        cpn: String,
        isMusic: Boolean
    ) {
        if (playbackUrl.isBlank() || !prefs.syncWatchHistoryEnabled || !prefs.getAccountProfile().signedIn) return
        try {
            val origin = if (isMusic) YTM_ORIGIN else YT_ORIGIN
            val clientName = if (isMusic) "WEB_REMIX" else "WEB"
            val clientVer = if (isMusic) "1.20250214.01.00" else "2.20250214.01.00"
            val base = playbackUrl.replace("https://s.youtube.com", origin)
            val sep = if (base.contains("?")) "&" else "?"
            val fullUrl = "${base}${sep}ver=2&cpn=$cpn&c=$clientName&cver=$clientVer&cmt=0"
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, origin).apply {
                put("User-Agent", USER_AGENT)
            }
            HttpClient.get(fullUrl, headers, timeoutMs = 5000)
        } catch (_: Throwable) {
        }
    }

    fun reportWatchtime(
        prefs: PrefsStore,
        watchtimeUrl: String,
        cpn: String,
        startSec: Double,
        endSec: Double,
        durationSec: Long,
        isMusic: Boolean,
        isPlaying: Boolean,
        isFinal: Boolean
    ) {
        if (watchtimeUrl.isBlank() || !prefs.syncWatchHistoryEnabled || !prefs.getAccountProfile().signedIn) return
        if (endSec < 1.0 || endSec < startSec) return
        try {
            val origin = if (isMusic) YTM_ORIGIN else YT_ORIGIN
            val clientName = if (isMusic) "WEB_REMIX" else "WEB"
            val clientVer = if (isMusic) "1.20250214.01.00" else "2.20250214.01.00"
            val base = watchtimeUrl.replace("https://s.youtube.com", origin)
            val sep = if (base.contains("?")) "&" else "?"
            val stStr = String.format(Locale.US, "%.1f", startSec.coerceAtLeast(0.0))
            val etStr = String.format(Locale.US, "%.1f", endSec.coerceAtLeast(startSec))
            val state = if (isPlaying) "playing" else "paused"
            val finalParam = if (isFinal) "&final=1" else ""
            val lenParam = if (durationSec > 0L) "&len=$durationSec" else ""
            val fullUrl = "${base}${sep}ver=2&cpn=$cpn&c=$clientName&cver=$clientVer&st=$stStr&et=$etStr&cmt=$etStr$lenParam&state=$state$finalParam"
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, origin).apply {
                put("User-Agent", USER_AGENT)
            }
            HttpClient.get(fullUrl, headers, timeoutMs = 5000)
        } catch (_: Throwable) {
        }
    }
}
