package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.ResolvedStreams
import com.mesflit.lyra.model.StreamFormat
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 100% Direct YouTube InnerTube Stream Resolver (zero Piped, zero Invidious, zero third-party proxies).
 *
 * December 2026 Multi-Client Waterfall with On-Device BotGuard PO Token + Universal EJS n/sig Solver:
 *  1) VISIONOS (1.02)          -> Full HLS + all adaptive formats 144p..4K60, zero cipher (fast path)
 *  2) WEB_SAFARI (signed-in)   -> Authenticated HLS + adaptive formats + BotGuard PO Token + EJS solver
 *  3) WEB_CREATOR (signed-in)  -> Authenticated Studio full adaptive 144p..4K60 + BotGuard PO Token + EJS
 *  4) TVHTML5_SIMPLY           -> Full 32 adaptive formats 144p..4K60 + BotGuard PO Token + EJS (guest + auth)
 *  5) WEB_REMIX (music/auth)   -> YouTube Music primary client + BotGuard PO Token + EJS
 *  6) VISIONOS_1_03            -> Sibling build fallback
 *  7) IOS_PRODUCER             -> Clean H.264+AAC HLS fallback
 *  8) ANDROID_VR (no-auth!)    -> Last-resort anonymous fallback (NEVER sends web cookies -> zero HTTP 400!)
 *
 * Includes proactive 2-byte Range pre-verification so 403-gated clients fail over BEFORE ExoPlayer buffers,
 * original-language audio prioritization (no unwanted AI auto-dub), and standard YouTube resolution tiers
 * (2160p60, 2160p, 1440p60, 1440p, 1080p60, 1080p, 720p60, 720p, 480p, 360p, 240p, 144p).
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
        val requiresLogin: Boolean = false,
        val useSignatureTimestamp: Boolean = false,
        val useWebPoToken: Boolean = false,
        val needsNTransform: Boolean = false,
        val appendCpn: Boolean = false,
        val clientJson: (visitorData: String) -> JSONObject
    )

    private data class RawFormatCandidate(
        val rawUrl: String,
        val sigCipher: String,
        val mimeType: String,
        val bitrate: Int,
        val width: Int,
        val height: Int,
        val fps: Int,
        val isAdaptive: Boolean,
        val isOriginalAudio: Boolean,
        val qualityLabelRaw: String
    )

    private data class CacheEntry(
        val streams: ResolvedStreams,
        val cachedAtMs: Long
    )

    private const val STREAM_CACHE_TTL_MS = 8 * 60_000L
    private const val STREAM_CACHE_MAX = 24
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private const val USER_AGENT_WEB = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:153.0) Gecko/20100101 Firefox/153.0"
    private const val USER_AGENT_SAFARI = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Safari/605.1.15"
    private const val USER_AGENT_VISIONOS = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"

    private val random = SecureRandom()
    private val warmExecutor = Executors.newSingleThreadExecutor()

    private val streamCache = object : LinkedHashMap<String, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > STREAM_CACHE_MAX
        }
    }

    @Volatile private var cachedVisitorData: String = ""
    @Volatile private var visitorFetchedAtMs: Long = 0L
    @Volatile private var cachedVisionOsVisitor: String = ""
    @Volatile private var visionOsVisitorAtMs: Long = 0L

    fun warmUp() {
        warmExecutor.execute {
            getFreshVisitorData()
            getVisionOsVisitorData()
        }
    }

    fun getVisitorDataCached(): String = cachedVisitorData

    private fun generateCpn(): String {
        val sb = StringBuilder(16)
        repeat(16) { sb.append(CPN_CHARS[random.nextInt(CPN_CHARS.length)]) }
        return sb.toString()
    }

    private fun getCachedStreams(videoId: String, skipSources: Set<String>): ResolvedStreams? {
        val entry = synchronized(streamCache) { streamCache[videoId] } ?: return null
        if (System.currentTimeMillis() - entry.cachedAtMs > STREAM_CACHE_TTL_MS) {
            synchronized(streamCache) { streamCache.remove(videoId) }
            return null
        }
        if (skipSources.contains(entry.streams.sourceName)) return null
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
            resolve(prefs, videoId, preferMusic = preferMusic, skipSources = emptySet())
        }
    }

    /**
     * Kept for compatibility when enriching HLS audio URI on demand.
     */
    fun enrichHlsVariants(streams: ResolvedStreams): ResolvedStreams = streams

    private fun buildProfiles(preferMusic: Boolean, signedIn: Boolean): List<ClientProfile> {
        val visionOs102 = ClientProfile(
            name = "VISIONOS",
            clientIdHeader = "101",
            clientVersion = "1.02",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = USER_AGENT_VISIONOS,
            useAuth = false,
            appendCpn = true,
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
        )

        val webSafari = ClientProfile(
            name = "WEB_SAFARI",
            clientIdHeader = "1",
            clientVersion = "2.20261222.00.00",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = USER_AGENT_SAFARI,
            useAuth = true,
            requiresLogin = true,
            useSignatureTimestamp = true,
            useWebPoToken = true,
            needsNTransform = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20261222.00.00")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )

        val webCreator = ClientProfile(
            name = "WEB_CREATOR",
            clientIdHeader = "62",
            clientVersion = "1.20260708.06.00",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = USER_AGENT_WEB,
            useAuth = true,
            requiresLogin = true,
            useSignatureTimestamp = true,
            useWebPoToken = true,
            needsNTransform = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "WEB_CREATOR")
                    put("clientVersion", "1.20260708.06.00")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )

        val tvSimply = ClientProfile(
            name = "TVHTML5_SIMPLY",
            clientIdHeader = "75",
            clientVersion = "1.0",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)",
            useAuth = false,
            useSignatureTimestamp = true,
            useWebPoToken = true,
            needsNTransform = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "TVHTML5_SIMPLY")
                    put("clientVersion", "1.0")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )

        val webRemix = ClientProfile(
            name = "WEB_REMIX",
            clientIdHeader = "67",
            clientVersion = "1.20261213.16.00",
            endpoint = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://music.youtube.com",
            userAgent = USER_AGENT_WEB,
            useAuth = true,
            useSignatureTimestamp = true,
            useWebPoToken = true,
            needsNTransform = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20261213.16.00")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )

        val visionOs103 = ClientProfile(
            name = "VISIONOS_1_03",
            clientIdHeader = "101",
            clientVersion = "1.03",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = USER_AGENT_VISIONOS,
            useAuth = false,
            appendCpn = true,
            clientJson = { vd ->
                JSONObject().apply {
                    put("clientName", "VISIONOS")
                    put("clientVersion", "1.03")
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "26.5.23O471")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                    if (vd.isNotBlank()) put("visitorData", vd)
                }
            }
        )

        val iosProducer = ClientProfile(
            name = "IOS_PRODUCER",
            clientIdHeader = "92",
            clientVersion = "0.147.945",
            endpoint = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            useAuth = false,
            appendCpn = true,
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
        )

        // ANDROID_VR MUST NEVER receive web cookies/SAPISIDHASH (otherwise YouTube returns HTTP 400!)
        val androidVr = ClientProfile(
            name = "ANDROID_VR",
            clientIdHeader = "28",
            clientVersion = "1.65.10",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            useAuth = false,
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
        )

        val list = ArrayList<ClientProfile>()
        if (preferMusic) {
            if (signedIn) list.add(webRemix)
            list.add(visionOs102)
            list.add(tvSimply)
            if (signedIn) {
                list.add(webCreator)
                list.add(webSafari)
            }
            list.add(visionOs103)
            list.add(iosProducer)
            list.add(androidVr)
        } else {
            list.add(visionOs102)
            if (signedIn) {
                list.add(webSafari)
                list.add(webCreator)
            }
            list.add(tvSimply)
            if (signedIn) list.add(webRemix)
            list.add(visionOs103)
            list.add(iosProducer)
            list.add(androidVr)
        }
        return list
    }

    fun resolve(
        prefs: PrefsStore,
        videoId: String,
        preferMusic: Boolean,
        skipSources: Set<String> = emptySet(),
        @Suppress("UNUSED_PARAMETER") parseHlsNow: Boolean = true
    ): Result<ResolvedStreams> {
        if (skipSources.isEmpty()) {
            getCachedStreams(videoId, skipSources)?.let {
                return Result.success(it)
            }
        }

        val signedIn = prefs.getAccountProfile().signedIn
        val webVisitor = getFreshVisitorData()
        val visionVisitor = getVisionOsVisitorData().ifBlank { webVisitor }

        var lastError = "Unable to resolve YouTube stream"
        var unverifiedFallback: ResolvedStreams? = null

        val profiles = buildProfiles(preferMusic, signedIn)
        for (profile in profiles) {
            if (skipSources.contains(profile.name)) continue
            if (profile.requiresLogin && !signedIn) continue

            val vd = if (profile.name.startsWith("VISIONOS")) visionVisitor else webVisitor
            val resolved = tryInnerTubeProfile(prefs, videoId, profile, vd)
            if (resolved.isSuccess) {
                val streams = resolved.getOrThrow()
                if (unverifiedFallback == null) unverifiedFallback = streams

                // Proactive 2-byte GET Range probe to detect 403-gated clients BEFORE ExoPlayer buffers!
                if (probeStreamPlayable(streams)) {
                    putCachedStreams(streams)
                    return Result.success(streams)
                } else {
                    lastError = "${profile.name}: HTTP 403"
                }
            } else {
                lastError = resolved.exceptionOrNull()?.message ?: lastError
            }
        }

        // If every client's 2-byte probe was rejected (e.g., strict carrier/proxy), still try returning best resolved stream
        if (unverifiedFallback != null) {
            return Result.success(unverifiedFallback)
        }
        return Result.failure(IllegalStateException(lastError))
    }

    /**
     * Verifies at least one media stream URL from the resolved result returns HTTP 200/206 (not 403).
     */
    private fun probeStreamPlayable(streams: ResolvedStreams): Boolean {
        val sampleUrl = streams.audioFormats.firstOrNull()?.url
            ?: streams.videoFormats.firstOrNull { !it.isHls }?.url
            ?: return !streams.hlsUrl.isNullOrBlank()
        val hdrs = if (streams.userAgent.isNotBlank()) mapOf("User-Agent" to streams.userAgent) else emptyMap()
        val code = HttpClient.probeGetRange(sampleUrl, hdrs, timeoutMs = 4_500)
        // Accept 200/206; also tolerate network timeout (-1) so flaky mobile signal isn't falsely treated as 403
        return code == 200 || code == 206 || code == -1
    }

    private fun getFreshVisitorData(): String {
        val now = System.currentTimeMillis()
        if (cachedVisitorData.isNotBlank() && now - visitorFetchedAtMs < 20 * 60_000L) {
            return cachedVisitorData
        }
        try {
            val resp = HttpClient.get(
                url = "https://www.youtube.com/sw.js_data",
                headers = mapOf("User-Agent" to USER_AGENT_WEB),
                timeoutMs = 5_000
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

    private fun getVisionOsVisitorData(): String {
        val now = System.currentTimeMillis()
        if (cachedVisionOsVisitor.isNotBlank() && now - visionOsVisitorAtMs < 6 * 60 * 60_000L) {
            return cachedVisionOsVisitor
        }
        try {
            val body = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "VISIONOS")
                        put("clientVersion", "1.02")
                        put("deviceMake", "Apple")
                        put("deviceModel", "RealityDevice17,1")
                        put("osName", "visionOS")
                        put("osVersion", "26.5.23O471")
                        put("hl", Locale.getDefault().language.ifBlank { "en" })
                        put("gl", Locale.getDefault().country.ifBlank { "US" })
                    })
                })
            }.toString()
            val resp = HttpClient.postJson(
                url = "https://youtubei.googleapis.com/youtubei/v1/visitor_id?prettyPrint=false",
                jsonBody = body,
                headers = mapOf(
                    "User-Agent" to USER_AGENT_VISIONOS,
                    "X-YouTube-Client-Name" to "101",
                    "X-YouTube-Client-Version" to "1.02"
                ),
                timeoutMs = 5_000
            )
            if (resp.code == 200 && resp.body.isNotBlank()) {
                val vd = JSONObject(resp.body).optJSONObject("responseContext")?.optString("visitorData").orEmpty()
                if (vd.length > 10) {
                    cachedVisionOsVisitor = vd
                    visionOsVisitorAtMs = now
                    return vd
                }
            }
        } catch (_: Throwable) {
        }
        return cachedVisionOsVisitor
    }

    private fun tryInnerTubeProfile(
        prefs: PrefsStore,
        videoId: String,
        profile: ClientProfile,
        visitorData: String
    ): Result<ResolvedStreams> {
        return try {
            val cpn = generateCpn()
            val sts = if (profile.useSignatureTimestamp) YouTubeCryptoBridge.ensureSignatureTimestamp() else 0

            // Mint BotGuard PO Tokens on-device when required by Web/TV clients
            var sessionPoToken: String? = null
            var videoPoToken: String? = null
            if (profile.useWebPoToken) {
                val sessionBinding = prefs.brandPageId.ifBlank { visitorData }
                if (sessionBinding.isNotBlank()) {
                    sessionPoToken = YouTubeCryptoBridge.mintPoToken(sessionBinding)
                }
                videoPoToken = YouTubeCryptoBridge.mintPoToken(videoId)
            }

            val bodyObj = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", profile.clientJson(visitorData))
                    if (profile.useAuth && prefs.brandPageId.isNotBlank()) {
                        put("user", JSONObject().put("onBehalfOfUser", prefs.brandPageId))
                    }
                })
                put("videoId", videoId)
                put("cpn", cpn)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                if (sts > 0) {
                    put("playbackContext", JSONObject().apply {
                        put("contentPlaybackContext", JSONObject().apply {
                            put("signatureTimestamp", sts)
                        })
                    })
                }
                if (!sessionPoToken.isNullOrBlank()) {
                    put("serviceIntegrityDimensions", JSONObject().apply {
                        put("poToken", sessionPoToken)
                    })
                }
            }

            val headers = if (profile.useAuth && prefs.getAccountProfile().signedIn) {
                GoogleAuthManager.buildAuthHeaders(prefs, profile.origin)
            } else {
                linkedMapOf("Origin" to profile.origin, "Referer" to "${profile.origin}/")
            }
            headers["User-Agent"] = profile.userAgent
            headers["X-YouTube-Client-Name"] = profile.clientIdHeader
            headers["X-YouTube-Client-Version"] = profile.clientVersion
            if (visitorData.isNotBlank()) headers["X-Goog-Visitor-Id"] = visitorData

            val resp = HttpClient.postJson(profile.endpoint, bodyObj.toString(), headers, timeoutMs = 8_500)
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

            val rawHlsUrl = streaming.optString("hlsManifestUrl").takeIf { it.startsWith("http") }

            // Collect ALL candidates from both `formats` (muxed) and `adaptiveFormats` (144p..4K60 + original audio)
            val candidates = ArrayList<RawFormatCandidate>()
            collectCandidates(streaming.optJSONArray("formats"), isAdaptive = false, out = candidates)
            collectCandidates(streaming.optJSONArray("adaptiveFormats"), isAdaptive = true, out = candidates)

            // Batch-solve all unique `n` and `sig` challenges in ONE fast JS call when needed!
            val uniqueN = HashSet<String>()
            val uniqueSig = HashSet<String>()
            val parsedCiphers = HashMap<Int, Triple<String, String, String>>()
            candidates.forEachIndexed { idx, c ->
                val effectiveBaseUrl = if (c.rawUrl.startsWith("http")) {
                    c.rawUrl
                } else {
                    val parsed = YouTubeCryptoBridge.parseSignatureCipher(c.sigCipher)
                    if (parsed != null) {
                        parsedCiphers[idx] = parsed
                        if (parsed.third.isNotBlank()) uniqueSig.add(parsed.third)
                        parsed.first
                    } else ""
                }
                if (effectiveBaseUrl.isNotBlank() && (profile.needsNTransform || c.sigCipher.isNotBlank())) {
                    YouTubeCryptoBridge.extractQueryParam(effectiveBaseUrl, "n")?.let { uniqueN.add(it) }
                }
            }

            val (solvedN, solvedSig) = if (uniqueN.isNotEmpty() || uniqueSig.isNotEmpty()) {
                YouTubeCryptoBridge.solveBatch(uniqueN, uniqueSig)
            } else {
                Pair(emptyMap(), emptyMap())
            }

            // Build finalized playable StreamFormat lists
            val videoCandidates = ArrayList<Pair<Int, StreamFormat>>()
            val audioCandidates = ArrayList<Pair<Int, StreamFormat>>()

            candidates.forEachIndexed { idx, c ->
                var finalUrl = if (c.rawUrl.startsWith("http")) {
                    c.rawUrl
                } else {
                    val parsed = parsedCiphers[idx] ?: return@forEachIndexed
                    val deciphered = solvedSig[parsed.third] ?: return@forEachIndexed
                    YouTubeCryptoBridge.replaceOrAppendQueryParam(parsed.first, parsed.second, deciphered)
                }

                // Apply solved n-parameter
                if (profile.needsNTransform || c.sigCipher.isNotBlank()) {
                    val oldN = YouTubeCryptoBridge.extractQueryParam(finalUrl, "n")
                    if (!oldN.isNullOrBlank()) {
                        val newN = solvedN[oldN]
                        if (!newN.isNullOrBlank()) {
                            finalUrl = YouTubeCryptoBridge.replaceOrAppendQueryParam(finalUrl, "n", newN)
                        }
                    }
                }

                // Append videoId-bound PO Token for Web/TV clients
                if (profile.useWebPoToken && !videoPoToken.isNullOrBlank()) {
                    finalUrl = YouTubeCryptoBridge.replaceOrAppendQueryParam(finalUrl, "pot", videoPoToken)
                }

                // Append cpn for VISIONOS / IOS_PRODUCER to prevent mid-stream throttling
                if (profile.appendCpn && !finalUrl.contains("cpn=")) {
                    finalUrl = YouTubeCryptoBridge.replaceOrAppendQueryParam(finalUrl, "cpn", cpn)
                }

                val lowerMime = c.mimeType.lowercase(Locale.US)
                if (lowerMime.startsWith("audio/")) {
                    val isM4a = lowerMime.contains("audio/mp4")
                    val origBonus = if (c.isOriginalAudio) 10_000_000 else 0
                    val codecBonus = if (isM4a) 500_000 else 250_000
                    val score = origBonus + codecBonus + c.bitrate
                    audioCandidates.add(
                        score to StreamFormat(
                            url = finalUrl,
                            qualityLabel = "${(c.bitrate / 1000).coerceAtLeast(48)} kbps",
                            mimeType = c.mimeType,
                            bitrate = c.bitrate,
                            isAudioOnly = true,
                            isVideoOnly = false,
                            userAgent = profile.userAgent
                        )
                    )
                } else if (lowerMime.startsWith("video/")) {
                    val tierP = snapToStandardTier(c.width, c.height)
                    if (tierP >= 144) {
                        val label = if (c.fps >= 50 && tierP >= 720) "${tierP}p60" else "${tierP}p"
                        // Codec priority: H.264 (avc1) best for <=1080p hardware decode; VP9 best for 1440p/4K; AV1 fallback
                        val isAvc = lowerMime.contains("avc1")
                        val isVp9 = lowerMime.contains("vp9") || lowerMime.contains("vp09")
                        val codecScore = when {
                            tierP <= 1080 && isAvc -> 300_000_000
                            tierP <= 1080 && isVp9 -> 200_000_000
                            tierP > 1080 && isVp9 -> 300_000_000
                            tierP > 1080 && isAvc -> 250_000_000
                            else -> 100_000_000 // AV1
                        }
                        // Prefer adaptive over low-bitrate muxed 360p when both exist, unless no audioFormats exist
                        val adaptScore = if (c.isAdaptive) 10_000_000 else 0
                        val score = codecScore + adaptScore + (c.bitrate / 100)
                        videoCandidates.add(
                            score to StreamFormat(
                                url = finalUrl,
                                qualityLabel = label,
                                mimeType = c.mimeType,
                                bitrate = c.bitrate,
                                height = tierP,
                                fps = c.fps,
                                isAudioOnly = false,
                                isVideoOnly = c.isAdaptive,
                                isHls = false,
                                userAgent = profile.userAgent
                            )
                        )
                    }
                }
            }

            val dedupedAudios = audioCandidates
                .sortedByDescending { it.first }
                .map { it.second }

            val dedupedVideos = videoCandidates
                .groupBy { it.second.qualityLabel }
                .values
                .map { group -> group.maxBy { it.first }.second }
                .sortedByDescending { it.height * 1_000 + it.fps }

            if (rawHlsUrl == null && dedupedVideos.isEmpty() && dedupedAudios.isEmpty()) {
                return Result.failure(IllegalStateException("${profile.name}: No playable streams"))
            }

            // If we have videoOnly adaptive formats but ZERO audio formats, filter out videoOnly so we don't play silent video
            val playableVideos = if (dedupedAudios.isEmpty()) {
                dedupedVideos.filter { !it.isVideoOnly }
            } else {
                dedupedVideos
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

            Result.success(
                ResolvedStreams(
                    videoId = videoId,
                    title = title,
                    author = author,
                    channelId = channelId,
                    description = desc,
                    durationSec = durationSec,
                    thumbnailUrl = thumb.ifBlank { "https://i.ytimg.com/vi/$videoId/hqdefault.jpg" },
                    hlsUrl = rawHlsUrl,
                    hlsAudioUrl = null,
                    userAgent = profile.userAgent,
                    videoFormats = playableVideos,
                    audioFormats = dedupedAudios,
                    sourceName = profile.name,
                    playbackTrackingUrl = pbTrackUrl,
                    watchtimeTrackingUrl = wtTrackUrl
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun collectCandidates(arr: JSONArray?, isAdaptive: Boolean, out: MutableList<RawFormatCandidate>) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val url = f.optString("url")
            val cipher = f.optString("signatureCipher").ifBlank { f.optString("cipher") }
            if (!url.startsWith("http") && cipher.isBlank()) continue

            val mime = f.optString("mimeType")
            val bitrate = f.optInt("bitrate", 0)
            val width = f.optInt("width", 0)
            val height = f.optInt("height", 0)
            val fps = f.optInt("fps", 30)
            val qRaw = f.optString("qualityLabel")

            // Detect original audio track vs AI auto-dubbed tracks (e.g. Turkish original vs English auto-dub)
            val audioTrack = f.optJSONObject("audioTrack")
            val isOriginalAudio = if (audioTrack == null) {
                true
            } else {
                val isAutoDubbed = audioTrack.optBoolean("isAutoDubbed", false)
                val isDefault = audioTrack.optBoolean("audioIsDefault", false)
                val displayName = audioTrack.optString("displayName").lowercase(Locale.US)
                !isAutoDubbed && (isDefault || displayName.contains("original") || !displayName.contains("dubbed"))
            }

            out.add(
                RawFormatCandidate(
                    rawUrl = url,
                    sigCipher = cipher,
                    mimeType = mime,
                    bitrate = bitrate,
                    width = width,
                    height = height,
                    fps = fps,
                    isAdaptive = isAdaptive,
                    isOriginalAudio = isOriginalAudio,
                    qualityLabelRaw = qRaw
                )
            )
        }
    }

    /**
     * Snaps any aspect ratio (16:9, 21:9 ultrawide like 1920x884 / 1920x840, or 9:16 vertical like 720x1280)
     * to standard YouTube quality tiers (2160p, 1440p, 1080p, 720p, 480p, 360p, 240p, 144p).
     */
    private fun snapToStandardTier(w: Int, h: Int): Int {
        if (w <= 0 || h <= 0) return h
        val shortSide = minOf(w, h)
        val longSide = maxOf(w, h)
        val equiv16x9 = (longSide * 9 + 8) / 16
        val effective = maxOf(shortSide, equiv16x9)
        return when {
            effective >= 2000 -> 2160
            effective >= 1350 -> 1440
            effective >= 980 -> 1080
            effective >= 660 -> 720
            effective >= 440 -> 480
            effective >= 320 -> 360
            effective >= 210 -> 240
            else -> 144
        }
    }
}
