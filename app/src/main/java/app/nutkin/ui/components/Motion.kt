package app.nutkin.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.ui.theme.NK
import kotlinx.coroutines.delay
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import java.text.NumberFormat
import java.util.Locale

/**
 * Animations réduites : vrai quand l'échelle d'animation du système est à 0 (Options pour les développeurs,
 * ou « Supprimer les animations » dans Accessibilité). Les boucles infinies et les gros effets sont alors coupés.
 */
val LocalReducedMotion = staticCompositionLocalOf { false }

fun android.content.Context.prefersReducedMotion(): Boolean = runCatching {
    android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
}.getOrDefault(false)

/**
 * Vibrations courtes et discrètes. Les retours « système » (déplacement de curseur…) ne vibrent pas du tout sur beaucoup
 * de téléphones (Samsung entre autres) : on passe par le vibreur et ses effets prédéfinis (tic, clic), avec repli.
 */
class Haptics(private val fb: HapticFeedback, private val vibrator: android.os.Vibrator?) {
    private fun play(effect: Int, fallbackMs: Long, amplitude: Int, type: HapticFeedbackType) {
        val v = vibrator?.takeIf { it.hasVibrator() }
        if (v == null) { fb.performHapticFeedback(type); return }
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) v.vibrate(android.os.VibrationEffect.createPredefined(effect))
            else v.vibrate(android.os.VibrationEffect.createOneShot(fallbackMs, amplitude))
        }.onFailure { fb.performHapticFeedback(type) }
    }
    /** Le plus léger : un choix, une puce, une étape d'animation. */
    fun tick() = play(android.os.VibrationEffect.EFFECT_TICK, 8, 60, HapticFeedbackType.TextHandleMove)
    /** C'est prêt / c'est rangé. */
    fun success() = play(android.os.VibrationEffect.EFFECT_CLICK, 18, 140, HapticFeedbackType.LongPress)
    /** Passage de page : plus léger qu'une réussite. */
    fun step() = play(android.os.VibrationEffect.EFFECT_TICK, 8, 60, HapticFeedbackType.TextHandleMove)
}

@Composable
fun rememberHaptics(): Haptics {
    val fb = LocalHapticFeedback.current
    val context = androidx.compose.ui.platform.LocalContext.current
    return remember(fb, context) {
        val vib = runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 31) context.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(android.os.Vibrator::class.java)
        }.getOrNull()
        Haptics(fb, vib)
    }
}

/**
 * Les entrées en scène jouent normalement (ouverture d'un écran, données qui arrivent), SAUF pendant un défilement :
 * un élément qui arrive parce qu'on fait défiler est là tout de suite, on ne fait jamais attendre quelqu'un qui scrolle.
 */
object EnterGate {
    @Volatile var lastScrollAt = 0L
    const val SCROLL_MS = 450L
    /** Plafond du décalage d'une cascade : même le dernier bloc est là en moins d'un quart de seconde. */
    const val MAX_DELAY_MS = 220L
    fun screenOpened() { lastScrollAt = 0L }
    fun scrolling() = android.os.SystemClock.uptimeMillis() - lastScrollAt < SCROLL_MS

    /** À poser à la racine : repère tous les défilements de l'app (listes, grilles, pages). */
    val connection = object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
        override fun onPreScroll(available: androidx.compose.ui.geometry.Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): androidx.compose.ui.geometry.Offset {
            if (available.y != 0f) lastScrollAt = android.os.SystemClock.uptimeMillis()
            return androidx.compose.ui.geometry.Offset.Zero
        }
        override suspend fun onPreFling(available: androidx.compose.ui.unit.Velocity): androidx.compose.ui.unit.Velocity {
            lastScrollAt = android.os.SystemClock.uptimeMillis() + 600   // la liste file encore après le lâcher
            return androidx.compose.ui.unit.Velocity.Zero
        }
    }
}

