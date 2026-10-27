package app.nutkin.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class GeoResult(val name: String, val address: String, val lat: Double, val lon: Double)

/**
 * Espace minimal entre deux appels, partagé par tout le processus (mutex) : Nominatim demande au plus 1 requête/s.
 * [clock] et [sleep] sont remplaçables pour les tests.
 */
class RateLimiter(
    private val minGapMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private var last = Long.MIN_VALUE / 2

    suspend fun <T> run(block: suspend () -> T): T = mutex.withLock {
        val wait = last + minGapMs - clock()
        if (wait > 0) sleep(wait)
        try { block() } finally { last = clock() }
    }

    companion object {
        /** Partagé par toutes les instances de [Geocoder] (feuille de partage, travail de fond, fiche). */
        val nominatim = RateLimiter(1_100)
    }
}

/** Résultat d'un enrichissement : trouvé, introuvable (définitif), ou pas de réseau (à réessayer). */
sealed interface EnrichResult {
    data class Found(val details: PlaceDetails) : EnrichResult
    data object NotFound : EnrichResult
    data object Offline : EnrichResult
}

/** Une réponse Nominatim détaillée (jsonv2 + addressdetails + extratags + namedetails). */
data class NominatimHit(
    val name: String,
    val names: List<String>,
    val displayName: String,
    val lat: Double,
    val lon: Double,
    val osmClass: String,
    val osmType: String,
    val addressType: String,
    val osmId: String?,
    val address: String,
    val city: String,
    val countryCode: String,
    val importance: Double,
    val extratags: Map<String, String>,
) {
    val category: PlaceCategory get() = PlaceCategory.fromOsm(osmClass, osmType, addressType)
}

/**
 * Géocodage par OpenStreetMap Nominatim : gratuit, sans clé, au plus une requête par seconde (voir [RateLimiter]).
 * Respecte la politique d'usage : User-Agent identifiable, pas de requêtes en rafale.
 */
