package app.nutkin.ui.components

import app.nutkin.core.tr
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.ui.theme.Mock
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Chronologie de la démo, en millisecondes. Tout ce qui bouge en découle : la démo se rejoue et se fige à l'identique. */
private object Tl {
    const val FINGER_IN = 300
    const val SHARE_TAP = 1_350
    const val SHEET = 1_650
    const val NUT_POP = 2_350
    const val NUT_TAP = 3_250
    const val NK_SHEET = 3_550
    const val CHIP_TAP = 4_650
    const val SAVE_TAP = 5_650
    const val DONE = 5_900
    const val COUNT = 6_700
    const val DISMISS = 8_500
    const val TOAST_END = 10_000
    const val LOOP = 10_400

    /** Où va le doigt, et quand il y arrive. */
    val finger = listOf(0 to "start", 1_050 to "share", 2_700 to "share", 3_050 to "nutkin", 4_150 to "nutkin", 4_450 to "chip", 5_150 to "chip", 5_450 to "save")
    val taps = listOf(SHARE_TAP, NUT_TAP, CHIP_TAP, SAVE_TAP)
}

/** Instants utiles pour les captures figées de la démo. */
object ShareDemoMoments {
    const val FEED = 1_300
    const val SYSTEM_SHEET = 3_150
    const val NUTKIN_SHEET = 5_500
    const val DONE = 7_000
    const val BACK = 9_300
}

private val mini = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 9.sp, lineHeight = 11.sp)
private val miniBold = TextStyle(fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = (-0.1).sp)

/**
 * Maquette animée du geste, dans un vrai fil vidéo : la photo défile, le doigt touche Partager,
 * la feuille du système monte et Nutkin y apparaît, la feuille Nutkin propose la playlist, « Ranger »,
 * la coche se dessine, le compteur de la playlist passe à +1, et on revient à la vidéo.
 * En dessous : l'étape en cours et « Revoir ». [frozenAtMs] fige un instant (captures).
 */
@Composable
fun ShareDemo(
    modifier: Modifier = Modifier,
    height: Dp = 400.dp,
    emoji: String = "🍝",
    collection: String = tr("À cuisiner", "To cook"),
    goalKey: String? = null,
    frozenAtMs: Int? = null,
    controls: Boolean = true,
    paused: Boolean = false,
) {
    val video = Demo.forGoal(goalKey ?: app.nutkin.core.DefaultCollections.goals.firstOrNull { it.emoji == emoji }?.key)
    // animations réduites : on montre l'instant clé (la feuille Nutkin) au lieu de la boucle
    val frozenAtMs = frozenAtMs ?: if (LocalReducedMotion.current) ShareDemoMoments.NUTKIN_SHEET else null
    val clock = remember { Animatable(frozenAtMs?.toFloat() ?: 0f) }
    var run by remember { mutableIntStateOf(0) }
    // [paused] : la démo attend (page en transition, feuille qui s'ouvre) au lieu de recomposer la maquette à chaque image
    LaunchedEffect(run, frozenAtMs, paused) {
        if (frozenAtMs != null) { clock.snapTo(frozenAtMs.toFloat()); return@LaunchedEffect }
        if (paused) return@LaunchedEffect
        clock.snapTo(0f)
        while (true) {
            clock.animateTo(Tl.LOOP.toFloat(), tween((Tl.LOOP - clock.value).toInt().coerceAtLeast(1), easing = LinearEasing))
            delay(200)
            clock.snapTo(0f)
        }
    }
    val t = clock.value
    val haptics = rememberHaptics()
    val saved = t >= Tl.DONE
    LaunchedEffect(saved) { if (saved && frozenAtMs == null) haptics.tick() }

    val w = height * 0.49f
    Column(
        modifier.semantics(mergeDescendants = true) { contentDescription = tr("Démonstration : Partager, Nutkin, ta playlist, Rangé.", "Demo: Share, Nutkin, your playlist, Saved.") },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.width(w).height(height).softShadow(RoundedCornerShape(38.dp), 22.dp).clip(RoundedCornerShape(38.dp)).background(Mock.ink).padding(6.dp),
        ) { PhoneScreen(t, video, emoji, collection) }
        if (controls) DemoControls(t, Modifier.width(w + 72.dp)) { run++ }
    }
}

