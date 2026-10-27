package app.nutkin.ui.components

import app.nutkin.core.tr
import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.flow.first
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import app.nutkin.core.GlobeMath
import app.nutkin.ui.theme.NK
import java.io.DataInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Points de terre du globe, lus une fois depuis assets/land_dots.bin (7 498 points). */
object LandData {
    @Volatile private var cached: FloatArray? = null

    /** lat, lon (radians) à la suite, par paires. */
    fun load(context: Context): FloatArray = cached ?: synchronized(this) {
        cached ?: runCatching {
            DataInputStream(context.assets.open("land_dots.bin").buffered()).use { s ->
                val n = s.readInt()
                FloatArray(n * 2).also { a ->
                    for (i in 0 until n) {
                        a[i * 2] = (s.readShort() / 180.0 * PI / 180.0).toFloat()
                        a[i * 2 + 1] = (s.readShort() / 180.0 * PI / 180.0).toFloat()
                    }
                }
            }
        }.getOrDefault(FloatArray(0)).also { cached = it }
    }
}

data class GlobePin(val id: Long, val lat: Double, val lon: Double, val emoji: String)

/** Ce que le globe doit viser : un point (en degrés, comme [GlobePin]), et une clé qui change à chaque demande. */
data class GlobeFocus(val lat: Double, val lon: Double, val key: Long = System.nanoTime())

/** Au-delà, les épingles se chevauchent et coûtent cher à dessiner : on garde les plus récentes (et la choisie). */
const val GLOBE_MAX_PINS = 250

/**
 * Projection des points de terre, sans allocation : deux tampons réutilisés d'une image à l'autre
 * (points clairs au centre, plus ternes vers le bord), remplis en x, y à la suite pour drawRawPoints.
 */
internal class LandProjector(land: FloatArray) {
    val n = land.size / 2
    private val sinLat = FloatArray(n) { sin(land[it * 2]) }
    private val cosLat = FloatArray(n) { cos(land[it * 2]) }
    private val sinLon = FloatArray(n) { sin(land[it * 2 + 1]) }
    private val cosLon = FloatArray(n) { cos(land[it * 2 + 1]) }
    val bright = FloatArray(n * 2)
    val dim = FloatArray(n * 2)
    var brightCount = 0; private set
    var dimCount = 0; private set

    fun project(lat0: Float, lon0: Float, cx: Float, cy: Float, r: Float) {
        val sl0 = sin(lat0); val cl0 = cos(lat0)
        val sLo0 = sin(lon0); val cLo0 = cos(lon0)
        var b = 0; var d = 0
        for (i in 0 until n) {
            val cosD = cosLon[i] * cLo0 + sinLon[i] * sLo0         // cos(Δλ)
            val z = sl0 * sinLat[i] + cl0 * cosLat[i] * cosD
            if (z <= 0f) continue
            val sinD = sinLon[i] * cLo0 - cosLon[i] * sLo0         // sin(Δλ)
            val x = cx + cosLat[i] * sinD * r
            val y = cy - (cl0 * sinLat[i] - sl0 * cosLat[i] * cosD) * r
            if (z > 0.38f) { bright[b++] = x; bright[b++] = y } else { dim[d++] = x; dim[d++] = y }
        }
        brightCount = b; dimCount = d
    }
}

/**
 * Un globe qu'on fait tourner du doigt (inertie), qu'on pince pour zoomer, et dont les épingles se touchent.
 * Tout est dessiné au Canvas : pas de clé de carte, pas de réseau, ça marche hors ligne.
 *
 * Coût maîtrisé : les ~7 500 points sont projetés dans des tampons réutilisés et dessinés en deux appels
 * (drawRawPoints) ; les emojis des épingles sont mesurés une fois ; la boucle d'images s'arrête dès que rien ne bouge
 * ou que [paused] est vrai (page qui s'en va pendant une transition, écran caché).
 */
