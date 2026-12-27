package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.ResolvedStreams
import com.mesflit.lyra.model.StreamFormat
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Multi-client native stream resolver (zero WebView, zero third-party extractors).
 * Cascades through InnerTube ANDROID_VR -> IOS (HLS + M4A) -> ANDROID_MUSIC / ANDROID
 * -> optional user/public Piped/Invidious fallback for strict datacenter/VPN IPs.
 * Never loads adPlacements or playerAds; counts any pruned ad slots in Shield stats.
 */
object StreamResolver {

    private data class ClientProfile(
        val name: String,
        val endpoint: String,
        val origin: String,
        val userAgent: String,
        val clientJson: () -> JSONObject,
        val useAuth: Boolean
    )

    private val defaultFallbackInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://api.piped.private.coffee",
        "https://inv.nadeko.net"
    )

    private val profiles: List<ClientProfile> = listOf(
        ClientProfile(
            name = "ANDROID_VR",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            clientJson = {
                JSONObject().apply {
                    put("clientName", "ANDROID_VR")
                    put("clientVersion", "1.61.48")
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("androidSdkVersion", 32)
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                }
            },
            useAuth = true
        ),
        ClientProfile(
            name = "IOS",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            clientJson = {
                JSONObject().apply {
                    put("clientName", "IOS")
                    put("clientVersion", "20.10.4")
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.2.22D82")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                }
            },
            useAuth = false
        ),
        ClientProfile(
            name = "ANDROID_MUSIC",
            endpoint = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://music.youtube.com",
            userAgent = "com.google.android.apps.youtube.music/7.29.52 (Linux; U; Android 14) gzip",
            clientJson = {
                JSONObject().apply {
                    put("clientName", "ANDROID_MUSIC")
                    put("clientVersion", "7.29.52")
                    put("androidSdkVersion", 34)
                    put("osName", "Android")
                    put("osVersion", "14")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                }
            },
            useAuth = true
        ),
        ClientProfile(
            name = "TVHTML5",
            endpoint = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            clientJson = {
                JSONObject().apply {
                    put("clientName", "TVHTML5")
                    put("clientVersion", "7.20250214.12.00")
                    put("hl", Locale.getDefault().language.ifBlank { "en" })
                    put("gl", Locale.getDefault().country.ifBlank { "US" })
                }
            },
            useAuth = true
        )
    )

    fun resolve(prefs: PrefsStore, videoId: String, preferMusic: Boolean): Result<ResolvedStreams> {
        var lastError = "Unable to resolve stream"

        val orderedProfiles = if (preferMusic && prefs.getAccountProfile().signedIn) {
            listOf(profiles[2], profiles[0], profiles[1], profiles[3])
        } else {
            profiles
        }

        for (profile in orderedProfiles) {
            val resolved = tryInnerTubeProfile(prefs, videoId, profile)
            if (resolved.isSuccess) {
                return resolved
            } else {
                lastError = resolved.exceptionOrNull()?.message ?: lastError
            }
        }

        // Fallback to user-configured or public Piped / Invidious instance when IP is restricted
        val fallbacks = buildList {
            if (prefs.fallbackInstanceUrl.isNotBlank()) add(prefs.fallbackInstanceUrl.trimEnd('/'))
            addAll(defaultFallbackInstances)
        }
        for (base in fallbacks) {
            val resolved = tryFallbackInstance(base, videoId)
            if (resolved != null) {
                return Result.success(resolved)
            }
        }

        return Result.failure(IllegalStateException(lastError))
    }

    private fun tryInnerTubeProfile(
        prefs: PrefsStore,
        videoId: String,
        profile: ClientProfile
    ): Result<ResolvedStreams> {
        return try {
            val body = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", profile.clientJson())
                })
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
            }.toString()

            val headers = if (profile.useAuth) {
                GoogleAuthManager.buildAuthHeaders(prefs, profile.origin)
            } else {
                linkedMapOf("Origin" to profile.origin, "Referer" to "${profile.origin}/")
            }
            headers["User-Agent"] = profile.userAgent

            val resp = HttpClient.postJson(profile.endpoint, body, headers, timeoutMs = 9000)
            if (resp.code !in 200..299) {
                return Result.failure(IllegalStateException("${profile.name}: HTTP ${resp.code}"))
            }

            val root = JSONObject(resp.body)

            // Count & completely ignore adPlacements / playerAds / adSlots
            val adPlacements = root.optJSONArray("adPlacements")?.length() ?: 0
            val playerAds = root.optJSONArray("playerAds")?.length() ?: 0
            val adSlots = root.optJSONArray("adSlots")?.length() ?: 0
            val totalAds = adPlacements + playerAds + adSlots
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

            // Muxed progressive MP4 streams (audio+video synced natively by MediaPlayer)
            parseFormatArray(streaming.optJSONArray("formats"), videoFormats, audioFormats, isAdaptive = false)
            // Adaptive audio streams (M4A / Opus for YouTube Music & Audio-Only mode!)
            parseFormatArray(streaming.optJSONArray("adaptiveFormats"), videoFormats, audioFormats, isAdaptive = true)

            if (hlsUrl == null && videoFormats.isEmpty() && audioFormats.isEmpty()) {
                return Result.failure(IllegalStateException("${profile.name}: No direct playable streams"))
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
                    videoFormats = videoFormats.sortedByDescending { it.bitrate },
                    audioFormats = audioFormats.sortedByDescending { it.bitrate },
                    sourceName = profile.name
                )
            )
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parseFormatArray(
        arr: JSONArray?,
        videoOut: MutableList<StreamFormat>,
        audioOut: MutableList<StreamFormat>,
        isAdaptive: Boolean
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val url = f.optString("url")
            if (!url.startsWith("http")) continue
            val mime = f.optString("mimeType")
            val bitrate = f.optInt("bitrate", 0)
            val quality = f.optString("qualityLabel")
                .ifBlank { f.optString("audioQuality", "Audio") }

            if (mime.startsWith("audio/")) {
                audioOut.add(
                    StreamFormat(
                        url = url,
                        qualityLabel = "${(bitrate / 1000).coerceAtLeast(64)} kbps",
                        mimeType = mime,
                        bitrate = bitrate,
                        isAudioOnly = true
                    )
                )
            } else if (!isAdaptive && mime.startsWith("video/")) {
                videoOut.add(
                    StreamFormat(
                        url = url,
                        qualityLabel = quality.ifBlank { "360p" },
                        mimeType = mime,
                        bitrate = bitrate,
                        isAudioOnly = false
                    )
                )
            }
        }
    }

    private fun tryFallbackInstance(baseUrl: String, videoId: String): ResolvedStreams? {
        // Try Piped API schema (/streams/{id}) first, then Invidious (/api/v1/videos/{id})
        try {
            val resp = HttpClient.get(
                "$baseUrl/streams/$videoId",
                mapOf("User-Agent" to "Lyra-Android/2.0 (+https://github.com/mesflit/lyra)"),
                timeoutMs = 7000
            )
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
                                StreamFormat(
                                    url = u,
                                    qualityLabel = s.optString("quality", "360p"),
                                    mimeType = s.optString("mimeType", "video/mp4"),
                                    bitrate = s.optInt("bitrate", 0),
                                    isAudioOnly = false
                                )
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
                                StreamFormat(
                                    url = u,
                                    qualityLabel = s.optString("quality", "Audio"),
                                    mimeType = s.optString("mimeType", "audio/mp4"),
                                    bitrate = s.optInt("bitrate", 0),
                                    isAudioOnly = true
                                )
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
                        videoFormats = videos.sortedByDescending { it.bitrate },
                        audioFormats = audios.sortedByDescending { it.bitrate },
                        sourceName = "Piped"
                    )
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val resp = HttpClient.get(
                "$baseUrl/api/v1/videos/$videoId",
                mapOf("User-Agent" to "Lyra-Android/2.0 (+https://github.com/mesflit/lyra)"),
                timeoutMs = 7000
            )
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
                                StreamFormat(
                                    url = u,
                                    qualityLabel = s.optString("qualityLabel", "360p"),
                                    mimeType = s.optString("type", "video/mp4"),
                                    bitrate = s.optString("bitrate").toIntOrNull() ?: 0,
                                    isAudioOnly = false
                                )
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
                                StreamFormat(
                                    url = u,
                                    qualityLabel = "Audio",
                                    mimeType = type,
                                    bitrate = s.optString("bitrate").toIntOrNull() ?: 0,
                                    isAudioOnly = true
                                )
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
                        videoFormats = videos.sortedByDescending { it.bitrate },
                        audioFormats = audios.sortedByDescending { it.bitrate },
                        sourceName = "Invidious"
                    )
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }
}
