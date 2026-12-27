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

    // Blanc en clair, noir en sombre ; des gris neutres et une seule couleur vive, l'orange.
    val canvas get() = pick(0xFFFFFFFF, 0xFF000000)
    val surface get() = pick(0xFFF4F4F5, 0xFF1C1C1E)       // cartes, champs, puces
    val surfaceDeep get() = pick(0xFFEAEAEC, 0xFF2C2C2E)   // éléments en creux, pistes
    val paper get() = pick(0xFFFFFFFF, 0xFF242426)         // feuilles, barre du bas, tuiles posées sur une carte
    val line get() = pick(0xFFE6E6E9, 0xFF343436)
    val ink get() = pick(0xFF171412, 0xFFF5F5F7)
    val onInk get() = pick(0xFFFFFFFF, 0xFF000000)
    val ink2 get() = pick(0xFF35312E, 0xFFE2E2E5)
    val muted get() = pick(0xFF7E7A76, 0xFF9D9DA3)
    val faint get() = pick(0xFFB7B4B1, 0xFF5C5C62)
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
