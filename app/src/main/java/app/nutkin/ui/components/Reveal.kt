package app.nutkin.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.core.tr
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlin.math.cos
import kotlinx.coroutines.delay

/** Une adresse à faire tomber sur la carte du reveal. */
data class RevealPin(val name: String, val lat: Double, val lon: Double)

/** Positions 0..1 des épingles, écartées quand elles se touchent (quatre restos dans la même rue). Même calcul que sur iPhone. */
fun revealLayout(pins: List<RevealPin>): List<Pair<Float, Float>> {
    if (pins.isEmpty()) return emptyList()
    val k = cos(pins.map { it.lat }.average() * Math.PI / 180).coerceAtLeast(0.2)
    val xs = pins.map { it.lon * k }
    val ys = pins.map { -it.lat }
    val span = maxOf(xs.max() - xs.min(), ys.max() - ys.min(), 0.002)
    val cx = (xs.max() + xs.min()) / 2
    val cy = (ys.max() + ys.min()) / 2
    val out = pins.indices.map { floatArrayOf((0.5 + (xs[it] - cx) / span * 0.64).toFloat(), (0.55 + (ys[it] - cy) / span * 0.6).toFloat()) }
    repeat(60) {
        for (i in out.indices) for (j in i + 1 until out.size) {
            var dx = out[j][0] - out[i][0]
            var dy = out[j][1] - out[i][1]
            if (dx == 0f && dy == 0f) { dx = 0.01f * ((j % 3) - 1); dy = 0.01f }
            val d = kotlin.math.sqrt(dx * dx + dy * dy)
            if (d < 0.19f) {
                val push = (0.19f - d) / 2 / d.coerceAtLeast(0.0001f)
                out[i][0] -= dx * push; out[i][1] -= dy * push
                out[j][0] += dx * push; out[j][1] += dy * push
            }
        }
        out.forEach { it[0] = it[0].coerceIn(0.12f, 0.88f); it[1] = it[1].coerceIn(0.2f, 0.9f) }
    }
    return out.map { it[0] to it[1] }
}

/** Fond de carte dessiné : parcs, rivière, rues. Identique sur Android et iPhone, sans réseau. */
@Composable
fun PaperMap(modifier: Modifier = Modifier) {
    val light = NK.light
    Canvas(modifier.background(if (light) Color(0xFFF3EFE6) else Color(0xFF202329))) {
        val w = size.width
        val h = size.height
        val park = if (light) Color(0xFFD7EBC8) else Color(0xFF243A2A)
        val water = if (light) Color(0xFFB9DCF2) else Color(0xFF1C3A52)
        val road = if (light) Color.White else Color(0xFF343944)
        drawRoundRect(park, Offset(w * 0.06f, h * 0.1f), Size(w * 0.3f, h * 0.2f), androidx.compose.ui.geometry.CornerRadius(w * 0.06f))
        drawRoundRect(park, Offset(w * 0.62f, h * 0.68f), Size(w * 0.34f, h * 0.22f), androidx.compose.ui.geometry.CornerRadius(w * 0.08f))
        val river = Path().apply { moveTo(-w * 0.1f, h * 0.82f); cubicTo(w * 0.3f, h * 0.55f, w * 0.55f, h * 0.62f, w * 1.1f, h * 0.18f) }
        drawPath(river, water, style = Stroke(w * 0.085f, cap = StrokeCap.Round))
        listOf(0.18f, 0.42f, 0.66f, 0.9f).forEachIndexed { i, y ->
            drawLine(road, Offset(-10f, h * y), Offset(w + 10f, h * (y + if (i % 2 == 0) 0.07f else -0.05f)), w * 0.028f)
        }
        listOf(0.12f, 0.38f, 0.57f, 0.82f).forEachIndexed { i, x ->
            drawLine(road, Offset(w * x, -10f), Offset(w * (x + if (i % 2 == 0) 0.08f else -0.06f), h + 10f), w * 0.022f)
        }
    }
}

/**
 * « 5 adresses trouvées ! » : les épingles tombent une à une sur la carte, avec une petite vibration.
 * [frozen] : tout est déjà posé (captures).
 */
@Composable
fun RevealOverlay(pins: List<RevealPin>, emoji: String, onSee: () -> Unit, onClose: () -> Unit, frozen: Boolean = false) {
    val haptics = rememberHaptics()
    val shown = pins.take(12)
    val layout = remember(shown) { revealLayout(shown) }
    val falls = remember(shown) { shown.map { Animatable(if (frozen) 1f else 0f) } }
    var landed by remember { mutableIntStateOf(if (frozen) shown.size else 0) }
    shown.forEachIndexed { i, _ ->
        key(i) {
            LaunchedEffect(Unit) {
                if (frozen) return@LaunchedEffect
                delay(450L + i * if (shown.size > 6) 170L else 300L)
                falls[i].animateTo(1f, spring(0.55f, Spring.StiffnessMediumLow))
            }
            LaunchedEffect(Unit) {
                if (frozen) return@LaunchedEffect
                delay(650L + i * if (shown.size > 6) 170L else 300L)
                haptics.tick(); landed = maxOf(landed, i + 1)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(NK.canvas).clickable(remember { MutableInteractionSource() }, null) {}) {
        Column(Modifier.fillMaxSize().padding(top = topInset(), bottom = bottomInset() + 12.dp).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(tr("${pins.size} adresses trouvées !", "${pins.size} places found!"), style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center)
                Text(tr("Toutes sorties d'une seule vidéo.", "All from a single video."), style = NkText.body, color = NK.muted)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).clip(NkShapes.sheet)) {
                PaperMap(Modifier.fillMaxSize())
                val w = maxWidth
                val h = maxHeight
                val fall = with(LocalDensity.current) { 260.dp.toPx() }
                shown.forEachIndexed { i, p ->
                    val (x, y) = layout[i]
                    Column(
                        Modifier.offset(w * x - 60.dp, h * y - 46.dp).width(120.dp).graphicsLayer {
                            val v = falls[i].value
                            alpha = (v * 3f).coerceIn(0f, 1f)
                            translationY = -(1f - v) * fall
                        },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("📍", fontSize = 40.sp)
                        }
                        Text(
                            p.name, Modifier.clip(NkShapes.pill).background(NK.paper).padding(horizontal = 9.dp, vertical = 3.dp),
                            style = NkText.caption, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    "$emoji $landed/${shown.size}", Modifier.align(Alignment.TopEnd).padding(12.dp).clip(NkShapes.pill).background(NK.paper).padding(horizontal = 12.dp, vertical = 6.dp),
                    style = NkText.label, color = NK.ink,
                )
                ConfettiBurst(if (landed >= shown.size && !frozen) pins.size else null, Modifier.fillMaxSize(), count = 60, power = 1.2f)
            }
            NkButton(tr("Les voir sur la carte", "See them on the map"), onSee, full = true, icon = "map")
            NkButton(tr("Plus tard", "Later"), onClose, full = true, variant = ButtonVariant.Ghost, size = ButtonSize.Md)
        }
    }
}
