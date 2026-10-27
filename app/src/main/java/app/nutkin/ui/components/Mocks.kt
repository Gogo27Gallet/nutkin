package app.nutkin.ui.components

import app.nutkin.core.tr
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.ui.theme.Mock
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Le logo, « la pile » : trois trouvailles en éventail, celle du dessus épinglée, sur une tuile orange. Mêmes formes
 * que l'icône du lanceur (ic_launcher_foreground), coordonnées sur 100 × [size].
 */
@Composable
fun LogoMark(size: Dp = 56.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size).semantics { contentDescription = "Nutkin" }) {
        val u = this.size.width / 100f
        drawRoundRect(LogoColors.orange, cornerRadius = CornerRadius(24f * u))
        fun card(x: Float, y: Float, w: Float, h: Float, angle: Float, px: Float, py: Float, color: Color) =
            rotate(angle, Offset(px * u, py * u)) { drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(7f * u)) }
        // un peu plus petit que la tuile, centré comme l'icône du lanceur
        scale(0.96f, Offset(50f * u, 50f * u)) {
            card(22f, 22f, 44f, 56f, -16f, 44f, 78f, LogoColors.back)
            card(28f, 20f, 44f, 56f, -5f, 50f, 76f, LogoColors.middle)
            rotate(8f, Offset(58f * u, 76f * u)) {
                drawRoundRect(Color.White, Offset(34f * u, 20f * u), Size(44f * u, 58f * u), CornerRadius(7f * u))
                drawRoundRect(LogoColors.photo, Offset(38.5f * u, 24.5f * u), Size(35f * u, 36f * u), CornerRadius(4.5f * u))
                val pin = Path().apply {
                    moveTo(56f * u, 54f * u)
                    cubicTo(56f * u, 54f * u, 48.5f * u, 46f * u, 48.5f * u, 40.5f * u)
                    cubicTo(48.5f * u, 36.3f * u, 51.8f * u, 33f * u, 56f * u, 33f * u)
                    cubicTo(60.2f * u, 33f * u, 63.5f * u, 36.3f * u, 63.5f * u, 40.5f * u)
                    cubicTo(63.5f * u, 46f * u, 56f * u, 54f * u, 56f * u, 54f * u)
                    close()
                }
                drawPath(pin, LogoColors.cream)
                drawCircle(LogoColors.orange, 3f * u, Offset(56f * u, 40.5f * u))
                drawRoundRect(LogoColors.caption, Offset(39f * u, 66f * u), Size(22f * u, 4f * u), CornerRadius(2f * u))
            }
        }
    }
}

/** Couleurs fixes du logo : elles ne suivent pas le thème (c'est une marque). */
private object LogoColors {
    val orange = Color(0xFFE8590C)
    val photo = Color(0xFFF26A1B)
    val back = Color(0xFFE5D3BA)
    val middle = Color(0xFFF0E2CC)
    val cream = Color(0xFFFFF6EC)
    val caption = Color(0xFFD9CBB6)
}

/**
 * Accueil : trois trouvailles en polaroïds, posées en éventail l'une après l'autre ; une étiquette orange (playlist,
 * lieu) vient se coller sur chacune, puis le tout flotte doucement. Ce que fait l'app, en une image.
 */
