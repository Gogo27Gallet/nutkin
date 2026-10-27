package app.nutkin.ui.components

import app.nutkin.core.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import java.text.Normalizer

// ---------- anneau de progression ----------

/** Anneau qui se remplit jusqu'à [progress] (0..1), avec un texte au centre. */
@Composable
fun ProgressRing(progress: Float, modifier: Modifier = Modifier, size: Dp = 56.dp, stroke: Dp = 5.dp, color: Color = NK.green, label: String? = null) {
    val reduced = LocalReducedMotion.current
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), if (reduced) tween(0) else spring(0.8f, Spring.StiffnessVeryLow), label = "ring")
    val track = NK.surfaceDeep
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) {
            val s = stroke.toPx()
            val d = this.size.minDimension - s
            val tl = Offset((this.size.width - d) / 2, (this.size.height - d) / 2)
            val sz = androidx.compose.ui.geometry.Size(d, d)
            drawArc(track, 0f, 360f, false, tl, sz, style = Stroke(s))
            drawArc(color, -90f, 360f * p, false, tl, sz, style = Stroke(s, cap = StrokeCap.Round))
        }
        if (label != null) Text(label, style = NkText.label, color = NK.ink, modifier = Modifier.clearAndSetSemantics { })
    }
}

// ---------- squelettes ----------

@Composable
fun SkeletonBlock(modifier: Modifier = Modifier, shape: androidx.compose.ui.graphics.Shape = NkShapes.card) {
    Box(modifier.clip(shape).background(NK.surface).shimmer())
}

/** Ligne de liste en cours de chargement (même gabarit que SaveRow). */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        SkeletonBlock(Modifier.size(64.dp, 80.dp), NkShapes.thumb)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(Modifier.fillMaxWidth(0.85f).height(14.dp), NkShapes.pill)
            SkeletonBlock(Modifier.fillMaxWidth(0.5f).height(12.dp), NkShapes.pill)
        }
    }
}

/** Carte en cours de chargement (même gabarit que SaveCard). */
@Composable
fun SkeletonCard(modifier: Modifier = Modifier, aspect: Float = 0.82f) {
    Column(modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(9.dp)) {
        SkeletonBlock(Modifier.fillMaxWidth().aspectRatio(aspect))
        SkeletonBlock(Modifier.fillMaxWidth(0.9f).height(14.dp), NkShapes.pill)
        SkeletonBlock(Modifier.fillMaxWidth(0.55f).height(12.dp), NkShapes.pill)
    }
}

// ---------- texte surligné ----------

private fun fold(c: Char): Char = Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull()?.lowercaseChar() ?: c

/** Met en gras bleu les débuts de mots qui correspondent à la recherche (sans tenir compte des accents ni de la casse). */
fun highlight(text: String, query: String, color: Color): AnnotatedString {
    val tokens = Regex("[\\p{L}\\p{N}]+").findAll(query).map { m -> m.value.map(::fold).joinToString("") }.filter { it.isNotEmpty() }.toList()
    if (tokens.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val folded = text.map(::fold).joinToString("")
    val marks = BooleanArray(text.length)
    for (t in tokens) {
        var i = folded.indexOf(t)
        while (i >= 0) {
            val wordStart = i == 0 || !folded[i - 1].isLetterOrDigit()
            if (wordStart) for (k in i until (i + t.length).coerceAtMost(text.length)) marks[k] = true
            i = folded.indexOf(t, i + 1)
        }
    }
    if (marks.none { it }) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var i = 0
        while (i < text.length) {
            if (!marks[i]) { i++; continue }
            val start = i
            while (i < text.length && marks[i]) i++
            addStyle(SpanStyle(color = color, background = color.copy(alpha = 0.16f)), start, i)
        }
    }
}

// ---------- barre « Annuler » ----------

/** Pilule en bas d'écran : message, « Annuler », et un filet qui se vide pendant le délai. */
@Composable
fun UndoBar(message: String, onUndo: () -> Unit, key: Any, windowMs: Long, modifier: Modifier = Modifier) {
    val left = remember(key) { Animatable(1f) }
    val reduced = LocalReducedMotion.current
    LaunchedEffect(key) { if (!reduced) left.animateTo(0f, tween(windowMs.toInt(), easing = LinearEasing)) }
    Column(
        modifier.fillMaxWidth().floatShadow(NkShapes.card).clip(NkShapes.card).background(NK.ink)
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.padding(start = 18.dp, end = 6.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f).padding(vertical = 8.dp), style = NkText.bodyStrong, color = NK.onInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Box(
                Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickableRole(tr("Annuler la suppression", "Undo delete"), onUndo).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text(app.nutkin.core.tr("Annuler", "Undo"), style = NkText.label, color = if (NK.light) Color(0xFF8FB0FF) else Color(0xFF2F6BFF)) }
        }
        Box(Modifier.fillMaxWidth().height(3.dp).background(NK.onInk.copy(alpha = 0.08f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(left.value).background(NK.onInk.copy(alpha = 0.35f)))
        }
    }
}

/** Clic avec libellé d'action pour TalkBack (« Toucher deux fois pour annuler la suppression »). */
fun Modifier.clickableRole(label: String, onClick: () -> Unit): Modifier =
    clickable(onClickLabel = label, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)

// ---------- astuce contextuelle ----------

