package app.nutkin.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.core.Game
import app.nutkin.core.tr
import app.nutkin.data.SaveEntity
import app.nutkin.data.StreakReminder
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/** Niveau de l'écureuil et série de jours (Moi et feuille de la flamme). */
@Composable
fun StreakHeader(game: Game, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp).clip(NkShapes.tile).background(NK.accentSoft), contentAlignment = Alignment.Center) { Text(game.level.emoji, fontSize = 30.sp) }
            Column(Modifier.weight(1f)) {
                Text(game.level.name, style = NkText.title3, color = NK.ink)
                Text("${game.acorns} 🌰" + (game.next?.let { tr(" · ${it.name} à ${it.threshold}", " · ${it.name} at ${it.threshold}") } ?: ""), style = NkText.small, color = NK.muted)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🔥 ${game.currentStreak()}", style = NkText.title2, color = NK.ink)
                Text(tr("jours", "days"), style = NkText.caption, color = NK.muted)
            }
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(game.progress.coerceIn(0f, 1f)).clip(NkShapes.pill).background(NK.accent))
        }
    }
}

/** « Me prévenir avant que ma série s'arrête » : désactivé tant que la personne ne le demande pas. */
@Composable
fun StreakReminderRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val game = context.container.game
    var on by remember { mutableStateOf(StreakReminder.enabled(context)) }
    fun apply(v: Boolean) { on = v; StreakReminder.set(context, v, game.value) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) apply(true) }
    fun toggle() {
        if (on) apply(false)
        else if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else apply(true)
    }
    Row(
        modifier.fillMaxWidth().clickable(role = Role.Switch) { toggle() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(tr("Me prévenir avant que ma série s'arrête", "Warn me before my streak ends"), style = NkText.bodyStrong, color = NK.ink)
            Text(tr("Une seule notification, à 19 h, et seulement si besoin", "One notification at 7 pm, only when needed"), style = NkText.small, color = NK.muted)
        }
        Switch(on, { toggle() }, colors = SwitchDefaults.colors(checkedTrackColor = NK.accent))
    }
}

/** La flamme touchée sur l'accueil : série, gel, rappel. */
@Composable
fun StreakSheet(onDismiss: () -> Unit) {
    val game by LocalContext.current.container.game.state.collectAsStateWithLifecycle()
    val s = game.currentStreak()
    NkSheet(onDismiss) {
        StreakHeader(game)
        Text(
            if (s == 0) tr("Garde une trouvaille, ouvre ton coffre ou coche « Fait » : ta série repart.", "Save a find, open your chest or mark one done to start a streak.")
            else tr("$s jours d'affilée, record : ${game.bestStreak}. Un jour raté par semaine est pardonné.", "$s days in a row, best: ${game.bestStreak}. One missed day a week is forgiven."),
            style = NkText.body, color = NK.muted,
        )
        Text(tr("🌰 Garder +1 · Trier +1 · Coffre +2 · Fait +5 · Défi +20", "🌰 Save +1 · Sort +1 · Chest +2 · Done +5 · Challenge +20"), style = NkText.small, color = NK.ink2)
        StreakReminderRow()
    }
}

private data class Badge(val emoji: String, val title: String, val have: Int, val goal: Int)

/** Les six badges, les mêmes que sur iPhone. */
@Composable
fun BadgeGrid(saves: List<SaveEntity>, collections: CollectionIndex, places: Int, game: Game, modifier: Modifier = Modifier) {
    val real = saves.filterNot { it.isExample }.ifEmpty { saves }
    val done = real.filter { it.done }
    val badges = listOf(
        Badge("🌰", tr("Première noisette", "First acorn"), real.size, 1),
        Badge("👩‍🍳", tr("Chef", "Chef"), done.count { collections[it.collectionId]?.slug == "cuisine" }, 5),
        Badge("🌍", tr("Explorateur", "Explorer"), places, 10),
        Badge("✅", tr("Pas qu'un collectionneur", "Not just a hoarder"), done.size, 10),
        Badge("🔥", tr("Une semaine d'affilée", "A week in a row"), game.bestStreak, 7),
        Badge("🎨", tr("Touche-à-tout", "All-rounder"), real.map { it.collectionId }.distinct().size, 6),
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        badges.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { b ->
                    val won = b.have >= b.goal
                    Column(
                        Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = "${b.title} : ${minOf(b.have, b.goal)} / ${b.goal}" },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            ProgressRing(b.have.toFloat() / b.goal, size = 60.dp, color = NK.accent)
                            Text(b.emoji, fontSize = 24.sp, modifier = Modifier.alpha(if (won) 1f else 0.35f))
                        }
                        Text(b.title, style = NkText.caption, color = if (won) NK.ink else NK.muted, textAlign = TextAlign.Center, maxLines = 2)
                    }
                }
            }
        }
    }
}

