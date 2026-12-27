package com.mesflit.lyra.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Lightweight asynchronous thumbnail & album-art loader with bounded in-memory LruCache.
 * Zero third-party image libraries (no Glide/Coil/Picasso bloat).
 */
object ImageLoader {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(4)

    private val cache: LruCache<String, Bitmap> = run {
        val maxKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
        val cacheKb = (maxKb / 10).coerceIn(4 * 1024, 24 * 1024)
        object : LruCache<String, Bitmap>(cacheKb) {
            override fun sizeOf(key: String, bitmap: Bitmap): Int = bitmap.byteCount / 1024
        }
    }

    fun getCached(url: String): Bitmap? = cache.get(url)

    fun loadInto(imageView: ImageView, url: String) {
        if (url.isBlank()) {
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

    private fun downloadBitmap(url: String): Bitmap? {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                instanceFollowRedirects = true
            }
            try {
                if (conn.responseCode == 200) {
                    BitmapFactory.decodeStream(conn.inputStream)
                } else null
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
    }
}