@Composable
fun Globe(
    pins: List<GlobePin>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit,
    modifier: Modifier = Modifier,
    focus: GlobeFocus? = null,
    autoRotate: Boolean = true,
    interactive: Boolean = true,
    startLat: Double = 0.45,
    startLon: Double = 0.1,
    paused: Boolean = false,
) {
    val context = LocalContext.current
    val land = remember { LandData.load(context) }
    val projector = remember(land) { LandProjector(land) }

    var lat0 by remember { mutableFloatStateOf(startLat.toFloat()) }
    var lon0 by remember { mutableFloatStateOf(startLon.toFloat()) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var velocity by remember { mutableFloatStateOf(0f) }     // rad/s, rotation en longitude
    var touching by remember { mutableStateOf(false) }
    var animating by remember { mutableStateOf(false) }
    var sizePx by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val slop = LocalViewConfiguration.current.touchSlop
    val autoRotate = autoRotate && !LocalReducedMotion.current
    val shown = remember(pins, selectedId) {
        if (pins.size <= GLOBE_MAX_PINS) pins
        else (pins.take(GLOBE_MAX_PINS) + pins.filter { it.id == selectedId }).distinctBy { it.id }
    }
    val currentPins by rememberUpdatedState(shown)
    val currentSelected by rememberUpdatedState(selectedId)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentAuto by rememberUpdatedState(autoRotate)
    // emojis mesurés une seule fois (à taille fixe), puis mis à l'échelle au dessin
    val localDensity = androidx.compose.ui.platform.LocalDensity.current
    val emojiLayouts = remember(shown.map { it.emoji }.distinct(), localDensity) {
        shown.map { it.emoji }.distinct().associateWith { e -> measurer.measure(e, TextStyle(fontSize = 16.sp)) }
    }
    val dimPaint = remember { Paint().apply { strokeCap = StrokeCap.Round } }
    val brightPaint = remember { Paint().apply { strokeCap = StrokeCap.Round } }
    val pinPath = remember { Path() }

    // Inertie et rotation lente quand personne ne touche. Pas d'image demandée quand rien ne bouge.
    LaunchedEffect(paused) {
        if (paused) return@LaunchedEffect
        var last = 0L
        while (true) {
            val needed = !touching && !animating && (abs(velocity) > 0.03f || (currentAuto && currentSelected == null))
            if (!needed) {
                last = 0L
                snapshotFlow { !touching && !animating && (abs(velocity) > 0.03f || (currentAuto && currentSelected == null)) }.first { it }
            }
            withFrameNanos { t ->
                val dt = if (last == 0L) 0f else ((t - last) / 1e9f).coerceAtMost(0.05f)
                last = t
                if (!touching && !animating) {
                    if (abs(velocity) > 0.03f) { lon0 += velocity * dt; velocity *= exp(-2.6f * dt) }
                    else if (currentAuto && currentSelected == null) lon0 += 0.11f * dt
                }
            }
        }
    }

    // Viser un point : on tourne vers lui et on zoome un peu. Annulé (et relâché) si la page s'en va.
    LaunchedEffect(focus?.key, paused) {
        val f = focus ?: return@LaunchedEffect
        if (paused) return@LaunchedEffect
        animating = true
        try {
            val fromLon = lon0; val fromLat = lat0; val fromZoom = zoom
            val fLat = Math.toRadians(f.lat); val fLon = Math.toRadians(f.lon)
            val dLon = (((fLon - fromLon) % (2 * PI) + 3 * PI) % (2 * PI) - PI).toFloat()
            velocity = 0f
            animate(0f, 1f, animationSpec = tween(900, easing = FastOutSlowInEasing)) { v, _ ->
                lon0 = fromLon + dLon * v
                lat0 = fromLat + ((fLat.toFloat().coerceIn(-1.2f, 1.2f)) - fromLat) * v
                zoom = fromZoom + (1.5f - fromZoom) * v
            }
        } finally {
            animating = false
        }
    }

    fun radius(): Float = min(sizePx.width, sizePx.height) / 2f * 0.9f * zoom

    Canvas(
        modifier
            .fillMaxSize()
            .onSizeChanged { sizePx = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }
            .semantics { contentDescription = tr("Globe avec tes lieux. Glisse pour le faire tourner.", "Globe with your places. Drag to spin it.") }
            .pointerInput(interactive) {
                if (!interactive) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    touching = true
                    velocity = 0f
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var moved = 0f
                    val start = down.position
                    try {
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Main)
                            val pan = ev.calculatePan()
                            val z = ev.calculateZoom()
                            ev.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                            moved += hypot(pan.x, pan.y)
                            val r = radius().coerceAtLeast(1f)
                            if (moved > slop || ev.changes.size > 1) {
                                lon0 -= pan.x / r
                                lat0 = (lat0 + pan.y / r).coerceIn(-1.25f, 1.25f)
                                zoom = (zoom * z).coerceIn(0.85f, 2.6f)
                                ev.changes.forEach { if (it.positionChange() != Offset.Zero) it.consume() }
                            }
                        } while (ev.changes.any { it.pressed })
                    } finally {
                        // geste annulé (page qui s'en va, défilement parent) : le globe ne reste jamais « touché »
                        touching = false
                    }
                    if (moved <= slop) {
                        // un tap : l'épingle la plus proche, sinon on désélectionne
                        val r = radius(); val cx = sizePx.width / 2f; val cy = sizePx.height / 2f
                        val hit = currentPins.mapNotNull { p ->
                            val q = GlobeMath.project(Math.toRadians(p.lat), Math.toRadians(p.lon), lat0.toDouble(), lon0.toDouble())
                            if (q.z <= 0.05f) null else p to hypot(cx + q.x * r - start.x, cy - q.y * r - 20f - start.y)
                        }.minByOrNull { it.second }
                        currentOnSelect(hit?.takeIf { it.second < 56f * 2 }?.first?.id)
                    } else {
                        val v = tracker.calculateVelocity()
                        velocity = (-v.x / radius().coerceAtLeast(1f)).coerceIn(-6f, 6f)
                    }
                }
            },
    ) {
        val r = min(size.width, size.height) / 2f * 0.9f * zoom
        val c = Offset(size.width / 2f, size.height / 2f)
        val la0 = lat0.toDouble(); val lo0 = lon0.toDouble()

        // océan + liseré
        drawCircle(NK.surface, r, c)
        drawCircle(NK.line.copy(alpha = 0.9f), r, c, style = Stroke(1.2f))
        drawCircle(NK.accent.copy(alpha = 0.07f), r * 1.035f, c)

        // terres : deux appels de dessin pour ~7 500 points, sans allocation
        projector.project(lat0, lon0, c.x, c.y, r)
        val dot = (r * 0.0125f).coerceAtLeast(2f)
        dimPaint.color = NK.faint.copy(alpha = 0.55f); dimPaint.strokeWidth = dot * 0.85f
        brightPaint.color = NK.ink.copy(alpha = 0.78f); brightPaint.strokeWidth = dot
        drawIntoCanvas { cv ->
            cv.nativeCanvas.drawPoints(projector.dim, 0, projector.dimCount, dimPaint.asFrameworkPaint())
            cv.nativeCanvas.drawPoints(projector.bright, 0, projector.brightCount, brightPaint.asFrameworkPaint())
        }

        // épingles, de l'arrière vers l'avant
        val pinsNow = currentPins
        if (pinsNow.isEmpty()) return@Canvas
        val projected = pinsNow.mapNotNull { p ->
            val q = GlobeMath.project(Math.toRadians(p.lat), Math.toRadians(p.lon), la0, lo0)
            if (q.z <= 0.04f) null else Triple(p, q, Offset(c.x + q.x * r, c.y - q.y * r))
        }.sortedBy { it.second.z }
        val px = this.density
        for ((p, q, o) in projected) {
            val sel = p.id == currentSelected
            val s = (0.78f + 0.22f * q.z) * (if (sel) 1.25f else 1f) * px
            val rad = 17f * s
            val top = Offset(o.x, o.y - 20f * s)
            drawCircle(Color.Black.copy(alpha = 0.35f), rad, Offset(top.x, top.y + 2f * s))
            drawCircle(if (sel) NK.ink else NK.paper, rad, top)
            drawCircle(if (sel) NK.onInk else NK.ink, rad, top, style = Stroke(2.2f * s * 0.6f))
            pinPath.reset()
            pinPath.moveTo(top.x - 6f * s, top.y + rad - 3f * s); pinPath.lineTo(top.x + 6f * s, top.y + rad - 3f * s); pinPath.lineTo(o.x, o.y); pinPath.close()
            drawPath(pinPath, NK.ink)
            val layout = emojiLayouts[p.emoji] ?: continue
            // mesuré à 16 sp : on met à l'échelle au lieu de remesurer à chaque image
            val k = (17f * s / px * 0.95f) / 16f
            withTransform({ scale(k, k, top) }) {
                drawText(layout, topLeft = Offset(top.x - layout.size.width / 2f, top.y - layout.size.height / 2f))
            }
        }
    }
}
