package com.mesflit.lyra.engine

import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Queries the public Return YouTube Dislike API via HttpsURLConnection with an in-memory LRU cache.
 */
object DislikeClient {

    private const val MAX_CACHE_ENTRIES = 128
    private const val TIMEOUT_MS = 5000

    private val cache = object : LinkedHashMap<String, String>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun fetchDislikeLabel(videoId: String): String? {
        if (videoId.length < 8) return null
        synchronized(cache) {
            cache[videoId]?.let { return it.ifEmpty { null } }
        }

        val label = try {
            val encodedId = URLEncoder.encode(videoId, "UTF-8")
            val endpoint = "https://returnyoutubedislikeapi.com/votes?videoId=$encodedId"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Lyra-Android/1.0 (+https://github.com/mesflit/lyra)")
            }
            try {
                if (conn.responseCode != 200) {
                    null
                } else {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val dislikes = JSONObject(body).optLong("dislikes", -1L)
                    if (dislikes >= 0L) formatCompact(dislikes) else null
                }
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }

        synchronized(cache) {
            cache[videoId] = label.orEmpty()
        }
        return label
    }

    fun formatCompact(count: Long): String {
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
            count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0).replace(".0K", "K")
            else -> count.toString()
        }
    }
}