/**
 * Entrée en scène : l'élément monte et apparaît, après [delayMs] (plafonné). Joué une seule fois ; jamais pendant un
 * défilement ([EnterGate]).
 */
fun Modifier.enter(delayMs: Int = 0, from: Dp = 22.dp): Modifier = composed {
    if (LocalReducedMotion.current) return@composed Modifier
    var played by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    // arrivé en défilant : un tout petit fondu (pas de décalage, pas de montée), jamais d'attente
    val quick = remember { EnterGate.scrolling() }
    val a = remember { Animatable(if (played) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (played) return@LaunchedEffect
        if (quick) {
            played = true
            a.animateTo(1f, tween(170))
        } else {
            delay(minOf((delayMs * 0.5f).toLong(), EnterGate.MAX_DELAY_MS))
            played = true
            a.animateTo(1f, spring(0.78f, Spring.StiffnessMediumLow))
        }
    }
    graphicsLayer {
        alpha = a.value.coerceIn(0f, 1f)
        if (!quick) translationY = (1f - a.value) * from.toPx() * 0.8f
        val sc = (if (quick) 0.985f else 0.97f) + (if (quick) 0.015f else 0.03f) * a.value
        scaleX = sc; scaleY = sc
    }
}

/** Titre qui se révèle mot par mot : chaque mot monte et apparaît avec un léger décalage. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RevealText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    delayMs: Int = 0,
    stepMs: Int = 55,
    center: Boolean = false,
) {
    val words = remember(text) { text.split(" ") }
    FlowRow(
        modifier,
        horizontalArrangement = if (center) Arrangement.spacedBy(
            with(androidx.compose.ui.platform.LocalDensity.current) { (style.fontSize.toPx() * 0.26f).toDp() },
            androidx.compose.ui.Alignment.CenterHorizontally,
        ) else Arrangement.spacedBy(with(androidx.compose.ui.platform.LocalDensity.current) { (style.fontSize.toPx() * 0.26f).toDp() }),
    ) {
        words.forEachIndexed { i, w ->
            Text(w, Modifier.enter(delayMs + i * stepMs, from = 14.dp), style = style, color = color, textAlign = if (center) TextAlign.Center else TextAlign.Start)
        }
    }
}

/** Nombre qui monte jusqu'à sa valeur, écrit à la française. */
@Composable
fun CountUp(target: Int, style: TextStyle, color: Color, modifier: Modifier = Modifier, suffix: String = "", durationMs: Int = 1_300) {
    val reduced = LocalReducedMotion.current
    val a = remember { Animatable(if (reduced) target.toFloat() else 0f) }
    LaunchedEffect(target) { if (reduced) a.snapTo(target.toFloat()) else a.animateTo(target.toFloat(), tween(durationMs, easing = FastOutSlowInEasing)) }
    Text(NumberFormat.getIntegerInstance(Locale.FRANCE).format(a.value.toInt()) + suffix, modifier, style = style, color = color)
}

/** Coche qui se dessine, comme tracée au doigt. */
@Composable
fun DrawCheck(modifier: Modifier = Modifier, size: Dp = 28.dp, color: Color = NK.onInk, stroke: Dp = 3.5.dp, delayMs: Int = 150) {
    val reduced = LocalReducedMotion.current
    val t = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) { delay(delayMs.toLong()); t.animateTo(1f, tween(380, easing = FastOutSlowInEasing)) } }
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val w = this.size.width
        val path = Path().apply {
            moveTo(w * 0.18f, w * 0.52f); lineTo(w * 0.42f, w * 0.74f); lineTo(w * 0.82f, w * 0.28f)
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val out = Path()
        measure.getSegment(0f, measure.length * t.value, out, true)
        drawPath(out, color, style = Stroke(stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Anneau qui pulse (point d'attention sur une maquette). */
@Composable
fun PulseRing(modifier: Modifier = Modifier, color: Color = NK.accent, size: Dp = 56.dp) {
    val reduced = LocalReducedMotion.current
    val t = remember { Animatable(if (reduced) 0.35f else 0f) }
    LaunchedEffect(Unit) { if (!reduced) while (true) { t.snapTo(0f); t.animateTo(1f, tween(1_300, easing = LinearEasing)) } }
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val r = this.size.minDimension / 2
        drawCircle(color.copy(alpha = (1f - t.value) * 0.45f), r * (0.45f + 0.55f * t.value), center)
        drawCircle(color.copy(alpha = (1f - t.value) * 0.9f), r * (0.45f + 0.55f * t.value), center, style = Stroke(2.dp.toPx()))
    }
}

/** Placeholder qui respire pendant un chargement. */
fun Modifier.breathe(): Modifier = composed {
    if (LocalReducedMotion.current) return@composed Modifier.graphicsLayer { alpha = 0.75f }
    val a = remember { Animatable(0.5f) }
    LaunchedEffect(Unit) {
        while (true) { a.animateTo(1f, tween(800)); a.animateTo(0.5f, tween(800)) }
    }
    graphicsLayer { alpha = a.value }
}

@Composable
fun rememberScopeForTap() = rememberCoroutineScope()

// ---------- courbes pilotées par le temps (maquettes déterministes, captures figées) ----------

fun clamp01(x: Float) = x.coerceIn(0f, 1f)

/** Avancement de 0 à 1 entre [start] et [start] + [dur] (ms). */
fun phase(t: Float, start: Int, dur: Int) = clamp01((t - start) / dur)

fun easeOut(x: Float) = 1f - (1f - x).let { it * it * it }
fun easeInOut(x: Float) = FastOutSlowInEasing.transform(clamp01(x))

/** Ressort amorti : dépasse un peu sa cible puis s'y pose. [damp] haut = moins de rebond. */
fun springOut(x: Float, damp: Float = 6.5f, freq: Float = 8f): Float =
    if (x <= 0f) 0f else if (x >= 1f) 1f else 1f - exp(-damp * x) * cos(freq * x)

/** Bosse 0 → 1 → 0 centrée sur [at], de demi-largeur [half] ms. */
fun bump(t: Float, at: Int, half: Int): Float {
    val d = abs(t - at) / half
    return if (d >= 1f) 0f else 0.5f + 0.5f * cos(d * PI.toFloat())
}

// ---------- effets ----------

/** Lent zoom « Ken Burns » sur une photo : elle respire sans jamais s'arrêter. */
fun Modifier.kenBurns(periodMs: Int = 14_000, amount: Float = 0.08f): Modifier = composed {
    if (LocalReducedMotion.current) return@composed Modifier
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { while (true) { a.animateTo(1f, tween(periodMs, easing = LinearEasing)); a.animateTo(0f, tween(periodMs, easing = LinearEasing)) } }
    graphicsLayer {
        val e = easeInOut(a.value)
        val s = 1f + amount * e
        scaleX = s; scaleY = s
        translationX = (e - 0.5f) * size.width * amount * 0.6f
    }
}

/** Flottement vertical doux, décalé par [phase] pour que plusieurs éléments ne bougent pas ensemble. */
fun Modifier.bob(amplitude: Dp = 5.dp, periodMs: Int = 3_600, phase: Float = 0f): Modifier = composed {
    if (LocalReducedMotion.current) return@composed Modifier
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { while (true) { a.snapTo(0f); a.animateTo(1f, tween(periodMs, easing = LinearEasing)) } }
    graphicsLayer { translationY = sin(((a.value + phase) * 2 * PI).toFloat()) * amplitude.toPx() }
}

val confettiColors = listOf(Color(0xFF2F6BFF), Color(0xFF1FBF5B), Color(0xFFF5B83D), Color(0xFFFF6B8A), Color(0xFF0B0B0D))

private class Bit(val angle: Float, val speed: Float, val spin: Float, val flip: Float, val w: Float, val h: Float, val round: Boolean, val color: Color, val delay: Float)

/**
 * Pluie de confettis sobre : une gerbe part de [origin] (fractions de la zone), retombe et s'efface.
 * Se relance à chaque nouvelle valeur de [trigger] (null ou false = rien). [progress] fige l'instant (captures).
 */
@Composable
fun ConfettiBurst(
    trigger: Any?,
    modifier: Modifier = Modifier,
    origin: Offset = Offset(0.5f, 0.35f),
    count: Int = 40,
    power: Float = 1f,
    colors: List<Color> = confettiColors,
    durationMs: Int = 1_700,
    progress: Float? = null,
) {
    if (LocalReducedMotion.current && progress == null) return
    val t = remember { Animatable(1f) }
    val bits = remember(trigger, count) {
        val r = Random(trigger.hashCode())
        List(count) {
            val round = r.nextFloat() < 0.35f
            Bit(
                angle = (-90f + (r.nextFloat() - 0.5f) * 150f) * (PI.toFloat() / 180f),
                speed = (260f + r.nextFloat() * 420f) * power,
                spin = (r.nextFloat() - 0.5f) * 900f,
                flip = 4f + r.nextFloat() * 8f,
                w = if (round) 5f else 4f + r.nextFloat() * 3f,
                h = if (round) 5f else 8f + r.nextFloat() * 5f,
                round = round,
                color = colors[it % colors.size],
                delay = r.nextFloat() * 0.08f,
            )
        }
    }
    LaunchedEffect(trigger) {
        if (progress == null && trigger != null && trigger != false) { t.snapTo(0f); t.animateTo(1f, tween(durationMs, easing = LinearEasing)) }
    }
    val p = progress ?: t.value
    Canvas(modifier.clearAndSetSemantics { }) {
        if (p >= 1f || p <= 0f || trigger == null || trigger == false) return@Canvas
        val dpx = density
        val o = Offset(origin.x * size.width, origin.y * size.height)
        bits.forEach { b ->
            val time = ((p - b.delay).coerceAtLeast(0f)) * durationMs / 1000f
            if (time <= 0f) return@forEach
            val k = 2.6f
            val drag = (1f - exp(-k * time)) / k
            val x = o.x + cos(b.angle) * b.speed * drag * dpx
            val y = o.y + sin(b.angle) * b.speed * drag * dpx + 0.5f * 620f * time * time * dpx
            val alpha = 1f - clamp01((p - 0.65f) / 0.35f)
            rotate(b.spin * time, Offset(x, y)) {
                val sx = if (b.round) 1f else abs(cos(b.flip * time))
                val w = b.w * dpx * sx.coerceAtLeast(0.15f); val h = b.h * dpx
                if (b.round) drawCircle(b.color.copy(alpha = alpha), b.w * dpx / 2, Offset(x, y))
                else drawRoundRect(b.color.copy(alpha = alpha), Offset(x - w / 2, y - h / 2), Size(w, h), CornerRadius(1.5f * dpx))
            }
        }
    }
}

/**
 * Squelette de chargement : un reflet passe lentement de gauche à droite sur la forme grise.
 * Animations réduites : forme grise fixe.
 */
fun Modifier.shimmer(): Modifier = composed {
    if (LocalReducedMotion.current) return@composed this
    val a = remember { Animatable(0f) }
    LaunchedEffect(Unit) { while (true) { a.snapTo(0f); a.animateTo(1f, tween(1_300, easing = LinearEasing)); delay(250) } }
    val shine = NK.ink.copy(alpha = 0.07f)
    drawWithContent {
        drawContent()
        val w = size.width
        val x = -w * 0.6f + (w * 2.2f) * a.value
        drawRect(
            androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Color.Transparent, shine, Color.Transparent),
                start = Offset(x, 0f), end = Offset(x + w * 0.6f, size.height),
            ),
        )
    }
}
