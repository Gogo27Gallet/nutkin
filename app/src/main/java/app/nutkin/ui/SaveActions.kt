package app.nutkin.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.ui.components.UndoBar
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SaveActionsViewModel(val repo: SaveRepository) : ViewModel() {
    val collections: StateFlow<List<CollectionWithCount>> =
        repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun setCollection(id: Long, cid: Long) { viewModelScope.launch { repo.setCollection(id, cid) } }
    fun moveAll(ids: List<Long>, cid: Long) { viewModelScope.launch { ids.forEach { repo.setCollection(it, cid) } } }
    fun createAndMoveAll(ids: List<Long>, name: String, emoji: String) {
        viewModelScope.launch { val cid = repo.createCollection(name, emoji); ids.forEach { repo.setCollection(it, cid) } }
    }
    fun createAndAssign(id: Long, name: String, emoji: String) {
        viewModelScope.launch { repo.setCollection(id, repo.createCollection(name, emoji)) }
    }
}

/** État partagé des feuilles d'action : appui long sur une carte, glissement d'une ligne, « … » dans le détail. */
class SaveActionsState {
    var target by mutableStateOf<SaveEntity?>(null)
    var mode by mutableStateOf(Mode.Menu)
    enum class Mode { Menu, Collection }

    fun open(save: SaveEntity, mode: Mode = Mode.Menu) { target = save; this.mode = mode }
    fun close() { target = null }
}

@Composable
fun rememberSaveActions() = remember { SaveActionsState() }

/** Supprime avec « Annuler » (voir [UndoDeletes]). */
@Composable
fun rememberDeleter(): (SaveEntity) -> Unit {
    val repo = LocalContext.current.container.repository
    return remember(repo) { { s: SaveEntity -> UndoDeletes.delete(repo, s) } }
}

/**
 * Feuilles d'action et barre « Annuler » d'un écran. [undoBottom] : hauteur libre sous la barre (barre d'onglets, bouton fixe).
 */
@Composable
fun SaveActionsHost(state: SaveActionsState, onDeleted: () -> Unit = {}, undoBottom: Dp = navBarClearance() - 12.dp) {
    val vm = appViewModel { SaveActionsViewModel(it.repository) }
    val collections by vm.collections.collectAsStateWithLifecycle()
    UndoHost(undoBottom)
    val save = state.target ?: return
    when (state.mode) {
        SaveActionsState.Mode.Menu -> app.nutkin.ui.SaveActionsSheet(
            save, collections.index(), onDismiss = state::close,
            onAddToCollection = { state.mode = SaveActionsState.Mode.Collection },
            onDelete = { UndoDeletes.delete(vm.repo, save); state.close(); onDeleted() },
        )
        SaveActionsState.Mode.Collection -> PickCollectionSheet(
            current = save.collectionId, collections = collections,
            onPick = { vm.setCollection(save.id, it); state.close() },
            onCreate = { n, e -> vm.createAndAssign(save.id, n, e); state.close() },
            onDismiss = state::close,
        )
    }
}

/** Barre « Trouvaille supprimée · Annuler », en bas de l'écran courant. */
@Composable
fun UndoHost(bottom: Dp) {
    val p = UndoDeletes.current
    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(bottom = bottom), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(p != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            var last by remember { mutableStateOf(p) }
            if (p != null) last = p
            val cur = last ?: return@AnimatedVisibility
            UndoBar(cur.message, UndoDeletes::undo, cur, UndoDeletes.WINDOW_MS)
        }
    }
}