/** Le récap des 30 derniers jours, à partager. */
@Composable
fun MonthRecapCard(saves: List<SaveEntity>, collections: CollectionIndex, places: Int, onShare: (String) -> Unit, modifier: Modifier = Modifier) {
    val since = System.currentTimeMillis() - 30L * 86_400_000L
    val real = saves.filterNot { it.isExample }.ifEmpty { saves }
    val month = real.filter { it.createdAt >= since }
    val done = real.count { it.done && it.updatedAt >= since }
    val top = month.groupBy { it.collectionId }.maxByOrNull { it.value.size }?.key?.let { collections[it] }
    val text = tr("Mon mois sur Nutkin : ${month.size} gardées, $done faites, $places lieux. https://nutkin.app", "My month on Nutkin: ${month.size} saved, $done done, $places places. https://nutkin.app")
    Column(
        modifier.fillMaxWidth().clip(NkShapes.sheet).background(Brush.linearGradient(listOf(Color(0xFFFF8A3D), Color(0xFFC2410C))))
            .clickable(role = Role.Button, onClickLabel = tr("Partager mon récap", "Share my recap")) { onShare(text) }.padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(tr("Mon mois sur Nutkin", "My month on Nutkin"), style = NkText.title3, color = Color.White)
        Row {
            listOf(month.size to tr("gardées", "saved"), done to tr("faites", "done"), places to tr("lieux", "places")).forEach { (n, label) ->
                Column(Modifier.weight(1f)) {
                    Text("$n", fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                    Text(label, style = NkText.caption, color = Color.White)
                }
            }
        }
        if (top != null) Text(tr("Ta playlist du mois : ${top.emoji} ${top.name}", "Your top playlist: ${top.emoji} ${top.name}"), style = NkText.small, color = Color.White)
        Text(tr("Toucher pour partager", "Tap to share"), style = NkText.label, color = Color.White.copy(alpha = 0.85f))
    }
}

/** « 9 pays sur 195 » : les drapeaux débloqués par les lieux gardés. */
@Composable
fun WorldCard(countries: List<String>, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val total = app.nutkin.core.Atlas.WORLD_TOTAL
    Column(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("🌍 " + tr("${countries.size} pays sur $total", "${countries.size} of $total countries"), style = NkText.title3, color = NK.ink)
        Box(Modifier.fillMaxWidth().height(8.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((countries.size.toFloat() / total).coerceAtLeast(if (countries.isEmpty()) 0f else 0.03f)).clip(NkShapes.pill).background(NK.accent))
        }
        Text(
            if (countries.isEmpty()) tr("Garde une adresse et ton premier pays s'allume sur le globe.", "Save a place and your first country lights up on the globe.")
            else countries.joinToString(" ") { app.nutkin.core.Atlas.flag(it) },
            style = if (countries.isEmpty()) NkText.small else NkText.title2, color = if (countries.isEmpty()) NK.muted else NK.ink,
        )
    }
}

/** Les coordonnées qui débloquent des pays : lieux des vraies trouvailles (ou des exemples tant qu'il n'y a qu'eux). */
fun worldPoints(saves: List<SaveEntity>, places: List<Pair<Long, Pair<Double?, Double?>>>): List<Pair<Double, Double>> {
    val counted = saves.filterNot { it.isExample }.ifEmpty { saves }
    val ids = counted.mapTo(HashSet()) { it.id }
    val fromSaves = counted.mapNotNull { s -> s.lat?.let { la -> s.lon?.let { lo -> la to lo } } }
    val fromPlaces = places.filter { it.first in ids }.mapNotNull { (_, p) -> p.first?.let { la -> p.second?.let { lo -> la to lo } } }
    return (fromSaves + fromPlaces).distinct()
}
