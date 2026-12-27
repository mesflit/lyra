package com.mesflit.lyra.data

import com.mesflit.lyra.auth.GoogleAuthManager
import com.mesflit.lyra.model.MediaItem
import com.mesflit.lyra.prefs.PrefsStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Direct Zero-WebView InnerTube API client for YouTube (WEB) and YouTube Music (WEB_REMIX).
 * Discards all ad/promoted renderers at parse time so zero ads ever reach the UI or player.
 */
object InnerTubeClient {

    private const val YT_ORIGIN = "https://www.youtube.com"
    private const val YTM_ORIGIN = "https://music.youtube.com"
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

    fun fetchYouTubeHome(prefs: PrefsStore): List<MediaItem> {
        val signedIn = prefs.getAccountProfile().signedIn
        if (signedIn) {
            val home = browseYouTube(prefs, "FEwhat_to_watch")
            if (home.isNotEmpty()) return home
        }
        // Guest discovery feed (popular curated queries by device locale)
        val lang = Locale.getDefault().language
        val query = if (lang == "tr") "popüler müzik belgesel teknoloji 2026" else "trending music documentary science 2026"
        return searchYouTube(prefs, query)
    }

    fun fetchSubscriptions(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "FEsubscriptions")
    }

    fun fetchLikedVideos(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseYouTube(prefs, "VLLL")
    }

    fun fetchLikedMusic(prefs: PrefsStore): List<MediaItem> {
        if (!prefs.getAccountProfile().signedIn) return emptyList()
        return browseMusic(prefs, "VLLM")
    }

    fun fetchShorts(prefs: PrefsStore): List<MediaItem> {
        return try {
            val lang = Locale.getDefault().language
            val query = if (lang == "tr") "#shorts popüler" else "#shorts trending"
            val body = JSONObject().apply {
                put("context", webContext())
                put("query", query)
                put("params", "EgIYAQ%3D%3D")
            }.toString()
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, YT_ORIGIN).apply {
                put("User-Agent", USER_AGENT)
            }
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/search?prettyPrint=false", body, headers)
            if (resp.code !in 200..299) return emptyList()
            parseShortsItems(resp.body)
        } catch (_: Throwable) {
            emptyList()
        }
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

    fun fetchMusicHome(prefs: PrefsStore): List<MediaItem> {
        val items = ArrayList<MediaItem>()
        val seen = HashSet<String>()

        fun appendUnique(list: List<MediaItem>) {
            for (it in list) {
                if (seen.add(it.videoId)) items.add(it)
            }
        }

        appendUnique(browseMusic(prefs, "FEmusic_explore"))
        if (items.size < 12) {
            appendUnique(browseMusic(prefs, "FEmusic_home"))
        }
        if (items.isEmpty()) {
            appendUnique(searchMusic(prefs, "top hits 2026"))
        }
        return items
    }

    fun searchYouTube(prefs: PrefsStore, query: String): List<MediaItem> {
        if (query.isBlank()) return emptyList()
        return try {
            val body = JSONObject().apply {
                put("context", webContext())
                put("query", query.trim())
            }.toString()
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, YT_ORIGIN).apply {
                put("User-Agent", USER_AGENT)
            }
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/search?prettyPrint=false", body, headers)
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
                put("context", musicContext())
                put("query", query.trim())
            }.toString()
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, YTM_ORIGIN).apply {
                put("User-Agent", USER_AGENT)
            }
            val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/search?prettyPrint=false", body, headers)
            if (resp.code !in 200..299) return emptyList()
            parseMusicItems(resp.body, prefs)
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
                    put("context", musicContext())
                    put("videoId", videoId)
                    put("playlistId", "RDAMVM$videoId")
                    put("isAudioOnly", true)
                }.toString()
                val headers = GoogleAuthManager.buildAuthHeaders(prefs, YTM_ORIGIN).apply {
                    put("User-Agent", USER_AGENT)
                }
                val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/next?prettyPrint=false", body, headers)
                if (resp.code !in 200..299) return emptyList()
                parseRadioPanel(resp.body, prefs)
            } else {
                val body = JSONObject().apply {
                    put("context", webContext())
                    put("videoId", videoId)
                }.toString()
                val headers = GoogleAuthManager.buildAuthHeaders(prefs, YT_ORIGIN).apply {
                    put("User-Agent", USER_AGENT)
                }
                val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/next?prettyPrint=false", body, headers)
                if (resp.code !in 200..299) return emptyList()
                parseYouTubeItems(resp.body, prefs).filter { it.videoId != videoId }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun browseYouTube(prefs: PrefsStore, browseId: String): List<MediaItem> {
        return try {
            val body = JSONObject().apply {
                put("context", webContext())
                put("browseId", browseId)
            }.toString()
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, YT_ORIGIN).apply {
                put("User-Agent", USER_AGENT)
            }
            val resp = HttpClient.postJson("$YT_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, headers)
            if (resp.code !in 200..299) return emptyList()
            parseYouTubeItems(resp.body, prefs)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun browseMusic(prefs: PrefsStore, browseId: String): List<MediaItem> {
        return try {
            val body = JSONObject().apply {
                put("context", musicContext())
                put("browseId", browseId)
            }.toString()
            val headers = GoogleAuthManager.buildAuthHeaders(prefs, YTM_ORIGIN).apply {
                put("User-Agent", USER_AGENT)
            }
            val resp = HttpClient.postJson("$YTM_ORIGIN/youtubei/v1/browse?prettyPrint=false", body, headers)
            if (resp.code !in 200..299) return emptyList()
            parseMusicItems(resp.body, prefs)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun webContext(): JSONObject {
        val locale = Locale.getDefault()
        return JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB")
                put("clientVersion", "2.20250214.01.00")
                put("hl", locale.language.ifBlank { "en" })
                put("gl", locale.country.ifBlank { "US" })
            })
        }
    }

    private fun musicContext(): JSONObject {
        val locale = Locale.getDefault()
        return JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", "WEB_REMIX")
                put("clientVersion", "1.20250214.01.00")
                put("hl", locale.language.ifBlank { "en" })
                put("gl", locale.country.ifBlank { "US" })
            })
        }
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
        val isShort = duration.equals("SHORTS", ignoreCase = true) ||
            v.optJSONObject("navigationEndpoint")?.has("reelWatchEndpoint") == true
        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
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

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
            isMusic = false,
            isShort = false
        )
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
                                    if (seen.add(item.videoId)) out.add(item)
                                }
                            }
                            "musicTwoRowItemRenderer" -> {
                                parseMusicTwoRow(node.optJSONObject(k))?.let { item ->
                                    if (seen.add(item.videoId)) out.add(item)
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
        val vid = obj.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank {
                obj.optJSONObject("overlay")
                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("musicPlayButtonRenderer")
                    ?.optJSONObject("playNavigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId").orEmpty()
            }
        if (vid.length < 8) return null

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
        ).ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            durationText = duration,
            thumbnailUrl = thumb,
            isMusic = true
        )
    }

    private fun parseMusicTwoRow(obj: JSONObject?): MediaItem? {
        if (obj == null) return null
        val vid = obj.optJSONObject("navigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId").orEmpty()
        if (vid.length < 8) return null
        val title = readText(obj.optJSONObject("title"))
        if (title.isBlank()) return null
        val subtitle = readText(obj.optJSONObject("subtitle"))
        val author = subtitle.split("•").firstOrNull()?.trim().orEmpty()
        val thumb = pickThumb(
            obj.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
        ).ifBlank { "https://i.ytimg.com/vi/$vid/hqdefault.jpg" }

        return MediaItem(
            videoId = vid,
            title = title,
            author = author,
            subtitle = subtitle,
            thumbnailUrl = thumb,
            isMusic = true
        )
    }

    private fun parseRadioPanel(jsonStr: String, prefs: PrefsStore): List<MediaItem> {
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
        // Pick medium-high resolution thumbnail (~320-480px) to keep memory and data low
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
