package app.nutkin.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Réglage « Apparence » de Profil. */
enum class ThemeMode(val label: String) { System("Système"), Light("Clair"), Dark("Sombre") }

/**
 * Deux thèmes complets, clair et sombre. [mode] vient de Profil (« Système » par défaut : on suit le téléphone,
 * [systemDark]). [light] bascule toutes les couleurs d'un coup ; l'écrire force un mode (captures, tests).
 */
object NK {
    var mode by mutableStateOf(ThemeMode.System)
    var systemDark by mutableStateOf(true)

    var light: Boolean
        get() = when (mode) { ThemeMode.Light -> true; ThemeMode.Dark -> false; ThemeMode.System -> !systemDark }
        set(v) { mode = if (v) ThemeMode.Light else ThemeMode.Dark }

    private fun pick(l: Long, d: Long) = Color(if (light) l else d)

    val canvas get() = pick(0xFFFFFFFF, 0xFF0B0B0C)
    val surface get() = pick(0xFFF5F5F6, 0xFF1A1A1D)       // cartes, champs, puces
    val surfaceDeep get() = pick(0xFFEBEBED, 0xFF2A2A2E)   // éléments en creux, pistes
    val paper get() = pick(0xFFFFFFFF, 0xFF212125)         // feuilles, barre flottante, tuiles posées sur une carte
    val line get() = pick(0xFFE6E6E9, 0xFF2A2A2E)
    val ink get() = pick(0xFF0B0B0D, 0xFFFFFFFF)
    val onInk get() = pick(0xFFFFFFFF, 0xFF0B0B0C)
    val ink2 get() = pick(0xFF2B2B30, 0xFFE4E4E8)
    val muted get() = pick(0xFF86868E, 0xFF9C9CA5)
    val faint get() = pick(0xFFB4B4BB, 0xFF5E5E66)
    val blue get() = pick(0xFF2F6BFF, 0xFF5B8CFF)
    val blueSoft get() = pick(0xFFE8EFFF, 0xFF16213B)
    val greenSoft get() = pick(0xFFE3F7EA, 0xFF14301F)
    val red get() = pick(0xFFE5483D, 0xFFFF6B5E)
    val redSoft get() = pick(0xFFFDE9E7, 0xFF3A1C19)
    val scrim get() = pick(0x990B0B0D, 0xB3000000)

    // constantes
    val green = Color(0xFF1FBF5B)
    val white = Color(0xFFFFFFFF)
    val black = Color(0xFF0B0B0D)
    val video = Color(0xFF15151A)         // faux écran de vidéo dans les maquettes
}

/** Couleurs fixes des maquettes (faux téléphones) : elles ne suivent pas le thème. */
object Mock {
    val ink = Color(0xFF0B0B0D)
    val surface = Color(0xFFF5F5F6)
    val deep = Color(0xFFEBEBED)
    val line = Color(0xFFE6E6E9)
    val muted = Color(0xFF86868E)
    val white = Color(0xFFFFFFFF)
}

object Space {
    val gutter = 20.dp
    val touchMin = 48.dp
    val navBarHeight = 68.dp
    val topFree = 40.dp
    val bottomFree = 24.dp
}