@Composable
fun WelcomeStack(modifier: Modifier = Modifier) {
    // les cartes des côtés gardent leur étiquette en haut, côté extérieur : la carte du milieu ne la cache jamais
    class Card(val photo: Int, val title: String, val tag: String, val angle: Float, val dx: Float, val dy: Float, val width: Float, val tagAt: Alignment)
    val cards = listOf(
        Card(app.nutkin.R.drawable.nk_photo_pasta, tr("Pâtes au citron", "Lemon pasta"), tr("🍝 À cuisiner", "🍝 To cook"), -11f, -0.29f, 0.14f, 0.40f, Alignment.TopStart),
        Card(app.nutkin.R.drawable.nk_photo_coffee, tr("Le café caché", "The hidden café"), "☕ Café", 10f, 0.29f, 0.16f, 0.40f, Alignment.TopEnd),
        Card(app.nutkin.R.drawable.nk_photo_lisbon, tr("Lisbonne en 3 jours", "Lisbon in 3 days"), tr("📍 Lisbonne", "📍 Lisbon"), -1.5f, 0f, -0.05f, 0.46f, Alignment.BottomStart),
    )
    val reduced = LocalReducedMotion.current
    val drops = remember { cards.map { Animatable(if (reduced) 1f else 0f) } }
    val tags = remember { cards.map { Animatable(if (reduced) 1f else 0f) } }
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        cards.indices.forEach { i -> launch { delay(120L + i * 170L); drops[i].animateTo(1f, spring(0.62f, Spring.StiffnessLow)) } }
        cards.indices.forEach { i -> launch { delay(900L + i * 260L); tags[i].animateTo(1f, spring(0.45f, Spring.StiffnessMediumLow)) } }
    }
    val float = rememberInfiniteTransition(label = "float")
    val bob by float.animateFloat(0f, 1f, infiniteRepeatable(tween(3_600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob")
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(1.15f).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        val w = maxWidth
        cards.forEachIndexed { i, c ->
            val d = drops[i].value
            val wobble = if (reduced) 0f else (bob - 0.5f) * (if (i % 2 == 0) 1.2f else -1.2f)
            Column(
                Modifier
                    .offset(w * c.dx, w * c.dy)
                    .graphicsLayer {
                        translationY = (1f - d) * 140.dp.toPx() + wobble * 4.dp.toPx()
                        rotationZ = c.angle * d + wobble
                        alpha = d.coerceIn(0f, 1f)
                        val s = 0.9f + 0.1f * d; scaleX = s; scaleY = s
                    }
                    .width(w * c.width)
                    .softShadow(NkShapes.tile, 14.dp).clip(NkShapes.tile).background(Mock.white)
                    .padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.fillMaxWidth().aspectRatio(0.86f).clip(RoundedCornerShape(10.dp))) {
                    DemoPhoto(c.photo, Modifier.fillMaxSize())
                    val t = tags[i].value
                    Text(
                        c.tag,
                        Modifier.align(c.tagAt).padding(7.dp)
                            .graphicsLayer { scaleX = t; scaleY = t; alpha = t.coerceIn(0f, 1f) }
                            .clip(NkShapes.pill).background(NK.accent).padding(horizontal = 9.dp, vertical = 4.dp),
                        style = NkText.caption.copy(fontSize = 11.sp), color = Mock.white, maxLines = 1,
                    )
                }
                Text(c.title, Modifier.padding(horizontal = 3.dp), style = NkText.label, color = Mock.ink, maxLines = 1)
            }
        }
    }
}

private operator fun Dp.times(f: Float): Dp = Dp(value * f)

// ---------- analyse d'un lien ----------

