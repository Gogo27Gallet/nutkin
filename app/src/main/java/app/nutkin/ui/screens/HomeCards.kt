package app.nutkin.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nutkin.data.SaveEntity
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

const val DAY_MS = 86_400_000L

// ---------- « Pour bien démarrer » ----------

data class StartStep(val title: String, val hint: String, val done: Boolean, val onClick: (() -> Unit)?)

/**
 * Carte des premiers pas : 4 étapes, la première (découvrir Nutkin) déjà faite à la sortie de l'onboarding.
 * L'anneau avance à chaque étape, la coche se dessine. Se ferme d'un tap ; « Revoir les astuces » (Profil) la rouvre.
 */
@Composable
fun StartChecklistCard(steps: List<StartStep>, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val done = steps.count { it.done }
    val all = done == steps.size
    Box(modifier) {
        Column(
            Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).animateContentSize().padding(start = 16.dp, top = 14.dp, end = 4.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                ProgressRing(
                    done / steps.size.toFloat(), size = 52.dp, label = "$done/${steps.size}",
                    modifier = Modifier.semantics { contentDescription = "$done étapes sur ${steps.size}" },
                )
                Column(Modifier.weight(1f)) {
                    Text(if (all) "Tout est prêt" else "Pour bien démarrer", style = NkText.title3, color = NK.ink, modifier = Modifier.semantics { heading() })
                    Text(
                        when (steps.size - done) {
                            0 -> "Tu connais tout l'essentiel. Bonnes trouvailles !"
                            1 -> "Plus qu'une étape."
                            else -> "Encore ${steps.size - done} petits pas."
                        },
                        style = NkText.small, color = NK.muted,
                    )
                }
                NkIconButton("close", "Masquer « Pour bien démarrer »", onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
            }
            if (!all) Spacer(Modifier.height(6.dp))
            if (!all) steps.forEachIndexed { i, st -> StepRow(i + 1, st) }
            else Box(Modifier.fillMaxWidth().padding(end = 12.dp, top = 8.dp), contentAlignment = Alignment.CenterEnd) {
                NkButton("Masquer", onDismiss, size = ButtonSize.Md, variant = ButtonVariant.Secondary)
            }
        }
        if (all) ConfettiBurst(true, Modifier.matchParentSize(), origin = Offset(0.12f, 0.3f), count = 28, power = 0.7f)
    }
}

@Composable
private fun StepRow(n: Int, st: StartStep) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).pressScale(source, 0.98f).clip(NkShapes.tile)
            .then(if (st.onClick != null && !st.done) Modifier.clickable(source, null, role = Role.Button, onClick = st.onClick) else Modifier)
            .semantics(mergeDescendants = true) { stateDescription = if (st.done) "Fait" else "À faire" }
            .padding(end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(st.done, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "step") { d ->
                if (d) Box(Modifier.size(30.dp).clip(NkShapes.pill).background(NK.green), contentAlignment = Alignment.Center) {
                    DrawCheck(size = 22.dp, color = NK.white, stroke = 2.8.dp, delayMs = 250)
                } else Box(Modifier.size(30.dp).clip(NkShapes.pill).border(2.dp, NK.faint, NkShapes.pill), contentAlignment = Alignment.Center) {
                    Text("$n", style = NkText.label, color = NK.muted, modifier = Modifier.clearAndSetSemantics { })
                }
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                st.title, style = NkText.bodyStrong, color = if (st.done) NK.muted else NK.ink,
                textDecoration = if (st.done) TextDecoration.LineThrough else null,
            )
            Text(st.hint, style = NkText.small, color = NK.muted)
        }
        if (!st.done && st.onClick != null) NkIcon("chevron_right", size = 20.dp, tint = NK.faint)
    }
}

// ---------- « Tu avais gardé ça » ----------

fun ageLabel(createdAt: Long, now: Long = System.currentTimeMillis()): String {
    val days = ((now - createdAt) / DAY_MS).toInt()
    return when {
        days < 1 -> "aujourd'hui"
        days == 1 -> "hier"
        days < 14 -> "il y a $days jours"
        days < 60 -> "il y a ${days / 7} semaines"
        days < 365 -> "il y a ${days / 30} mois"
        days < 730 -> "il y a un an"
        else -> "il y a ${days / 365} ans"
    }
}

/**
 * Trouvaille à faire resurgir aujourd'hui : la plus ancienne jamais revue (au moins 3 jours), sinon celle revue
 * il y a le plus longtemps. Le choix tient toute la journée. Les exemples ne comptent pas.
 */
