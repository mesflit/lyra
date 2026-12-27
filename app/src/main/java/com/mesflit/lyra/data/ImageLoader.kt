package com.mesflit.lyra.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Lightweight asynchronous thumbnail, channel logo & album-art loader with bounded LruCache
 * and zero-dependency dominant ambient color extraction for YouTube Ambient Mode & Music Player.
 */
object ImageLoader {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(5)

    private val cache: LruCache<String, Bitmap> = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 10).coerceIn(6 * 1024, 28 * 1024)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
        }
    }

    private val ambientColorCache = LruCache<String, Int>(64)

    fun getCached(url: String): Bitmap? = cache.get(url)

    fun loadInto(imageView: ImageView, url: String) {
        if (url.isBlank()) {
            imageView.tag = null
            imageView.setImageDrawable(null)
            return
        }
        imageView.tag = url
        cache.get(url)?.let {
            imageView.setImageBitmap(it)
            return
        }
        imageView.setImageDrawable(null)
        fetchBitmap(url) { bmp ->
            if (bmp != null && imageView.tag == url) {
                imageView.setImageBitmap(bmp)
            }
        }
    }

    fun loadIntoWithAmbient(imageView: ImageView, url: String, onAmbientColor: (Int) -> Unit) {
        if (url.isBlank()) {
            imageView.tag = null
            imageView.setImageDrawable(null)
            return
        }
        imageView.tag = url
        val cachedBmp = cache.get(url)
        if (cachedBmp != null) {
            imageView.setImageBitmap(cachedBmp)
            val cachedColor = ambientColorCache.get(url) ?: extractDarkAmbientColor(cachedBmp).also {
                ambientColorCache.put(url, it)
            }
            onAmbientColor(cachedColor)
            return
        }
        imageView.setImageDrawable(null)
        executor.execute {
            val bmp = downloadBitmap(url)
            if (bmp != null) {
                cache.put(url, bmp)
                val ambient = extractDarkAmbientColor(bmp)
                ambientColorCache.put(url, ambient)
                mainHandler.post {
                    if (imageView.tag == url) {
                        imageView.setImageBitmap(bmp)
                        onAmbientColor(ambient)
                    }
                }
            }
        }
    }

    fun fetchBitmap(url: String, onResult: (Bitmap?) -> Unit) {
        if (url.isBlank()) {
            mainHandler.post { onResult(null) }
            return
        }
        cache.get(url)?.let {
            mainHandler.post { onResult(it) }
            return
        }
        executor.execute {
            val bmp = downloadBitmap(url)
            if (bmp != null) {
                cache.put(url, bmp)
            }
            mainHandler.post { onResult(bmp) }
        }
    }

    fun downloadBitmapSync(url: String): Bitmap? {
        if (url.isBlank()) return null
        cache.get(url)?.let { return it }
        val bmp = downloadBitmap(url)
        if (bmp != null) cache.put(url, bmp)
        return bmp
    }

    /**
     * Samples a tiny grid from the bitmap and returns a rich, deep dark ambient backdrop color
     * (similar to YouTube Music & YouTube Ambient Mode).
     */
    fun extractDarkAmbientColor(bmp: Bitmap): Int {
        return try {
            val w = bmp.width.coerceAtLeast(1)
            val h = bmp.height.coerceAtLeast(1)
            val stepX = (w / 10).coerceAtLeast(1)
            val stepY = (h / 10).coerceAtLeast(1)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            var y = stepY / 2
            while (y < h) {
                var x = stepX / 2
                while (x < w) {
                    val px = bmp.getPixel(x, y)
                    val r = Color.red(px)
                    val g = Color.green(px)
                    val b = Color.blue(px)
                    // Favor saturated/midtone pixels over pure black/white extremes
                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    val weight = if (maxC - minC > 24 && maxC > 30 && minC < 225) 3L else 1L
                    rSum += r * weight
                    gSum += g * weight
                    bSum += b * weight
                    count += weight
                    x += stepX
                }
                y += stepY
            }
            if (count == 0L) return Color.parseColor("#1A131C")
            val avgR = (rSum / count).toInt()
            val avgG = (gSum / count).toInt()
            val avgB = (bSum / count).toInt()
            // Deepen to moody AMOLED-friendly dark ambient tint (approx 24% brightness blended over #0B0A0E)
            val r = (11 + (avgR * 0.24f).toInt()).coerceIn(14, 76)
            val g = (10 + (avgG * 0.24f).toInt()).coerceIn(12, 70)
            val b = (14 + (avgB * 0.24f).toInt()).coerceIn(16, 82)
            Color.rgb(r, g, b)
        } catch (_: Throwable) {
            Color.parseColor("#1A131C")
        }
    }

    private fun downloadBitmap(url: String): Bitmap? {
        return try {
            val fixedUrl = if (url.startsWith("//")) "https:$url" else url
            val conn = (URL(fixedUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                )
            }
            if (conn.responseCode == 200) {
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } else {
                conn.errorStream?.close()
                null
            }
        } catch (_: Throwable) {
            null
        }
    }
}
