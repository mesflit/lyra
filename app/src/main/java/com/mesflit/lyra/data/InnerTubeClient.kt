package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.CaptionCue
import com.mesflit.lyra.model.CaptionTrack
import com.mesflit.lyra.model.CommentItem
import com.mesflit.lyra.model.FeedChip
import com.mesflit.lyra.model.FeedShelf
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.model.RemotePlaylist
import com.mesflit.lyra.model.YouTubeHomeResult
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Direct Zero-WebView InnerTube API client for YouTube (WEB) and YouTube Music (WEB_REMIX).
 * - Sends full authenticated YouTube/YTM headers (X-YouTube-Client-Name, X-YouTube-Client-Version,
 *   X-Goog-Visitor-Id, triple-hash SAPISIDHASH, X-Goog-AuthUser, X-Goog-PageId + onBehalfOfUser)
 *   so signed-in users get their real personalized YouTube & YouTube Music feeds, shelves,
 *   history, Watch Later, Liked items, Subscriptions, and Playlists.
 * - Discards all ad/promoted renderers at parse time so zero ads ever reach the UI or player.
 */
object InnerTubeClient {

    private const val YT_ORIGIN = "https://www.youtube.com"
    private const val YTM_ORIGIN = "https://music.youtube.com"
    private const val YT_CLIENT_VERSION = "2.20250214.01.00"
    private const val YTM_CLIENT_VERSION = "1.20250214.01.00"
    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val adRendererKeys = setOf(
        "adSlotRenderer",
        "promotedSparklesWebRenderer",
        "promotedSparklesTextSearchRenderer",
        "compactPromotedVideoRenderer",
        "promotedVideoRenderer",
        "displayAdRenderer",
        "bannerPromoRenderer",
        "statementBannerRenderer",
        "mealbarPromoRenderer",
        "musicMealbarPromoRenderer",
        "inFeedAdLayoutRenderer",
        "feedAdMetadataViewModel",
        "merchandiseShelfRenderer"
    )

    // -------------------- YouTube Feeds --------------------

    fun fetchYouTubeHomeWithChips(prefs: PrefsStore): YouTubeHomeResult {
        val signedIn = prefs.getAccountProfile().signedIn
        if (signedIn) {
            val raw = browseYouTubeRaw(prefs, "FEwhat_to_watch")
            if (!raw.isNullOrBlank()) {
                val items = parseYouTubeItems(raw, prefs)
                val chips = parseYouTubeChips(raw)
                if (items.isNotEmpty()) {
                    return YouTubeHomeResult(items = items, chips = chips, isPersonalized = true)
                }
            }
        }
        // Guest discovery feed (popular curated queries by device locale)
        val lang = Locale.getDefault().language
        val query = if (lang == "tr") "popüler müzik belgesel teknoloji 2026" else "trending music documentary science 2026"
        return YouTubeHomeResult(items = searchYouTube(prefs, query), chips = emptyList(), isPersonalized = false)
    }

    fun fetchYouTubeHome(prefs: PrefsStore): List<MediaItem> = fetchYouTubeHomeWithChips(prefs).items

    fun fetchYouTubeChipFeed(prefs: PrefsStore, chip: FeedChip): List<MediaItem> {
        return try {
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                if (chip.continuation.isNotBlank()) {
                    put("continuation", chip.continuation)
                } else {
                    put("browseId", chip.browseId.ifBlank { "FEwhat_to_watch" })
                    if (chip.params.isNotBlank()) put("params", chip.params)
                }
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, ytHeaders(prefs))
            if (resp.code !in 200..299) return emptyList()
            parseYouTubeItems(resp.body, prefs)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun fetchSubscriptions(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "FEsubscriptions")
    }