fun pickRediscovery(saves: List<SaveEntity>, ui: UiPrefs, now: Long = System.currentTimeMillis()): SaveEntity? {
    val today = (now / DAY_MS).toString()
    val parts = ui.rediscoverPick.split(':')
    if (parts.getOrNull(0) == today) {
        val id = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return saves.firstOrNull { it.id == id }
    }
    val old = saves.filter { !it.isExample && now - it.createdAt >= 3 * DAY_MS }
    if (old.size < 2) return null
    val seen = ui.rediscovered
    return old.filter { it.id.toString() !in seen }.minByOrNull { it.createdAt }
        ?: old.minByOrNull { seen.indexOf(it.id.toString()) }
}

fun markRediscovered(ui: UiPrefs, id: Long, now: Long = System.currentTimeMillis()) {
    ui.rediscovered = (ui.rediscovered.filterNot { it == id.toString() } + id.toString()).takeLast(200)
    ui.rediscoverPick = "${now / DAY_MS}:-1"
}

@Composable
fun RediscoverCard(save: SaveEntity, collections: CollectionIndex, onReview: () -> Unit, onMove: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier, now: Long = System.currentTimeMillis()) {
    val col = collections[save.collectionId]
    Column(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(start = 14.dp, top = 14.dp, end = 4.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Thumbnail(save, Modifier.size(width = 76.dp, height = 96.dp).clip(NkShapes.tile), col?.emoji, 26.dp, tone = NK.surfaceDeep)
            Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("Tu avais gardé ça", style = NkText.label, color = NK.accent, modifier = Modifier.semantics { heading() })
                Text(save.displayTitle(), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull("Rangé ${ageLabel(save.createdAt, now)}", col?.let { "${it.emoji} ${it.name}" }).joinToString(" · "),
                    style = NkText.small, color = NK.muted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            NkIconButton("close", "Pas maintenant", onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(Modifier.padding(end = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NkButton("Revoir", onReview, size = ButtonSize.Md, icon = "restart_alt")
            NkButton("Ranger ailleurs", onMove, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "folder")
        }
    }
}

// ---------- « Cette semaine » ----------

data class WeekRecap(val saves: Int, val places: Int, val topEmoji: String?, val topName: String?)

fun weekRecap(saves: List<SaveEntity>, collections: CollectionIndex, now: Long = System.currentTimeMillis()): WeekRecap? {
    val week = saves.filter { !it.isExample && now - it.createdAt < 7 * DAY_MS }
    if (week.size < 2) return null
    val top = week.groupingBy { it.collectionId }.eachCount().maxByOrNull { it.value }?.key?.let { collections[it] }
    return WeekRecap(week.size, week.count { it.hasPlace }, top?.emoji, top?.name)
}

@Composable
fun WeekRecapCard(r: WeekRecap, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().pressScale(source, 0.98f).clip(NkShapes.card).background(NK.surface)
            .clickable(source, null, role = Role.Button, onClickLabel = "Voir tout ce que j'ai rangé", onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Cette semaine", style = NkText.label, color = NK.muted)
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                Stat(r.saves, if (r.saves > 1) "trouvailles" else "trouvaille")
                if (r.places > 0) Stat(r.places, if (r.places > 1) "lieux" else "lieu")
            }
            if (r.topName != null) Text("Surtout dans ${r.topEmoji} ${r.topName}", style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        NkIcon("chevron_right", size = 22.dp, tint = NK.faint)
    }
}

@Composable
private fun Stat(n: Int, label: String) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        CountUp(n, NkText.title1, NK.ink, durationMs = 900)
        Text(label, style = NkText.body, color = NK.muted, modifier = Modifier.padding(bottom = 3.dp))
    }
}

// ---------- exemples ----------

@Composable
fun ExamplesBanner(onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.accentSoft).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("👀", style = NkText.title3, modifier = Modifier.clearAndSetSemantics { })
        Column(Modifier.weight(1f)) {
            Text("Tu regardes des exemples", style = NkText.bodyStrong, color = NK.ink)
            Text("Ils partent d'eux-mêmes dès ta première vraie trouvaille.", style = NkText.small, color = NK.muted)
        }
        NkButton("Retirer", onRemove, size = ButtonSize.Md, variant = ButtonVariant.Primary)
    }
}

@Composable
fun NoticeCard(text: String, onDismiss: () -> Unit, modifier: Modifier = Modifier, emoji: String = "✨") {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(emoji, style = NkText.title3, modifier = Modifier.clearAndSetSemantics { })
        Text(text, Modifier.weight(1f), style = NkText.small, color = NK.ink)
        NkIconButton("close", "Fermer", onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
    }
}
