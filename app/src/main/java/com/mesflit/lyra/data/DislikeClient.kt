package com.mesflit.lyra.data

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

/**
 * Queries Return YouTube Dislike API via native HttpClient with in-memory LRU cache.
 */
object DislikeClient {

    data class VoteCounts(
        val likes: String,
        val dislikes: String
    )

    private const val MAX_CACHE_ENTRIES = 128

    private val cache = object : LinkedHashMap<String, VoteCounts?>(MAX_CACHE_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, VoteCounts?>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun fetchVotes(videoId: String): VoteCounts? {
        if (videoId.length < 8) return null
        synchronized(cache) {
            if (cache.containsKey(videoId)) return cache[videoId]
        }

        val votes = try {
            val encodedId = URLEncoder.encode(videoId, "UTF-8")
            val endpoint = "https://returnyoutubedislikeapi.com/votes?videoId=$encodedId"
            val resp = HttpClient.get(
                url = endpoint,
                headers = mapOf("User-Agent" to "Lyra-Android/2.0 (+https://github.com/mesflit/lyra)"),
                timeoutMs = 5000
            )
            if (resp.code == 200) {
                val obj = JSONObject(resp.body)
                val likes = obj.optLong("likes", -1L)
                val dislikes = obj.optLong("dislikes", -1L)
                if (dislikes >= 0L) {
                    VoteCounts(
                        likes = if (likes >= 0L) formatCompact(likes) else "",
                        dislikes = formatCompact(dislikes)
                    )
                } else null
            } else null
        } catch (_: Throwable) {
            null
        }

        synchronized(cache) {
            cache[videoId] = votes
        }
        return votes
    }

    fun formatCompact(count: Long): String {
        return when {
            count >= 1_000_000L -> String.format(Locale.US, "%.1fM", count / 1_000_000.0).replace(".0M", "M")
            count >= 1_000L -> String.format(Locale.US, "%.1fK", count / 1_000.0).replace(".0K", "K")
            else -> count.toString()
        }
    }
}
