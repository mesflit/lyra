package com.mesflit.lyra.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Privacy-preserving SponsorBlock client using SHA-256 4-character hash prefixes
 * (SponsorBlock never receives the raw video ID). Built purely on HttpsURLConnection + org.json.
 */
object SponsorBlockClient {

    private const val MAX_CACHE_ENTRIES = 64
    private const val TIMEOUT_MS = 6000

    private val cache = object : LinkedHashMap<String, String>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun fetchSegmentsJson(videoId: String, categories: List<String>): String {
        if (videoId.length < 8 || categories.isEmpty()) return "[]"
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
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Lyra-Android/1.0 (+https://github.com/mesflit/lyra)")
            }
            try {
                if (conn.responseCode != 200) {
                    "[]"
                } else {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    parseMatchingSegments(body, videoId)
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            "[]"
        }

        synchronized(cache) {
            cache[cacheKey] = result
        }
        return result
    }

    private fun parseMatchingSegments(body: String, videoId: String): String {
        val out = JSONArray()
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
                    out.put(JSONObject().apply {
                        put("start", start)
                        put("end", end)
                        put("cat", cat)
                    })
                }
            }
            break
        }
        return out.toString()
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
