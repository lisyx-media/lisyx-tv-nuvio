package com.nuvio.tv.core.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.LruCache
import coil3.BitmapImage
import coil3.asImage
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.net.HttpURLConnection
import java.net.URL

/**
 * Title logos are drawn on dark backdrops. Some TMDB logos are black, which leaves them
 * invisible, so prefer another variant and, as a last resort, draw a black logo in white.
 */
object DarkLogos {

    /** True when the visible pixels are mostly dark and colourless; coloured logos are kept. */
    fun isDark(source: Bitmap): Boolean {
        val bitmap = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) ?: return false
            else source
        val step = maxOf(1, minOf(bitmap.width, bitmap.height) / 24)
        var luminance = 0.0
        var saturation = 0.0
        var visible = 0
        var transparent = 0
        val hsv = FloatArray(3)
        var x = 0
        while (x < bitmap.width) {
            var y = 0
            while (y < bitmap.height) {
                val pixel = bitmap.getPixel(x, y)
                if ((pixel ushr 24) and 0xFF > 50) {
                    val r = ((pixel ushr 16) and 0xFF) / 255.0
                    val g = ((pixel ushr 8) and 0xFF) / 255.0
                    val b = (pixel and 0xFF) / 255.0
                    luminance += 0.2126 * r + 0.7152 * g + 0.0722 * b
                    android.graphics.Color.colorToHSV(pixel, hsv)
                    saturation += hsv[1]
                    visible++
                } else {
                    transparent++
                }
                y += step
            }
            x += step
        }
        if (bitmap !== source) bitmap.recycle()
        // A logo has a transparent background; an opaque picture is never repainted.
        if (visible == 0 || transparent < (visible + transparent) / 8) return false
        return luminance / visible < 0.3 && saturation / visible < 0.2
    }

    /** The same shapes, painted white, with transparency preserved. */
    fun whitened(source: Bitmap): Bitmap {
        val software = if (source.config == Bitmap.Config.HARDWARE) source.copy(Bitmap.Config.ARGB_8888, false) else source
        val result = Bitmap.createBitmap(software.width, software.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(android.graphics.Color.WHITE, PorterDuff.Mode.SRC_IN)
        }
        Canvas(result).drawBitmap(software, 0f, 0f, paint)
        if (software !== source) software.recycle()
        return result
    }

    /** Downloads a small copy of a logo and tells whether it would vanish on a dark screen. */
    fun isDarkAt(url: String): Boolean? = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 3_000
        connection.readTimeout = 4_000
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) null
            else connection.inputStream.use { BitmapFactory.decodeStream(it) }?.let { bitmap ->
                isDark(bitmap).also { bitmap.recycle() }
            }
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    fun isLogoUrl(url: String): Boolean {
        val path = url.substringBefore('?').lowercase()
        return (path.contains("image.tmdb.org/") && (path.endsWith(".png") || path.endsWith(".svg"))) ||
            path.contains("/logo/") || path.contains("/logos/")
    }
}

/** Repaints black title logos in white wherever the app shows them. */
class DarkLogoInterceptor : Interceptor {
    // Keyed by URL and size. A null value records a logo that needs no change.
    private val repainted = object : LruCache<String, Any>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Any) = (value as? Bitmap)?.allocationByteCount ?: 64
    }

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val result = chain.proceed()
        if (result !is SuccessResult) return result
        val url = chain.request.data as? String ?: return result
        if (!DarkLogos.isLogoUrl(url)) return result
        val bitmap = (result.image as? BitmapImage)?.bitmap ?: return result
        val key = "$url@${bitmap.width}x${bitmap.height}"
        val known = repainted.get(key)
        val white = when {
            known is Bitmap -> known
            known != null -> return result
            DarkLogos.isDark(bitmap) -> DarkLogos.whitened(bitmap).also { repainted.put(key, it) }
            else -> { repainted.put(key, Unit); return result }
        }
        return result.copy(image = white.asImage())
    }
}
