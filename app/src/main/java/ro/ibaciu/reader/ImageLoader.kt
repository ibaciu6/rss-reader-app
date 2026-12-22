package ro.ibaciu.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.LevelListDrawable
import android.os.Handler
import android.os.Looper
import android.text.Html
import android.util.LruCache
import android.widget.ImageView
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Pure URL handling for feed images (unit-testable). */
object ImageUrlPolicy {
    fun resolve(src: String?, base: String): String? {
        val s = src?.trim().orEmpty()
        if (s.isEmpty() || s.startsWith("data:", true)) return null
        return try {
            when {
                s.startsWith("//") -> "https:$s"
                s.startsWith("http://", true) || s.startsWith("https://", true) -> s
                base.isNotBlank() -> URL(URL(base), s).toString()
                else -> null
            }
        } catch (e: Exception) { null }
    }
}

/** Async feed-image loading. Html.fromHtml without an ImageGetter
 *  renders no images at all — that was the Fire TV bug. */
object ImageLoader {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val main = Handler(Looper.getMainLooper())

    /** Offline controls: memory-cache cap + clear (Options). */
    fun setCacheCapMb(mb: Int) { cache.resize(mb.coerceIn(4, 256) * 1024 * 1024) }
    fun clearCache() { cache.evictAll() }
    fun cacheSizeMb(): Int = cache.size() / (1024 * 1024)
    fun prefetch(src: String?, base: String) {
        val url = ImageUrlPolicy.resolve(src, base) ?: return
        if (cache.get(url) == null) fetch(url) { }
    }

    fun fetch(url: String, onDone: (Bitmap?) -> Unit) {
        cache.get(url)?.let { onDone(it); return }
        thread {
            val bmp = try { download(url) } catch (e: Exception) { null }
            if (bmp != null) cache.put(url, bmp)
            main.post { onDone(bmp) }
        }
    }

    private fun download(url: String): Bitmap? {
        var current = url
        repeat(4) {
            val c = URL(current).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000; c.readTimeout = 12000
            c.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 11; AFT) AppleWebKit/537.36 RSSReader/0.3")
            c.setRequestProperty("Accept", "image/*")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: return null
                current = URL(URL(current), loc).toString(); c.disconnect(); return@repeat
            }
            if (code !in 200..299) { c.disconnect(); return null }
            val bytes = c.inputStream.use { it.readBytes() }
            c.disconnect()
            if (bytes.size > 12 * 1024 * 1024) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 1280) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample })
        }
        return null
    }

    /** ImageGetter for article HTML: placeholder now, bitmap swapped
     *  in when downloaded, scaled to the article column width. */
    fun getter(tv: TextView, base: String, maxWidthPx: Int): Html.ImageGetter =
        Html.ImageGetter { src ->
            val level = LevelListDrawable()
            val placeholder = ColorDrawable(C.surface)
            placeholder.setBounds(0, 0, maxWidthPx, maxWidthPx * 9 / 16)
            level.addLevel(0, 0, placeholder)
            level.setBounds(0, 0, maxWidthPx, maxWidthPx * 9 / 16)
            val url = ImageUrlPolicy.resolve(src, base) ?: return@ImageGetter level
            fetch(url) { bmp ->
                if (bmp == null) {
                    // Collapse the placeholder: a failed body image
                    // must not leave a large empty block.
                    placeholder.setBounds(0, 0, 1, 1)
                    level.setBounds(0, 0, 1, 1)
                    tv.invalidate(); tv.requestLayout()
                    val t0 = tv.text; tv.text = t0
                    return@fetch
                }
                val w = minOf(maxWidthPx, bmp.width).coerceAtLeast(1)
                val h = (bmp.height.toLong() * w / bmp.width).toInt().coerceAtLeast(1)
                val d = BitmapDrawable(tv.resources, bmp)
                d.setBounds(0, 0, w, h)
                level.addLevel(1, 1, d); level.setLevel(1)
                level.setBounds(0, 0, w, h)
                tv.invalidate(); tv.requestLayout()
                val t = tv.text; tv.text = t  // force span re-measure
            }
            level
        }

    fun into(iv: ImageView, src: String?, base: String) {
        val url = ImageUrlPolicy.resolve(src, base) ?: run { iv.visibility = android.view.View.GONE; return }
        iv.tag = url  // recycle guard: stale loads must not paint a reused cell
        fetch(url) { bmp ->
            if (iv.tag != url) return@fetch
            if (bmp == null) iv.visibility = android.view.View.GONE
            else { iv.setImageBitmap(bmp); iv.visibility = android.view.View.VISIBLE }
        }
    }
}