/** Une vidéo passe sous un faisceau, l'app en tire un titre, un lieu, une collection. */
@Composable
fun ScanDemo(modifier: Modifier = Modifier, emoji: String = "🍝", playlist: String = tr("À cuisiner", "To cook"), onDone: () -> Unit = {}) {
    val progress = remember { Animatable(0f) }
    val beam = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        progress.animateTo(1f, tween(4_200, easing = LinearEasing))
        delay(500); onDone()
    }
    val reducedBeam = LocalReducedMotion.current
    LaunchedEffect(Unit) {
        if (!reducedBeam) while (true) { beam.animateTo(1f, tween(1_100, easing = FastOutSlowInEasing)); beam.animateTo(0f, tween(1_100, easing = FastOutSlowInEasing)) }
    }
    val pct = (progress.value * 100).toInt()
    val phase = when { pct < 30 -> tr("Lecture du lien", "Reading the link"); pct < 60 -> tr("Récupération de la vidéo", "Fetching the video"); pct < 90 -> tr("Choix de la playlist", "Picking the playlist"); else -> tr("Rangé", "Saved") }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Box(Modifier.size(width = 230.dp, height = 250.dp), contentAlignment = Alignment.Center) {
            // la carte de la vidéo
            Column(
                Modifier.size(width = 168.dp, height = 214.dp).softShadow(NkShapes.card, 12.dp).clip(NkShapes.card).background(Mock.white).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.fillMaxWidth().height(118.dp).clip(NkShapes.thumb).background(Mock.surface), contentAlignment = Alignment.Center) {
                    Text("🍽️", fontSize = 44.sp)
                }
                Box(Modifier.padding(horizontal = 4.dp).width(110.dp).height(9.dp).clip(NkShapes.pill).background(Mock.ink))
                Box(Modifier.padding(horizontal = 4.dp).width(70.dp).height(8.dp).clip(NkShapes.pill).background(Mock.deep))
                androidx.compose.animation.AnimatedVisibility(pct >= 70, enter = fadeIn() + slideInVertically { it }) {
                    Row(
                        Modifier.padding(horizontal = 2.dp).clip(NkShapes.pill).background(NK.accentSoft).padding(horizontal = 9.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
                    ) { Text(emoji, fontSize = 11.sp); Text(playlist, style = NkText.caption, color = NK.accent) }
                }
            }
            // les angles + le faisceau
            Canvas(Modifier.fillMaxSize()) {
                val arm = 26.dp.toPx(); val sw = 3.5.dp.toPx()
                val l = 8.dp.toPx(); val r = size.width - l; val tp = 6.dp.toPx(); val b = size.height - tp
                fun corner(x: Float, y: Float, dx: Float, dy: Float) {
                    drawLine(Mock.ink, Offset(x, y), Offset(x + dx * arm, y), sw, StrokeCap.Round)
                    drawLine(Mock.ink, Offset(x, y), Offset(x, y + dy * arm), sw, StrokeCap.Round)
                }
                corner(l, tp, 1f, 1f); corner(r, tp, -1f, 1f); corner(l, b, 1f, -1f); corner(r, b, -1f, -1f)
                val y = tp + (b - tp) * beam.value
                drawLine(NK.accent.copy(alpha = 0.25f), Offset(l, y), Offset(r, y), 14.dp.toPx(), StrokeCap.Round)
                drawLine(NK.accent, Offset(l, y), Offset(r, y), 3.dp.toPx(), StrokeCap.Round)
            }
        }
        Text(tr("Analyse de ta vidéo", "Analyzing your video"), style = NkText.title2, color = Mock.ink)
        AnimatedContent(phase, transitionSpec = { (fadeIn() + slideInVertically { it / 2 }) togetherWith (fadeOut() + slideOutVertically { -it / 2 }) }, label = "phase") {
            Text(it, style = NkText.body, color = Mock.muted)
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                Text(tr("Rangement", "Sorting"), style = NkText.small, color = Mock.muted, modifier = Modifier.weight(1f))
                Text("$pct %", style = NkText.small, color = NK.accent)
            }
            Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(Mock.deep)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress.value).clip(NkShapes.pill).background(NK.accent))
            }
        }
    }
}

// ---------- la carte ----------

