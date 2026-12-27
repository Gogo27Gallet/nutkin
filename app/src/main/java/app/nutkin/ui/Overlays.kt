package app.nutkin.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nutkin.ui.components.RevealPin
import app.nutkin.ui.screens.WeekStory

/** Les moments plein écran (bilan, adresses qui tombent) : dessinés au-dessus de la barre du bas. */
sealed interface Overlay {
    data class Recap(val story: WeekStory) : Overlay
    data class Reveal(val pins: List<RevealPin>, val emoji: String, val saveId: Long) : Overlay
}

object Overlays {
    var current by mutableStateOf<Overlay?>(null)
}