/**
 * Astuce montrée une fois, au bon endroit : un titre, une phrase, « J'ai compris ».
 * Pas de flou ni de spot qui bloque l'écran : elle se lit et se ferme.
 */
@Composable
fun CoachMark(title: String, body: String, onDismiss: () -> Unit, modifier: Modifier = Modifier, emoji: String = "💡", visual: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().enter(200, 14.dp).softShadow(NkShapes.card, 10.dp).clip(NkShapes.card).background(NK.paper)
            .border(1.dp, NK.accent.copy(alpha = 0.45f), NkShapes.card).padding(start = 16.dp, top = 14.dp, end = 6.dp, bottom = 10.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            EmojiTile(emoji, 40.dp, NK.accentSoft)
            Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = NkText.bodyStrong, color = NK.ink)
                Text(body, style = NkText.small, color = NK.muted)
            }
            NkIconButton("close", tr("Fermer l'astuce", "Close the tip"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
        }
        if (visual != null) Box(Modifier.padding(end = 10.dp)) { visual() }
        Box(Modifier.fillMaxWidth().padding(end = 10.dp), contentAlignment = Alignment.CenterEnd) {
            NkButton(tr("J'ai compris", "Got it"), onDismiss, size = ButtonSize.Md, variant = ButtonVariant.Secondary)
        }
    }
}

// ---------- étapes fêtées ----------

data class Milestone(val key: String, val emoji: String, val title: String, val body: String, val action: String? = null)

/**
 * Petite fête, une fois par étape : confettis sobres, vibration, une phrase. Se ferme seule après quelques secondes.
 * [frozen] fige l'animation (captures).
 */
@Composable
fun MilestoneToast(m: Milestone?, onDismiss: () -> Unit, modifier: Modifier = Modifier, onAction: (() -> Unit)? = null, frozen: Boolean = false) {
    val haptics = rememberHaptics()
    var shown by remember { mutableStateOf<Milestone?>(null) }
    LaunchedEffect(m) {
        if (m == null) return@LaunchedEffect
        shown = m
        if (!frozen) { haptics.success(); delay(6_500); onDismiss() }
    }
    Box(modifier.fillMaxSize()) {
        ConfettiBurst(m?.key, Modifier.fillMaxSize(), origin = Offset(0.5f, 0.78f), count = 46, power = 1.15f, progress = if (frozen) 0.32f else null)
        AnimatedVisibility(
            m != null, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(0.7f, Spring.StiffnessMediumLow)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            val cur = m ?: shown ?: return@AnimatedVisibility
            val pop = remember(cur.key) { Animatable(if (frozen) 1f else 0.4f) }
            LaunchedEffect(cur.key) { if (!frozen) pop.animateTo(1f, spring(0.42f, Spring.StiffnessLow)) }
            Row(
                Modifier.fillMaxWidth().floatShadow(NkShapes.card).clip(NkShapes.card).background(NK.paper).border(1.dp, NK.line, NkShapes.card)
                    .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp)
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(52.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(NkShapes.pill).background(NK.greenSoft), contentAlignment = Alignment.Center) {
                    Text(cur.emoji, style = NkText.title2)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(cur.title, style = NkText.bodyStrong, color = NK.ink)
                    Text(cur.body, style = NkText.small, color = NK.muted)
                    if (cur.action != null && onAction != null) Text(
                        cur.action, Modifier.padding(top = 4.dp).heightIn(min = 40.dp).clip(NkShapes.pill).clickableRole(cur.action) { onAction() }
                            .wrapContentHeight(Alignment.CenterVertically).padding(vertical = 4.dp),
                        style = NkText.label, color = NK.accent,
                    )
                }
                NkIconButton("close", tr("Fermer", "Close"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
            }
        }
    }
}

object Milestones {
    val saves = listOf(1, 5, 10, 25)

    fun forSaves(n: Int) = when (n) {
        1 -> Milestone("1", "🌱", tr("Ta première trouvaille est rangée", "Your first find is saved"), tr("Elle t'attend ici, même hors ligne.", "It's waiting for you here, even offline."))
        5 -> Milestone("5", "✨", tr("5 trouvailles, ça prend forme", "5 finds, it's taking shape"), tr("Ta bibliothèque commence à te ressembler.", "Your library is starting to look like you."))
        10 -> Milestone("10", "🔟", tr("10 trouvailles !", "10 finds!"), tr("Astuce : un mot de la légende suffit pour retrouver une vidéo.", "Tip: one word from the caption is enough to find a video."))
        else -> Milestone("25", "🏆", tr("25 trouvailles, bravo", "25 finds, well done"), tr("Une vraie collection. Un tour sur la carte ?", "A real collection. Take a look at the map?"))
    }

    val firstPlace = Milestone("map", "📍", tr("Premier lieu sur ta carte", "First place on your map"), tr("Il est épinglé sur le globe.", "It's pinned on the globe."), action = tr("Voir la carte", "See the map"))

    /** Prochaine étape à fêter, et toutes celles qu'on peut marquer comme vues avec elle. */
    fun next(realCount: Int, onMap: Int, celebrated: List<String>): Pair<Milestone, List<String>>? {
        val reached = saves.filter { it <= realCount }.map { it.toString() }
        val unseen = reached.filterNot { it in celebrated }
        if (unseen.isNotEmpty()) return forSaves(unseen.last().toInt()) to unseen
        if (onMap > 0 && "map" !in celebrated) return firstPlace to listOf("map")
        return null
    }
}
