package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.ResolvedStreams
import com.mesflit.lyra.model.StreamFormat
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Multi-client native stream resolver with full per-resolution HLS variant synthesis
 * (1080p, 720p, 480p, 360p, 240p, 144p) + pure-Audio AAC HLS extraction.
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

    private data class ParsedHls(
        val audioUri: String?,
        val videoVariants: List<StreamFormat>
    )

    private data class CacheEntry(
        val streams: ResolvedStreams,
        val cachedAtMs: Long
    )

    private const val STREAM_CACHE_TTL_MS = 8 * 60_000L
    private const val STREAM_CACHE_MAX = 24

    private val streamCache = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > STREAM_CACHE_MAX
        }
    }

    private val warmExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()

    private val defaultFallbackInstances = listOf(
        "https://api.piped.private.coffee",
        "https://inv.nadeko.net",
        "https://yewtu.be"
    )

    @Volatile
    private var cachedVisitorData: String = ""

    @Volatile
    private var visitorFetchedAtMs: Long = 0L

    fun warmUp() {
        warmExecutor.execute {
            getFreshVisitorData()
        }
    }

    fun getVisitorDataCached(): String = cachedVisitorData

    private fun getCachedStreams(videoId: String, skipSources: Set<String>, requireParsedHls: Boolean): ResolvedStreams? {
        val entry = synchronized(streamCache) { streamCache[videoId] } ?: return null
        if (System.currentTimeMillis() - entry.cachedAtMs > STREAM_CACHE_TTL_MS) {
            synchronized(streamCache) { streamCache.remove(videoId) }
            return null
        }
        if (skipSources.contains(entry.streams.sourceName)) return null
        if (requireParsedHls && !entry.streams.hlsUrl.isNullOrBlank() && entry.streams.videoFormats.isEmpty()) {
            return enrichHlsVariants(entry.streams)
        }
        return entry.streams
    }

    private fun putCachedStreams(streams: ResolvedStreams) {
        synchronized(streamCache) {
            streamCache[streams.videoId] = CacheEntry(streams, System.currentTimeMillis())
        }
    }

    fun preResolveAsync(prefs: PrefsStore, videoId: String, preferMusic: Boolean) {
        if (videoId.length < 8) return
        val existing = synchronized(streamCache) { streamCache[videoId] }
        if (existing != null && System.currentTimeMillis() - existing.cachedAtMs < STREAM_CACHE_TTL_MS) return
        warmExecutor.execute {
            resolve(prefs, videoId, preferMusic = preferMusic, skipSources = emptySet(), parseHlsNow = true)
        }
    }

    /**
     * Parses HLS master manifest variants + pure AAC audio URL in background and updates the LRU cache.
     */
    fun enrichHlsVariants(streams: ResolvedStreams): ResolvedStreams {
        val hlsUrl = streams.hlsUrl ?: return streams
        if (streams.videoFormats.isNotEmpty() && !streams.hlsAudioUrl.isNullOrBlank()) return streams
        val parsed = parseMasterHls(hlsUrl, streams.userAgent)
        if (parsed.videoVariants.isEmpty() && parsed.audioUri.isNullOrBlank()) return streams
        val merged = (streams.videoFormats + parsed.videoVariants)
            .groupBy { it.qualityLabel }
            .values
            .map { group -> group.maxBy { it.bitrate } }
            .sortedByDescending { it.height * 10_000 + (it.bitrate / 1000) }
        val updated = streams.copy(
            hlsAudioUrl = parsed.audioUri ?: streams.hlsAudioUrl,
            videoFormats = merged
        )
        putCachedStreams(updated)
        return updated
    }

    private val profiles: List<ClientProfile> = listOf(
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

    fun resolve(
        prefs: PrefsStore,
        videoId: String,
        preferMusic: Boolean,
        skipSources: Set<String> = emptySet(),
        parseHlsNow: Boolean = true
    ): Result<ResolvedStreams> {
        if (skipSources.isEmpty()) {
            getCachedStreams(videoId, skipSources, requireParsedHls = parseHlsNow)?.let {
                return Result.success(it)
            }
        }

        val visitorData = getFreshVisitorData()
        var lastError = "Unable to resolve playable stream"

        for (profile in profiles) {
            if (skipSources.contains(profile.name)) continue
            val resolved = tryInnerTubeProfile(prefs, videoId, profile, visitorData, parseHlsNow)
            if (resolved.isSuccess) {
                resolved.getOrNull()?.let { putCachedStreams(it) }
                return resolved
            }
            lastError = resolved.exceptionOrNull()?.message ?: lastError
        }

        val fallbacks = buildList {
            if (prefs.fallbackInstanceUrl.isNotBlank()) add(prefs.fallbackInstanceUrl.trimEnd('/'))
            addAll(defaultFallbackInstances)
        }
        for (base in fallbacks) {
            val tag = "Fallback:$base"
            if (skipSources.contains(tag)) continue
            val resolved = tryFallbackInstance(base, videoId)
            if (resolved != null) {
                putCachedStreams(resolved)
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
                timeoutMs = 5000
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
        visitorData: String,
        parseHlsNow: Boolean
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
            if (visitorData.isNotBlank()) headers["X-Goog-Visitor-Id"] = visitorData

            val resp = HttpClient.postJson(profile.endpoint, body, headers, timeoutMs = 8000)
            if (resp.code !in 200..299) {
                return Result.failure(IllegalStateException("${profile.name}: HTTP ${resp.code}"))
            }

            val root = JSONObject(resp.body)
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
            val videoFormats = ArrayList<StreamFormat>()
            val audioFormats = ArrayList<StreamFormat>()
            var hlsAudioUrl: String? = null

            if (hlsUrl != null && parseHlsNow) {
                val parsed = parseMasterHls(hlsUrl, profile.userAgent)
                hlsAudioUrl = parsed.audioUri
                videoFormats.addAll(parsed.videoVariants)
            }

            parseFormatArray(streaming.optJSONArray("formats"), videoFormats, audioFormats, isAdaptive = false, profile.userAgent)
            parseFormatArray(streaming.optJSONArray("adaptiveFormats"), videoFormats, audioFormats, isAdaptive = true, profile.userAgent)

            if (hlsUrl == null && videoFormats.isEmpty() && audioFormats.isEmpty()) {
                return Result.failure(IllegalStateException("${profile.name}: No playable streams"))
            }

            val details = root.optJSONObject("videoDetails")
            val title = details?.optString("title").orEmpty()
            val author = details?.optString("author").orEmpty()
            val channelId = details?.optString("channelId").orEmpty()
            val desc = details?.optString("shortDescription").orEmpty()
            val durationSec = details?.optString("lengthSeconds")?.toLongOrNull() ?: 0L
            val thumbs = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val thumb = if (thumbs != null && thumbs.length() > 0) {
                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url").orEmpty()
            } else {
                "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            }

            val tracking = root.optJSONObject("playbackTracking")
            val pbTrackUrl = tracking?.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl").orEmpty()
            val wtTrackUrl = tracking?.optJSONObject("videostatsWatchtimeUrl")?.optString("baseUrl").orEmpty()

            // Deduplicate video qualities by label, keeping highest bitrate per resolution (H.264 preferred)
            val dedupedVideos = videoFormats
                .groupBy { it.qualityLabel }
                .values
                .map { group -> group.maxBy { it.bitrate } }
                .sortedByDescending { it.height * 10_000 + (it.bitrate / 1000) }

            Result.success(
                ResolvedStreams(
                    videoId = videoId,
                    title = title,
                    author = author,
                    channelId = channelId,
                    description = desc,
                    durationSec = durationSec,
                    thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
                    hlsUrl = hlsUrl,
                    hlsAudioUrl = hlsAudioUrl,
                    userAgent = profile.userAgent,
                    videoFormats = dedupedVideos,
                    audioFormats = audioFormats.sortedByDescending { it.bitrate },
                    sourceName = profile.name,
                    playbackTrackingUrl = pbTrackUrl,
                    watchtimeTrackingUrl = wtTrackUrl
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Parses the HLS master .m3u8 into:
     * 1) Pure-audio AAC playlist URI (for Music / Audio-Only mode)
     * 2) Individual single-resolution synthesized master .m3u8 playlists (1080p, 720p, 480p, 360p, 240p, 144p)
     *    preserving the audio group lines so MediaPlayer plays exact chosen quality WITH synced audio!
     */
    private fun parseMasterHls(masterHlsUrl: String, userAgent: String): ParsedHls {
        return try {
            val resp = HttpClient.get(masterHlsUrl, mapOf("User-Agent" to userAgent), timeoutMs = 6000)
            if (resp.code != 200) return ParsedHls(null, emptyList())

            val lines = resp.body.lines()
            val mediaHeaderLines = ArrayList<String>()
            val uriRegex = Regex("""URI="([^"]+)"""")
            val resRegex = Regex("""RESOLUTION=(\d+)x(\d+)""")
            val bwRegex = Regex("""BANDWIDTH=(\d+)""")
            val fpsRegex = Regex("""FRAME-RATE=([\d.]+)""")
            val codecsRegex = Regex("""CODECS="([^"]+)"""")

            var bestAudioUri: String? = null
            for (line in lines) {
                if (line.startsWith("#EXT-X-MEDIA")) {
                    mediaHeaderLines.add(line)
                    if (line.contains("TYPE=AUDIO")) {
                        val u = uriRegex.find(line)?.groupValues?.getOrNull(1)
                        if (!u.isNullOrBlank() && u.startsWith("http")) {
                            bestAudioUri = u
                        }
                    }
                }
            }

            val bestByLabel = LinkedHashMap<String, StreamFormat>()
            var i = 0
            while (i < lines.size) {
                val line = lines[i].trim()
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val nextUrl = lines.getOrNull(i + 1)?.trim().orEmpty()
                    if (nextUrl.startsWith("http")) {
                        val codecs = codecsRegex.find(line)?.groupValues?.getOrNull(1).orEmpty()
                        // Prefer universally supported H.264 (avc1) variants; skip VP9 if avc1 exists
                        val isAvc = codecs.contains("avc1", ignoreCase = true) || codecs.isBlank()
                        val resMatch = resRegex.find(line)
                        val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
                        // For vertical Shorts (w < h), standard quality label is the smaller dimension (e.g. 720x1280 -> 720p)
                        val qualityP = if (w > 0 && h > 0) minOf(w, h) else h
                        val fps = fpsRegex.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.toInt() ?: 30
                        val bw = bwRegex.find(line)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        if (qualityP >= 144) {
                            val label = if (fps >= 50) "${qualityP}p60" else "${qualityP}p"
                            val synthesized = buildString {
                                append("#EXTM3U\n")
                                append("#EXT-X-INDEPENDENT-SEGMENTS\n")
                                for (m in mediaHeaderLines) {
                                    append(m).append("\n")
                                }
                                append(line).append("\n")
                                append(nextUrl).append("\n")
                            }
                            val score = (if (isAvc) 100_000_000 else 0) + bw
                            val existing = bestByLabel[label]
                            if (existing == null || score > existing.bitrate) {
                                bestByLabel[label] = StreamFormat(
                                    url = masterHlsUrl,
                                    qualityLabel = label,
                                    mimeType = "application/x-mpegURL",
                                    bitrate = score,
                                    height = qualityP,
                                    isAudioOnly = false,
                                    isHls = true,
                                    hlsVariantM3u8 = synthesized,
                                    userAgent = userAgent
                                )
                            }
                        }
                        i += 2
                        continue
                    }
                }
                i++
            }
            ParsedHls(bestAudioUri, bestByLabel.values.toList())
        } catch (_: Throwable) {
            ParsedHls(null, emptyList())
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
            val height = f.optInt("height", 0)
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
                        height = height,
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
                            val q = s.optString("quality", "360p")
                            val h = q.filter { it.isDigit() }.toIntOrNull() ?: 360
                            videos.add(StreamFormat(u, q, s.optString("mimeType", "video/mp4"), s.optInt("bitrate", 0), h, false, false, null, ua))
                        }
                    }
                }
                val aArr = obj.optJSONArray("audioStreams")
                if (aArr != null) {
                    for (i in 0 until aArr.length()) {
                        val s = aArr.optJSONObject(i) ?: continue
                        val u = s.optString("url")
                        if (u.startsWith("http")) {
                            audios.add(StreamFormat(u, s.optString("quality", "Audio"), s.optString("mimeType", "audio/mp4"), s.optInt("bitrate", 0), 0, true, false, null, ua))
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
                        videoFormats = videos.sortedByDescending { it.height },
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