@Composable
private fun PhoneScreen(t: Float, video: DemoVideo, emoji: String, collection: String) {
    // Positions des cibles (dans la fenêtre), pour que le doigt vise juste quelle que soit la taille.
    val targets = remember { mutableStateMapOf<String, Offset>() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    fun Modifier.target(k: String) = onGloballyPositioned { targets[k] = it.boundsInRoot().center }
    val shape = RoundedCornerShape(32.dp)

    BoxWithConstraints(Modifier.fillMaxSize().clip(shape).background(NK.video).onGloballyPositioned { origin = it.positionInRoot() }.clearAndSetSemantics { }) {
        val density = LocalDensity.current
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }

        // 1. la vidéo : vraie photo, lent travelling, voiles haut et bas pour la lisibilité
        DemoPhoto(
            video.photo,
            Modifier.fillMaxSize().graphicsLayer {
                val k = t / Tl.LOOP
                val s = 1.06f + 0.07f * k
                scaleX = s; scaleY = s
                translationY = -size.height * 0.02f * k
            },
        )
        Box(Modifier.fillMaxWidth().height(90.dp).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))))
        Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.BottomCenter).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))))

        FeedChrome(t, video) { Modifier.target(it) }

        // 2. voile quand une feuille est ouverte
        val scrimA = phase(t, Tl.SHEET, 300) * (1f - phase(t, Tl.DISMISS, 350))
        if (scrimA > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f * scrimA)))

        // 3. feuille de partage du système
        if (t >= Tl.SHEET && t < Tl.NK_SHEET + 350) {
            val enter = springOut(phase(t, Tl.SHEET, 700), damp = 7f, freq = 7f)
            val exit = easeInOut(phase(t, Tl.NK_SHEET - 100, 380))
            Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - enter + exit) * size.height }) {
                SystemSheet(t, video) { Modifier.target(it) }
            }
        }

        // 4. feuille Nutkin, qui devient la confirmation
        if (t >= Tl.NK_SHEET && t < Tl.DISMISS + 500) {
            val enter = springOut(phase(t, Tl.NK_SHEET, 700), damp = 7f, freq = 7f)
            val exit = easeInOut(phase(t, Tl.DISMISS, 450))
            Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { translationY = (1f - enter + exit) * size.height }) {
                NutkinSheet(t, video, emoji, collection) { Modifier.target(it) }
            }
            ConfettiBurst(
                trigger = t >= Tl.DONE, modifier = Modifier.fillMaxSize(), origin = Offset(0.5f, 0.72f),
                count = 30, power = 0.8f, durationMs = 1_600, progress = phase(t, Tl.DONE + 120, 1_600),
            )
        }

        // 5. retour à la vidéo : petite confirmation en haut
        if (t >= Tl.DISMISS + 250 && t < Tl.TOAST_END) {
            val enter = springOut(phase(t, Tl.DISMISS + 250, 650), damp = 5.5f, freq = 9f)
            val exit = easeInOut(phase(t, Tl.TOAST_END - 320, 320))
            Row(
                Modifier.align(Alignment.TopCenter).padding(top = 30.dp)
                    .graphicsLayer { translationY = -(1f - enter + exit) * 80.dp.toPx(); alpha = clamp01(enter * 1.5f) * (1f - exit) }
                    .softShadow(NkShapes.pill, 8.dp).clip(NkShapes.pill).background(Mock.white).padding(start = 5.dp, end = 11.dp, top = 5.dp, bottom = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(16.dp).clip(NkShapes.pill).background(NK.green), contentAlignment = Alignment.Center) {
                    CheckMark(1f, Modifier.size(11.dp), Mock.white, 1.8.dp)
                }
                Text(tr("Rangé dans $emoji $collection", "Saved in $emoji $collection"), style = mini.copy(fontSize = 9.5.sp), color = Mock.ink, maxLines = 1)
            }
        }

        // 6. le doigt
        Finger(t, targets, origin, Offset(screenW * 0.58f, screenH * 0.86f))
    }
}

