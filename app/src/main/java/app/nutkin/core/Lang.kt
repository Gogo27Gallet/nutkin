package app.nutkin.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

/**
 * Langue de l'interface : français si le téléphone est en français, anglais pour tout le reste (le marché principal).
 * Profil peut l'imposer ([apply]). Lue par [tr] partout : un changement redessine l'écran tout de suite.
 */
object Lang {
    /** "fr" ou "en". */
    var code by mutableStateOf(detect())
        private set
    val fr: Boolean get() = code == "fr"
    /** Langue d'affichage des dates et nombres. */
    val locale: Locale get() = if (fr) Locale.FRANCE else Locale.US

    fun detect(): String = if (Locale.getDefault().language == "fr") "fr" else "en"

    /** [choice] : "fr", "en", ou null pour suivre le téléphone. */
    fun apply(choice: String?) { code = if (choice == "fr" || choice == "en") choice else detect() }
}

/** Le texte dans la langue de l'interface : [fr] en français, [en] sinon. */
fun tr(fr: String, en: String): String = if (Lang.fr) fr else en

/** Accord en nombre : en français le pluriel commence à 2 (« 0 trouvaille »), en anglais tout sauf 1 (« 0 finds »). */
fun plural(n: Int, frOne: String, frMany: String, enOne: String, enMany: String): String =
    if (Lang.fr) (if (n > 1) frMany else frOne) else (if (n == 1) enOne else enMany)
