package com.mesflit.lyra.engine

import android.webkit.CookieManager
import android.webkit.WebStorage

/**
 * Manages cookie privacy, essential-only Google/YouTube consent cookies (bypassing cookie walls),
 * and selective tracker cookie cleanup that preserves active Google Account sessions.
 */
object CookiePrivacyManager {

    // Google/YouTube essential-only (reject optional tracking & ad personalization) SOCS cookie
    private const val ESSENTIAL_SOCS_VALUE = "CAESEwgDEgk2ODE3MTY5NjQaAmVuIAEaBgiA_LyaBg"

    private val googleAuthCookiePrefixes = setOf(
        "SID",
        "HSID",
        "SSID",
        "APISID",
        "SAPISID",
        "SIDCC",
        "LOGIN_INFO",
        "__Secure-1PSID",
        "__Secure-3PSID",
        "__Secure-1PAPISID",
        "__Secure-3PAPISID",
        "__Secure-1PSIDCC",
        "__Secure-3PSIDCC",
        "__Secure-1PSIDTS",
        "__Secure-3PSIDTS",
        "ACCOUNT_CHOOSER",
        "LSID",
        "__Host-GAPS"
    )

    private val knownTrackerCookies = setOf(
        "_ga",
        "_gid",
        "_gat",
        "IDE",
        "DSID",
        "GPS",
        "VISITOR_PRIVACY_METADATA",
        "NID",
        "ANID",
        "1P_JAR",
        "AEC",
        "DV",
        "RUL",
        "test_cookie"
    )

    private val consentHosts = listOf(
        "https://m.youtube.com",
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://consent.youtube.com",
        "https://www.google.com"
    )

    fun applyEssentialConsentCookie(enabled: Boolean) {
        if (!enabled) return
        try {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            val ytCookie = "SOCS=$ESSENTIAL_SOCS_VALUE; Domain=.youtube.com; Path=/; Secure; SameSite=Lax; Max-Age=31536000"
            val googleCookie = "SOCS=$ESSENTIAL_SOCS_VALUE; Domain=.google.com; Path=/; Secure; SameSite=Lax; Max-Age=31536000"
            cm.setCookie("https://m.youtube.com", ytCookie)
            cm.setCookie("https://music.youtube.com", ytCookie)
            cm.setCookie("https://www.youtube.com", ytCookie)
            cm.setCookie("https://www.google.com", googleCookie)
            cm.flush()
        } catch (_: Throwable) {
        }
    }

    fun isSignedInToGoogle(): Boolean {
        return try {
            val cm = CookieManager.getInstance()
            val ytCookies = cm.getCookie("https://m.youtube.com").orEmpty()
            val musicCookies = cm.getCookie("https://music.youtube.com").orEmpty()
            val combined = "$ytCookies; $musicCookies"
            combined.contains("SAPISID=") ||
                combined.contains("__Secure-1PSID=") ||
                combined.contains("__Secure-3PSID=") ||
                combined.contains("LOGIN_INFO=")
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Purges advertising and analytics cookies across YouTube/Google/ad-network domains
     * without signing the user out of their Google account.
     * Returns the count of expired tracker cookie entries.
     */
    fun purgeTrackerCookiesKeepAuth(keepConsentCookie: Boolean): Int {
        var purged = 0
        try {
            val cm = CookieManager.getInstance()
            val domains = listOf(
                "https://m.youtube.com" to ".youtube.com",
                "https://music.youtube.com" to ".youtube.com",
                "https://www.youtube.com" to ".youtube.com",
                "https://www.google.com" to ".google.com",
                "https://doubleclick.net" to ".doubleclick.net",
                "https://googlesyndication.com" to ".googlesyndication.com"
            )
            for ((url, domain) in domains) {
                val raw = cm.getCookie(url) ?: continue
                for (pair in raw.split(";")) {
                    val trimmed = pair.trim()
                    val eqIdx = trimmed.indexOf('=')
                    if (eqIdx <= 0) continue
                    val name = trimmed.substring(0, eqIdx).trim()
                    if (googleAuthCookiePrefixes.contains(name) || name == "SOCS" || name == "PREF") {
                        continue
                    }
                    val isAdDomain = domain.contains("doubleclick") || domain.contains("googlesyndication")
                    if (isAdDomain || knownTrackerCookies.contains(name) || name.startsWith("_ga")) {
                        cm.setCookie(url, "$name=; Domain=$domain; Path=/; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                        cm.setCookie(url, "$name=; Path=/; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                        purged++
                    }
                }
            }
            if (keepConsentCookie) {
                applyEssentialConsentCookie(true)
            } else {
                cm.flush()
            }
        } catch (_: Throwable) {
        }
        return purged
    }

    fun clearAllCookiesAndSignOut(reapplyConsentCookie: Boolean, onDone: () -> Unit) {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies {
                try {
                    WebStorage.getInstance().deleteAllData()
                } catch (_: Throwable) {
                }
                if (reapplyConsentCookie) {
                    applyEssentialConsentCookie(true)
                } else {
                    try {
                        cm.flush()
                    } catch (_: Throwable) {
                    }
                }
                onDone()
            }
        } catch (_: Throwable) {
            onDone()
        }
    }

    fun flushCookies() {
        try {
            CookieManager.getInstance().flush()
        } catch (_: Throwable) {
        }
    }

    fun isGoogleAuthUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.startsWith("https://accounts.google.com") ||
            lower.startsWith("https://accounts.youtube.com") ||
            lower.startsWith("https://myaccount.google.com") ||
            lower.startsWith("https://gds.google.com")
    }
}
