package app.nutkin.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.core.Game
import app.nutkin.core.tr
import app.nutkin.data.SaveEntity
import app.nutkin.ui.Thumbnail
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** La flamme de la série : grise quand il n'y en a pas, de plus en plus grosse avec les jours. */
@Composable
fun FlameChip(streak: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    val grow = streak.coerceAtMost(30) / 30f
    Row(
        modifier.height(48.dp).pressScale(source, 0.92f).clip(NkShapes.pill).background(if (streak > 0) NK.accentSoft else NK.surface)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(horizontal = 12.dp)
            .semantics { contentDescription = tr("Série de $streak jours", "$streak day streak") },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text("🔥", fontSize = (17 + 9 * grow).sp, modifier = Modifier.graphicsLayer { alpha = if (streak > 0) 1f else 0.35f }.then(if (streak > 0) Modifier.breathe() else Modifier))
        Text("$streak", style = NkText.bodyStrong, color = if (streak > 0) NK.accent else NK.muted)
    }
}

/** « +1 🌰 » qui monte et s'efface. */
@Composable
fun FloatingReward(text: String, trigger: Any?, modifier: Modifier = Modifier) {
    val t = remember { Animatable(0f) }
    LaunchedEffect(trigger) { if (trigger != null && trigger != false) { t.snapTo(0f); t.animateTo(1f, tween(1_100, easing = FastOutSlowInEasing)) } }
    Text(
        text,
        modifier.graphicsLayer {
            val p = t.value
            alpha = if (p <= 0f || p >= 1f) 0f else if (p < 0.7f) 1f else (1f - p) / 0.3f
            translationY = -p * 46.dp.toPx()
            val s = 0.7f + 0.5f * (p * 4f).coerceAtMost(1f)
            scaleX = s; scaleY = s
        },
        style = NkText.title2, color = NK.accent, fontWeight = FontWeight.ExtraBold,
    )
}

/**
 * Plein écran au passage d'un niveau : l'écureuil grandit, confettis, puis « Continuer ».
 * [progress] fige l'animation (captures).
 */
@Composable
fun LevelUpOverlay(game: Game, onDone: () -> Unit, progress: Float? = null) {
    val haptics = rememberHaptics()
    val grow = remember { Animatable(0.25f) }
    LaunchedEffect(Unit) {
        haptics.success()
        grow.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessVeryLow))
    }
    val s = progress ?: grow.value
    Box(
        Modifier.fillMaxSize().background(NK.canvas).clickable(remember { MutableInteractionSource() }, null) {},
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(NK.accentSoft, NK.canvas), radius = 1_100f)))
        ConfettiBurst(game.levelIndex, Modifier.fillMaxSize(), count = 90, power = 1.5f, durationMs = 2_600, progress = progress?.let { 0.35f })
        Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(game.level.emoji, fontSize = 150.sp, modifier = Modifier.graphicsLayer { scaleX = s; scaleY = s })
            Text(tr("Niveau supérieur !", "Level up!"), Modifier.enter(150, 12.dp), style = NkText.bodyStrong, color = NK.accent)
            Text(game.level.name, Modifier.enter(250, 12.dp), style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center)
            Text(
                game.next?.let { tr("${game.acorns} 🌰 · prochain niveau à ${it.threshold}", "${game.acorns} 🌰 · next level at ${it.threshold}") }
                    ?: tr("${game.acorns} 🌰 · le plus haut niveau", "${game.acorns} 🌰 · the top level"),
                Modifier.enter(350, 10.dp), style = NkText.body, color = NK.muted, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            NkButton(tr("Continuer", "Continue"), onDone, full = true, modifier = Modifier.enter(500, 14.dp))
        }
    }
}