/** Plan de ville à plat avec des épingles qui tombent une à une et un trajet qui se trace. */
@Composable
fun MapMock(modifier: Modifier = Modifier, height: Dp = 300.dp) {
    val drop = List(4) { remember { Animatable(0f) } }
    val route = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        drop.forEachIndexed { i, a ->
            delay(if (i == 0) 500L else 420L)
            a.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow))
        }
        route.animateTo(1f, tween(1_400, easing = FastOutSlowInEasing))
    }
    val pins = listOf(Triple(0.24f, 0.30f, "🍝"), Triple(0.62f, 0.22f, "🍷"), Triple(0.74f, 0.58f, "🧳"), Triple(0.34f, 0.70f, "☕"))
    BoxWithConstraints(
        modifier.fillMaxWidth().height(height).clip(NkShapes.sheet).background(Color(0xFFEFEFF1)).clearAndSetSemantics { },
    ) {
        val w = maxWidth; val h = maxHeight
        Canvas(Modifier.fillMaxSize()) {
            val cw = size.width; val ch = size.height
            // parc et eau
            drawRoundRect(Color(0xFFE2F2E6), Offset(cw * 0.05f, ch * 0.5f), Size(cw * 0.3f, ch * 0.22f), CornerRadius(40f))
            val water = Path().apply {
                moveTo(cw * 0.62f, ch); cubicTo(cw * 0.7f, ch * 0.82f, cw * 0.9f, ch * 0.9f, cw, ch * 0.7f); lineTo(cw, ch); close()
            }
            drawPath(water, Color(0xFFDCE8FF))
            // pâtés de maisons
            listOf(
                Triple(0.08f, 0.08f, 0.22f), Triple(0.36f, 0.06f, 0.18f), Triple(0.7f, 0.08f, 0.2f),
                Triple(0.42f, 0.4f, 0.2f), Triple(0.08f, 0.76f, 0.16f), Triple(0.68f, 0.4f, 0.18f),
            ).forEach { (x, y, s) ->
                drawRoundRect(Color.White.copy(alpha = 0.7f), Offset(cw * x, ch * y), Size(cw * s, ch * s * 0.8f), CornerRadius(18f))
            }
            // routes
            val road = Stroke(9.dp.toPx(), cap = StrokeCap.Round)
            drawPath(Path().apply { moveTo(0f, ch * 0.4f); cubicTo(cw * 0.3f, ch * 0.36f, cw * 0.6f, ch * 0.46f, cw, ch * 0.34f) }, Color.White, style = road)
            drawPath(Path().apply { moveTo(cw * 0.36f, 0f); cubicTo(cw * 0.4f, ch * 0.4f, cw * 0.34f, ch * 0.7f, cw * 0.4f, ch) }, Color.White, style = road)
            drawPath(Path().apply { moveTo(cw * 0.7f, 0f); cubicTo(cw * 0.66f, ch * 0.3f, cw * 0.72f, ch * 0.6f, cw * 0.6f, ch) }, Color.White, style = Stroke(6.dp.toPx(), cap = StrokeCap.Round))
            // trajet
            val trail = Path().apply {
                pins.forEachIndexed { i, p ->
                    val x = cw * p.first; val y = ch * p.second
                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            val m = PathMeasure().apply { setPath(trail, false) }
            val seg = Path(); m.getSegment(0f, m.length * route.value, seg, true)
            drawPath(seg, NK.accent, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f))))
        }
        pins.forEachIndexed { i, (x, y, e) ->
            val a = drop[i].value
            Box(
                Modifier.offset(w * x - 22.dp, h * y - 54.dp + (-60).dp * (1f - a)).graphicsLayer { alpha = a.coerceIn(0f, 1f) },
            ) { MapPin(e) }
        }
    }
}

/** Épingle de carte : bulle blanche avec l'emoji de la collection et une pointe noire. */
@Composable
fun MapPin(emoji: String, modifier: Modifier = Modifier, selected: Boolean = false) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(if (selected) 52.dp else 44.dp).softShadow(NkShapes.pill, 6.dp).clip(NkShapes.pill)
                .background(if (selected) Mock.ink else Mock.white)
                .border(2.dp, if (selected) Mock.white else Mock.ink, NkShapes.pill),
            contentAlignment = Alignment.Center,
        ) { Text(emoji, fontSize = if (selected) 24.sp else 20.sp) }
        Canvas(Modifier.size(width = 12.dp, height = 8.dp)) {
            drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, 0f); lineTo(size.width / 2, size.height); close() }, if (selected) Mock.ink else Mock.ink)
        }
    }
}