/** Habillage d'un fil vidéo : heure, onglets, colonne d'actions, légende, barre de lecture. */
@Composable
private fun BoxScope.FeedChrome(t: Float, video: DemoVideo, target: (String) -> Modifier) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("9:41", style = mini, color = Color.White, modifier = Modifier.weight(1f))
        Box(Modifier.size(width = 14.dp, height = 7.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.9f)))
    }
    Row(Modifier.align(Alignment.TopCenter).padding(top = 28.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Text(tr("Abonnements", "Following"), style = mini.copy(fontSize = 10.sp), color = Color.White.copy(alpha = 0.6f))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(tr("Pour toi", "For You"), style = mini.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold), color = Color.White)
            Box(Modifier.width(16.dp).height(2.dp).clip(NkShapes.pill).background(Color.White))
        }
    }
    // colonne d'actions
    Column(
        Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = 56.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.size(30.dp).clip(NkShapes.pill).background(Color.White).padding(1.5.dp)) {
            DemoPhoto(video.photo, Modifier.fillMaxSize().clip(NkShapes.pill))
        }
        val liked = t > 600
        RailAction(RailGlyph.Heart, video.likes, tint = if (liked) Color(0xFFFF4D6D) else Color.White, pop = bump(t, 650, 160))
        RailAction(RailGlyph.Bubble, "318")
        RailAction(RailGlyph.Bookmark, "2 041")
        RailAction(RailGlyph.Share, tr("Partager", "Share"), Modifier.then(target("share")), pop = -bump(t, Tl.SHARE_TAP, 140))
    }
    // légende
    Column(
        Modifier.align(Alignment.BottomStart).padding(start = 11.dp, end = 50.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(video.author, style = miniBold, color = Color.White)
        Text("${video.title} ${video.tag}", style = mini.copy(fontWeight = FontWeight.Medium, fontSize = 9.5.sp, lineHeight = 12.sp), color = Color.White.copy(alpha = 0.92f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(tr("♪ son original · ${video.author.drop(1)}", "♪ original sound · ${video.author.drop(1)}"), style = mini.copy(fontWeight = FontWeight.Medium), color = Color.White.copy(alpha = 0.75f), maxLines = 1)
    }
    // lecture
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).height(2.dp).clip(NkShapes.pill).background(Color.White.copy(alpha = 0.25f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(((t % 5_200f) / 5_200f)).background(Color.White.copy(alpha = 0.9f)))
    }
}

private enum class RailGlyph { Heart, Bubble, Bookmark, Share }

@Composable
private fun RailAction(glyph: RailGlyph, label: String, modifier: Modifier = Modifier, tint: Color = Color.White, pop: Float = 0f) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Canvas(Modifier.size(22.dp).graphicsLayer { val s = 1f + 0.25f * pop; scaleX = s; scaleY = s }) { drawRailGlyph(glyph, tint) }
        Text(label, style = mini.copy(fontSize = 7.5.sp, lineHeight = 9.sp), color = Color.White, maxLines = 1)
    }
}

