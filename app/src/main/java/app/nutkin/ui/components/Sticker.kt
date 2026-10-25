package app.nutkin.ui.components

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.text.TextPaint
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.ui.theme.NK
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Autocollants : l'emoji détouré d'un liseré blanc et posé avec une ombre douce, comme un sticker collé.
 * Le même rendu sert aux tuiles (bibliothèque, puces, outils) et aux épingles de la carte (images du style MapLibre).
 */
object StickerRenderer {
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /**
     * [sizePx] : côté du carré final. L'emoji occupe ~66 % ; le reste accueille le liseré et l'ombre.
     * [outline] : épaisseur relative du liseré blanc (0 = pas de liseré).
     */
    fun render(emoji: String, sizePx: Int, outline: Float = 0.055f, shadow: Boolean = true): Bitmap {
        val px = sizePx.coerceIn(8, 512)
        val key = "$emoji|$px|$outline|$shadow"
        cache.get(key)?.let { return it }
        val glyph = glyph(emoji, (px * 0.62f).roundToInt().coerceAtLeast(6))
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val left = (px - glyph.width) / 2f
        val top = (px - glyph.height) / 2f - px * 0.02f
        val o = px * outline
        if (shadow) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                colorFilter = PorterDuffColorFilter(0x55000000, PorterDuff.Mode.SRC_IN)
                maskFilter = BlurMaskFilter((px * 0.045f).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            c.drawBitmap(glyph, left, top + px * 0.05f, p)
        }
        if (o > 0f) {
            // liseré : la silhouette en blanc, décalée tout autour (16 directions = contour régulier)
            val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFFFFFFFF.toInt(), PorterDuff.Mode.SRC_IN) }
            for (i in 0 until 16) {
                val a = Math.PI * 2 * i / 16
                c.drawBitmap(glyph, left + (cos(a) * o).toFloat(), top + (sin(a) * o).toFloat(), white)
            }
        }
        c.drawBitmap(glyph, left, top, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        cache.put(key, out)
        return out
    }

    private fun glyph(emoji: String, textPx: Int): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx.toFloat(); color = 0xFF000000.toInt() }
        val fm = paint.fontMetrics
        val w = paint.measureText(emoji).coerceAtLeast(1f)
        val h = (fm.descent - fm.ascent).coerceAtLeast(1f)
        val side = maxOf(w, h).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawText(emoji, (side - w) / 2f, (side - h) / 2f - fm.ascent, paint)
        return bmp
    }
}

/** L'emoji en autocollant, sans fond. */
@Composable
fun Sticker(emoji: String, size: Dp, modifier: Modifier = Modifier, outline: Boolean = true) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bmp = remember(emoji, px, outline) { StickerRenderer.render(emoji, px, if (outline) 0.055f else 0f).asImageBitmap() }
    Image(bmp, null, modifier.size(size).clearAndSetSemantics { })
}

/**
 * Tuile d'autocollant : carré arrondi (ou rond) au fond légèrement bombé, l'emoji en sticker par-dessus.
 * [tone] : couleur du fond (par défaut la surface du thème) ; un léger dégradé donne le relief.
 */
@Composable
fun StickerTile(
    emoji: String,
    size: Dp = 60.dp,
    modifier: Modifier = Modifier,
    tone: Color = NK.surface,
    round: Boolean = false,
    stickerScale: Float = 0.78f,
) {
    val shape: Shape = if (round) CircleShape else RoundedCornerShape(size * 0.28f)
    val light = NK.light
    val top = if (light) Color.White.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.07f)
    Box(
        modifier.size(size).clip(shape).background(tone)
            .background(Brush.verticalGradient(listOf(top, Color.Transparent)))
            .border(1.dp, if (light) NK.line else Color.White.copy(alpha = 0.05f), shape),
        contentAlignment = Alignment.Center,
    ) { Sticker(emoji, size * stickerScale) }
}
