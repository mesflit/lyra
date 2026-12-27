package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.ResolvedStreams
import com.mesflit.lyra.model.StreamFormat
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Multi-client native stream resolver updated for late-2026 YouTube InnerTube requirements:
 * - Fetches & caches fresh X-Goog-Visitor-Id (visitorData) from youtube.com/sw.js_data
 * - Sends exact X-YouTube-Client-Name & X-YouTube-Client-Version headers
 * - Uses IOS_PRODUCER (H.264 + AAC HLS, works without PO Token/JS solver) and VISIONOS (HLS) first,
 *   extracting both full Video+Audio HLS and pure-Audio AAC HLS playlists from the master .m3u8
 * - Returns ordered candidate streams so NativeMediaPlayerEngine can auto-failover if a stream 403s
 */
object StreamResolver {

    private data class ClientProfile(
        val name: String,
        val clientIdHeader: String,
        val clientVersion: String,
        val endpoint: String,
        val origin: String,
        val userAgent: String,
        val useAuth: Boolean,
        val clientJson: (visitorData: String) -> JSONObject
    )

    private val defaultFallbackInstances = listOf(
        "https://api.piped.private.coffee",
        "https://inv.nadeko.net",
        "https://yewtu.be"
    )

    @Volatile
    private var cachedVisitorData: String = ""

    @Volatile
    private var visitorFetchedAtMs: Long = 0L

