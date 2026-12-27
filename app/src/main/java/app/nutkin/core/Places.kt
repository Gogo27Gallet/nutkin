package app.nutkin.core

/** Un lieu repéré dans une vidéo. Les coordonnées viennent du géocodage, ou de la page elle-même. */
data class Place(
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
) {
    val located: Boolean get() = lat != null && lon != null
}

/** Lieu précis (resto, musée, plage…) ou zone (ville, région, pays). */
enum class PlaceKind { VENUE, AREA }

/** D'où vient un lieu proposé. Stocké en base par son nom : ne pas renommer. */
enum class PlaceSource {
    /** Balise de lieu TikTok (`poi`). */
    TIKTOK_POI,
    /** Balises « place » / JSON-LD d'une page web. */
    PAGE,
    /** 📍, « Adresse : », « Where: »… */
    MARKER,
    /** Élément de liste numérotée ou à puces (« 1. Tonnarello »). */
    LIST,
    /** @compte cité dans une légende qui parle de restos, bars… (confiance faible). */
    MENTION,
    /** Ville, pays ou destination du dictionnaire embarqué. */
    GAZETTEER,
    /** Hashtag reconnu (#lisbonne, #parisfood). */
    HASHTAG,
    /** Ajouté à la main (recherche). */
    USER,
    /** Cité par l'analyse IA (optionnelle) du texte. */
    AI,
    ;

    companion object { fun fromName(n: String?) = entries.firstOrNull { it.name == n } ?: USER }
}

/** Ce que le géocodage (Nominatim, Wikipédia) a appris sur un lieu. Champs vides = inconnus. */
data class PlaceDetails(
    val name: String = "",
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val category: PlaceCategory = PlaceCategory.OTHER,
    /** « node/123 », « way/456 », « relation/789 ». */
    val osmId: String? = null,
    val website: String = "",
    val phone: String = "",
    val openingHours: String = "",
    val cuisine: String = "",
    val photoUrl: String? = null,
    /** Balise OSM `wikipedia` (« fr:Tour Eiffel »). */
    val wikipedia: String? = null,
)

/**
 * Un lieu proposé par [PlaceExtractor.extractAll], avant d'être rangé.
 * [context] : la ville (ou le pays, [contextIsCountry]) citée ailleurs dans le même texte, pour orienter le
 * géocodage (« Two Sizes » + « Rome »). [category] : meilleur genre connu (mots du texte, puis OSM).
 * [position] : index dans le texte (ordre d'affichage). [details] : résultat du géocodage, s'il a eu lieu.
 */
data class PlaceCandidate(
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val kind: PlaceKind = PlaceKind.VENUE,
    val confidence: Float = 0.5f,
    val source: PlaceSource = PlaceSource.USER,
    val context: Place? = null,
    val contextIsCountry: Boolean = false,
    val category: PlaceCategory = if (kind == PlaceKind.AREA) PlaceCategory.CITY else PlaceCategory.OTHER,
    val position: Int = 0,
    val details: PlaceDetails? = null,
) {
    val located: Boolean get() = lat != null && lon != null

    /** Clé de dédoublonnage : nom replié, sans espaces. */
    val key: String get() = keyOf(name)

    /** Genre à afficher : celui d'OSM s'il est connu, sinon l'indice du texte. */
    val displayCategory: PlaceCategory get() = details?.category?.takeIf { it != PlaceCategory.OTHER } ?: category

    fun toPlace() = Place(name, address, lat, lon)

    /** Applique un résultat de géocodage sans perdre ce que le texte disait déjà (coordonnées d'un dictionnaire, adresse). */
    fun withDetails(d: PlaceDetails): PlaceCandidate = copy(
        details = d,
        lat = lat ?: d.lat,
        lon = if (lat != null) lon else d.lon,
        address = address.ifBlank { d.address },
        category = d.category.takeIf { it != PlaceCategory.OTHER } ?: category,
    )

    companion object {
        fun keyOf(name: String) = Gazetteer.normalize(name).replace(" ", "")

        /** Un lieu déjà connu (balise TikTok, recherche manuelle) vu comme une proposition. */
        fun fromPlace(p: Place, source: PlaceSource = PlaceSource.USER, gazetteer: Gazetteer? = Gazetteer.default): PlaceCandidate {
            val info = PlaceExtraction.areaInfo(p.name, gazetteer)
            return PlaceCandidate(
                name = p.name, address = p.address, lat = p.lat ?: info?.third?.lat, lon = if (p.lat != null) p.lon else info?.third?.lon,
                kind = info?.first ?: PlaceKind.VENUE, confidence = if (source == PlaceSource.USER) 1f else 0.95f, source = source,
                category = info?.second ?: PlaceCategory.OTHER, position = -1,
            )
        }
    }
}

