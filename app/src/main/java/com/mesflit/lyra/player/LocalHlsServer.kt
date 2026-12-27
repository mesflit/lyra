package com.mesflit.lyra.player

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Tiny zero-dependency localhost (127.0.0.1) HTTP server that serves synthesized single-resolution
 * HLS master playlists (.m3u8) with concurrent client handling and proper GET + HEAD support so
 * Android MediaPlayer / NuPlayer plays exact selected quality (1080p/720p/480p/360p/240p/144p).
 */
object LocalHlsServer {

    private val playlists = ConcurrentHashMap<String, String>()
    private val seq = AtomicLong(0L)
    private val acceptExecutor = Executors.newSingleThreadExecutor()
    private val clientExecutor = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    @Synchronized
    private fun ensureStarted(): Int {
        if (serverSocket != null && port > 0 && serverSocket?.isClosed == false) {
            return port
        }
        return try {
            val ss = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            port = ss.localPort
            acceptExecutor.execute { acceptLoop(ss) }
            port
        } catch (_: Throwable) {
            0
        }
    }

    fun hostPlaylist(m3u8Content: String): String? {
        val p = ensureStarted()
        if (p <= 0) return null
        if (playlists.size > 24) playlists.clear()
        val id = "v${seq.incrementAndGet()}.m3u8"
        playlists[id] = m3u8Content
        return "http://127.0.0.1:$p/$id"
    }

    private fun acceptLoop(ss: ServerSocket) {
        while (!ss.isClosed) {
            try {
                val client = ss.accept()
                clientExecutor.execute { handleClient(client) }
            } catch (_: Throwable) {
                if (ss.isClosed) break
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 4000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
            val reqLine = reader.readLine() ?: ""
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }
            val parts = reqLine.split(" ")
            val method = parts.getOrNull(0).orEmpty().uppercase()
            val path = parts.getOrNull(1)?.removePrefix("/")?.substringBefore("?").orEmpty()
            val body = playlists[path]
            val out = socket.getOutputStream()
            if (body != null) {
                val bytes = body.toByteArray(StandardCharsets.UTF_8)
                val header = "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: application/vnd.apple.mpegurl; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Accept-Ranges: none\r\n" +
                    "Cache-Control: no-store\r\n" +
                    "Connection: close\r\n\r\n"
                out.write(header.toByteArray(StandardCharsets.US_ASCII))
                if (method != "HEAD") {
                    out.write(bytes)
                }
            } else {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
            }
            out.flush()
        } catch (_: Throwable) {
        } finally {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }
}
