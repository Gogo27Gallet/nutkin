package app.nutkin.data

import android.content.Context
import app.nutkin.core.Game
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Noisettes, série, coffre, défi : gardés sur le téléphone, partagés entre l'app et la feuille de partage. */
class GameStore(private val context: Context) {
    private val sp = context.getSharedPreferences("nutkin_game", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(Game.decode(sp.getString("game", null)))
    val state: StateFlow<Game> = _state.asStateFlow()
    val value: Game get() = _state.value

    /** Applique [change] (null : rien à faire) et garde le résultat. */
    @Synchronized
    fun update(change: (Game) -> Game?): Boolean {
        val g = change(_state.value) ?: return false
        _state.value = g
        sp.edit().putString("game", g.encode()).apply()
        StreakReminder.schedule(context, g)
        return true
    }

    fun earn(action: Game.Action) { update { it.earn(action) } }

    fun clear() {
        sp.edit().clear().apply()
        _state.value = Game()
        StreakReminder.set(context, false)
    }
}
