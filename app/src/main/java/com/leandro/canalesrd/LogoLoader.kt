package com.leandro.canalesrd

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Cargador de logos mínimo, con caché en memoria. */
class LogoLoader {
    private val cache = ConcurrentHashMap<String, Bitmap>()
    private val executor = Executors.newFixedThreadPool(2)

    fun load(url: String, target: ImageView) {
        target.tag = url
        target.setImageDrawable(null)
        if (url.isBlank()) return
        cache[url]?.let { target.setImageBitmap(it); return }
        executor.execute {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) }
                conn.disconnect()
                if (bmp != null) {
                    cache[url] = bmp
                    target.post { if (target.tag == url) target.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {
                // Sin logo: el banner muestra igualmente número y nombre.
            }
        }
    }
}
