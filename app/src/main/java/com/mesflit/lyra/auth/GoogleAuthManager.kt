package com.mesflit.lyra.auth

import com.mesflit.lyra.data.HttpClient
import com.mesflit.lyra.model.AccountProfile
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Google Account authentication manager for YouTube & YouTube Music InnerTube APIs.
 * - Strips all ad/analytics/tracking cookies while preserving complete Google auth tokens.
 * - Computes full triple-hash Authorization header (SAPISIDHASH + SAPISID1PHASH + SAPISID3PHASH)
 *   required by 2025/2026 YouTube WEB & WEB_REMIX personalized browse endpoints.
 * - Discovers and supports Brand Accounts (context.user.onBehalfOfUser) via account/accounts_list.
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
        "PREF",
        "SOCS"
    )

    data class BrandChannel(
        val name: String,
        val handle: String,
        val pageId: String, // Empty string for primary personal account
        val isSelected: Boolean = false
    )

    data class SanitizedCookieResult(
        val cookieHeader: String,
        val sapisid: String,
        val sapisid1p: String,
        val sapisid3p: String,
        val keptCount: Int,
        val strippedTrackersCount: Int
    )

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
        val sapisid1p = kept["__Secure-1PAPISID"] ?: sapisid
        val sapisid3p = kept["__Secure-3PAPISID"] ?: sapisid
        val header = kept.entries.joinToString("; ") { "${it.key}=${it.value}" }
        return SanitizedCookieResult(header, sapisid, sapisid1p, sapisid3p, kept.size, stripped)
    }

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    /**
     * Builds full triple-hash Authorization header accepted by both www.youtube.com and music.youtube.com.
     */
    fun buildFullSapisidAuthorization(
        sapisid: String,
        sapisid1p: String,
        sapisid3p: String,
        origin: String
    ): String {
        val ts = System.currentTimeMillis() / 1000L
        val parts = ArrayList<String>(3)
        if (sapisid.isNotBlank()) {
            parts.add("SAPISIDHASH ${ts}_${sha1Hex("$ts $sapisid $origin")}")
        }
        if (sapisid1p.isNotBlank()) {
            parts.add("SAPISID1PHASH ${ts}_${sha1Hex("$ts $sapisid1p $origin")}")
        }
        if (sapisid3p.isNotBlank()) {
            parts.add("SAPISID3PHASH ${ts}_${sha1Hex("$ts $sapisid3p $origin")}")
        }
        return parts.joinToString(" ")
    }

    /**
     * Builds zero-tracking InnerTube headers for the given origin (https://www.youtube.com or https://music.youtube.com).
     */
    fun buildAuthHeaders(prefs: PrefsStore, origin: String): MutableMap<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["Origin"] = origin
        headers["Referer"] = "$origin/"
        headers["X-Origin"] = origin

        if (prefs.authMethod == PrefsStore.AUTH_COOKIE) {
            val cookie = prefs.authCookieHeader
            val sapisid = prefs.authSapisid
            if (cookie.isNotBlank() && sapisid.isNotBlank()) {
                val s1p = extractCookieValue(cookie, "__Secure-1PAPISID").ifBlank { sapisid }
                val s3p = extractCookieValue(cookie, "__Secure-3PAPISID").ifBlank { sapisid }
                headers["Cookie"] = cookie
                headers["Authorization"] = buildFullSapisidAuthorization(sapisid, s1p, s3p, origin)
                headers["X-Goog-AuthUser"] = "0"
                val pageId = prefs.brandPageId
                if (pageId.isNotBlank()) {
                    headers["X-Goog-PageId"] = pageId
                }
                return headers
            }
        }

        if (prefs.strictCookieBlockEnabled) {
            headers["Cookie"] = ESSENTIAL_SOCS_COOKIE
        }
        return headers
    }

    /**
     * Attaches context.user.onBehalfOfUser if a Brand Account is active.
     */
    fun attachUserContext(prefs: PrefsStore, contextObj: JSONObject) {
        val pageId = prefs.brandPageId
        if (pageId.isNotBlank()) {
            contextObj.put("user", JSONObject().apply {
                put("onBehalfOfUser", pageId)
                put("lockedSafetyMode", false)
            })
        }
    }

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
            "Authorization" to buildFullSapisidAuthorization(sanitized.sapisid, sanitized.sapisid1p, sanitized.sapisid3p, origin),
            "X-Goog-AuthUser" to "0",
            "X-YouTube-Client-Name" to "1",
            "X-YouTube-Client-Version" to "2.20250214.01.00",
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

            // Auto-detect selected Brand Account channel (if any)
            val channels = fetchBrandChannels(prefs)
            val selectedBrand = channels.firstOrNull { it.isSelected && it.pageId.isNotBlank() }
            if (selectedBrand != null) {
                prefs.brandPageId = selectedBrand.pageId
                if (selectedBrand.name.isNotBlank()) prefs.accountDisplayName = selectedBrand.name
                if (selectedBrand.handle.isNotBlank()) prefs.accountHandle = selectedBrand.handle
            } else {
                prefs.brandPageId = ""
            }

            Result.success(prefs.getAccountProfile())
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Queries account/accounts_list to discover primary & Brand Account channels under the signed-in Google account.
     */
    fun fetchBrandChannels(prefs: PrefsStore): List<BrandChannel> {
        if (prefs.authCookieHeader.isBlank() || prefs.authSapisid.isBlank()) return emptyList()
        return try {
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
            val headers = buildAuthHeaders(prefs, origin).apply {
                put("X-YouTube-Client-Name", "1")
                put("X-YouTube-Client-Version", "2.20250214.01.00")
                put("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/131.0.0.0 Safari/537.36")
            }
            val resp = HttpClient.postJson(
                "https://www.youtube.com/youtubei/v1/account/accounts_list?prettyPrint=false",
                body,
                headers
            )
            if (resp.code !in 200..299) return emptyList()
            val out = ArrayList<BrandChannel>()
            fun walk(node: Any?, depth: Int) {
                if (node == null || depth > 22) return
                when (node) {
                    is JSONObject -> {
                        if (node.has("accountItem")) {
                            val item = node.optJSONObject("accountItem") ?: return
                            val name = extractText(item.optJSONObject("accountName"))
                            val handle = extractText(item.optJSONObject("channelHandle"))
                            val isSel = item.optBoolean("isSelected", false)
                            var pageId = ""
                            val tokens = item.optJSONObject("serviceEndpoint")
                                ?.optJSONObject("selectActiveIdentityEndpoint")
                                ?.optJSONArray("supportedTokens")
                            if (tokens != null) {
                                for (i in 0 until tokens.length()) {
                                    val pid = tokens.optJSONObject(i)
                                        ?.optJSONObject("pageIdToken")
                                        ?.optString("pageId").orEmpty()
                                    if (pid.isNotBlank()) {
                                        pageId = pid
                                        break
                                    }
                                }
                            }
                            if (name.isNotBlank()) {
                                out.add(BrandChannel(name, handle, pageId, isSel))
                            }
                        } else {
                            val keys = node.keys()
                            while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)
                        }
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                    }
                }
            }
            walk(JSONObject(resp.body), 0)
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extractCookieValue(cookieHeader: String, key: String): String {
        for (part in cookieHeader.split(";")) {
            val t = part.trim()
            val eq = t.indexOf('=')
            if (eq > 0 && t.substring(0, eq).trim() == key) {
                return t.substring(eq + 1).trim()
            }
        }
        return ""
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
            is JSONArray -> {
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