    fun fetchWatchHistory(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "FEhistory")
    }

    fun fetchWatchLater(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "VLWL")
    }

    fun fetchLikedVideos(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "VLLL")
    }

    fun fetchShorts(prefs: PrefsStore): List<MediaItem> {
        return try {
            val lang = Locale.getDefault().language
            val query = if (lang == "tr") "#shorts popüler" else "#shorts trending"
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("query", query)
                put("params", "EgIYAQ%3D%3D")
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/search?prettyPrint=false", body, ytHeaders(prefs))
            if (resp.code !in 200..299) return emptyList()
            parseShortsItems(resp.body)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // -------------------- YouTube Music Feeds (Real Multi-Shelf) --------------------

    /**
     * Calls FEmusic_home FIRST so signed-in users receive their authentic personalized
     * YouTube Music Home shelves ("Listen again", "Quick picks", "Mixed for you", etc.).
     */
    fun fetchMusicHomeShelves(prefs: PrefsStore): List<FeedShelf> {
        val out = ArrayList<FeedShelf>()
        val rawHome = browseMusicRaw(prefs, "FEmusic_home")
        if (!rawHome.isNullOrBlank()) {
            out.addAll(parseMusicShelves(rawHome, prefs))
            // Signed-in FEmusic_home often puts additional personalized shelves in the first continuation
            if (prefs.getAccountProfile().signedIn && out.size < 5) {
                extractFirstContinuation(rawHome)?.let { token ->
                    val contRaw = browseMusicContinuationRaw(prefs, token)
                    if (!contRaw.isNullOrBlank()) {
                        out.addAll(parseMusicShelves(contRaw, prefs))
                    }
                }
            }
        }
        // In guest mode or brand-new accounts where FEmusic_home has < 3 shelves, append Explore shelves
        if (out.size < 3) {
            val rawExplore = browseMusicRaw(prefs, "FEmusic_explore")
            if (!rawExplore.isNullOrBlank()) {
                val existingTitles = out.map { it.title }.toHashSet()
                for (shelf in parseMusicShelves(rawExplore, prefs)) {
                    if (existingTitles.add(shelf.title)) out.add(shelf)
                }
            }
        }
        if (out.isEmpty()) {
            val fallback = searchMusic(prefs, "top hits 2026")
            if (fallback.isNotEmpty()) out.add(FeedShelf("Top Hits", fallback, isCarousel = false))
        }
        return out
    }

    private fun browseMusicContinuationRaw(prefs: PrefsStore, continuation: String): String? {
        return try {
            val body = JSONObject().apply {
                put("context", musicContext(prefs))
                put("continuation", continuation)
            }.toString()
            val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, ytmHeaders(prefs))
            if (resp.code in 200..299) resp.body else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractFirstContinuation(jsonStr: String): String? {
        var found: String? = null
        fun walk(node: Any?, depth: Int) {
            if (found != null || node == null || depth > 16) return
            when (node) {
                is JSONObject -> {
                    val next = node.optJSONObject("nextContinuationData")?.optString("continuation").orEmpty()
                    if (next.length > 10) {
                        found = next
                        return
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }
        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        return found
    }

    fun fetchMusicExploreShelves(prefs: PrefsStore): List<FeedShelf> {
        val out = ArrayList<FeedShelf>()
        val rawExplore = browseMusicRaw(prefs, "FEmusic_explore")
        if (!rawExplore.isNullOrBlank()) {
            out.addAll(parseMusicShelves(rawExplore, prefs))
        }
        if (out.size < 2) {
            val rawCharts = browseMusicRaw(prefs, "FEmusic_charts")
            if (!rawCharts.isNullOrBlank()) {
                out.addAll(parseMusicShelves(rawCharts, prefs))
            }
        }
        if (out.isEmpty()) {
            val fallback = searchMusic(prefs, "top charts hits 2026")
            if (fallback.isNotEmpty()) out.add(FeedShelf("Charts", fallback, isCarousel = false))
        }
        return out
    }

    fun fetchMusicHome(prefs: PrefsStore): List<MediaItem> {
        val shelves = fetchMusicHomeShelves(prefs)
        val out = ArrayList<MediaItem>()
        val seen = HashSet<String>()
        for (shelf in shelves) {
            for (item in shelf.items) {
                val key = item.videoId.ifBlank { item.playlistId.ifBlank { item.browseId } }
                if (key.isNotBlank() && seen.add(key)) out.add(item)
            }
        }
        return out
    }

    fun fetchLikedMusic(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseMusic(prefs, "VLLM")
    }

    fun fetchMusicHistory(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseMusic(prefs, "FEmusic_history")
    }

    fun fetchGooglePlaylists(prefs: PrefsStore, isMusic: Boolean): List<RemotePlaylist> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return try {
            val raw = if (isMusic) {
                browseMusicRaw(prefs, "FEmusic_liked_playlists")
            } else {
                browseYouTubeRaw(prefs, "FEplaylist_aggregation")
                    ?.takeIf { it.length > 200 }
                    ?: browseYouTubeRaw(prefs, "FElibrary")
            } ?: return emptyList()
            parseRemotePlaylists(raw)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Resolves a Music Mix, Album, or Playlist card (with browseId or playlistId) into playable tracks.
     */
    fun fetchPlaylistOrMixTracks(
        prefs: PrefsStore,
        browseId: String,
        playlistId: String,
        isMusic: Boolean
    ): List<MediaItem> {
        return try {
            if (isMusic) {
                if (browseId.isNotBlank()) {
                    val items = browseMusic(prefs, browseId).filter { it.videoId.length >= 8 }
                    if (items.isNotEmpty()) return items
                }
                if (playlistId.isNotBlank()) {
                    // Try VL browse first, then radio/next endpoint for RDAM/Mix playlists
                    if (!playlistId.startsWith("RD")) {
                        val vl = if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
                        val items = browseMusic(prefs, vl).filter { it.videoId.length >= 8 }
                        if (items.isNotEmpty()) return items
                    }
                    val body = JSONObject().apply {
                        put("context", musicContext(prefs))
                        put("playlistId", playlistId)
                        put("isAudioOnly", true)
                    }.toString()
                    val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/next?prettyPrint=false", body, ytmHeaders(prefs))
                    if (resp.code in 200..299) {
                        val radio = parseRadioPanel(resp.body)
                        if (radio.isNotEmpty()) return radio
                    }
                }
            } else {
                val targetBrowse = when {
                    browseId.isNotBlank() -> browseId
                    playlistId.isNotBlank() -> if (playlistId.startsWith("VL")) playlistId else "VL$playlistId"
                    else -> ""
                }
                if (targetBrowse.isNotBlank()) {
                    return browseYouTube(prefs, targetBrowse)
                }
            }
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // -------------------- Account Actions (Like, Subscribe, Watch Later) --------------------

    fun setVideoLike(prefs: PrefsStore, videoId: String, liked: Boolean, isMusic: Boolean): Boolean {
        if (videoId.length < 8 || !prefs.getAccountProfile().signedIn) return false
        return try {
            val origin = if (isMusic) YTM_ORIGIN else YT_ORIGIN
            val path = if (liked) "like/like" else "like/removelike"
            val body = JSONObject().apply {
                put("context", if (isMusic) musicContext(prefs) else webContext(prefs))
                put("target", JSONObject().put("videoId", videoId))
            }.toString()
            val headers = if (isMusic) ytmHeaders(prefs) else ytHeaders(prefs)
            val resp = HttpClient.postJson("$origin/youtubei/v1/$path?prettyPrint=false", body, headers, timeoutMs = 6000)
            resp.code in 200..299
        } catch (_: Throwable) {
            false
        }
    }

    fun setChannelSubscription(prefs: PrefsStore, channelId: String, subscribe: Boolean): Boolean {
        if (channelId.isBlank() || !prefs.getAccountProfile().signedIn) return false
        return try {
            val path = if (subscribe) "subscription/subscribe" else "subscription/unsubscribe"
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("channelIds", JSONArray().put(channelId))
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/$path?prettyPrint=false", body, ytHeaders(prefs), timeoutMs = 6000)
            resp.code in 200..299
        } catch (_: Throwable) {
            false
        }
    }

    fun addToWatchLater(prefs: PrefsStore, videoId: String): Boolean {
        if (videoId.length < 8 || !prefs.getAccountProfile().signedIn) return false
        return try {
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("playlistId", "WL")
                put("actions", JSONArray().put(JSONObject().apply {
                    put("action", "ACTION_ADD_VIDEO")
                    put("addedVideoId", videoId)
                }))
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/browse/edit_playlist?prettyPrint=false", body, ytHeaders(prefs), timeoutMs = 6000)
            resp.code in 200..299
        } catch (_: Throwable) {
            false
        }
    }

    // -------------------- Lyrics & Comments --------------------

    fun fetchMusicLyrics(prefs: PrefsStore, videoId: String): String {
        if (videoId.length < 8) return ""
        return try {
            val nextBody = JSONObject().apply {
                put("context", musicContext(prefs))
                put("videoId", videoId)
                put("isAudioOnly", true)
            }.toString()
            val nextResp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/next?prettyPrint=false", nextBody, ytmHeaders(prefs), timeoutMs = 6000)
            if (nextResp.code !in 200..299) return ""

            var lyricsBrowseId = ""
            fun findLyricsBid(node: Any?, depth: Int) {
                if (lyricsBrowseId.isNotBlank() || node == null || depth > 20) return
                when (node) {
                    is JSONObject -> {
                        val bid = node.optString("browseId")
                        if (bid.startsWith("MPLYt")) {
                            lyricsBrowseId = bid
                            return
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) findLyricsBid(node.opt(keys.next()), depth + 1)
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) findLyricsBid(node.opt(i), depth + 1)
                    }
                }
            }
            findLyricsBid(JSONObject(nextResp.body), 0)
            if (lyricsBrowseId.isBlank()) return ""

            val browseRaw = browseMusicRaw(prefs, lyricsBrowseId) ?: return ""
            var lyricsText = ""
            fun findDesc(node: Any?, depth: Int) {
                if (lyricsText.isNotBlank() || node == null || depth > 20) return
                when (node) {
                    is JSONObject -> {
                        if (node.has("musicDescriptionShelfRenderer")) {
                            lyricsText = readText(node.optJSONObject("musicDescriptionShelfRenderer")?.optJSONObject("description"))
                            return
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) findDesc(node.opt(keys.next()), depth + 1)
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) findDesc(node.opt(i), depth + 1)
                    }
                }
            }
            findDesc(JSONObject(browseRaw), 0)
            lyricsText.trim()
        } catch (_: Throwable) {
            ""
        }
    }

    fun fetchVideoComments(prefs: PrefsStore, videoId: String): List<CommentItem> {
        if (videoId.length < 8) return emptyList()
        return try {
            val nextBody = JSONObject().apply {
                put("context", webContext(prefs))
                put("videoId", videoId)
            }.toString()
            val nextResp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false", nextBody, ytHeaders(prefs), timeoutMs = 6000)
            if (nextResp.code !in 200..299) return emptyList()

            var token = ""
            fun findTok(node: Any?, depth: Int) {
                if (token.isNotBlank() || node == null || depth > 22) return
                when (node) {
                    is JSONObject -> {
                        if (node.optString("targetId") == "comments-section") {
                            fun innerTok(x: Any?, d: Int) {
                                if (token.isNotBlank() || x == null || d > 10) return
                                when (x) {
                                    is JSONObject -> {
                                        val t = x.optString("token")
                                        if (t.length > 20) {
                                            token = t
                                            return
                                        }
                                        val ks = x.keys()
                                        while (ks.hasNext()) innerTok(x.opt(ks.next()), d + 1)
                                    }
                                    is JSONArray -> {
                                        for (i in 0 until x.length()) innerTok(x.opt(i), d + 1)
                                    }
                                }
                            }
                            innerTok(node, 0)
                            return
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) findTok(node.opt(keys.next()), depth + 1)
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) findTok(node.opt(i), depth + 1)
                    }
                }
            }
            findTok(JSONObject(nextResp.body), 0)
            if (token.isBlank()) return emptyList()

            val cBody = JSONObject().apply {
                put("context", webContext(prefs))
                put("continuation", token)
            }.toString()
            val cResp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false", cBody, ytHeaders(prefs), timeoutMs = 6000)
            if (cResp.code !in 200..299) return emptyList()

            val out = ArrayList<CommentItem>()
            fun collect(node: Any?, depth: Int) {
                if (node == null || depth > 22) return
                when (node) {
                    is JSONObject -> {
                        if (node.has("commentEntityPayload")) {
                            val p = node.optJSONObject("commentEntityPayload") ?: return
                            val author = p.optJSONObject("author")?.optString("displayName").orEmpty()
                            val props = p.optJSONObject("properties")
                            val content = props?.optJSONObject("content")?.optString("content").orEmpty().trim()
                            val pub = props?.optString("publishedTime").orEmpty()
                            val likes = p.optJSONObject("toolbar")?.optString("likeCountNotliked").orEmpty()
                            if (content.isNotBlank()) {
                                out.add(CommentItem(author = author.ifBlank { "User" }, text = content, likes = likes, publishedTime = pub))
                            }
                            return
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) collect(node.opt(keys.next()), depth + 1)
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) collect(node.opt(i), depth + 1)
                    }
                }
            }
            collect(JSONObject(cResp.body), 0)
            out.take(25)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /**
     * Fetches the channel's real circular avatar URL and subscriber count text from /next.
     */
    fun fetchVideoOwnerInfo(prefs: PrefsStore, videoId: String): Pair<String, String> {
        if (videoId.length < 8) return "" to ""
        return try {
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("videoId", videoId)
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false", body, ytHeaders(prefs), timeoutMs = 5000)
            if (resp.code !in 200..299) return "" to ""
            var avatar = ""
            var subCount = ""
            fun walk(node: Any?, depth: Int) {
                if (avatar.isNotBlank() || node == null || depth > 22) return
                when (node) {
                    is JSONObject -> {
                        if (node.has("videoOwnerRenderer")) {
                            val o = node.optJSONObject("videoOwnerRenderer") ?: return
                            avatar = pickThumb(o.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                            subCount = readText(o.optJSONObject("subscriberCountText"))
                            return
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                    }
                }
            }
            walk(JSONObject(resp.body), 0)
            avatar to subCount
        } catch (_: Throwable) {
            "" to ""
        }
    }

    fun fetchCaptionTracks(videoId: String): List<CaptionTrack> {
        if (videoId.length < 8) return emptyList()
        return try {
            val locale = Locale.getDefault()
            val body = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "VISIONOS")
                        put("clientVersion", "1.02")
                        put("hl", locale.language.ifBlank { "en" })
                        put("gl", locale.country.ifBlank { "US" })
                    })
                })
                put("videoId", videoId)
            }.toString()
            val headers = mapOf(
                "Origin" to YT_ORIGIN,
                "Referer" to "$YT_ORIGIN/",
                "User-Agent" to "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 Version/26.0 Safari/605.1.15",
                "X-YouTube-Client-Name" to "101",
                "X-YouTube-Client-Version" to "1.02"
            )
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/player?prettyPrint=false", body, headers, timeoutMs = 6000)
            if (resp.code !in 200..299) return emptyList()
            val tracks = JSONObject(resp.body)
                .optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?.optJSONArray("captionTracks") ?: return emptyList()
            val out = ArrayList<CaptionTrack>(tracks.length())
            val seen = HashSet<String>()
            for (i in 0 until tracks.length()) {
                val t = tracks.optJSONObject(i) ?: continue
                val baseUrl = t.optString("baseUrl")
                val lang = t.optString("languageCode")
                val name = readText(t.optJSONObject("name")).ifBlank { lang.uppercase(Locale.US) }
                if (baseUrl.startsWith("http") && seen.add("$lang|$name")) {
                    out.add(CaptionTrack(label = name, languageCode = lang, baseUrl = baseUrl))
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun fetchCaptionCues(baseUrl: String): List<CaptionCue> {
        if (!baseUrl.startsWith("http")) return emptyList()
        return try {
            val url = if (baseUrl.contains("fmt=")) baseUrl else "$baseUrl&fmt=json3"
            val resp = HttpClient.get(url, mapOf("User-Agent" to USER_AGENT), timeoutMs = 6000)
            if (resp.code != 200) return emptyList()
            val events = JSONObject(resp.body).optJSONArray("events") ?: return emptyList()
            val out = ArrayList<CaptionCue>(events.length())
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                val segs = ev.optJSONArray("segs") ?: continue
                val start = ev.optLong("tStartMs", -1L)
                val dur = ev.optLong("dDurationMs", 2500L).coerceAtLeast(300L)
                if (start < 0L) continue
                val sb = StringBuilder()
                for (j in 0 until segs.length()) {
                    sb.append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                }
                val clean = sb.toString().replace("\n", " ").replace(Regex("\\s+"), " ").trim()
                if (clean.isNotBlank()) {
                    out.add(CaptionCue(startMs = start, endMs = start + dur, text = clean))
                }
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // -------------------- Search & Suggestions & Up Next --------------------

    fun searchYouTube(prefs: PrefsStore, query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return try {
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("query", query.trim())
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/search?prettyPrint=false", body, ytHeaders(prefs))
            if (resp.code !in 200..299) return emptyList()
            parseYouTubeItems(resp.body, prefs)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun searchMusic(prefs: PrefsStore, query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return try {
            val body = JSONObject().apply {
                put("context", musicContext(prefs))
                put("query", query.trim())
            }.toString()
            val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/search?prettyPrint=false", body, ytmHeaders(prefs))
            if (resp.code !in 200..299) return emptyList()
            parseMusicItems(resp.body, prefs).filter { it.videoId.length >= 8 }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun fetchSuggestions(query: String): List<String> {
        if (query.trim().length < 2) return emptyList()
        return try {
            val encoded = URLEncoder.encode(query.trim(), "UTF-8")
            val url = "https://suggestqueries-clients6.google.com/complete/search?client=firefox&ds=yt&q=$encoded"
            val resp = HttpClient.get(url, mapOf("User-Agent" to USER_AGENT), timeoutMs = 4000)
            if (resp.code != 200) return emptyList()
            val root = JSONArray(resp.body)
            val suggestions = root.optJSONArray(1) ?: return emptyList()
            val out = ArrayList<String>(suggestions.length().coerceAtMost(8))
            for (i in 0 until suggestions.length().coerceAtMost(8)) {
                val s = suggestions.optString(i)
                if (s.isNotBlank()) out.add(s)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun fetchUpNext(prefs: PrefsStore, videoId: String, isMusic: Boolean): List<MediaItem> {
        if (videoId.isBlank()) return emptyList()
        return try {
            if (isMusic) {
                val body = JSONObject().apply {
                    put("context", musicContext(prefs))
                    put("videoId", videoId)
                    put("playlistId", "RDAMVM$videoId")
                    put("isAudioOnly", true)
                }.toString()
                val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/next?prettyPrint=false", body, ytmHeaders(prefs))
                if (resp.code !in 200..299) return emptyList()
                parseRadioPanel(resp.body)
            } else {
                val body = JSONObject().apply {
                    put("context", webContext(prefs))
                    put("videoId", videoId)
                }.toString()
                val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false", body, ytHeaders(prefs))
                if (resp.code !in 200..299) return emptyList()
                parseYouTubeItems(resp.body, prefs).filter { it.videoId != videoId }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    // -------------------- Low-level Browse & Auth Context Helpers --------------------

    private fun ytHeaders(prefs: PrefsStore): MutableMap<String, String> {
        val headers = GoogleAuthManager.buildAuthHeaders(prefs, YT_ORIGIN)
        headers["User-Agent"] = USER_AGENT
        headers["X-YouTube-Client-Name"] = "1"
        headers["X-YouTube-Client-Version"] = YT_CLIENT_VERSION
        val vd = StreamResolver.getVisitorDataCached()
        if (vd.isNotBlank()) headers["X-Goog-Visitor-Id"] = vd
        return headers
    }

    private fun ytmHeaders(prefs: PrefsStore): MutableMap<String, String> {
        val headers = GoogleAuthManager.buildAuthHeaders(prefs, YTM_ORIGIN)
        headers["User-Agent"] = USER_AGENT
        headers["X-YouTube-Client-Name"] = "67"
        headers["X-YouTube-Client-Version"] = YTM_CLIENT_VERSION
        val vd = StreamResolver.getVisitorDataCached()
        if (vd.isNotBlank()) headers["X-Goog-Visitor-Id"] = vd
        return headers
    }

    private fun browseYouTubeRaw(prefs: PrefsStore, browseId: String): String? {
        return try {
            val body = JSONObject().apply {
                put("context", webContext(prefs))
                put("browseId", browseId)
            }.toString()
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, ytHeaders(prefs))
            if (resp.code in 200..299) resp.body else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun browseMusicRaw(prefs: PrefsStore, browseId: String): String? {
        return try {
            val body = JSONObject().apply {
                put("context", musicContext(prefs))
                put("browseId", browseId)
            }.toString()
            val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, ytmHeaders(prefs))
            if (resp.code in 200..299) resp.body else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun browseYouTube(prefs: PrefsStore, browseId: String): List<MediaItem> {
        val raw = browseYouTubeRaw(prefs, browseId) ?: return emptyList()
        return parseYouTubeItems(raw, prefs)
    }

    private fun browseMusic(prefs: PrefsStore, browseId: String): List<MediaItem> {
        val raw = browseMusicRaw(prefs, browseId) ?: return emptyList()
        return parseMusicItems(raw, prefs)
    }

    private fun webContext(prefs: PrefsStore): JSONObject {
        val locale = Locale.getDefault()
        val vd = StreamResolver.getVisitorDataCached()
        return JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB")
                put("clientVersion", YT_CLIENT_VERSION)
                put("hl", locale.language.ifBlank { "en" })
                put("gl", locale.country.ifBlank { "US" })
                if (vd.isNotBlank()) put("visitorData", vd)
            })
            GoogleAuthManager.attachUserContext(prefs, this)
        }
    }

    private fun musicContext(prefs: PrefsStore): JSONObject {
        val locale = Locale.getDefault()
        val vd = StreamResolver.getVisitorDataCached()
        return JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", YTM_CLIENT_VERSION)
                put("hl", locale.language.ifBlank { "en" })
                put("gl", locale.country.ifBlank { "US" })
                if (vd.isNotBlank()) put("visitorData", vd)
            })
            GoogleAuthManager.attachUserContext(prefs, this)
        }
    }

    // -------------------- Parsers --------------------

    private fun parseYouTubeChips(jsonStr: String): List<FeedChip> {
        val out = ArrayList<FeedChip>()
        val seen = HashSet<String>()
        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 20) return
            when (node) {
                is JSONObject -> {
                    if (node.has("feedFilterChipBarRenderer")) {
                        val contents = node.optJSONObject("feedFilterChipBarRenderer")?.optJSONArray("contents")
                        if (contents != null) {
                            for (i in 0 until contents.length()) {
                                val chip = contents.optJSONObject(i)?.optJSONObject("chipCloudChipRenderer") ?: continue
                                val title = readText(chip.optJSONObject("text"))
                                if (title.isBlank() || !seen.add(title)) continue
                                val nav = chip.optJSONObject("navigationEndpoint")
                                val cont = nav?.optJSONObject("continuationCommand")?.optString("token").orEmpty()
                                val browse = nav?.optJSONObject("browseEndpoint")
                                val bid = browse?.optString("browseId").orEmpty()
                                val params = browse?.optString("params").orEmpty()
                                out.add(FeedChip(title = title, continuation = cont, browseId = bid, params = params))
                            }
                        }
                        return
                    }
                    val keys = node.keys()
                    while (keys.hasNext()) walk(node.opt(keys.next()), depth + 1)
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }
        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        return out.take(12)
    }

    private fun parseShortsItems(jsonStr: String): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val seen = HashSet<String>()

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 24) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k == "shortsLockupViewModel") {
                            val s = node.optJSONObject(k) ?: continue
                            val vid = s.optJSONObject("onTap")
                                ?.optJSONObject("innertubeCommand")
                                ?.optJSONObject("reelWatchEndpoint")
                                ?.optString("videoId").orEmpty()
                                .ifBlank {
                                    s.optString("entityId").removePrefix("shorts-shelf-item-")
                                }
                            if (vid.length >= 8 && seen.add(vid)) {
                                val overlay = s.optJSONObject("overlayMetadata")
                                val title = overlay?.optJSONObject("primaryText")?.optString("content").orEmpty()
                                    .ifBlank { s.optString("accessibilityText").substringBefore(",") }
                                val sub = overlay?.optJSONObject("secondaryText")?.optString("content").orEmpty()
                                val thumb = pickThumb(
                                    s.optJSONObject("thumbnailViewModel")
                                        ?.optJSONObject("image")
                                        ?.optJSONArray("sources")
                                ).ifBlank { "https://i.ytimg.com/vi/$vid/oar2.jpg" }
                                out.add(
                                    MediaItem(
                                        videoId = vid,
                                        title = title.ifBlank { "Short" },
                                        author = "Shorts",
                                        subtitle = sub,
                                        durationText = "SHORTS",
                                        thumbnailUrl = thumb,
                                        isMusic = false,
                                        isShort = true
                                    )
                                )
                            }
                        } else {
                            walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }

        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        return out
    }

    private fun parseYouTubeItems(jsonStr: String, prefs: PrefsStore): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val seen = HashSet<String>()
        var adsSkipped = 0L

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 24) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (adRendererKeys.contains(k)) {
                            if (prefs.adBlockEnabled) adsSkipped++
                            continue
                        }
                        when (k) {
                            "videoRenderer", "compactVideoRenderer", "gridVideoRenderer", "playlistVideoRenderer" -> {
                                parseClassicVideoRenderer(node.optJSONObject(k))?.let { item ->
                                    if ((!prefs.hideShortsEnabled || !item.isShort) && seen.add(item.videoId)) {
                                        out.add(item)
                                    }
                                }
                            }
                            "lockupViewModel" -> {
                                parseLockupViewModel(node.optJSONObject(k))?.let { item ->
                                    if ((!prefs.hideShortsEnabled || !item.isShort) && seen.add(item.videoId)) {
                                        out.add(item)
                                    }
                                }
                            }
                            else -> walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i), depth + 1)
                    }
                }
            }
        }

        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        if (adsSkipped > 0L) prefs.incrementAdsBlocked(adsSkipped)
        return out
    }

    private fun parseClassicVideoRenderer(v: JSONObject?): MediaItem? {
        if (v == null) return null
        val vid = v.optString("videoId")
        if (vid.length < 8) return null
        val title = readText(v.optJSONObject("title"))
        if (title.isBlank()) return null
        val author = readText(v.optJSONObject("ownerText"))
            .ifBlank { readText(v.optJSONObject("shortBylineText")) }
            .ifBlank { readText(v.optJSONObject("longBylineText")) }
        val views = readText(v.optJSONObject("shortViewCountText"))
            .ifBlank { readText(v.optJSONObject("viewCountText")) }
        val published = readText(v.optJSONObject("publishedTimeText"))
        val duration = readText(v.optJSONObject("lengthText"))
        val subtitle = listOf(views, published).filter { it.isNotBlank() }.joinToString(" • ")
        val thumb = pickThumb(v.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
            .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
        val channelAvatar = pickThumb(
            v.optJSONObject("channelThumbnailSupportedRenderers")
                ?.optJSONObject("channelThumbnailWithLinkRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        ).ifBlank {
            pickThumb(
                v.optJSONObject("avatar")
                    ?.optJSONObject("decoratedAvatarViewModel")
                    ?.optJSONObject("avatar")
                    ?.optJSONObject("avatarViewModel")
                    ?.optJSONObject("image")
                    ?.optJSONArray("sources")
            )
        }.ifBlank {
            pickThumb(v.optJSONObject("channelThumbnail")?.optJSONArray("thumbnails"))
        }
        val isShort = duration.equals("SHORTS", ignoreCase = true) ||
            v.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true
        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
            channelAvatarUrl = channelAvatar,
            isMusic = false,
            isShort = isShort
        )
    }

    private fun parseLockupViewModel(l: JSONObject?): MediaItem? {
        if (l == null) return null
        val vid = l.optString("contentId")
        if (vid.length != 11) return null
        val meta = l.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: return null
        val title = meta.optJSONObject("title")?.optString("content").orEmpty()
        if (title.isBlank()) return null

        val rows = meta.optJSONObject("metadata")
            ?.optJSONObject("contentMetadataViewModel")
            ?.optJSONArray("metadataRows")
        val parts = ArrayList<String>()
        if (rows != null) {
            for (i in 0 until rows.length()) {
                val mParts = rows.optJSONObject(i)?.optJSONArray("metadataParts") ?: continue
                for (j in 0 until mParts.length()) {
                    val txt = mParts.optJSONObject(j)?.optJSONObject("text")?.optString("content").orEmpty()
                    if (txt.isNotBlank()) parts.add(txt)
                }
            }
        }
        val author = parts.firstOrNull().orEmpty()
        val subtitle = parts.drop(1).joinToString(" • ")

        var duration = ""
        val overlays = l.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONArray("overlays")
        if (overlays != null) {
            for (i in 0 until overlays.length()) {
                val badges = overlays.optJSONObject(i)
                    ?.optJSONObject("thumbnailBottomOverlayViewModel")
                    ?.optJSONArray("badges") ?: continue
                for (j in 0 until badges.length()) {
                    val t = badges.optJSONObject(j)
                        ?.optJSONObject("thumbnailBadgeViewModel")
                        ?.optString("text").orEmpty()
                    if (t.isNotBlank()) {
                        duration = t
                        break
                    }
                }
            }
        }

        val sources = l.optJSONObject("contentImage")
            ?.optJSONObject("thumbnailViewModel")
            ?.optJSONObject("image")
            ?.optJSONArray("sources")
        val thumb = pickThumb(sources).ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }

        val channelAvatar = pickThumb(
            meta.optJSONObject("image")
                ?.optJSONObject("decoratedAvatarViewModel")
                ?.optJSONObject("avatar")
                ?.optJSONObject("avatarViewModel")
                ?.optJSONObject("image")
                ?.optJSONArray("sources")
        )

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
            channelAvatarUrl = channelAvatar,
            isMusic = false,
            isShort = false
        )
    }

    /**
     * Parses YouTube Music FEmusic_home / FEmusic_explore into authentic section shelves
     * (preserving real shelf titles and distinguishing horizontal square carousels from vertical song rows).
     */
    private fun parseMusicShelves(jsonStr: String, prefs: PrefsStore): List<FeedShelf> {
        val shelves = ArrayList<FeedShelf>()
        var adsSkipped = 0L

        fun extractShelfHeader(shelfObj: JSONObject): String {
            val h = shelfObj.optJSONObject("header")
            val fromBasic = h?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title")
            val fromShelf = shelfObj.optJSONObject("title")
            return readText(fromBasic).ifBlank { readText(fromShelf) }
        }

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 22) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (adRendererKeys.contains(k)) {
                            if (prefs.adBlockEnabled) adsSkipped++
                            continue
                        }
                        when (k) {
                            "musicCarouselShelfRenderer", "musicImmersiveCarouselShelfRenderer", "musicShelfRenderer" -> {
                                val shelfObj = node.optJSONObject(k) ?: continue
                                val title = extractShelfHeader(shelfObj)
                                val contents = shelfObj.optJSONArray("contents") ?: continue
                                val listItems = ArrayList<MediaItem>()
                                val twoRowItems = ArrayList<MediaItem>()
                                val seen = HashSet<String>()

                                for (i in 0 until contents.length()) {
                                    val c = contents.optJSONObject(i) ?: continue
                                    c.optJSONObject("musicResponsiveListItemRenderer")?.let { obj ->
                                        parseMusicListItem(obj)?.let { item ->
                                            val key = item.videoId.ifBlank { item.playlistId.ifBlank { item.browseId } }
                                            if (key.isNotBlank() && seen.add(key)) listItems.add(item)
                                        }
                                    }
                                    c.optJSONObject("musicTwoRowItemRenderer")?.let { obj ->
                                        parseMusicTwoRow(obj)?.let { item ->
                                            val key = item.videoId.ifBlank { item.playlistId.ifBlank { item.browseId } }
                                            if (key.isNotBlank() && seen.add(key)) twoRowItems.add(item)
                                        }
                                    }
                                }

                                if (twoRowItems.isNotEmpty()) {
                                    shelves.add(FeedShelf(title = title.ifBlank { "Featured" }, items = twoRowItems, isCarousel = true))
                                } else if (listItems.isNotEmpty()) {
                                    shelves.add(FeedShelf(title = title.ifBlank { "Quick Picks" }, items = listItems, isCarousel = false))
                                }
                            }
                            else -> walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }

        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        if (adsSkipped > 0L) prefs.incrementAdsBlocked(adsSkipped)
        return shelves
    }

    private fun parseMusicItems(jsonStr: String, prefs: PrefsStore): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val seen = HashSet<String>()
        var adsSkipped = 0L

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 24) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (adRendererKeys.contains(k)) {
                            if (prefs.adBlockEnabled) adsSkipped++
                            continue
                        }
                        when (k) {
                            "musicResponsiveListItemRenderer" -> {
                                parseMusicListItem(node.optJSONObject(k))?.let { item ->
                                    val key = item.videoId.ifBlank { item.playlistId.ifBlank { item.browseId } }
                                    if (key.isNotBlank() && seen.add(key)) out.add(item)
                                }
                            }
                            "musicTwoRowItemRenderer" -> {
                                parseMusicTwoRow(node.optJSONObject(k))?.let { item ->
                                    val key = item.videoId.ifBlank { item.playlistId.ifBlank { item.browseId } }
                                    if (key.isNotBlank() && seen.add(key)) out.add(item)
                                }
                            }
                            else -> walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        walk(node.opt(i), depth + 1)
                    }
                }
            }
        }

        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        if (adsSkipped > 0L) prefs.incrementAdsBlocked(adsSkipped)
        return out
    }

    private fun parseMusicListItem(obj: JSONObject?): MediaItem? {
        if (obj == null) return null
        val playNav = obj.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")

        val vid = obj.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank { playNav?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty() }
            .ifBlank { obj.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty() }

        val playlistId = playNav?.optJSONObject("watchEndpoint")?.optString("playlistId").orEmpty()
            .ifBlank { playNav?.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId").orEmpty() }
        val browseId = obj.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()

        if (vid.length < 8 && playlistId.isBlank() && browseId.isBlank()) return null

        val cols = obj.optJSONArray("flexColumns") ?: return null
        val title = cols.optJSONObject(0)
            ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")?.let { readText(it) }.orEmpty()
        if (title.isBlank()) return null

        val subRaw = if (cols.length() > 1) {
            cols.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")?.let { readText(it) }.orEmpty()
        } else ""

        val segments = subRaw.split("•").map { it.trim() }.filter { it.isNotBlank() }
        val duration = segments.lastOrNull()?.takeIf { it.matches(Regex("""\d+:\d+(:\d+)?""")) }.orEmpty()
        val cleanMeta = if (duration.isNotBlank()) segments.dropLast(1) else segments
        val author = cleanMeta.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) }.orEmpty()
        val subtitle = cleanMeta.joinToString(" • ")

        val thumb = pickThumb(
            obj.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        ).ifBlank { if (vid.length >= 8) "https://i.ytimg.com/vi/$vid/hqdefault.jpg" else "" }

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
            isMusic = true,
            playlistId = playlistId,
            browseId = browseId
        )
    }

    private fun parseMusicTwoRow(obj: JSONObject?): MediaItem? {
        if (obj == null) return null
        val nav = obj.optJSONObject("navigationEndpoint")
        val playNav = obj.optJSONObject("thumbnailOverlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")

        val vid = nav?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
            .ifBlank { playNav?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty() }
        val playlistId = nav?.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId").orEmpty()
            .ifBlank { nav?.optJSONObject("watchEndpoint")?.optString("playlistId").orEmpty() }
            .ifBlank { playNav?.optJSONObject("watchPlaylistEndpoint")?.optString("playlistId").orEmpty() }
            .ifBlank { playNav?.optJSONObject("watchEndpoint")?.optString("playlistId").orEmpty() }
        val browseId = nav?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()

        // Skip non-playable channel/artist-only pages unless they have a playlist or album/playlist browseId
        val playableBrowse = browseId.startsWith("VL") || browseId.startsWith("MPRE") || browseId.startsWith("OLAK")
        if (vid.length < 8 && playlistId.isBlank() && !playableBrowse) return null

        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null
        val subtitle = readText(obj.optJSONObject("subtitle"))
        val author = subtitle.split("•").firstOrNull()?.trim().orEmpty()
        val thumb = pickThumb(
            obj.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        ).ifBlank { if (vid.length >= 8) "https://i.ytimg.com/vi/$vid/hqdefault.jpg" else "" }

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            thumbnailUrl = thumb,
            isMusic = true,
            playlistId = playlistId,
            browseId = if (playableBrowse) browseId else ""
        )
    }

    private fun parseRemotePlaylists(jsonStr: String): List<RemotePlaylist> {
        val out = ArrayList<RemotePlaylist>()
        val seen = HashSet<String>()
        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 22) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        when (k) {
                            "musicTwoRowItemRenderer" -> {
                                val obj = node.optJSONObject(k) ?: continue
                                val title = readText(obj.optJSONObject("title"))
                                val bid = obj.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                                val pid = obj.optJSONObject("thumbnailOverlay")
                                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                                    ?.optJSONObject("content")
                                    ?.optJSONObject("musicPlayButtonRenderer")
                                    ?.optJSONObject("playNavigationEndpoint")
                                    ?.optJSONObject("watchPlaylistEndpoint")
                                    ?.optString("playlistId").orEmpty()
                                val key = bid.ifBlank { pid }
                                if (title.isNotBlank() && key.isNotBlank() && seen.add(key)) {
                                    val sub = readText(obj.optJSONObject("subtitle"))
                                    val thumb = pickThumb(
                                        obj.optJSONObject("thumbnailRenderer")
                                            ?.optJSONObject("musicThumbnailRenderer")
                                            ?.optJSONObject("thumbnail")
                                            ?.optJSONArray("thumbnails")
                                    )
                                    out.add(RemotePlaylist(title, sub, bid, pid, thumb))
                                }
                            }
                            "gridPlaylistRenderer", "playlistRenderer" -> {
                                val obj = node.optJSONObject(k) ?: continue
                                val pid = obj.optString("playlistId")
                                val title = readText(obj.optJSONObject("title"))
                                if (pid.isNotBlank() && title.isNotBlank() && seen.add(pid)) {
                                    val count = readText(obj.optJSONObject("videoCountText"))
                                    out.add(RemotePlaylist(title, count, "VL$pid", pid, ""))
                                }
                            }
                            "lockupViewModel" -> {
                                val obj = node.optJSONObject(k) ?: continue
                                val type = obj.optString("contentType")
                                val cid = obj.optString("contentId")
                                if (type.contains("PLAYLIST", true) && cid.isNotBlank() && seen.add(cid)) {
                                    val title = obj.optJSONObject("metadata")
                                        ?.optJSONObject("lockupMetadataViewModel")
                                        ?.optJSONObject("title")
                                        ?.optString("content").orEmpty()
                                    if (title.isNotBlank()) {
                                        out.add(RemotePlaylist(title, "", "VL$cid", cid, ""))
                                    }
                                }
                            }
                            else -> walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }
        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        return out
    }

    private fun parseRadioPanel(jsonStr: String): List<MediaItem> {
        val out = ArrayList<MediaItem>()
        val seen = HashSet<String>()

        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 24) return
            when (node) {
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        if (k == "playlistPanelVideoRenderer") {
                            val p = node.optJSONObject(k) ?: continue
                            val vid = p.optString("videoId")
                            val title = readText(p.optJSONObject("title"))
                            if (vid.length >= 8 && title.isNotBlank() && seen.add(vid)) {
                                val author = readText(p.optJSONObject("shortBylineText"))
                                    .ifBlank { readText(p.optJSONObject("longBylineText")) }
                                val dur = readText(p.optJSONObject("lengthText"))
                                val thumb = pickThumb(p.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                                    .ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }
                                out.add(
                                    MediaItem(
                                        videoId = vid,
                                        title = title,
                                        author = author,
                                        durationText = dur,
                                        thumbnailUrl = thumb,
                                        isMusic = true
                                    )
                                )
                            }
                        } else {
                            walk(node.opt(k), depth + 1)
                        }
                    }
                }
                is JSONArray -> {
                    for (i in 0 until node.length()) walk(node.opt(i), depth + 1)
                }
            }
        }

        try {
            walk(JSONObject(jsonStr), 0)
        } catch (_: Throwable) {
        }
        return out
    }

    private fun readText(obj: JSONObject?): String {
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

    private fun pickThumb(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        var best = arr.optJSONObject(0)?.optString("url").orEmpty()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("url")
            val w = o.optInt("width", 0)
            if (u.isNotBlank()) {
                best = u
                if (w in 300..540) break
            }
        }
        return if (best.startsWith("//")) "https:$best" else best
    }
}
