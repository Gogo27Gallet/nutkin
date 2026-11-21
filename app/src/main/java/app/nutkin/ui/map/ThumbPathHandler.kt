package app.nutkin.ui.map

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.webkit.WebResourceResponse
import androidx.webkit.WebViewAssetLoader
import app.nutkin.data.SaveEntity
import app.nutkin.ui.Examples
import app.nutkin.ui.container
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Sert à la carte la vignette de chaque trouvaille, réduite (carré de [SIZE] px), à l'adresse
 * `https://appassets.androidplatform.net/thumbs/<id de la trouvaille>` : même origine que la page, donc l'image peut
 * devenir une épingle photo. Photo d'exemple embarquée, copie locale, sinon l'adresse d'origine (téléchargée une fois).
 * Appelé hors du fil principal (requêtes de la WebView) ; mémoire bornée par un cache LRU.
 */
internal class ThumbPathHandler(private val app: Context) : WebViewAssetLoader.PathHandler {
    private val cache = object : LruCache<Long, ByteArray>(4 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: ByteArray) = value.size
    }
    /** Sans vignette (encore) : on ne retente qu'au bout d'une minute, l'aperçu peut arriver entre-temps. */
    private val missing = java.util.concurrent.ConcurrentHashMap<Long, Long>()
    private val http by lazy { OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build() }

    override fun handle(path: String): WebResourceResponse? {
        // jamais null : sinon la WebView irait chercher cette adresse sur le réseau ; pas de vignette = 404, épingle emoji
        val id = path.substringBefore('.').substringBefore('?').toLongOrNull() ?: return notFound()
        if ((missing[id] ?: 0L) > System.currentTimeMillis() - 60_000) return notFound()
        val bytes = cache.get(id) ?: runCatching { load(id) }.getOrNull()?.also { cache.put(id, it) }
        if (bytes == null) { missing[id] = System.currentTimeMillis(); return notFound() }
        return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(bytes)).apply {
            responseHeaders = mapOf("Cache-Control" to "max-age=86400")
        }
    }

    /** Pour la carte native : la vignette carrée décodée (null = pas de photo, épingle emoji). Hors du fil principal. */
    fun bitmap(id: Long): Bitmap? {
        if ((missing[id] ?: 0L) > System.currentTimeMillis() - 60_000) return null
        val bytes = cache.get(id) ?: runCatching { load(id) }.getOrNull()?.also { cache.put(id, it) }
        if (bytes == null) { missing[id] = System.currentTimeMillis(); return null }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun notFound() = WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /** Mémoire basse : les vignettes en mémoire sont rendues (elles se rechargent à la demande). */
    fun trim() { cache.evictAll(); missing.clear() }

    /** Oubli d'une vignette (trouvaille modifiée, aperçu arrivé entre-temps). */
    fun forget(id: Long) { cache.remove(id); missing.remove(id) }

    private fun load(id: Long): ByteArray? {
        val save: SaveEntity = runBlocking { app.container.repository.get(id) } ?: return null
        val bmp = Examples.photoRes(save)?.let { decodeResource(it) }
            ?: save.thumbnailPath?.let(::File)?.takeIf { it.exists() }?.let { decodeFile(it) }
            ?: save.thumbnailUrl?.takeIf { it.startsWith("http") }?.let { download(it) }
            ?: return null
        val square = centerSquare(bmp, SIZE)
        if (square !== bmp) bmp.recycle()
        return ByteArrayOutputStream().use { out -> square.compress(Bitmap.CompressFormat.JPEG, 84, out); square.recycle(); out.toByteArray() }
    }

    private fun decodeResource(res: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(app.resources, res, bounds)
        return BitmapFactory.decodeResource(app.resources, res, BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) })
    }

    private fun decodeFile(f: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) })
    }

    private fun download(url: String): Bitmap? = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) return null
        val bytes = r.body?.bytes() ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample(bounds.outWidth, bounds.outHeight) })
    }

    companion object {
        const val SIZE = 128
        const val PREFIX = "https://appassets.androidplatform.net/thumbs/"

        /** Décodage réduit : jamais plus de 2× la taille finale en mémoire. */
        fun sample(w: Int, h: Int): Int {
            var s = 1
            while (w / (s * 2) >= SIZE * 2 && h / (s * 2) >= SIZE * 2) s *= 2
            return s
        }

        fun centerSquare(src: Bitmap, size: Int): Bitmap {
            val side = minOf(src.width, src.height)
            val x = (src.width - side) / 2
            val y = (src.height - side) / 3 // un peu au-dessus du centre : visages, plats, monuments
            val crop = Bitmap.createBitmap(src, x, y, side, side)
            return if (side == size) crop else Bitmap.createScaledBitmap(crop, size, size, true).also { if (it !== crop && crop !== src) crop.recycle() }
        }
    }
}