/** Un téléphone qui lit une vraie vidéo (photo qui respire), avec les plateformes qui flottent autour : « Génial ! ». */
@Composable
fun PlatformPhone(modifier: Modifier = Modifier, height: Dp = 360.dp) {
    val t = remember { Animatable(0f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(Unit) { if (!reduced) while (true) { t.snapTo(0f); t.animateTo(1f, tween(3_600, easing = LinearEasing)) } }
    val pills = remember { List(4) { Animatable(0f) } }
    LaunchedEffect(Unit) { pills.forEachIndexed { i, a -> launch { delay(500L + i * 140L); a.animateTo(1f, spring(0.5f, Spring.StiffnessLow)) } } }
    val w = height * 0.5f
    val video = Demo.forGoal("cuisine")
    Box(modifier.size(width = w + 120.dp, height = height + 24.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(w, height).softShadow(RoundedCornerShape(34.dp), 18.dp).clip(RoundedCornerShape(34.dp)).background(Mock.ink).padding(6.dp),
        ) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(28.dp))) {
                DemoPhoto(video.photo, Modifier.fillMaxSize(), alive = true)
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.4f).align(Alignment.BottomCenter).background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))))
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(video.author, style = NkText.caption, color = Color.White)
                    Text(video.title, style = NkText.caption.copy(fontSize = 10.sp, lineHeight = 13.sp), color = Color.White.copy(alpha = 0.85f), maxLines = 2)
                }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp).height(2.dp).clip(NkShapes.pill).background(Color.White.copy(alpha = 0.25f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(t.value).background(Color.White))
                }
            }
        }
        listOf(
            Triple("TikTok", (-w.value / 2 - 36), -height.value * 0.28f),
            Triple("Instagram", (w.value / 2 - 12), -height.value * 0.08f),
            Triple("YouTube", (-w.value / 2 - 28), height.value * 0.2f),
            Triple("Web", (w.value / 2 - 4), height.value * 0.34f),
        ).forEachIndexed { i, (label, x, y) ->
            val bob = sin((t.value + i * 0.25f) * 2 * PI).toFloat() * 6f
            val p = pills[i].value
            Text(
                label,
                Modifier.offset(x.dp, (y + bob).dp).graphicsLayer { scaleX = p; scaleY = p; alpha = p.coerceIn(0f, 1f) }
                    .softShadow(NkShapes.pill, 10.dp).clip(NkShapes.pill).background(Mock.white).border(1.dp, Mock.line, NkShapes.pill).padding(horizontal = 14.dp, vertical = 9.dp),
                style = NkText.label, color = Mock.ink,
            )
        }
    }
}


/**
 * Démo du tri automatique : la légende d'une vraie vidéo passe sous un balayage. « #recette » s'allume et la vidéo
 * file dans sa playlist (+1) ; le lieu s'allume et une épingle tombe. « Revoir » relance la séquence.
 */
@Composable
fun AutoSortDemo(emoji: String, playlist: String, modifier: Modifier = Modifier, goalKey: String? = null) {
    val video = Demo.forGoal(goalKey)
    var step by remember { mutableIntStateOf(0) }
    var run by remember { mutableIntStateOf(0) }
    val sweep = remember { Animatable(0f) }
    val haptics = rememberHaptics()
    LaunchedEffect(run) {
        step = 0; sweep.snapTo(0f)
        delay(500)
        sweep.animateTo(1f, tween(1_100, easing = FastOutSlowInEasing))
        step = 1; haptics.tick(); delay(1_300)
        step = 2; haptics.tick(); delay(1_300)
        step = 3
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // la vidéo et sa légende, comme dans TikTok
        Row(
            Modifier.fillMaxWidth().softShadow(NkShapes.card, 10.dp).clip(NkShapes.card).background(NK.paper).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(width = 72.dp, height = 96.dp).clip(NkShapes.tile)) {
                DemoPhoto(video.photo, Modifier.fillMaxSize(), alive = true)
                Box(Modifier.align(Alignment.Center).size(26.dp).clip(NkShapes.pill).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(10.dp)) { drawPath(Path().apply { moveTo(size.width * 0.2f, 0f); lineTo(size.width, size.height / 2); lineTo(size.width * 0.2f, size.height); close() }, Color.White) }
                }
            }
            Box(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(video.author, style = NkText.small, color = NK.muted)
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        video.title.split(" ").forEach { Text(it, style = NkText.label, color = NK.ink) }
                        Token(video.tag, step >= 1, NK.ink, NK.onInk)
                        Token("📍 ${video.place}", step >= 2, NK.accent, NK.white)
                    }
                }
                // balayage de lecture
                Canvas(Modifier.matchParentSize()) {
                    if (sweep.value <= 0f || sweep.value >= 1f) return@Canvas
                    val x = size.width * sweep.value
                    drawRect(NK.accent.copy(alpha = 0.10f), Offset(0f, 0f), Size(x, size.height))
                    drawLine(NK.accent, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Result(step >= 1, video.photo, emoji, playlist, tr("Rangé d'après ${video.tag}", "Sorted from ${video.tag}"), count = video.count)
        Result(step >= 2, null, "📍", video.place, tr("Épinglé sur ta carte", "Pinned on your map"))
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.animation.AnimatedVisibility(step >= 3, Modifier.weight(1f), enter = fadeIn() + slideInVertically { it / 2 }) {
                Text(tr("Tu peux tout changer d'un tap, avant ou après.", "You can change anything in one tap, before or after."), style = NkText.small, color = NK.muted)
            }
            if (step < 3) Spacer(Modifier.weight(1f))
            androidx.compose.animation.AnimatedVisibility(step >= 3, enter = fadeIn() + androidx.compose.animation.scaleIn(spring(0.5f, Spring.StiffnessMedium))) {
                Row(
                    Modifier.heightIn(min = 40.dp).clip(NkShapes.pill).background(NK.surface)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { run++ }.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    NkIcon("restart_alt", size = 18.dp, tint = NK.ink)
                    Text(tr("Revoir", "Replay"), style = NkText.label, color = NK.ink)
                }
            }
        }
    }
}

