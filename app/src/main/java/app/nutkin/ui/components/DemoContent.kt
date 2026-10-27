package app.nutkin.ui.components

import app.nutkin.core.tr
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
    val likes: String = tr("12,4 k", "12.4K"),
    val count: Int = 12,
)

object Demo {
    val videos get() = listOf(
        DemoVideo("cuisine", R.drawable.nk_photo_pasta, tr("@cuisinefacile", "@easycooking"), tr("Pâtes crémeuses au citron en 15 min", "Creamy lemon pasta in 15 min"), tr("#recette", "#recipe"), "Rome"),
        DemoVideo("escapades", R.drawable.nk_photo_lisbon, tr("@petitsvoyages", "@littletrips"), tr("Lisbonne en 3 jours : mon itinéraire", "Lisbon in 3 days: my itinerary"), tr("#voyage", "#travel"), tr("Lisbonne", "Lisbon"), likes = tr("48,1 k", "48.1K"), count = 7),
        DemoVideo("tables", R.drawable.nk_photo_table, tr("@parisgourmand", "@parisfoodie"), tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), "#restaurant", tr("Paris 11e", "Paris 11th"), likes = tr("9 302", "9,302"), count = 5),
        DemoVideo("mouvement", R.drawable.nk_photo_run, tr("@courirlibre", "@runfree"), tr("Ton premier 5 km en 4 semaines", "Your first 5K in 4 weeks"), "#running", "Bordeaux", likes = tr("21,7 k", "21.7K"), count = 9),
        DemoVideo("inspirations", R.drawable.nk_photo_coffee, tr("@cafedumatin", "@morningcoffee"), tr("Latte art maison en 2 minutes", "Homemade latte art in 2 minutes"), "#diy", "Lyon", likes = tr("6 418", "6,418"), count = 4),
        DemoVideo("style", R.drawable.nk_photo_style, tr("@dressingminimal", "@minimalcloset"), tr("Une garde-robe en 12 pièces", "A 12-piece wardrobe"), "#style", "Paris", likes = tr("33,9 k", "33.9K"), count = 11),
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