private fun DrawScope.drawRailGlyph(g: RailGlyph, tint: Color) {
    val s = size.width
    fun p(build: Path.() -> Unit) = Path().apply(build)
    val path = when (g) {
        RailGlyph.Heart -> p {
            moveTo(0.5f * s, 0.88f * s)
            cubicTo(0.12f * s, 0.62f * s, 0.02f * s, 0.4f * s, 0.16f * s, 0.22f * s)
            cubicTo(0.3f * s, 0.06f * s, 0.46f * s, 0.14f * s, 0.5f * s, 0.27f * s)
            cubicTo(0.54f * s, 0.14f * s, 0.7f * s, 0.06f * s, 0.84f * s, 0.22f * s)
            cubicTo(0.98f * s, 0.4f * s, 0.88f * s, 0.62f * s, 0.5f * s, 0.88f * s)
            close()
        }
        RailGlyph.Bubble -> p {
            addOval(androidx.compose.ui.geometry.Rect(0.06f * s, 0.1f * s, 0.94f * s, 0.78f * s))
            moveTo(0.24f * s, 0.66f * s); lineTo(0.18f * s, 0.94f * s); lineTo(0.46f * s, 0.74f * s); close()
        }
        RailGlyph.Bookmark -> p {
            moveTo(0.22f * s, 0.12f * s); lineTo(0.78f * s, 0.12f * s); lineTo(0.78f * s, 0.92f * s)
            lineTo(0.5f * s, 0.7f * s); lineTo(0.22f * s, 0.92f * s); close()
        }
        RailGlyph.Share -> p {
            moveTo(0.56f * s, 0.1f * s); lineTo(0.96f * s, 0.47f * s); lineTo(0.56f * s, 0.84f * s); lineTo(0.56f * s, 0.63f * s)
            cubicTo(0.32f * s, 0.62f * s, 0.16f * s, 0.7f * s, 0.04f * s, 0.9f * s)
            cubicTo(0.07f * s, 0.55f * s, 0.26f * s, 0.34f * s, 0.56f * s, 0.32f * s)
            close()
        }
    }
    translate(0f, 0.8f) { drawPath(path, Color.Black.copy(alpha = 0.22f)) }
    drawPath(path, tint)
    if (g == RailGlyph.Bubble) listOf(0.32f, 0.5f, 0.68f).forEach { drawCircle(Color(0xFF1A1A1F), s * 0.055f, Offset(it * s, 0.44f * s)) }
}

@Composable
private fun SheetFrame(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)).background(Mock.white).padding(horizontal = 12.dp).padding(top = 7.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.align(Alignment.CenterHorizontally).width(28.dp).height(3.5.dp).clip(NkShapes.pill).background(Mock.line))
        content()
    }
}

