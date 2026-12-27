package com.mesflit.lyra.data

import com.mesflit.lyra.model.SponsorSegment
import org.json.JSONArray
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Privacy-preserving SponsorBlock client using SHA-256 4-character hash prefixes.
 * Built purely on HttpClient + org.json with bounded LRU caching.
 */
object SponsorBlockClient {

    private const val MAX_CACHE_ENTRIES = 64

    private val cache = object : LinkedHashMap<String, List<SponsorSegment>>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<SponsorSegment>>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun fetchSegments(videoId: String, categories: List<String>): List<SponsorSegment> {
        if (videoId.length < 8 || categories.isEmpty()) return emptyList()
        val sortedCats = categories.sorted()
        val cacheKey = "$videoId:${sortedCats.joinToString(",")}"
        synchronized(cache) {
            cache[cacheKey]?.let { return it }
        }

        val result = try {
            val prefix = sha256Hex(videoId).substring(0, 4)
            val catsJson = JSONArray(sortedCats).toString()
            val encodedCats = URLEncoder.encode(catsJson, "UTF-8")
            val endpoint = "https://sponsor.ajay.app/api/skipSegments/$prefix?categories=$encodedCats"
            val resp = HttpClient.get(
                url = endpoint,
                headers = mapOf("User-Agent" to "Lyra-Android/2.0 (+https://github.com/mesflit/lyra)"),
                timeoutMs = 6000
            )
            if (resp.code == 200) parseMatchingSegments(resp.body, videoId) else emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        synchronized(cache) {
            cache[cacheKey] = result
        }
        return result
    }

    private fun parseMatchingSegments(body: String, videoId: String): List<SponsorSegment> {
        val out = ArrayList<SponsorSegment>()
        val videos = JSONArray(body)
        for (i in 0 until videos.length()) {
            val entry = videos.optJSONObject(i) ?: continue
            if (entry.optString("videoID") != videoId) continue
            val segments = entry.optJSONArray("segments") ?: continue
            for (j in 0 until segments.length()) {
                val seg = segments.optJSONObject(j) ?: continue
                val segArr = seg.optJSONArray("segment") ?: continue
                if (segArr.length() < 2) continue
                val start = segArr.optDouble(0, -1.0)
                val end = segArr.optDouble(1, -1.0)
                val cat = seg.optString("category", "sponsor")
                if (start >= 0.0 && end > start + 0.4) {
                    out.add(SponsorSegment(start, end, cat))
                }
            }
            break
        }
        return out
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(Character.forDigit((b.toInt() shr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }
}