class Geocoder(
    private val client: OkHttpClient,
    private val baseUrl: String = "https://nominatim.openstreetmap.org",
    private val limiter: RateLimiter = RateLimiter.nominatim,
    private val wikipediaBase: (String) -> String = { lang -> "https://$lang.wikipedia.org" },
) {

    /** Recherche libre (fiche, feuille de partage) : liste simple, vide en cas d'erreur. */
    suspend fun search(query: String, limit: Int = 5, lang: String = Lang.code): List<GeoResult> {
        if (query.isBlank()) return emptyList()
        val url = searchUrl(query.trim(), limit, lang, null)
        return runCatching { get(url, limited = true)?.let(::parse) }.getOrNull().orEmpty()
    }

    /** Ancienne API : coordonnées d'un lieu connu par son nom seulement. */
    suspend fun locate(place: Place): Place {
        if (place.located) return place
        val query = listOf(place.name, place.address).filter { it.isNotBlank() }.joinToString(", ")
        val hit = search(query, limit = 1).firstOrNull() ?: return place
        return place.copy(address = place.address.ifBlank { hit.address }, lat = hit.lat, lon = hit.lon)
    }

    /**
     * Complète un lieu proposé : coordonnées, adresse normalisée, genre OSM, horaires, site, téléphone, cuisine,
     * et une photo Wikipédia pour un monument, un musée, une plage, une ville… ([withPhoto]).
     *
     * Recherche orientée par [near] (la ville du texte) : d'abord dans un cadre autour d'elle, puis « nom, ville ».
     * Le meilleur résultat est choisi par [pickBest] (nom proche, genre plausible, distance) ; un résultat trop loin
     * de la ville est refusé. Une ville ou un pays déjà placé par le dictionnaire ne coûte aucune requête Nominatim.
     */
    suspend fun enrich(candidate: PlaceCandidate, near: Place? = candidate.context, withPhoto: Boolean = true): EnrichResult {
        if (candidate.name.isBlank()) return EnrichResult.NotFound
        try {
            if (candidate.kind == PlaceKind.AREA && candidate.located) {
                val photo = if (withPhoto) photoFor(candidate.name, null) else null
                return EnrichResult.Found(
                    PlaceDetails(name = candidate.name, address = candidate.address, lat = candidate.lat, lon = candidate.lon, category = candidate.category, photoUrl = photo),
                )
            }
            // un lieu déjà placé (balise TikTok) : on cherche ses détails tout autour de lui
            val anchor = if (candidate.located) Place(candidate.name, lat = candidate.lat, lon = candidate.lon) else near
            val radius = when {
                candidate.located -> 3.0
                candidate.contextIsCountry -> 1_200.0
                else -> 60.0
            }
            val q = listOf(candidate.name, candidate.address.takeIf { it.isNotBlank() && !it.equals(near?.name, true) })
                .filterNotNull().joinToString(", ")
            var hits = emptyList<NominatimHit>()
            var queried = false
            if (anchor?.located == true) {
                hits = get(searchUrl(q, 3, Lang.code, viewbox(anchor, radius)), limited = true)?.let(::parseDetailed).orEmpty()
                queried = true
            }
            var best = pickBest(candidate, anchor, radius, hits)
            if (best == null && near != null && near.name.isNotBlank() && !candidate.located) {
                hits = get(searchUrl("$q, ${near.name}", 3, Lang.code, null), limited = true)?.let(::parseDetailed).orEmpty()
                queried = true
                best = pickBest(candidate, near.takeIf { it.located }, radius, hits)
            }
            if (best == null && !queried) {
                hits = get(searchUrl(q, 3, Lang.code, null), limited = true)?.let(::parseDetailed).orEmpty()
                best = pickBest(candidate, null, radius, hits, minSimilarity = 0.8)
            }
            if (best == null) {
                // le texte disait déjà où (balise TikTok) : on garde ses coordonnées, sans détails
                return if (candidate.located) EnrichResult.Found(PlaceDetails(name = candidate.name, address = candidate.address, lat = candidate.lat, lon = candidate.lon, category = candidate.category))
                else EnrichResult.NotFound
            }
            val details = toDetails(best, candidate)
            val photo = if (withPhoto) runCatching { photoFor(candidate.name, details) }.getOrNull() else null
            return EnrichResult.Found(details.copy(photoUrl = photo))
        } catch (e: IOException) {
            return EnrichResult.Offline
        }
    }

    /**
     * Photo d'illustration, au mieux : balise OSM `image`, sinon résumé Wikipédia (balise `wikipedia`, ou le nom pour
     * un monument, un musée, une plage, un parc, une ville, un pays). Jamais pour un resto ou un bar. Null sinon.
     */
    suspend fun photoFor(name: String, details: PlaceDetails?): String? {
        details?.let { d ->
            val img = d.wikipedia
            if (img != null) {
                val lang = img.substringBefore(':', "fr").takeIf { it.length in 2..3 } ?: "fr"
                summaryThumb(lang, img.substringAfter(':'))?.let { return it }
            }
        }
        val cat = details?.category
        val landmarkLike = cat == null || cat.family == PlaceCategory.Family.TRAVEL || cat == PlaceCategory.THEATRE
        if (!landmarkLike) return null
        return summaryThumb("fr", name) ?: summaryThumb("en", name)
    }

    private suspend fun summaryThumb(lang: String, title: String): String? = runCatching {
        val t = URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8").replace("+", "_").replace("%2F", "/")
        val body = get("${wikipediaBase(lang)}/api/rest_v1/page/summary/$t".toHttpUrl(), limited = false) ?: return@runCatching null
        parseWikiThumb(body)
    }.getOrNull()

    private fun searchUrl(q: String, limit: Int, lang: String, viewbox: String?): HttpUrl =
        "$baseUrl/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", q)
            .addQueryParameter("format", "jsonv2")
            .addQueryParameter("addressdetails", "1")
            .addQueryParameter("extratags", "1")
            .addQueryParameter("namedetails", "1")
            .addQueryParameter("limit", limit.toString())
            .addQueryParameter("accept-language", lang)
            .apply { if (viewbox != null) addQueryParameter("viewbox", viewbox).addQueryParameter("bounded", "1") }
            .build()

    /** Corps de la réponse, null si elle n'est pas un succès ; IOException si pas de réseau. */
    private suspend fun get(url: HttpUrl, limited: Boolean): String? {
        val call: suspend () -> String? = {
            withContext(Dispatchers.IO) {
                val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Accept", "application/json").build()
                client.newCall(req).execute().use { res ->
                    when {
                        res.isSuccessful -> res.body?.string()
                        // limite de débit ou panne du serveur : ce n'est pas « introuvable », on réessaiera plus tard
                        res.code == 429 || res.code >= 500 -> throw IOException("HTTP ${res.code}")
                        else -> null
                    }
                }
            }
        }
        return if (limited) limiter.run(call) else call()
    }

    companion object {
        const val USER_AGENT = "Nutkin/0.1 (app Android; https://nutkin.app)"

        fun parse(json: String): List<GeoResult> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
                val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
                val display = o.optString("display_name")
                val name = o.optString("name").ifBlank { display.substringBefore(",") }
                GeoResult(name, display.substringAfter(",", "").trim(), lat, lon)
            }
        }

        /** Réponse détaillée de Nominatim (jsonv2 + addressdetails + extratags + namedetails). */
        fun parseDetailed(json: String): List<NominatimHit> {
            val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
                val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
                val display = o.optString("display_name")
                val nd = o.optJSONObject("namedetails")
                val names = buildList {
                    o.optString("name").takeIf { it.isNotBlank() }?.let(::add)
                    nd?.keys()?.forEach { k -> nd.optString(k).takeIf { it.isNotBlank() }?.let(::add) }
                }.distinct()
                val ad = o.optJSONObject("address")
                val tags = o.optJSONObject("extratags")?.let { t -> t.keys().asSequence().associateWith { t.optString(it) } }.orEmpty()
                val osmType = o.optString("osm_type").lowercase()
                val osmId = o.optString("osm_id").takeIf { it.isNotBlank() && it != "0" }?.let {
                    val t = when (osmType) { "n" -> "node"; "w" -> "way"; "r" -> "relation"; else -> osmType }
                    "$t/$it"
                }
                NominatimHit(
                    name = names.firstOrNull() ?: display.substringBefore(","),
                    names = names,
                    displayName = display,
                    lat = lat, lon = lon,
                    osmClass = o.optString("category").ifBlank { o.optString("class") },
                    osmType = o.optString("type"),
                    addressType = o.optString("addresstype"),
                    osmId = osmId,
                    address = ad?.let { formatAddress(it) } ?: display.substringAfter(",", "").trim(),
                    city = ad?.let { a -> listOf("city", "town", "village", "municipality", "suburb").firstNotNullOfOrNull { a.optString(it).takeIf(String::isNotBlank) } }.orEmpty(),
                    countryCode = ad?.optString("country_code").orEmpty(),
                    importance = o.optDouble("importance", 0.0).takeUnless { it.isNaN() } ?: 0.0,
                    extratags = tags,
                )
            }
        }

        private val numberFirst = setOf("fr", "be", "lu", "ca", "us", "gb", "ie", "au", "nz", "mc")

        /** « 14 Rue Saint-Sauveur, 75002 Paris, France » ; « Via dei Vascellari 29, 00153 Roma, Italia ». */
        fun formatAddress(a: JSONObject): String {
            val cc = a.optString("country_code").lowercase()
            val road = listOf("road", "pedestrian", "footway", "square", "place").firstNotNullOfOrNull { a.optString(it).takeIf(String::isNotBlank) }.orEmpty()
            val num = a.optString("house_number")
            val street = when {
                road.isBlank() -> ""
                num.isBlank() -> road
                cc in numberFirst -> "$num $road"
                else -> "$road $num"
            }
            val city = listOf("city", "town", "village", "municipality", "suburb").firstNotNullOfOrNull { a.optString(it).takeIf(String::isNotBlank) }.orEmpty()
            val locality = listOf(a.optString("postcode"), city).filter { it.isNotBlank() }.joinToString(" ")
            return listOf(street, locality, a.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        }

        fun parseWikiThumb(json: String): String? {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return null
            if (o.optString("type") == "disambiguation") return null
            return (o.optJSONObject("thumbnail")?.optString("source") ?: o.optJSONObject("originalimage")?.optString("source"))
                ?.takeIf { it.startsWith("https://") }
        }

        /** « minLon,maxLat,maxLon,minLat » autour d'un point. */
        fun viewbox(p: Place, radiusKm: Double): String {
            val lat = p.lat ?: 0.0
            val lon = p.lon ?: 0.0
            val dLat = radiusKm / 111.0
            val dLon = radiusKm / (111.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.05))
            return "%.5f,%.5f,%.5f,%.5f".format(java.util.Locale.ROOT, lon - dLon, (lat + dLat).coerceAtMost(90.0), lon + dLon, (lat - dLat).coerceAtLeast(-90.0))
        }

        fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a.coerceIn(0.0, 1.0)))
        }

        private val weakWords = setOf("restaurant", "ristorante", "restaurante", "resto", "cafe", "caffe", "bar", "the", "le", "la", "les", "il", "el", "da", "di", "de", "du", "des", "pizzeria", "trattoria", "osteria",
            // types de lieux : ils ne distinguent pas « Karv Steakhouse » de « London Steakhouse Co »
            "steakhouse", "steak", "house", "grill", "bistro", "bistrot", "brasserie", "bakery", "boulangerie", "patisserie",
            "ramen", "sushi", "coffee", "shop", "kitchen", "izakaya", "taqueria", "rooftop", "cocktail", "wine", "pub")

        /** 1 = même nom ; 0,85 = l'un contient l'autre ; sinon recouvrement des mots et des bigrammes. */
        fun nameSimilarity(a: String, b: String): Double {
            val fa = Gazetteer.normalize(a)
            val fb = Gazetteer.normalize(b)
            if (fa.isEmpty() || fb.isEmpty()) return 0.0
            val ca = fa.replace(" ", "")
            val cb = fb.replace(" ", "")
            if (ca == cb) return 1.0
            val (short, long) = if (ca.length <= cb.length) ca to cb else cb to ca
            if (short.length >= 4 && long.contains(short)) return 0.85
            val ta = fa.split(' ').filter { it !in weakWords }.toSet()
            val tb = fb.split(' ').filter { it !in weakWords }.toSet()
            val jaccard = if (ta.isEmpty() || tb.isEmpty()) 0.0 else ta.intersect(tb).size.toDouble() / ta.union(tb).size
            fun bigrams(s: String) = (0 until s.length - 1).map { s.substring(it, it + 2) }
            // bigrammes sur les mots qui distinguent (sans « restaurant », « steakhouse »…) quand il en reste des deux côtés
            val sa = ta.joinToString("").ifEmpty { ca }
            val sb = tb.joinToString("").ifEmpty { cb }
            val ba = bigrams(sa)
            val bb = bigrams(sb).toMutableList()
            var common = 0
            for (g in ba) if (bb.remove(g)) common++
            val dice = if (ba.isEmpty()) 0.0 else 2.0 * common / (ba.size + common + bb.size)
            return maxOf(jaccard, dice * 0.9)
        }

        private val badForVenue = setOf("highway", "boundary", "landuse", "waterway", "railway", "place")

        /**
         * Meilleure réponse pour [c] : similarité du nom (≥ [minSimilarity]), genre plausible, proche de [near]
         * (au plus [radiusKm]). Null si rien de convaincant.
         */
        fun pickBest(c: PlaceCandidate, near: Place?, radiusKm: Double, hits: List<NominatimHit>, minSimilarity: Double = 0.5): NominatimHit? {
            val addressLike = PlaceExtraction.looksLikeAddress(c.name)
            return hits.mapNotNull { h ->
                val sim = if (addressLike) 1.0 else (h.names.ifEmpty { listOf(h.name) }).maxOf { nameSimilarity(c.name, it) }
                if (sim < minSimilarity) return@mapNotNull null
                val dist = if (near?.located == true) distanceKm(near.lat!!, near.lon!!, h.lat, h.lon) else null
                if (dist != null && dist > radiusKm) return@mapNotNull null
                val cat = h.category
                val plaus = when {
                    addressLike -> if (h.osmClass in setOf("highway", "building", "place")) 1.0 else 0.6
                    c.kind == PlaceKind.AREA -> if (cat.isArea || h.osmClass == "place" || h.osmClass == "boundary") 1.0 else 0.4
                    h.osmClass in badForVenue && cat != PlaceCategory.NATURE && cat != PlaceCategory.MONUMENT -> 0.1
                    c.category != PlaceCategory.OTHER && cat == c.category -> 1.0
                    c.category != PlaceCategory.OTHER && cat.family == c.category.family -> 0.8
                    cat != PlaceCategory.OTHER -> 0.55
                    else -> 0.35
                }
                if (c.kind == PlaceKind.VENUE && plaus <= 0.1 && sim < 0.95) return@mapNotNull null
                val near01 = if (dist != null) 1.0 - (dist / radiusKm).coerceIn(0.0, 1.0) else 0.5
                h to (sim * 0.6 + plaus * 0.25 + near01 * 0.1 + h.importance.coerceIn(0.0, 1.0) * 0.05)
            }.maxByOrNull { it.second }?.first
        }

        fun toDetails(h: NominatimHit, c: PlaceCandidate): PlaceDetails {
            val t = h.extratags
            fun tag(vararg keys: String) = keys.firstNotNullOfOrNull { k -> t[k]?.takeIf { it.isNotBlank() } }.orEmpty()
            return PlaceDetails(
                name = h.name,
                address = h.address,
                lat = h.lat, lon = h.lon,
                category = h.category.takeIf { it != PlaceCategory.OTHER } ?: c.category,
                osmId = h.osmId,
                website = tag("website", "contact:website", "url"),
                phone = tag("phone", "contact:phone"),
                openingHours = tag("opening_hours"),
                cuisine = tag("cuisine").split(';').map { it.trim().replace('_', ' ') }.filter { it.isNotEmpty() }.joinToString(", "),
                photoUrl = null,
                wikipedia = tag("wikipedia").ifBlank { null },
            )
        }
    }
}
