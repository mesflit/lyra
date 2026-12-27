package com.mesflit.lyra.auth

import com.mesflit.lyra.data.HttpClient
import com.mesflit.lyra.model.AccountProfile
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 100% WebView-free Google Account authentication engine.
 * Supports:
 * 1. OAuth 2.0 Device Authorization Flow (opens https://www.google.com/device in system browser).
 * 2. Sanitized Browser Session Import (SAPISIDHASH SHA-1 signing) with automatic tracker/ad cookie stripping.
 */
object GoogleAuthManager {

    private const val ESSENTIAL_SOCS_COOKIE = "SOCS=CAESEwgDEgk2ODE3MTY5NjQaAmVuIAEaBgiA_LyaBg"

    private val essentialAuthCookieKeys = setOf(
        "SAPISID",
        "SID",
        "HSID",
        "SSID",
        "APISID",
        "__Secure-1PSID",
        "__Secure-3PSID",
        "__Secure-1PAPISID",
        "__Secure-3PAPISID",
        "SIDCC",
        "__Secure-1PSIDCC",
        "__Secure-3PSIDCC",
        "__Secure-1PSIDTS",
        "__Secure-3PSIDTS",
        "LOGIN_INFO",
        "SOCS"
    )

    data class SanitizedCookieResult(
        val cookieHeader: String,
        val sapisid: String,
        val keptCount: Int,
        val strippedTrackersCount: Int
    )

    data class DeviceCodeSession(
        val deviceCode: String,
        val userCode: String,
        val verificationUrl: String,
        val intervalSec: Int,
        val expiresInSec: Int
    )

    /**
     * Strips every non-essential, advertising, and analytics cookie from a pasted browser Cookie header,
     * keeping strictly the minimal Google authentication tokens required for SAPISIDHASH signing.
     */
    fun sanitizeCookieHeader(rawInput: String): SanitizedCookieResult {
        val cleaned = rawInput
            .replace("\r", "")
            .replace("\n", "; ")
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()

        val kept = LinkedHashMap<String, String>()
        var stripped = 0
        for (part in cleaned.split(";")) {
            val trimmed = part.trim()
            val eq = trimmed.indexOf('=')
            if (eq <= 0) continue
            val name = trimmed.substring(0, eq).trim()
            val value = trimmed.substring(eq + 1).trim()
            if (value.isBlank()) continue
            if (essentialAuthCookieKeys.contains(name)) {
                kept[name] = value
            } else {
                stripped++
            }
        }
        if (!kept.containsKey("SOCS")) {
            kept["SOCS"] = "CAESEwgDEgk2ODE3MTY5NjQaAmVuIAEaBgiA_LyaBg"
        }
        val sapisid = kept["SAPISID"] ?: kept["__Secure-3PAPISID"] ?: kept["__Secure-1PAPISID"] ?: ""
        val header = kept.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return SanitizedCookieResult(header, sapisid, kept.size, stripped)
    }

    fun buildSapisidHash(sapisid: String, origin: String): String {
        val ts = System.currentTimeMillis() / 1000L
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$ts $sapisid $origin".toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            hex.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return "SAPISIDHASH ${ts}_$hex"
    }

    /**
     * Builds zero-tracking HTTP headers for InnerTube requests, attaching authenticated headers
     * only when signed in and otherwise sending strictly the non-tracking SOCS consent cookie.
     */
    fun buildAuthHeaders(prefs: PrefsStore, origin: String): MutableMap<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["Origin"] = origin
        headers["Referer"] = "$origin/"
        headers["X-Origin"] = origin

        when (prefs.authMethod) {
            PrefsStore.AUTH_COOKIE -> {
                val cookie = prefs.authCookieHeader
                val sapisid = prefs.authSapisid
                if (cookie.isNotBlank() && sapisid.isNotBlank()) {
                    headers["Cookie"] = cookie
                    headers["Authorization"] = buildSapisidHash(sapisid, origin)
                    headers["X-Goog-AuthUser"] = "0"
                    return headers
                }
            }
            PrefsStore.AUTH_OAUTH -> {
                val token = getValidOAuthToken(prefs)
                if (token.isNotBlank()) {
                    headers["Authorization"] = "Bearer $token"
                    if (prefs.strictCookieBlockEnabled) {
                        headers["Cookie"] = ESSENTIAL_SOCS_COOKIE
                    }
                    return headers
                }
            }
        }

        if (prefs.strictCookieBlockEnabled) {
            headers["Cookie"] = ESSENTIAL_SOCS_COOKIE
        }
        return headers
    }

    /**
     * Imports a sanitized browser Cookie session and verifies it live against YouTube's account_menu API.
     */
    fun importAndVerifyCookieSession(prefs: PrefsStore, rawCookie: String): Result<AccountProfile> {
        val sanitized = sanitizeCookieHeader(rawCookie)
        if (sanitized.sapisid.isBlank()) {
            return Result.failure(IllegalArgumentException("SAPISID / __Secure-3PAPISID cookie not found"))
        }

        val origin = "https://www.youtube.com"
        val body = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20250214.01.00")
                    put("hl", "en")
                    put("gl", "US")
                })
            })
        }.toString()

        val headers = mapOf(
            "Origin" to origin,
            "Referer" to "$origin/",
            "X-Origin" to origin,
            "Cookie" to sanitized.cookieHeader,
            "Authorization" to buildSapisidHash(sanitized.sapisid, origin),
            "X-Goog-AuthUser" to "0",
            "User-Agent" to "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36"
        )

        return try {
            val resp = HttpClient.postJson(
                "https://www.youtube.com/youtubei/v1/account/account_menu?prettyPrint=false",
                body,
                headers
            )
            if (resp.code !in 200..299) {
                return Result.failure(IllegalStateException("HTTP ${resp.code}"))
            }
            val parsed = parseAccountMenu(resp.body)
            val displayName = parsed.first.ifBlank { "Google Account" }
            val handle = parsed.second
            val avatar = parsed.third

            prefs.authMethod = PrefsStore.AUTH_COOKIE
            prefs.authCookieHeader = sanitized.cookieHeader
            prefs.authSapisid = sanitized.sapisid
            prefs.accountDisplayName = displayName
            prefs.accountHandle = handle
            prefs.accountAvatarUrl = avatar
            prefs.strippedTrackerCookiesCount = sanitized.strippedTrackersCount
            if (sanitized.strippedTrackersCount > 0) {
                prefs.incrementTrackersBlocked(sanitized.strippedTrackersCount.toLong())
            }
            Result.success(prefs.getAccountProfile())
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Initiates Google OAuth 2.0 Device Authorization Grant (RFC 8628) without WebView.
     */
    fun startOAuthDeviceFlow(clientId: String): Result<DeviceCodeSession> {
        if (clientId.isBlank()) {
            return Result.failure(IllegalArgumentException("OAuth Client ID is required"))
        }
        return try {
            val scope = URLEncoder.encode(
                "https://www.googleapis.com/auth/youtube https://www.googleapis.com/auth/youtube.readonly",
                "UTF-8"
            )
            val form = "client_id=${URLEncoder.encode(clientId.trim(), "UTF-8")}&scope=$scope"
            val resp = HttpClient.postForm("https://oauth2.googleapis.com/device/code", form)
            val obj = JSONObject(resp.body)
            if (resp.code !in 200..299) {
                val err = obj.optString("error_description", obj.optString("error", "HTTP ${resp.code}"))
                return Result.failure(IllegalStateException(err))
            }
            Result.success(
                DeviceCodeSession(
                    deviceCode = obj.getString("device_code"),
                    userCode = obj.getString("user_code"),
                    verificationUrl = obj.optString("verification_url", "https://www.google.com/device"),
                    intervalSec = obj.optInt("interval", 5).coerceAtLeast(3),
                    expiresInSec = obj.optInt("expires_in", 600)
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Polls Google's OAuth 2.0 token endpoint once. Returns:
     * - "pending" if user hasn't authorized yet
     * - "ok" if tokens were saved
     * - error string otherwise
     */
    fun pollOAuthDeviceToken(
        prefs: PrefsStore,
        clientId: String,
        clientSecret: String,
        deviceCode: String
    ): String {
        return try {
            val sb = StringBuilder()
            sb.append("client_id=").append(URLEncoder.encode(clientId.trim(), "UTF-8"))
            if (clientSecret.isNotBlank()) {
                sb.append("&client_secret=").append(URLEncoder.encode(clientSecret.trim(), "UTF-8"))
            }
            sb.append("&device_code=").append(URLEncoder.encode(deviceCode, "UTF-8"))
            sb.append("&grant_type=").append(URLEncoder.encode("urn:ietf:params:oauth:grant-type:device_code", "UTF-8"))

            val resp = HttpClient.postForm("https://oauth2.googleapis.com/token", sb.toString())
            val obj = JSONObject(resp.body)
            if (resp.code in 200..299 && obj.has("access_token")) {
                val access = obj.getString("access_token")
                val refresh = obj.optString("refresh_token", "")
                val expiresIn = obj.optLong("expires_in", 3500L)
                prefs.authMethod = PrefsStore.AUTH_OAUTH
                prefs.oauthClientId = clientId
                prefs.oauthClientSecret = clientSecret
                prefs.oauthAccessToken = access
                if (refresh.isNotBlank()) prefs.oauthRefreshToken = refresh
                prefs.oauthExpiresAtMs = System.currentTimeMillis() + (expiresIn - 60L) * 1000L
                prefs.accountDisplayName = "Google OAuth Account"
                prefs.accountHandle = "OAuth 2.0 Device Flow"
                "ok"
            } else {
                val err = obj.optString("error", "unknown")
                if (err == "authorization_pending" || err == "slow_down") "pending" else err
            }
        } catch (t: Throwable) {
            t.message ?: "network_error"
        }
    }

    private fun getValidOAuthToken(prefs: PrefsStore): String {
        val current = prefs.oauthAccessToken
        if (current.isNotBlank() && System.currentTimeMillis() < prefs.oauthExpiresAtMs) {
            return current
        }
        val refresh = prefs.oauthRefreshToken
        val clientId = prefs.oauthClientId
        if (refresh.isBlank() || clientId.isBlank()) return current
        return try {
            val sb = StringBuilder()
            sb.append("client_id=").append(URLEncoder.encode(clientId, "UTF-8"))
            if (prefs.oauthClientSecret.isNotBlank()) {
                sb.append("&client_secret=").append(URLEncoder.encode(prefs.oauthClientSecret, "UTF-8"))
            }
            sb.append("&refresh_token=").append(URLEncoder.encode(refresh, "UTF-8"))
            sb.append("&grant_type=refresh_token")
            val resp = HttpClient.postForm("https://oauth2.googleapis.com/token", sb.toString())
            if (resp.code in 200..299) {
                val obj = JSONObject(resp.body)
                val nextToken = obj.optString("access_token", "")
                val expiresIn = obj.optLong("expires_in", 3500L)
                if (nextToken.isNotBlank()) {
                    prefs.oauthAccessToken = nextToken
                    prefs.oauthExpiresAtMs = System.currentTimeMillis() + (expiresIn - 60L) * 1000L
                    return nextToken
                }
            }
            current
        } catch (_: Throwable) {
            current
        }
    }

    private fun parseAccountMenu(json: String): Triple<String, String, String> {
        var name = ""
        var handle = ""
        var avatar = ""
        try {
            val root = JSONObject(json)
            val header = findFirstObjectByKey(root, "activeAccountHeaderRenderer")
            if (header != null) {
                name = extractText(header.optJSONObject("accountName"))
                handle = extractText(header.optJSONObject("channelHandle"))
                    .ifBlank { extractText(header.optJSONObject("email")) }
                val thumbs = header.optJSONObject("accountPhoto")?.optJSONArray("thumbnails")
                if (thumbs != null && thumbs.length() > 0) {
                    avatar = thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
                }
            }
        } catch (_: Throwable) {
        }
        return Triple(name, handle, avatar)
    }

    private fun findFirstObjectByKey(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) return node.optJSONObject(key)
                val it = node.keys()
                while (it.hasNext()) {
                    val found = findFirstObjectByKey(node.opt(it.next()), key)
                    if (found != null) return found
                }
            }
            is org.json.JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findFirstObjectByKey(node.opt(i), key)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun extractText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().trim()
    }
}
