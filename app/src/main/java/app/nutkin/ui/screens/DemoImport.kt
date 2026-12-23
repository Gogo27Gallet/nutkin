package app.nutkin.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.flow.first
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.R
import app.nutkin.core.Platform
import app.nutkin.core.tr
import app.nutkin.ui.Examples
import app.nutkin.ui.components.ButtonSize
import app.nutkin.ui.components.ButtonVariant
import app.nutkin.ui.components.ConfettiBurst
import app.nutkin.ui.components.NkButton
import app.nutkin.ui.components.NkTopBar
import app.nutkin.ui.components.enter
import app.nutkin.ui.components.rememberHaptics
import app.nutkin.ui.components.topInset
import app.nutkin.ui.container
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Démo à filmer : « Connecter » → « Démarrer » → des centaines de vidéos (vraies photos) volent une à une vers leurs
 * playlists, les compteurs montent, confettis à la fin. Rien n'est lu sur ton compte : c'est une mise en scène.
 * « Rejouer » relance tout de suite pour une autre prise ; « Voir ma bibliothèque » la remplit d'exemples.
 */
internal enum class DemoPhase { Connect, Connecting, Connected, Running, Done }

internal class Pl(val emoji: String, val name: String, val photos: List<Int>)

/** Dans le même ordre que [app.nutkin.ui.DemoData.cats] : les compteurs de la démo sont ceux de la bibliothèque. */
private val playlists get() = listOf(
    Pl("🍝", tr("À cuisiner", "To cook"), app.nutkin.ui.DemoPhotos.cuisine),
    Pl("🧳", tr("Escapades", "Getaways"), app.nutkin.ui.DemoPhotos.escapades),
    Pl("🍷", tr("Restos", "Eats"), app.nutkin.ui.DemoPhotos.tables),
    Pl("🏃", tr("Sport", "Fitness"), app.nutkin.ui.DemoPhotos.mouvement),
    Pl("💡", tr("Idées", "Ideas"), app.nutkin.ui.DemoPhotos.inspirations),
    Pl("👗", "Style", app.nutkin.ui.DemoPhotos.style),
)

private val TOTAL = app.nutkin.ui.DemoData.TOTAL

/** Une animation de rangement : les playlists, combien de vidéos dans chacune, et sa durée. */
internal class SortSpec(val lists: List<Pl>, val counts: List<Int>, val durationS: Float)

private val demoSpec get() = SortSpec(playlists, app.nutkin.ui.DemoData.counts, 9f)

private class Flight(val start: Float, val to: Int, val photo: Int, val sway: Float, val rot: Float, val dur: Float, val seed: Float)

@Composable
fun DemoImportScreen(onBack: () -> Unit, onLibrary: () -> Unit, onGlobe: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    var phase by remember { mutableStateOf(DemoPhase.Connect) }
    var run by remember { mutableIntStateOf(0) }

    // la fin : bibliothèque pleine d'exemples (retirables d'un tap), puis l'écran demandé
    var seeding by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun finish(then: () -> Unit) = scope.launch {
        seeding?.join()
        then()
    }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(Modifier.fillMaxSize().padding(top = topInset())) {
            NkTopBar(tr("Démo", "Demo"), onBack)
            AnimatedContent(
                phase == DemoPhase.Running || phase == DemoPhase.Done,
                transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(200)) },
                label = "demo-stage", modifier = Modifier.weight(1f),
            ) { staged ->
                if (!staged) ConnectStage(
                    phase,
                    onConnect = {
                        haptics.tick(); phase = DemoPhase.Connecting
                        scope.launch { kotlinx.coroutines.delay(1_100); haptics.success(); phase = DemoPhase.Connected }
                    },
                    onStart = {
                        haptics.step(); run++; phase = DemoPhase.Running
                        // les 412 trouvailles s'enregistrent en coulisses pendant l'animation : prêtes quand tu touches « Voir »
                        if (seeding?.isActive != true) seeding = scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { Examples.addDemo(context.container.repository) } }
                    },
                ) else SortStage(
                    run = run, done = phase == DemoPhase.Done,
                    onDone = { haptics.success(); phase = DemoPhase.Done },
                ) {
                    NkButton(tr("Voir ma bibliothèque", "See my library"), { finish(onLibrary) }, full = true)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        NkButton(tr("Voir sur le globe", "See on the globe"), { finish(onGlobe) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary)
                        NkButton(tr("Rejouer", "Replay"), { haptics.tick(); run++; phase = DemoPhase.Running }, size = ButtonSize.Md, variant = ButtonVariant.Ghost, icon = "refresh")
                    }
                }
            }
        }
    }
}