@Composable
private fun Token(text: String, on: Boolean, bg: Color, fg: Color) {
    val c by androidx.compose.animation.animateColorAsState(if (on) bg else Color.Transparent, tween(300), label = "token")
    val t by androidx.compose.animation.animateColorAsState(if (on) fg else NK.ink, tween(300), label = "token-fg")
    val s by androidx.compose.animation.core.animateFloatAsState(if (on) 1f else 0.94f, spring(0.4f, Spring.StiffnessMedium), label = "token-s")
    Text(
        text, Modifier.graphicsLayer { scaleX = s; scaleY = s }.clip(NkShapes.pill).background(c).padding(horizontal = 7.dp, vertical = 1.dp),
        style = NkText.label, color = t,
    )
}

@Composable
private fun Result(visible: Boolean, photo: Int?, emoji: String, title: String, sub: String, count: Int? = null) {
    androidx.compose.animation.AnimatedVisibility(
        visible, enter = fadeIn(tween(250)) + slideInVertically(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow)) { it / 2 } + androidx.compose.animation.scaleIn(spring(0.6f, Spring.StiffnessLow), initialScale = 0.92f),
    ) {
        val n = remember { Animatable(0f) }
        LaunchedEffect(Unit) { delay(350); n.animateTo(1f, spring(0.45f, Spring.StiffnessMediumLow)) }
        Row(
            Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            if (photo != null) Box(Modifier.size(44.dp).clip(NkShapes.tile)) {
                DemoPhoto(photo, Modifier.fillMaxSize())
                Text(emoji, fontSize = 13.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(3.dp).clip(NkShapes.pill).background(Mock.white).padding(horizontal = 3.dp))
            } else Box(Modifier.size(44.dp).clip(NkShapes.tile).background(NK.accentSoft), contentAlignment = Alignment.Center) {
                Text(emoji, fontSize = 22.sp, modifier = Modifier.graphicsLayer { translationY = -(1f - n.value) * 18.dp.toPx(); alpha = n.value.coerceIn(0f, 1f) })
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = NkText.bodyStrong, color = NK.ink, maxLines = 1)
                Text(if (count != null) tr("$sub · ${count + 1} trouvailles", "$sub · ${count + 1} finds") else sub, style = NkText.small, color = NK.muted, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            if (count != null) Text(
                "+1", Modifier.graphicsLayer { scaleX = n.value; scaleY = n.value; alpha = n.value.coerceIn(0f, 1f) }.clip(NkShapes.pill).background(NK.greenSoft).padding(horizontal = 8.dp, vertical = 3.dp),
                style = NkText.caption, color = NK.green,
            )
            Box(Modifier.size(26.dp).graphicsLayer { scaleX = n.value; scaleY = n.value }.clip(NkShapes.pill).background(NK.green), contentAlignment = Alignment.Center) { DrawCheck(size = 16.dp, stroke = 2.5.dp, color = NK.white, delayMs = 300) }
        }
    }
}
