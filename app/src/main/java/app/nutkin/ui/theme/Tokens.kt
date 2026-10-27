package app.nutkin.ui.theme

import app.nutkin.core.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Réglage « Apparence » de Profil. */
enum class ThemeMode(private val fr: String, private val en: String) {
    System("Système", "System"), Light("Clair", "Light"), Dark("Sombre", "Dark");

    val label: String get() = tr(fr, en)
}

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

    // Palette chaude : crème et noisette en clair, brun très sombre en sombre ; une seule couleur vive, l'orange.
    val canvas get() = pick(0xFFFBF7F0, 0xFF13100D)
    val surface get() = pick(0xFFF3ECE1, 0xFF201B16)       // cartes, champs, puces
    val surfaceDeep get() = pick(0xFFE9E0D2, 0xFF2D261F)   // éléments en creux, pistes
    val paper get() = pick(0xFFFFFDF9, 0xFF27211B)         // feuilles, barre du bas, tuiles posées sur une carte
    val line get() = pick(0xFFE8DFD1, 0xFF342C24)
    val ink get() = pick(0xFF231C15, 0xFFF7F0E6)
    val onInk get() = pick(0xFFFFFDF9, 0xFF13100D)
    val ink2 get() = pick(0xFF3D342B, 0xFFE6DDD1)
    val muted get() = pick(0xFF8C8073, 0xFFA69888)
    val faint get() = pick(0xFFBDB1A2, 0xFF67594B)
    /** La couleur de Nutkin : boutons principaux, sélection, liens, épingles. */
    val accent get() = pick(0xFFE8590C, 0xFFFF7A33)
    val accentSoft get() = pick(0xFFFDE8DA, 0xFF3A2416)
    val greenSoft get() = pick(0xFFE5F4E3, 0xFF15301B)
    val red get() = pick(0xFFD83A2E, 0xFFFF6B5E)
    val redSoft get() = pick(0xFFFBE6E2, 0xFF3A1C19)
    val scrim get() = pick(0x99231C15, 0xB3000000)

    // constantes
    val green = Color(0xFF1FBF5B)
    val white = Color(0xFFFFFFFF)
    val black = Color(0xFF17120E)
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
    val navBarHeight = 64.dp
    val topFree = 40.dp
    val bottomFree = 24.dp
}
