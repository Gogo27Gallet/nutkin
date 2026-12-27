package app.nutkin.ui.places

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Favori ★ et « fait » ✓ d'une trouvaille (colonnes SaveEntity.favorite / done). L'écran change tout de suite
 * (valeur optimiste) puis la base confirme.
 */
class SaveFlags(private val repo: SaveRepository) {
    private val fav = mutableStateMapOf<Long, Boolean>()
    private val dn = mutableStateMapOf<Long, Boolean>()

    fun favorite(s: SaveEntity): Boolean = fav[s.id] ?: s.favorite
    fun done(s: SaveEntity): Boolean = dn[s.id] ?: s.done

    fun setFavorite(s: SaveEntity, on: Boolean) {
        fav[s.id] = on
        scope.launch { runCatching { repo.setFavorite(s.id, on) }; kotlinx.coroutines.delay(400); fav.remove(s.id) }
    }
    fun setDone(s: SaveEntity, on: Boolean) {
        dn[s.id] = on
        scope.launch { runCatching { repo.setDone(s.id, on) }; kotlinx.coroutines.delay(400); dn.remove(s.id) }
    }
    fun toggleFavorite(s: SaveEntity) {
        app.nutkin.data.Analytics.feature("favorite")
        setFavorite(s, !favorite(s))
    }

    fun toggleDone(s: SaveEntity) {
        app.nutkin.data.Analytics.feature("done")
        setDone(s, !done(s))
    }

    private companion object { val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
}

@Composable
fun rememberSaveFlags(): SaveFlags {
    val repo = LocalContext.current.container.repository
    return remember(repo) { SaveFlags(repo) }
}
