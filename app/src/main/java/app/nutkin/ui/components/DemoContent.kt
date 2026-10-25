package app.nutkin.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.nutkin.R
import app.nutkin.ui.theme.NK

/**
 * Exemples des maquettes d'onboarding : une vraie photo (licence Unsplash, voir README « Crédits images »),
 * un compte, une légende. Un exemple par envie de l'onboarding, pour que la démo parle de ce que la personne a choisi.
 */
data class DemoVideo(
    val key: String,
    @DrawableRes val photo: Int,
    val author: String,
    val title: String,
    val tag: String,
    val place: String,
    val host: String = "tiktok.com",
    val likes: String = "12,4 k",
    val count: Int = 12,
)

object Demo {
    val videos = listOf(
        DemoVideo("cuisine", R.drawable.nk_photo_pasta, "@cuisinefacile", "Pâtes crémeuses au citron en 15 min", "#recette", "Rome"),
        DemoVideo("escapades", R.drawable.nk_photo_lisbon, "@petitsvoyages", "Lisbonne en 3 jours : mon itinéraire", "#voyage", "Lisbonne", likes = "48,1 k", count = 7),
        DemoVideo("tables", R.drawable.nk_photo_table, "@parisgourmand", "Le bistrot qu'on garde pour nous", "#restaurant", "Paris 11e", likes = "9 302", count = 5),
        DemoVideo("mouvement", R.drawable.nk_photo_run, "@courirlibre", "Ton premier 5 km en 4 semaines", "#running", "Bordeaux", likes = "21,7 k", count = 9),
        DemoVideo("inspirations", R.drawable.nk_photo_coffee, "@cafedumatin", "Latte art maison en 2 minutes", "#diy", "Lyon", likes = "6 418", count = 4),
        DemoVideo("style", R.drawable.nk_photo_style, "@dressingminimal", "Une garde-robe en 12 pièces", "#style", "Paris", likes = "33,9 k", count = 11),
    )

    fun forGoal(key: String?): DemoVideo = videos.firstOrNull { it.key == key } ?: videos.first()

    /** Photo de couverture d'une envie (onboarding). */
    @DrawableRes fun photoFor(key: String?): Int = when (key) {
        "escapades" -> R.drawable.nk_photo_roadtrip
        else -> forGoal(key).photo
    }
}

/** Photo de maquette recadrée, décorative (ignorée par TalkBack), avec en option un lent zoom. */
@Composable
fun DemoPhoto(@DrawableRes res: Int, modifier: Modifier = Modifier, alive: Boolean = false) {
    Box(modifier.clipToBounds().background(NK.video).clearAndSetSemantics { }) {
        Image(
            painterResource(res), null,
            Modifier.fillMaxSize().then(if (alive) Modifier.kenBurns() else Modifier),
            contentScale = ContentScale.Crop,
        )
    }
}