// ---------- 1. connexion ----------

@Composable
internal fun ConnectStage(phase: DemoPhase, onConnect: () -> Unit, onStart: () -> Unit) {
    val bob = rememberInfiniteTransition(label = "bob")
    val dy by bob.animateFloat(-6f, 6f, infiniteRepeatable(tween(2_400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob-y")
    val found by animateIntAsState(if (phase == DemoPhase.Connected) TOTAL else 0, tween(900, easing = FastOutSlowInEasing), label = "found")
    Column(
        Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        Box(Modifier.graphicsLayer { translationY = dy.dp.toPx() }.enter(0, 14.dp)) { PlatformGlyph(Platform.TikTok, 104.dp) }
        Spacer(Modifier.height(24.dp))
        AnimatedContent(phase == DemoPhase.Connected, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) }, label = "demo-title") { ok ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (ok) tr("TikTok est connecté", "TikTok is connected") else tr("Connecte ton TikTok", "Connect your TikTok"),
                    style = NkText.serifTitle, color = NK.ink, textAlign = TextAlign.Center,
                )
                Text(
                    if (ok) tr("$found favoris trouvés", "$found favourites found")
                    else tr("Je récupère tes favoris et je range chaque vidéo toute seule.", "I fetch your favourites and sort every video by myself."),
                    style = if (ok) NkText.title3 else NkText.bodyLg, color = if (ok) NK.accent else NK.muted, textAlign = TextAlign.Center,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        AnimatedContent(phase, transitionSpec = { (fadeIn(tween(250)) + scaleIn(initialScale = 0.96f)) togetherWith fadeOut(tween(120)) }, label = "demo-cta") { p ->
            when (p) {
                DemoPhase.Connect -> NkButton(tr("Connecter TikTok", "Connect TikTok"), onConnect, full = true, variant = ButtonVariant.Black, trailingIcon = "arrow_forward")
                DemoPhase.Connecting -> Row(
                    Modifier.fillMaxWidth().height(58.dp).clip(NkShapes.pill).background(NK.surface),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(color = NK.accent, strokeWidth = 3.dp, modifier = Modifier.size(22.dp))
                    Text(tr("Connexion…", "Connecting…"), style = NkText.button, color = NK.ink)
                }
                else -> {
                    val pulse = rememberInfiniteTransition(label = "pulse")
                    val sc by pulse.animateFloat(1f, 1.025f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse-s")
                    Box(Modifier.graphicsLayer { scaleX = sc; scaleY = sc }) {
                        NkButton(tr("Démarrer", "Start"), onStart, full = true, variant = ButtonVariant.Accent, trailingIcon = "arrow_forward")
                    }
                }
            }
        }
    }
}

// ---------- 2. le rangement ----------

@Composable
internal fun SortStage(
    run: Int, done: Boolean, onDone: () -> Unit,
    spec: SortSpec = demoSpec,
    /** Titre au-dessus du compteur (onboarding) ; null = aucun. */
    title: ((Boolean) -> String?)? = null,
    /** Ce qui apparaît à la fin de l'animation (boutons). */
    actions: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val lists = remember(spec) { spec.lists }
    val total = spec.counts.sum()
    val durationS = spec.durationS
    val context = androidx.compose.ui.platform.LocalContext.current
    // petites vignettes (1/4 de taille) décodées hors du fil principal : 70 photos, quelques Mo seulement
    val bitmaps by androidx.compose.runtime.produceState<Map<Int, ImageBitmap>>(emptyMap()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            lists.flatMap { it.photos }.distinct().associateWith { idx ->
                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
                android.graphics.BitmapFactory.decodeResource(context.resources, app.nutkin.ui.DemoPhotos.all[idx], o).asImageBitmap()
            }
        }
    }
    val haptics = rememberHaptics()
    val density = androidx.compose.ui.platform.LocalDensity.current

    val counts = remember(run) { mutableStateListOf(*Array(lists.size) { 0 }) }
    var landed by remember(run) { mutableIntStateOf(0) }
    val frame = remember(run) { mutableLongStateOf(0L) }
    val pulses = remember(run) { FloatArray(lists.size) }
    val centers = remember(run) { Array(lists.size) { Offset.Zero } }
    var origin by remember(run) { mutableStateOf(Offset.Zero) }
    var canvasRoot by remember(run) { mutableStateOf(Offset.Zero) }

    // à qui va chaque vidéo : les parts de chaque playlist, mélangées une fois pour toutes
    val order = remember(spec) {
        val per = spec.counts
        val all = ArrayList<Int>(total)
        per.forEachIndexed { i, n -> repeat(n) { all += i } }
        all.shuffled(kotlin.random.Random(11))
    }

    LaunchedEffect(run) {
        kotlin.random.Random(run + 3).let { rnd ->
            val flights = ArrayList<Flight>()
            // les photos d'abord (une fraction de seconde), puis le départ
            androidx.compose.runtime.snapshotFlow { bitmaps.isNotEmpty() }.first { it }
            val t0 = withFrameNanosCompat()
            // une demi-seconde pour que l'écran se pose et que les positions soient mesurées
            val lead = 0.55f
            var spawned = 0
            var lastTick = 0f
            var prev = t0
            while (true) {
                val now = withFrameNanosCompat()
                val el = (now - t0) / 1e9f
                val dt = ((now - prev) / 1e9f).coerceIn(0f, 0.05f); prev = now
                val x = ((el - lead) / durationS).coerceIn(0f, 1f)
                // départ lent (on voit les premières vidéos une à une), plein régime au milieu
                val target = (total * (0.3f * x + 0.7f * x * x * (3f - 2f * x))).toInt().coerceAtMost(total)
                while (spawned < target) {
                    val to = order[spawned]
                    val pl = lists[to]
                    flights += Flight(el, to, pl.photos[spawned % pl.photos.size], (rnd.nextFloat() - 0.5f) * 220f, (rnd.nextFloat() - 0.5f) * 36f, 0.5f + rnd.nextFloat() * 0.12f, rnd.nextFloat())
                    spawned++
                }
                val it = flights.iterator()
                while (it.hasNext()) {
                    val f = it.next()
                    if (el - f.start >= f.dur) {
                        it.remove()
                        counts[f.to] = counts[f.to] + 1; landed++; pulses[f.to] = 1f
                        if (el - lastTick > 0.22f) { lastTick = el; haptics.tick() }
                    }
                }
                for (i in pulses.indices) pulses[i] = max(0f, pulses[i] - dt * 5f)
                currentFlights = flights
                currentClock = el
                frame.longValue++
                if (x >= 1f && flights.isEmpty()) break
            }
            kotlinx.coroutines.delay(250)
            onDone()
        }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { canvasRoot = it.positionInRoot() }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp).padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // le compteur
            title?.invoke(done)?.let { t ->
                Text(t, style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            }
            Spacer(Modifier.height(4.dp))
            Text("$landed", style = NkText.stat.copy(fontSize = 84.sp, lineHeight = 86.sp), color = NK.ink)
            AnimatedContent(done, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(150)) }, label = "demo-sub") { d ->
                Text(
                    if (d) tr("vidéos rangées", "videos sorted") else tr("sur $total rangées", "of $total sorted"),
                    style = NkText.bodyLg, color = if (d) NK.ink else NK.muted,
                )
            }
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
                val f = (landed / total.toFloat()).coerceIn(0f, 1f)
                Box(Modifier.fillMaxHeight().fillMaxWidth(max(f, 0.02f)).clip(NkShapes.pill).background(Brush.horizontalGradient(listOf(NK.accent, NK.green))))
            }
            // la source : d'où partent les vidéos
            Spacer(Modifier.weight(1f))
            Box(Modifier.onGloballyPositioned { c -> origin = c.positionInRoot() + Offset(c.size.width / 2f, c.size.height / 2f) }) {
                val srcAlpha by animateFloatAsState(if (done) 0f else 1f, tween(300), label = "src-alpha")
                Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.graphicsLayer { alpha = srcAlpha }) { PlatformGlyph(Platform.TikTok, 64.dp) }
                    // à la fin : une grosse coche verte à la place du logo
                    if (done) Box(Modifier.size(64.dp).clip(CircleShape).background(NK.green), contentAlignment = Alignment.Center) {
                        app.nutkin.ui.components.DrawCheck(size = 34.dp, color = NK.white, delayMs = 120)
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            // les playlists
            // jamais une playlist seule en bas : 4 → 2+2, 7 → 3+2+2
            val rows = (lists.size + 2) / 3
            var next = 0
            (0 until rows).map { r ->
                val size = lists.size / rows + if (r < lists.size % rows) 1 else 0
                (next until next + size).toList().also { next += size }
            }.forEachIndexed { r, row ->
                Row(Modifier.fillMaxWidth().padding(top = if (r == 0) 0.dp else 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { i ->
                        PlaylistTile(
                            lists[i], counts[i], { pulses[i] }, { frame.longValue },
                            Modifier.weight(1f).onGloballyPositioned { g -> centers[i] = g.positionInRoot() + Offset(g.size.width / 2f, g.size.height / 2f) },
                        )
                    }
                }
            }
            // la suite, quand c'est fini
            AnimatedVisibility(done, enter = fadeIn(tween(400)) + slideInVertically(spring(0.8f, Spring.StiffnessLow)) { it / 3 }) {
                Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, content = actions)
            }
        }
        // les vidéos en vol, par-dessus tout
        Canvas(Modifier.fillMaxSize()) {
            frame.longValue   // redessine à chaque image
            val fl = currentFlights
            val w = 54.dp.toPx(); val h = 88.dp.toPx(); val rad = 9.dp.toPx()
            for (f in fl) {
                val p = ((currentClock - f.start) / f.dur).coerceIn(0f, 1f)
                val e = p * p * (3f - 2f * p) * 0.35f + p * p * p * 0.65f      // part en douceur, finit vite
                val from = origin - canvasRoot
                val to = centers[f.to] - canvasRoot
                val ctrl = Offset((from.x + to.x) / 2f + f.sway.dp.toPx(), min(from.y, to.y) - 40.dp.toPx())
                val u = 1f - e
                val pos = Offset(u * u * from.x + 2 * u * e * ctrl.x + e * e * to.x, u * u * from.y + 2 * u * e * ctrl.y + e * e * to.y)
                val s = 1f - 0.62f * e
                val bmp = bitmaps[f.photo] ?: continue
                withTransform({ translate(pos.x, pos.y); rotate(f.rot * (1f - e) + f.rot * 0.5f * sin(e * 3.14f), Offset.Zero); scale(s, s, Offset.Zero) }) {
                    val alpha = if (p > 0.88f) (1f - p) / 0.12f else 1f
                    drawRoundRect(Color.Black.copy(alpha = 0.22f * alpha), Offset(-w / 2 + 2f, -h / 2 + 7f), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(rad))
                    val path = Path().apply { addRoundRect(RoundRect(-w / 2, -h / 2, w / 2, h / 2, rad, rad)) }
                    clipPath(path) {
                        val aspect = w / h
                        val cw = min(bmp.width.toFloat(), bmp.height * aspect)
                        val ch = min(bmp.height.toFloat(), bmp.width / aspect)
                        drawImage(
                            bmp, IntOffset(((bmp.width - cw) / 2).roundToInt(), ((bmp.height - ch) * 0.35f).roundToInt()), IntSize(cw.roundToInt(), ch.roundToInt()),
                            IntOffset((-w / 2).roundToInt(), (-h / 2).roundToInt()), IntSize(w.roundToInt(), h.roundToInt()), alpha = alpha,
                        )
                    }
                    drawRoundRect(Color.White.copy(alpha = alpha), Offset(-w / 2, -h / 2), androidx.compose.ui.geometry.Size(w, h), androidx.compose.ui.geometry.CornerRadius(rad), style = Stroke(2.5.dp.toPx()))
                }
            }
        }
        if (done) ConfettiBurst(run, Modifier.fillMaxSize(), origin = Offset(0.5f, 0.2f), count = 70, power = 1.15f)
    }
}

// l'état de l'animation en cours, lu par le dessin (hors recomposition)
private var currentFlights: List<Flight> = emptyList()
private var currentClock: Float = 0f

private suspend fun withFrameNanosCompat(): Long = androidx.compose.runtime.withFrameNanos { it }

@Composable
private fun PlaylistTile(pl: Pl, count: Int, pulse: () -> Float, frame: () -> Long, modifier: Modifier = Modifier) {
    Box(
        modifier.height(104.dp)
            .graphicsLayer { frame(); val p = pulse(); scaleX = 1f + 0.07f * p; scaleY = 1f + 0.07f * p }
            .clip(RoundedCornerShape(20.dp)).background(if (NK.light) NK.white else NK.surface)
            .border(2.dp, NK.accent.copy(alpha = 0.0f), RoundedCornerShape(20.dp))
            .padding(12.dp),
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(pl.emoji, fontSize = 26.sp)
                Spacer(Modifier.weight(1f))
                Text("$count", style = NkText.title2, color = NK.ink)
            }
            Text(pl.name, style = NkText.small, color = NK.muted, maxLines = 2, lineHeight = 15.sp)
        }
    }
}
