package app.nutkin.ui.places

import app.nutkin.core.Gazetteer
import app.nutkin.core.PlaceCategory
import app.nutkin.core.GeoResult
import app.nutkin.data.PlaceEnrich
import app.nutkin.data.PlaceWithSave
import app.nutkin.data.SaveEntity
import app.nutkin.data.SavePlaceEntity
import app.nutkin.data.SaveRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.Normalizer
import java.util.Locale

/** Devine la catégorie d'un lieu sans réseau : le nom, puis le dictionnaire (ville, pays), puis le texte, puis la playlist. */
object CategoryGuess {
    private val bySlug = mapOf(
        "tables" to PlaceCategory.RESTAURANT, "cuisine" to PlaceCategory.RESTAURANT, "shopping" to PlaceCategory.SHOP,
        "culture" to PlaceCategory.MUSEUM, "mouvement" to PlaceCategory.GYM,
    )

    fun guess(name: String, context: String = "", slug: String = "", gazetteer: Gazetteer? = Gazetteer.default): PlaceCategory {
        PlaceCategory.hintFromText(Gazetteer.normalize(name))?.let { return it }
        when (gazetteer?.kindOf(name)) {
            Gazetteer.KIND_CITY -> return PlaceCategory.CITY
            Gazetteer.KIND_COUNTRY -> return PlaceCategory.COUNTRY
        }
        PlaceCategory.hintFromText(Gazetteer.normalize(context))?.let { return it }
        return bySlug[slug] ?: PlaceCategory.OTHER
    }
}

internal fun fold(s: String): String =
    Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").replace('’', '\'')

/**
 * Un lieu tel que l'interface l'affiche. Une vidéo peut en avoir plusieurs (une épingle par lieu).
 * Les champs facultatifs (note, prix, horaires, site, téléphone) ne s'affichent que s'ils sont connus.
 */
data class PlaceUi(
    /** Identifiant stable du lieu (clé des listes, des épingles). */
    val key: String,
    val saveId: Long,
    val name: String,
    val address: String = "",
    val city: String = "",
    val country: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val category: PlaceCategory = PlaceCategory.OTHER,
    val rating: Double? = null,
    val price: String? = null,
    val openingHours: String? = null,
    val website: String? = null,
    val phone: String? = null,
    /** Photo du lieu, sinon la vignette de la vidéo. */
    val photo: Any? = null,
    val collectionId: Long? = null,
    /** En cours de localisation (feuille de partage). */
    val locating: Boolean = false,
    /** Gardé (true) ou écarté par l'utilisateur dans la feuille de partage. */
    val kept: Boolean = true,
    /** Identifiant côté données (null tant qu'il n'est qu'une proposition). */
    val placeId: Long? = null,
) {
    val located: Boolean get() = lat != null && lon != null
    /** « Restaurant · Lisbonne » */
    val meta: String get() = listOfNotNull(category.label, city.takeIf { it.isNotBlank() && !it.equals(name, true) }).joinToString(" · ")
    /** « Restaurant · 4,7 · €€ » (comme une fiche de lieu). */
    val details: String get() = listOfNotNull(
        category.label,
        rating?.let { String.format(app.nutkin.core.Lang.locale, "%.1f", it) + " ★" },
        price,
        city.takeIf { it.isNotBlank() && !it.equals(name, true) },
    ).joinToString(" · ")
}

/** Ville et pays d'après une adresse libre (« Rua X, Alfama, Lisboa, 1100-001, Portugal »). */
object PlaceText {
    private val postal = Regex("^[A-Z]{0,2}-?\\d[\\d\\s-]{2,}[A-Z]{0,3}$")
    private val arrondissement = Regex("\\s+\\d{1,2}(e|er|ème|eme)$", RegexOption.IGNORE_CASE)

    fun parts(address: String): List<String> =
        address.split(',').map { it.trim() }.filter { it.isNotEmpty() && !postal.matches(it) && it.any(Char::isLetter) }
            .filterNot { it.first().isDigit() && it.length < 12 }

    fun city(address: String, name: String = "", category: PlaceCategory = PlaceCategory.OTHER): String {
        if (category == PlaceCategory.CITY || category == PlaceCategory.REGION) return name.replace(arrondissement, "")
        val p = parts(address)
        val raw = when {
            p.isEmpty() -> ""
            p.size == 1 -> p[0]
            p.size == 2 -> p[0]
            else -> p[p.size - 2]
        }
        return raw.replace(arrondissement, "")
    }

    fun country(address: String): String = parts(address).let { if (it.size >= 2) it.last() else "" }
}

/** Un lieu en base → ce que l'interface affiche. [save] : sa trouvaille (playlist, vignette de repli). */
fun SavePlaceEntity.toUi(save: SaveEntity?): PlaceUi {
    val cat = categoryEnum.takeIf { it != PlaceCategory.OTHER } ?: CategoryGuess.guess(name, "", "", null)
    val city = when {
        cat == PlaceCategory.CITY || cat == PlaceCategory.REGION -> name
        context.isNotBlank() && Gazetteer.default?.kindOf(context) != Gazetteer.KIND_COUNTRY -> context
        else -> PlaceText.city(address, name, cat)
    }
    return PlaceUi(
        key = "p$id", saveId = saveId, name = name, address = address, city = city,
        country = PlaceText.country(address).ifBlank { context.takeIf { Gazetteer.default?.kindOf(it) == Gazetteer.KIND_COUNTRY }.orEmpty() },
        lat = lat, lon = lon, category = cat,
        openingHours = openingHours.ifBlank { null }, website = website.ifBlank { null }, phone = phone.ifBlank { null },
        photo = photoUrl, collectionId = save?.collectionId, locating = enrichStatus == PlaceEnrich.PENDING && !located, placeId = id,
    )
}

fun List<PlaceWithSave>.toUi(): List<PlaceUi> = map { it.place.toUi(it.save) }

/** Tous les lieux, prêts à afficher (carte, onglet Lieux, voyages). */
fun SaveRepository.placesUi(): Flow<List<PlaceUi>> = observePlaces().map { it.toUi() }

/** Résultat de recherche de lieu (Nominatim) prêt à afficher. */
fun GeoResult.toPlaceUi(saveId: Long = 0): PlaceUi {
    val cat = CategoryGuess.guess(name, address)
    return PlaceUi("g$lat,$lon", saveId, name, address, PlaceText.city(address, name, cat), PlaceText.country(address), lat, lon, cat)
}