/**
 * Repère des lieux dans une légende, sans IA.
 * - [fromCaption] : un seul lieu (ancien comportement : marqueur explicite, sinon lieu connu du dictionnaire).
 * - [extractAll] : tous les lieux d'une vidéo « 4 adresses à Rome » (marqueurs, listes, @comptes, villes, hashtags).
 */
object PlaceExtractor {
    private val pin = Regex("[\\x{1F4CD}\\x{1F4CC}\\x{1F5FA}]\\uFE0F?\\s*([^\\n\\r#@|•\\x{1F300}-\\x{1FAFF}]{3,80})")
    private val labelled = Regex(
        "(?i)\\b(?:adresse|lieu|localisation|où|ou|where|location|address|spot)\\s*[:：]\\s*([^\\n\\r#@|•\\x{1F300}-\\x{1FAFF}]{3,80})",
    )

    /** Un marqueur explicite (📍, « Adresse : »…) donne le nom ; sinon on cherche un lieu connu dans le texte. */
    fun fromCaption(text: String?, gazetteer: Gazetteer? = Gazetteer.default): Place? {
        if (text.isNullOrBlank()) return null
        val raw = pin.find(text)?.groupValues?.get(1) ?: labelled.find(text)?.groupValues?.get(1)
        if (raw != null) {
            val name = raw.trim().trimEnd('.', ',', ';', ':', '!', '-', '–', ' ').replace(Regex("\\s+"), " ")
            if (name.length >= 3 && name.any { it.isLetter() }) {
                // « 📍 Pastéis de Belém, Lisbonne » : on essaie le nom entier, puis chaque morceau, puis tout le texte du repère.
                val known = gazetteer?.lookup(name)
                    ?: name.split(',').map { it.trim() }.firstNotNullOfOrNull { gazetteer?.lookup(it) }
                    ?: gazetteer?.find(name)
                return if (known != null) known.copy(name = name.take(60).takeIf { known.name.length < name.length && !name.contains(',') } ?: known.name)
                else Place(name)
            }
        }
        return gazetteer?.find(text)
    }

    /**
     * Tous les lieux d'un texte (titre + légende + texte partagé), dans l'ordre du texte et sans doublons.
     * [poi] : lieu donné par la plateforme (balise TikTok, balises « place » d'une page), placé en tête.
     * Prudent : une liste n'est lue comme une liste de lieux que si le texte parle de lieux (restos, spots, une ville…),
     * jamais pour une recette (« 1. 200 g de farine »). [author] : compte de l'auteur, lu comme le lieu quand c'est lui
     * (« karv_london » sous « The best steakhouse in london »). Voir [PlaceExtraction].
     */
    fun extractAll(
        text: String?, gazetteer: Gazetteer? = Gazetteer.default, poi: Place? = null, poiSource: PlaceSource = PlaceSource.TIKTOK_POI,
        author: String? = null, transcript: String = "",
    ): List<PlaceCandidate> = PlaceExtraction.extract(text, gazetteer, poi, poiSource, author, transcript)

    /**
     * Sélection proposée par défaut, alignée sur [candidates] : les lieux précis assez sûrs (≥ 0,5) ; les villes et
     * pays seulement s'il n'y a aucun lieu précis (« Lisbonne, Porto et Faro »), et un pays seulement sans ville.
     * Au plus [max] lieux cochés.
     */
    fun defaultSelection(candidates: List<PlaceCandidate>, max: Int = 15): List<Boolean> {
        val venues = candidates.count { it.kind == PlaceKind.VENUE && it.confidence >= 0.5f }
        val hasCity = candidates.any { it.kind == PlaceKind.AREA && it.category != PlaceCategory.COUNTRY && it.confidence >= 0.5f }
        var left = max
        return candidates.map { c ->
            val on = when {
                c.source == PlaceSource.USER -> true
                c.kind == PlaceKind.VENUE -> c.confidence >= 0.5f
                venues > 0 -> false
                c.confidence < 0.5f -> false
                c.category == PlaceCategory.COUNTRY && hasCity -> false
                else -> true
            }
            if (on && left > 0) { left--; true } else false
        }
    }
}