/** Le coffre du jour : une trouvaille oubliée, face cachée ; un tap la retourne comme une carte (+2 🌰). */
@Composable
fun ChestCard(save: SaveEntity, emoji: String, opened: Boolean, onOpenChest: () -> Unit, onSee: () -> Unit, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val flip = remember { Animatable(if (opened) 180f else 0f) }
    var reward by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(opened) { if (opened && flip.value < 180f) flip.animateTo(180f, tween(550, easing = FastOutSlowInEasing)) }
    val density = LocalDensity.current.density
    val back = flip.value > 90f
    Box(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().height(132.dp).graphicsLayer { rotationY = flip.value; cameraDistance = 14f * density }
                .clip(NkShapes.card)
                .clickable(role = Role.Button, onClickLabel = if (opened) tr("Revoir", "Look again") else tr("Ouvrir le coffre", "Open the chest")) {
                    if (opened) onSee() else scope.launch {
                        haptics.tick(); onOpenChest()
                        flip.animateTo(180f, tween(550, easing = FastOutSlowInEasing)); haptics.success(); reward = (reward ?: 0) + 1
                    }
                },
        ) {
            if (!back) Row(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFFFF9A4D), Color(0xFFD9520A)))).padding(18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("🎁", fontSize = 52.sp, modifier = Modifier.bob(4.dp, 2_200))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(tr("Coffre du jour", "Daily chest"), style = NkText.title2, color = NK.white)
                    Text(tr("Une trouvaille oubliée se cache dedans. Touche pour la retourner.", "A forgotten find is hiding inside. Tap to flip it."), style = NkText.small, color = NK.white.copy(alpha = 0.92f))
                }
            } else Row(
                Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.background(NK.surface).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Thumbnail(save, Modifier.size(width = 86.dp, height = 108.dp).clip(NkShapes.thumb), emoji)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Tu avais gardé ça", "You saved this"), style = NkText.label, color = NK.accent)
                    Text(save.title.ifBlank { save.url }, style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(app.nutkin.ui.screens.ageLabel(save.createdAt) + " · " + tr("Touche pour revoir", "Tap to watch again"), style = NkText.small, color = NK.muted, maxLines = 1)
                }
            }
        }
        FloatingReward("+${Game.Action.CHEST.points} 🌰", reward, Modifier.align(Alignment.TopEnd).padding(14.dp))
    }
}

/** Défi du week-end : tester une adresse gardée, +20 noisettes. */
@Composable
fun ChallengeCard(done: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().pressScale(source, 0.98f).clip(NkShapes.card)
            .background(if (done) NK.greenSoft else NK.accentSoft).border(2.dp, if (done) NK.green else NK.accent, NkShapes.card)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(if (done) "🏆" else "🧭", fontSize = 38.sp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(if (done) tr("Défi réussi !", "Challenge done!") else tr("Défi du week-end", "Weekend challenge"), style = NkText.title3, color = NK.ink)
            Text(
                if (done) tr("+20 🌰 gagnées. Rendez-vous vendredi prochain.", "+20 🌰 earned. See you next Friday.")
                else tr("Teste 1 adresse gardée avant dimanche soir, puis marque-la « Fait ».", "Try 1 saved address before Sunday night, then mark it done."),
                style = NkText.small, color = NK.muted,
            )
        }
        if (!done) Text("+20 🌰", style = NkText.bodyStrong, color = NK.accent)
    }
}

/** Petite ligne « départ déjà lancé » : une barre, le prochain pas, et la croix. */
@Composable
fun StartProgress(done: Int, total: Int, next: String, onClick: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val p = remember { Animatable(0f) }
    LaunchedEffect(done) { delay(250); p.animateTo(done.toFloat() / total, spring(0.75f, Spring.StiffnessVeryLow)) }
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, top = 6.dp, bottom = 14.dp, end = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Ton départ : déjà ${done * 100 / total} %", "Your start: already ${done * 100 / total}%"), Modifier.weight(1f), style = NkText.bodyStrong, color = NK.ink)
            NkIconButton("close", tr("Masquer", "Hide"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
        }
        Box(Modifier.fillMaxWidth().padding(end = 10.dp).height(10.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(p.value.coerceIn(0f, 1f)).clip(NkShapes.pill).background(NK.accent))
        }
        Spacer(Modifier.height(8.dp))
        Text(tr("Prochain pas : $next →", "Next step: $next →"), style = NkText.small, color = NK.muted)
    }
}

/** « Ton bilan de la semaine est prêt » : ouvre les stories. */
@Composable
fun StoryCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().pressScale(source, 0.98f).clip(NkShapes.card)
            .background(Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFFFF6B8A))))
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(Modifier.size(64.dp).clip(NkShapes.pill).border(3.dp, NK.white, NkShapes.pill), contentAlignment = Alignment.Center) {
            Text("▶", fontSize = 24.sp, color = NK.white, modifier = Modifier.breathe())
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(tr("Ton bilan de la semaine", "Your week in review"), style = NkText.title3, color = NK.white)
            Text(tr("Prêt à regarder, comme une story", "Ready to watch, story style"), style = NkText.small, color = NK.white.copy(alpha = 0.92f))
        }
    }
}
