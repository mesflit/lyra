package com.mesflit.lyra.data

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.zip.GZIPInputStream

/**
 * Zero-dependency HTTPS client built on HttpURLConnection.
 * Sends ZERO browser cookies by default (100% cookie-blocked unless explicit auth headers are passed)
 * and supports gzip decompression with strict connect/read timeouts.
 */
object HttpClient {

    data class HttpResponse(
        val code: Int,
        val body: String
    )

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10_000
    ): HttpResponse {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Connection", "keep-alive")
            for ((k, v) in headers) setRequestProperty(k, v)
        }
        return readResponse(conn)
    }

    /**
     * Fast 2-byte GET Range probe to verify googlevideo stream playability (avoids HEAD 403 false-negatives).
     */
    fun probeGetRange(
        url: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 5_000
    ): Int {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                useCaches = false
                setRequestProperty("Range", "bytes=0-1")
                setRequestProperty("Connection", "keep-alive")
                for ((k, v) in headers) setRequestProperty(k, v)
            }
            val code = conn.responseCode
            try {
                (if (code in 200..299) conn.inputStream else conn.errorStream)?.close()
            } catch (_: Throwable) {
            }
            code
        } catch (_: Throwable) {
            -1
        } finally {
            try {
                conn?.disconnect()
            } catch (_: Throwable) {
            }
        }
    }

    fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10_000
    ): HttpResponse {
        val payload = jsonBody.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Connection", "keep-alive")
            for ((k, v) in headers) setRequestProperty(k, v)
            setFixedLengthStreamingMode(payload.size)
        }
        conn.outputStream.use { it.write(payload) }
        return readResponse(conn)
    }

    fun postForm(
        url: String,
        formBody: String,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Int = 10_000
    ): HttpResponse {
        val payload = formBody.toByteArray(StandardCharsets.UTF_8)
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = true
            useCaches = false
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Connection", "keep-alive")
            for ((k, v) in headers) setRequestProperty(k, v)
            setFixedLengthStreamingMode(payload.size)
        }
        conn.outputStream.use { it.write(payload) }
        return readResponse(conn)
    }

    private fun readResponse(conn: HttpURLConnection): HttpResponse {
        return try {
            val code = conn.responseCode
            val rawStream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = if (rawStream != null) {
                val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                    GZIPInputStream(rawStream)
                } else {
                    rawStream
                }
                BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            HttpResponse(code, text)
        } catch (t: Throwable) {
            try {
                conn.disconnect()
            } catch (_: Throwable) {
            }
            throw t
        }
    }
}