@Composable
private fun SystemSheet(t: Float, video: DemoVideo, target: (String) -> Modifier) {
    SheetFrame {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            DemoPhoto(video.photo, Modifier.size(width = 26.dp, height = 34.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f)) {
                Text(video.title, style = miniBold.copy(fontSize = 9.5.sp, lineHeight = 12.sp), color = Mock.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${video.host}/${video.author}", style = mini.copy(fontSize = 8.sp), color = Mock.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Mock.line))
        Text(tr("Partager avec", "Share with"), style = mini.copy(fontSize = 8.5.sp), color = Mock.muted)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
            ShareApp("Messages") { Box(Modifier.fillMaxSize().background(Color(0xFF2F6BFF)), contentAlignment = Alignment.Center) { Canvas(Modifier.size(16.dp)) { drawRailGlyph(RailGlyph.Bubble, Color.White) } } }
            ShareApp(tr("E-mail", "Email")) { Box(Modifier.fillMaxSize().background(Color(0xFFE5483D)), contentAlignment = Alignment.Center) { Envelope() } }
            // Nutkin apparaît dans la liste, avec un ressort, puis attire l'œil jusqu'au tap
            val pop = springOut(phase(t, Tl.NUT_POP, 650), damp = 4.5f, freq = 10f)
            val press = 1f - 0.12f * bump(t, Tl.NUT_TAP, 140)
            Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    if (t > Tl.NUT_POP && t < Tl.NUT_TAP + 200) {
                        val r = ((t - Tl.NUT_POP) % 900f) / 900f
                        Canvas(Modifier.size(36.dp).graphicsLayer { clip = false }) {
                            drawCircle(NK.accent.copy(alpha = (1f - r) * 0.6f), size.minDimension / 2 * (1f + 0.45f * r), style = Stroke(2.dp.toPx()))
                        }
                    }
                    Box(Modifier.size(36.dp).clip(NkShapes.pill).background(Mock.deep).graphicsLayer { alpha = 1f - clamp01(pop) })
                    LogoMark(36.dp, Modifier.then(target("nutkin")).graphicsLayer { val s = pop * press; scaleX = s; scaleY = s; alpha = clamp01(pop * 2f) })
                }
                Text("Nutkin", style = mini.copy(fontSize = 8.sp, fontWeight = FontWeight.Bold), color = Mock.ink.copy(alpha = clamp01(pop)), maxLines = 1)
            }
            ShareApp(tr("Copier", "Copy")) { Box(Modifier.fillMaxSize().background(Mock.surface), contentAlignment = Alignment.Center) { NkIcon("link", size = 18.dp, tint = Mock.ink) } }
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun ShareApp(label: String, icon: @Composable () -> Unit) {
    Column(Modifier.width(44.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(36.dp).clip(NkShapes.pill)) { icon() }
        Text(label, style = mini.copy(fontSize = 8.sp, fontWeight = FontWeight.Medium), color = Mock.muted, maxLines = 1)
    }
}

@Composable
private fun Envelope() {
    Canvas(Modifier.size(width = 16.dp, height = 12.dp)) {
        val sw = 1.6.dp.toPx()
        drawRoundRect(Color.White, style = Stroke(sw), cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx()))
        drawPath(Path().apply { moveTo(1f, 1f); lineTo(size.width / 2, size.height * 0.58f); lineTo(size.width - 1f, 1f) }, Color.White, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun NutkinSheet(t: Float, video: DemoVideo, emoji: String, collection: String, target: (String) -> Modifier) {
    val pickerA = 1f - phase(t, Tl.DONE, 180)
    val doneA = phase(t, Tl.DONE + 80, 260)
    SheetFrame {
        Box {
            // le choix
            Column(Modifier.graphicsLayer { alpha = pickerA; translationY = -12.dp.toPx() * (1f - pickerA) }, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    LogoMark(16.dp)
                    Text(tr("Ranger dans Nutkin", "Save to Nutkin"), style = miniBold, color = Mock.ink)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
                    DemoPhoto(video.photo, Modifier.size(width = 40.dp, height = 52.dp).clip(RoundedCornerShape(9.dp)))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(video.title, style = miniBold.copy(fontSize = 10.sp, lineHeight = 12.5.sp), color = Mock.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(video.author, style = mini.copy(fontSize = 8.sp), color = Mock.muted, maxLines = 1)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    val picked = t >= Tl.CHIP_TAP
                    val press = 1f - 0.1f * bump(t, Tl.CHIP_TAP, 140)
                    Row(
                        Modifier.then(target("chip")).graphicsLayer { scaleX = press; scaleY = press }.clip(NkShapes.pill)
                            .background(if (picked) Mock.ink else Mock.surface).padding(horizontal = 8.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(emoji, fontSize = 9.sp)
                        Text(collection, style = mini.copy(fontSize = 8.5.sp), color = if (picked) Mock.white else Mock.ink, maxLines = 1)
                    }
                    listOf("📥", "＋").forEach { e ->
                        Box(Modifier.clip(NkShapes.pill).background(Mock.surface).padding(horizontal = 7.dp, vertical = 5.dp)) { Text(e, fontSize = 9.sp, color = Mock.ink) }
                    }
                }
                val press = 1f - 0.06f * bump(t, Tl.SAVE_TAP, 140)
                Box(
                    Modifier.fillMaxWidth().height(32.dp).then(target("save")).graphicsLayer { scaleX = press; scaleY = press }
                        .clip(NkShapes.pill).background(if (t >= Tl.CHIP_TAP) Mock.ink else Color(0xFFA6A6AB)),
                    contentAlignment = Alignment.Center,
                ) { Text(tr("Ranger", "Save"), style = miniBold.copy(fontSize = 10.5.sp), color = Mock.white) }
            }
            // la confirmation, à la même place
            if (doneA > 0f) Column(
                Modifier.matchParentSize().graphicsLayer { alpha = doneA },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
            ) {
                val pop = springOut(phase(t, Tl.DONE, 550), damp = 4.5f, freq = 10f)
                Box(Modifier.size(40.dp).graphicsLayer { scaleX = pop; scaleY = pop }.clip(NkShapes.pill).background(Mock.ink), contentAlignment = Alignment.Center) {
                    CheckMark(easeOut(phase(t, Tl.DONE + 180, 380)), Modifier.size(22.dp), Mock.white, 2.6.dp)
                }
                Text(tr("Rangé", "Saved"), style = miniBold.copy(fontSize = 14.sp, lineHeight = 17.sp), color = Mock.ink)
                PlaylistCounter(t, video, emoji, collection)
            }
        }
    }
}

/** Carte de playlist : la vignette s'y pose, le compteur prend +1. */
@Composable
private fun PlaylistCounter(t: Float, video: DemoVideo, emoji: String, collection: String) {
    val fly = springOut(phase(t, Tl.DONE + 250, 750), damp = 6f, freq = 8f)
    val roll = easeOut(phase(t, Tl.COUNT, 380))
    val plus = springOut(phase(t, Tl.COUNT, 500), damp = 4.5f, freq = 10f) * (1f - phase(t, Tl.COUNT + 1_100, 300))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Mock.surface).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Mock.deep)) {
            DemoPhoto(
                video.photo,
                Modifier.fillMaxSize().graphicsLayer {
                    val k = 1f - fly
                    translationY = -k * 46.dp.toPx(); translationX = -k * 6.dp.toPx()
                    val s = 1f + 0.5f * k; scaleX = s; scaleY = s
                    alpha = clamp01(fly * 3f)
                }.clip(RoundedCornerShape(8.dp)),
            )
        }
        Column(Modifier.weight(1f)) {
            Text("$emoji $collection", style = miniBold.copy(fontSize = 9.5.sp, lineHeight = 12.sp), color = Mock.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Box(Modifier.height(11.dp)) {
                val style = mini.copy(fontSize = 8.5.sp, lineHeight = 11.sp)
                Text(tr("${video.count} trouvailles", "${video.count} finds"), Modifier.graphicsLayer { translationY = -roll * 11.dp.toPx(); alpha = 1f - roll }, style = style, color = Mock.muted, maxLines = 1)
                Text(tr("${video.count + 1} trouvailles", "${video.count + 1} finds"), Modifier.graphicsLayer { translationY = (1f - roll) * 11.dp.toPx(); alpha = roll }, style = style, color = NK.green, maxLines = 1)
            }
        }
        Text(
            "+1", Modifier.graphicsLayer { scaleX = plus; scaleY = plus; alpha = clamp01(plus) }.clip(NkShapes.pill).background(NK.green).padding(horizontal = 6.dp, vertical = 2.dp),
            style = miniBold.copy(fontSize = 9.sp, lineHeight = 11.sp), color = Mock.white,
        )
    }
}

/** Coche tracée selon [progress] (0 → 1). */
@Composable
fun CheckMark(progress: Float, modifier: Modifier = Modifier, color: Color = NK.white, stroke: Dp = 2.5.dp) {
    Canvas(modifier) {
        val w = size.width
        val path = Path().apply { moveTo(w * 0.18f, w * 0.52f); lineTo(w * 0.42f, w * 0.74f); lineTo(w * 0.82f, w * 0.28f) }
        val m = PathMeasure().apply { setPath(path, false) }
        val out = Path(); m.getSegment(0f, m.length * clamp01(progress), out, true)
        drawPath(out, color, style = Stroke(stroke.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun Finger(t: Float, targets: Map<String, Offset>, origin: Offset, start: Offset) {
    val alpha = phase(t, Tl.FINGER_IN, 300) * (1f - phase(t, Tl.SAVE_TAP + 250, 300))
    if (alpha <= 0f) return
    fun pos(k: String) = targets[k]?.let { it - origin } ?: start
    val kf = Tl.finger
    val i = kf.indexOfLast { it.first <= t }.coerceAtLeast(0)
    val p = if (i >= kf.lastIndex) pos(kf.last().second) else {
        val (ta, ka) = kf[i]; val (tb, kb) = kf[i + 1]
        val e = easeInOut((t - ta) / (tb - ta))
        val a = pos(ka); val b = pos(kb)
        Offset(a.x + (b.x - a.x) * e, a.y + (b.y - a.y) * e)
    }
    val press = Tl.taps.maxOf { bump(t, it, 150) }
    Canvas(Modifier.fillMaxSize()) {
        val r = 15.dp.toPx()
        // onde de tap
        Tl.taps.forEach { at ->
            val k = phase(t, at, 520)
            if (k > 0f && k < 1f) drawCircle(Color.White.copy(alpha = (1f - k) * 0.85f), r * (1f + 1.3f * k), p, style = Stroke(2.dp.toPx()))
        }
        val rr = r * (1f - 0.18f * press)
        drawCircle(Color.Black.copy(alpha = 0.18f * alpha), rr + 2.dp.toPx(), p + Offset(0f, 2.dp.toPx()))
        drawCircle(Color.White.copy(alpha = 0.92f * alpha), rr, p)
        drawCircle(Mock.ink.copy(alpha = 0.12f * alpha), rr, p, style = Stroke(1.dp.toPx()))
    }
}

/** Sous la maquette : quatre segments façon « stories », l'étape en clair et « Revoir ». */
@Composable
private fun DemoControls(t: Float, modifier: Modifier = Modifier, onReplay: () -> Unit) {
    val bounds = listOf(0, Tl.SHEET, Tl.NK_SHEET, Tl.DONE, Tl.LOOP)
    val step = (0..3).last { t >= bounds[it] }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            (0..3).forEach { i ->
                val f = when { i < step -> 1f; i > step -> 0f; else -> phase(t, bounds[i], bounds[i + 1] - bounds[i]) }
                Box(Modifier.weight(1f).height(3.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(f).clip(NkShapes.pill).background(NK.ink))
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val caption = when (step) {
                0 -> tr("Touche Partager", "Tap Share")
                1 -> tr("Choisis Nutkin", "Pick Nutkin")
                2 -> tr("Choisis ta playlist, puis Ranger", "Pick your playlist, then Save")
                else -> if (t < Tl.DISMISS) tr("C'est rangé", "It's saved") else tr("Et tu restes dans ton app", "And you stay in your app")
            }
            AnimatedContent(
                step to caption, Modifier.weight(1f),
                transitionSpec = { (fadeIn(tween(220)) + slideInVertically { it / 2 }) togetherWith (fadeOut(tween(140)) + slideOutVertically { -it / 2 }) },
                label = "demo-step",
            ) { (s, c) ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(22.dp).clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) {
                        Text("${s + 1}", style = NkText.caption, color = NK.onInk)
                    }
                    Text(c, style = NkText.label, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val source = remember { MutableInteractionSource() }
            Row(
                Modifier.heightIn(min = 40.dp).pressScale(source, 0.92f).clip(NkShapes.pill).background(NK.surface)
                    .clickable(source, null, role = Role.Button, onClick = onReplay).padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                NkIcon("restart_alt", size = 18.dp, tint = NK.ink)
                Text(tr("Revoir", "Replay"), style = NkText.label, color = NK.ink)
            }
        }
    }
}