    private val profiles: List<ClientProfile> = listOf(
        // 1. IOS_PRODUCER (ID 92): H.264 (avc1) + AAC (mp4a) HLS only — 100% hardware-compatible with Android MediaPlayer, no PO token!
        ClientProfile(
            name = "IOS_PRODUCER",
            clientIdHeader = "92",
            clientVersion = "0.147.945",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            useAuth = false,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "IOS_PRODUCER")
                    put("clientVersion", "0.147.945")
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.2.22D82")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        ),
        // 2. VISIONOS (ID 101): High-res HLS + separate AAC audio playlist, no PO token / no JS player needed!
        ClientProfile(
            name = "VISIONOS",
            clientIdHeader = "101",
            clientVersion = "1.02",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            useAuth = false,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "VISIONOS")
                    put("clientVersion", "1.02")
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "26.5.23O471")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        ),
        // 3. IOS (ID 5): HLS + direct streams fallback
        ClientProfile(
            name = "IOS",
            clientIdHeader = "5",
            clientVersion = "21.26.4",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            useAuth = false,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "IOS")
                    put("clientVersion", "21.26.4")
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.2.22D82")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        ),
        // 4. ANDROID_VR (ID 28): Authenticated / muxed MP4 fallback
        ClientProfile(
            name = "ANDROID_VR",
            clientIdHeader = "28",
            clientVersion = "1.65.10",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            useAuth = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.65.10")
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("androidSdkVersion", 32)
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        ),
        // 5. ANDROID_MUSIC (ID 21): Authenticated music fallback
        ClientProfile(
            name = "ANDROID_MUSIC",
            clientIdHeader = "21",
            clientVersion = "7.29.52",
            endpoint = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://music.youtube.com",
            userAgent = "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip",
            useAuth = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "ANDROID_MUSIC")
                    put("clientVersion", "7.29.52")
                    put("androidSdkVersion", 34)
                    put("osName", "Android")
                    put("osVersion", "14")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )
    )

    /**
     * Resolves playable stream candidates in priority order.
     * Supports skipping previously failed sources so NativeMediaPlayerEngine can failover automatically.
     */
    fun resolve(
        prefs: PrefsStore,
        videoId: String,
        preferMusic: Boolean,
        skipSources: Set<String> = emptySet()
    ): Result<ResolvedStreams> {
        val visitorData = getFreshVisitorData()
        var lastError = "Unable to resolve playable stream"

        for (profile in profiles) {
            if (skipSources.contains(profile.name)) continue
            val resolved = tryInnerTubeProfile(prefs, videoId, profile, visitorData)
            if (resolved.isSuccess) {
                return resolved
            } else {
                lastError = resolved.exceptionOrNull()?.message ?: lastError
            }
        }

        // Fallback to user-configured or public Piped / Invidious instance
        val fallbacks = buildList {
            if (prefs.fallbackInstanceUrl.isNotBlank()) add(prefs.fallbackInstanceUrl.trimEnd('/'))
            addAll(defaultFallbackInstances)
        }
        for (base in fallbacks) {
            val tag = "Fallback:$base"
            if (skipSources.contains(tag)) continue
            val resolved = tryFallbackInstance(base, videoId)
            if (resolved != null) {
                return Result.success(resolved)
            }
        }

        return Result.failure(IllegalStateException(lastError))
    }

    private fun getFreshVisitorData(): String {
        val now = System.currentTimeMillis()
        if (cachedVisitorData.isNotBlank() && now - visitorFetchedAtMs < 20 * 60_000L) {
            return cachedVisitorData
        }
        try {
            val resp = HttpClient.get(
                url = "https://www.youtube.com/sw.js_data",
                headers = mapOf(
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                ),
                timeoutMs = 6000
            )
            if (resp.code == 200 && resp.body.isNotBlank()) {
                val cleaned = resp.body.removePrefix(")]}'").trim()
                val arr = JSONArray(cleaned)
                val vd = arr.optJSONArray(0)
                    ?.optJSONArray(2)
                    ?.optJSONArray(0)
                    ?.optJSONArray(0)
                    ?.optString(13)
                    .orEmpty()
                if (vd.length > 10) {
                    cachedVisitorData = vd
                    visitorFetchedAtMs = now
                    return vd
                }
            }
        } catch (_: Throwable) {
        }
        return cachedVisitorData
    }

    private fun tryInnerTubeProfile(
        prefs: PrefsStore,
        videoId: String,
        profile: ClientProfile,
        visitorData: String
    ): Result<ResolvedStreams> {
        return try {
            val body = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", profile.clientJson(visitorData))
                })
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }.toString()

            val headers = if (profile.useAuth && prefs.getAccountProfile().signedIn) {
                GoogleAuthManager.buildAuthHeaders(prefs, profile.origin)
            } else {
                linkedMapOf("Origin" to profile.origin, "Referer" to "${profile.origin}/")
            }
            headers["User-Agent"] = profile.userAgent
            headers["X-YouTube-Client-Name"] = profile.clientIdHeader
            headers["X-YouTube-Client-Version"] = profile.clientVersion
            if (visitorData.isNotBlank()) {
                headers["X-Goog-Visitor-Id"] = visitorData
            }

            val resp = HttpClient.postJson(profile.endpoint, body, headers, timeoutMs = 9000)
            if (resp.code !in 200..299) {
                return Result.failure(IllegalStateException("${profile.name}: HTTP ${resp.code}"))
            }

            val root = JSONObject(resp.body)

            // Count & discard any adPlacements / playerAds / adSlots
            val totalAds = (root.optJSONArray("adPlacements")?.length() ?: 0) +
                (root.optJSONArray("playerAds")?.length() ?: 0) +
                (root.optJSONArray("adSlots")?.length() ?: 0)
            if (totalAds > 0 && prefs.adBlockEnabled) {
                prefs.incrementAdsBlocked(totalAds.toLong())
            }

            val statusObj = root.optJSONObject("playabilityStatus")
            val status = statusObj?.optString("status").orEmpty()
            val reason = statusObj?.optString("reason").orEmpty()
            val streaming = root.optJSONObject("streamingData")
            if (status != "OK" || streaming == null) {
                return Result.failure(IllegalStateException(reason.ifBlank { "${profile.name}: $status" }))
            }

            val hlsUrl = streaming.optString("hlsManifestUrl").takeIf { it.startsWith("http") }
            var hlsAudioUrl: String? = null

            // Extract pure-audio AAC playlist URI directly from master HLS manifest for YouTube Music / Audio-Only mode!
            if (hlsUrl != null) {
                hlsAudioUrl = extractBestHlsAudioUri(hlsUrl, profile.userAgent)
            }

            val videoFormats = ArrayList<StreamFormat>()
            val audioFormats = ArrayList<StreamFormat>()

            parseFormatArray(streaming.optJSONArray("formats"), videoFormats, audioFormats, isAdaptive = false, profile.userAgent)
            parseFormatArray(streaming.optJSONArray("adaptiveFormats"), videoFormats, audioFormats, isAdaptive = true, profile.userAgent)

            if (hlsUrl == null && videoFormats.isEmpty() && audioFormats.isEmpty()) {
                return Result.failure(IllegalStateException("${profile.name}: No playable streams"))
            }

            val details = root.optJSONObject("videoDetails")
            val title = details?.optString("title").orEmpty()
            val author = details?.optString("author").orEmpty()
            val desc = details?.optString("shortDescription").orEmpty()
            val durationSec = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
            val thumbs = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val thumb = if (thumbs != null && thumbs.length() > 0) {
                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
            } else {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }

            Result.success(
                ResolvedStreams(
                    videoId = videoId,
                    title = title,
                    author = author,
                    description = desc,
                    durationSec = durationSec,
                    thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
                    hlsUrl = hlsUrl,
                    hlsAudioUrl = hlsAudioUrl,
                    userAgent = profile.userAgent,
                    videoFormats = videoFormats.sortedByDescending { it.bitrate },
                    audioFormats = audioFormats.sortedByDescending { it.bitrate },
                    sourceName = profile.name
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Parses the HLS master playlist to locate the highest-quality AAC audio-only playlist URI
     * (#EXT-X-MEDIA:...,TYPE=AUDIO,...,URI="https://...").
     */
    private fun extractBestHlsAudioUri(masterHlsUrl: String, userAgent: String): String? {
        return try {
            val resp = HttpClient.get(masterHlsUrl, mapOf("User-Agent" to userAgent), timeoutMs = 6000)
            if (resp.code != 200) return null
            val uriRegex = Regex("""URI="([^"]+)"""")
            var bestAudio: String? = null
            for (line in resp.body.lineSequence()) {
                if (line.startsWith("#EXT-X-MEDIA") && line.contains("TYPE=AUDIO")) {
                    val uri = uriRegex.find(line)?.groupValues?.getOrNull(1)
                    if (!uri.isNullOrBlank() && uri.startsWith("http")) {
                        // Prefer mp4a.40.2 (AAC-LC 128kbps) / last listed higher-bitrate audio track
                        bestAudio = uri
                    }
                }
            }
            bestAudio
        } catch (_: Throwable) {
            null
        }
    }

    private fun parseFormatArray(
        arr: JSONArray?,
        videoOut: MutableList<StreamFormat>,
        audioOut: MutableList<StreamFormat>,
        isAdaptive: Boolean,
        userAgent: String
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val url = f.optString("url")
            if (!url.startsWith("http")) continue
            val mime = f.optString("mimeType")
            val bitrate = f.optInt("bitrate", 0)
            val quality = f.optString("qualityLabel").ifBlank { f.optString("audioQuality", "Audio") }

            if (mime.startsWith("audio/")) {
                audioOut.add(
                    StreamFormat(
                        url = url,
                        qualityLabel = "${(bitrate / 1000).coerceAtLeast(64)} kbps",
                        mimeType = mime,
                        bitrate = bitrate,
                        isAudioOnly = true,
                        userAgent = userAgent
                    )
                )
            } else if (!isAdaptive && mime.startsWith("video/")) {
                videoOut.add(
                    StreamFormat(
                        url = url,
                        qualityLabel = quality.ifBlank { "360p" },
                        mimeType = mime,
                        bitrate = bitrate,
                        isAudioOnly = false,
                        userAgent = userAgent
                    )
                )
            }
        }
    }

    private fun tryFallbackInstance(baseUrl: String, videoId: String): ResolvedStreams? {
        val ua = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
        try {
            val resp = HttpClient.get("$baseUrl/streams/$videoId", mapOf("User-Agent" to ua), timeoutMs = 7000)
            if (resp.code == 200 && resp.body.startsWith("{")) {
                val obj = JSONObject(resp.body)
                val hls = obj.optString("hls").takeIf { it.startsWith("http") }
                val videos = ArrayList<StreamFormat>()
                val audios = ArrayList<StreamFormat>()
                val vArr = obj.optJSONArray("videoStreams")
                if (vArr != null) {
                    for (i in 0 until vArr.length()) {
                        val s = vArr.optJSONObject(i) ?: continue
                        val u = s.optString("url")
                        if (u.startsWith("http") && !s.optBoolean("videoOnly", true)) {
                            videos.add(
                                StreamFormat(u, s.optString("quality", "360p"), s.optString("mimeType", "video/mp4"), s.optInt("bitrate", 0), false, false, ua)
                            )
                        }
                    }
                }
                val aArr = obj.optJSONArray("audioStreams")
                if (aArr != null) {
                    for (i in 0 until aArr.length()) {
                        val s = aArr.optJSONObject(i) ?: continue
                        val u = s.optString("url")
                        if (u.startsWith("http")) {
                            audios.add(
                                StreamFormat(u, s.optString("quality", "Audio"), s.optString("mimeType", "audio/mp4"), s.optInt("bitrate", 0), true, false, ua)
                            )
                        }
                    }
                }
                if (hls != null || videos.isNotEmpty() || audios.isNotEmpty()) {
                    return ResolvedStreams(
                        videoId = videoId,
                        title = obj.optString("title"),
                        author = obj.optString("uploader"),
                        description = obj.optString("description"),
                        durationSec = obj.optLong("duration", 0L),
                        thumbnailUrl = obj.optString("thumbnailUrl", "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"),
                        hlsUrl = hls,
                        userAgent = ua,
                        videoFormats = videos.sortedByDescending { it.bitrate },
                        audioFormats = audios.sortedByDescending { it.bitrate },
                        sourceName = "Fallback:$baseUrl"
                    )
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val resp = HttpClient.get("$baseUrl/api/v1/videos/$videoId", mapOf("User-Agent" to ua), timeoutMs = 7000)
            if (resp.code == 200 && resp.body.startsWith("{")) {
                val obj = JSONObject(resp.body)
                val hls = obj.optString("hlsUrl").takeIf { it.startsWith("http") }
                val videos = ArrayList<StreamFormat>()
                val audios = ArrayList<StreamFormat>()
                val fmts = obj.optJSONArray("formatStreams")
                if (fmts != null) {
                    for (i in 0 until fmts.length()) {
                        val s = fmts.optJSONObject(i) ?: continue
                        val u = s.optString("url")
                        if (u.startsWith("http")) {
                            videos.add(
                                StreamFormat(u, s.optString("qualityLabel", "360p"), s.optString("type", "video/mp4"), s.optString("bitrate").toIntOrNull() ?: 0, false, false, ua)
                            )
                        }
                    }
                }
                val afmts = obj.optJSONArray("adaptiveFormats")
                if (afmts != null) {
                    for (i in 0 until afmts.length()) {
                        val s = afmts.optJSONObject(i) ?: continue
                        val u = s.optString("url")
                        val type = s.optString("type")
                        if (u.startsWith("http") && type.startsWith("audio/")) {
                            audios.add(
                                StreamFormat(u, "Audio", type, s.optString("bitrate").toIntOrNull() ?: 0, true, false, ua)
                            )
                        }
                    }
                }
                if (hls != null || videos.isNotEmpty() || audios.isNotEmpty()) {
                    return ResolvedStreams(
                        videoId = videoId,
                        title = obj.optString("title"),
                        author = obj.optString("author"),
                        description = obj.optString("description"),
                        durationSec = obj.optLong("lengthSeconds", 0L),
                        thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
                        hlsUrl = hls,
                        userAgent = ua,
                        videoFormats = videos.sortedByDescending { it.bitrate },
                        audioFormats = audios.sortedByDescending { it.bitrate },
                        sourceName = "Fallback:$baseUrl"
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }
}
