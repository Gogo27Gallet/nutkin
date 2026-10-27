package app.nutkin.ui

import app.nutkin.core.tr
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.data.SaveEntity
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/**
 * Sélection multiple : un appui long sur une trouvaille ouvre le mode sélection, puis chaque tap coche ou décoche.
 * Actions groupées : changer de playlist, partager la sélection, supprimer (avec « Annuler »).
 */
class SelectionState {
    val ids = mutableStateListOf<Long>()
    val active: Boolean get() = ids.isNotEmpty()

    fun toggle(id: Long) { if (id in ids) ids.remove(id) else ids.add(id) }
    fun start(id: Long) { if (id !in ids) ids.add(id) }
    fun clear() { ids.clear() }
    fun setAll(all: List<Long>) { ids.clear(); ids.addAll(all) }
    fun isSelected(id: Long): Boolean? = if (active) id in ids else null
}

@Composable
fun rememberSelection() = remember { SelectionState() }

/** Barre du haut en mode sélection : « 3 sélectionnées », tout sélectionner, fermer. Retour système = quitter. */
@Composable
fun SelectionTopBar(state: SelectionState, all: List<Long>, modifier: Modifier = Modifier) {
    BackHandler(enabled = state.active) { state.clear() }
    val n = state.ids.size
    Row(
        modifier.fillMaxWidth().height(56.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NkIconButton("close", tr("Quitter la sélection", "Exit selection"), state::clear, style = IconButtonStyle.Plain)
        AnimatedContent(n, transitionSpec = { (fadeIn() + slideInVertically { if (targetState > initialState) it / 2 else -it / 2 }) togetherWith fadeOut() }, label = "sel-count", modifier = Modifier.weight(1f)) { c ->
            Text(if (c > 1) tr("$c sélectionnées", "$c selected") else tr("$c sélectionnée", "$c selected"), style = NkText.title3, color = NK.ink)
        }
        val everything = all.isNotEmpty() && all.all { it in state.ids }
        Text(
            if (everything) tr("Tout désélectionner", "Deselect all") else tr("Tout sélectionner", "Select all"),
            Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button) { if (everything) state.clear() else state.setAll(all) }
                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp),
            style = NkText.label, color = NK.accent,
        )
    }
}

/**
 * Barre d'actions flottante de la sélection, au-dessus de [bottom]. Déplacer ouvre le choix de playlist,
 * Supprimer passe par [UndoDeletes] (un seul « Annuler » pour tout le lot).
 */
@Composable
fun SelectionActions(state: SelectionState, saves: List<SaveEntity>, bottom: Dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val vm = appViewModel { SaveActionsViewModel(it.repository) }
    val collections by vm.collections.collectAsStateWithLifecycle()
    var moving by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val chosen = saves.filter { it.id in state.ids }
    Box(modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = bottom), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            state.active,
            enter = slideInVertically(spring(0.75f, Spring.StiffnessMediumLow)) { it } + fadeIn(),
            exit = slideOutVertically { it } + fadeOut(),
        ) {
            Row(
                Modifier.fillMaxWidth().floatShadow(NkShapes.card).clip(NkShapes.card).background(NK.paper).border(1.dp, NK.line, NkShapes.card).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BulkAction("folder", tr("Déplacer", "Move"), Modifier.weight(1f)) { moving = true }
                BulkAction("ios_share", tr("Partager", "Share"), Modifier.weight(1f), enabled = chosen.any { !it.isExample }) { shareSelection(context, chosen) }
                BulkAction("delete", tr("Supprimer", "Delete"), Modifier.weight(1f), danger = true) {
                    haptics.success(); UndoDeletes.deleteAll(vm.repo, chosen); state.clear()
                }
            }
        }
    }
    if (moving) PickCollectionSheet(
        current = chosen.map { it.collectionId }.distinct().singleOrNull(), collections = collections,
        onPick = { cid -> vm.moveAll(chosen.map { it.id }, cid); moving = false; state.clear() },
        onCreate = { n, e -> vm.createAndMoveAll(chosen.map { it.id }, n, e); moving = false; state.clear() },
        onDismiss = { moving = false },
    )
}

@Composable
private fun BulkAction(icon: String, label: String, modifier: Modifier, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val tint = when { !enabled -> NK.faint; danger -> NK.red; else -> NK.ink }
    Column(
        modifier.heightIn(min = 56.dp).pressScale(source, 0.94f).clip(NkShapes.tile)
            .clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        NkIcon(icon, size = 22.dp, tint = tint)
        Text(label, style = NkText.caption, color = tint)
    }
}
