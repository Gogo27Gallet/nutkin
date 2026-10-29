package app.nutkin.ui.map

import org.json.JSONArray
import org.json.JSONObject

/**
 * Qualité de départ envoyée à la carte (plus aucun réglage : la carte s'adapte toute seule). « lite » d'office sur un
 * téléphone modeste (peu de mémoire, Android ancien) ; sinon « auto » : qualité complète, qui se réajuste d'elle-même
 * si les images sont lentes.
 */
object MapQualityPolicy {
    fun resolve(lowRam: Boolean, memoryClassMb: Int, sdk: Int): String =
        if (lowRam || memoryClassMb in 1..192 || sdk < 29) "lite" else "auto"
}

/** Position de caméra gardée d'une visite de l'onglet à l'autre (et après une rotation). */
data class MapCamera(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double = 0.0, val pitch: Double = 0.0)

/** Événements reçus de la carte (JS → Kotlin). */
sealed interface MapEvent {
    data object Loaded : MapEvent
    data class Ready(val quality: String) : MapEvent
    /** Première image complète : le globe embarqué (fond, frontières, étiquettes) et les épingles sont dessinés. Sans réseau. */
    data object Idle : MapEvent
    /** Le style détaillé (CARTO / OpenFreeMap) est ajouté au globe embarqué : informatif, la carte s'affichait déjà. */
    data object Detail : MapEvent
    data class Select(val id: String) : MapEvent
    data object Deselect : MapEvent
    data class Camera(val camera: MapCamera) : MapEvent
    data class Bearing(val bearing: Float) : MapEvent
    data class Lite(val on: Boolean, val auto: Boolean) : MapEvent
    data class Fail(val reason: String) : MapEvent
    /** Produit côté Kotlin seulement : le moteur de rendu a planté et une WebView neuve a été relancée (la page redémarre). */
    data object Recovered : MapEvent
    data object Ignored : MapEvent

    companion object {
        /** Lecture tolérante : un message mal formé est ignoré, jamais exécuté. */
        fun parse(json: String): MapEvent {
            val e = runCatching { JSONObject(json) }.getOrNull() ?: return Ignored
            return when (e.optString("type")) {
                "loaded" -> Loaded
                "ready" -> Ready(e.optString("quality", "full"))
                "idle" -> Idle
                "detail" -> Detail
                "select" -> e.optString("id").takeIf { it.isNotEmpty() }?.let { Select(it) } ?: Ignored
                "deselect" -> Deselect
                "camera" -> {
                    val lat = e.optDouble("lat"); val lon = e.optDouble("lon"); val zoom = e.optDouble("zoom")
                    if (lat.isNaN() || lon.isNaN() || zoom.isNaN()) Ignored
                    else Camera(MapCamera(lat, lon, zoom, e.optDouble("bearing", 0.0), e.optDouble("pitch", 0.0)))
                }
                "bearing" -> Bearing(e.optDouble("bearing", 0.0).toFloat())
                "lite" -> Lite(e.optBoolean("on"), e.optBoolean("auto"))
                "styleError" -> Fail("style")
                "fatal" -> Fail(e.optString("reason", "fatal"))
                else -> Ignored // tilesError, contextLost, userInteracted
            }
        }
    }
}

/**
 * Appels à renvoyer à la page quand elle redémarre (voir [MapCommandQueue.replayRemembered]) : l'état que l'hôte ne rejoue
 * pas lui-même (épingles et sélection ont leur propre mémoire). Chaque nom garde son dernier appel.
 */
private val REMEMBERED = setOf("setRoute", "setPadding", "setTilt", "setLang", "setUserLocation")

/**
 * Ce qu'il faut envoyer à la page quand l'apparence change à chaud. La carte est toujours en satellite : le thème clair /
 * sombre n'y change rien (palette, imagerie et étiquettes sont celles du satellite), donc `setLook` n'est plus envoyé (il
 * faisait recréer l'imagerie pour rien) ; seule la qualité, si elle a changé, est transmise. [prev] vaut null avant l'init.
 */
internal object MapLookPolicy {
    fun calls(prev: Pair<Boolean, String>?, quality: String): List<Pair<String, Any?>> =
        if (prev == null || prev.second == quality) emptyList()
        else listOf("setQuality" to if (quality == "lite") "lite" else "full")
}

/**
 * File des appels Kotlin → JS. Tant que la page n'est pas prête, les appels attendent ; un appel « d'état »
 * (épingles, sélection, marge, apparence, itinéraire) remplace le précédent du même nom, les ordres de caméra ne gardent
 * que le dernier. Les autres appels sont bornés à [MAX_PENDING] (les plus anciens tombent). Après [close] plus rien ne
 * part (WebView détruite : pas d'evaluateJavascript sur un objet mort).
 */
class MapCommandQueue(private val run: (String) -> Unit) {
    private val pending = LinkedHashMap<String, String>()
    /** Dernier appel de chaque état à rejouer sur une page neuve (survit à [reset], pas à [close]). */
    private val remembered = LinkedHashMap<String, String>()
    private var seq = 0
    var ready = false
        private set
    var closed = false
        private set

    fun send(fn: String, vararg args: Any?) {
        if (closed) return
        val call = jsCall(fn, *args)
        if (fn in REMEMBERED) remembered[fn] = call
        dispatch(fn, call)
    }

    private fun dispatch(fn: String, call: String) {
        if (!ready) {
            val key = when (fn) { in CAMERA -> "camera"; in STATE -> fn; else -> fn + "#" + seq++ }
            pending.remove(key)
            pending[key] = call
            // file bornée : au-delà, les plus anciens appels tombent (jamais l'init)
            while (pending.size > MAX_PENDING) {
                val oldest = pending.keys.firstOrNull { it != "init" } ?: break
                pending.remove(oldest)
            }
            return
        }
        run(call)
    }

    /**
     * Page neuve après un plantage du moteur de rendu : renvoie l'itinéraire, la marge basse, l'inclinaison, la langue et
     * la position de l'utilisateur tels qu'ils étaient (à appeler après [reset] et l'init).
     */
    fun replayRemembered() {
        if (closed) return
        remembered.toList().forEach { (fn, call) -> dispatch(fn, call) }
    }

    /** La page a chargé map.js : on vide la file dans l'ordre (init d'abord). */
    fun open() {
        if (closed) return
        ready = true
        val calls = pending.values.toList()
        pending.clear()
        calls.sortedBy { if (it.contains("NutkinMap.init(")) 0 else 1 }.forEach(run)
    }

    /** Nouvelle page (rechargement après plantage) : on attend de nouveau « loaded ». */
    fun reset() { ready = false; pending.clear() }

    fun close() { closed = true; ready = false; pending.clear(); remembered.clear() }

    val size: Int get() = pending.size

    private companion object {
        const val MAX_PENDING = 64
        val CAMERA = setOf("flyTo", "fitBounds", "lookAt", "resetNorth", "panTo")
        val STATE = setOf("init", "setPins", "setSelected", "setPadding", "setLook", "setQuality", "pause", "resume", "setUserLocation", "setTilt", "setLang", "setSaver", "setRoute")
    }
}

/**
 * Appels JS facultatifs : une page qui ne les connaît pas (ancienne version de map.js) les ignore, sans erreur dans la console.
 *
 * - `NutkinMap.setSaver(on)` : l'économie de batterie du téléphone vient de changer (l'état de départ est dans l'option
 *   `saver` d'`init`) ;
 * - `NutkinMap.trimMemory(level)` : Android manque de mémoire (`ComponentCallbacks2.TRIM_MEMORY_*`, ≥ 15 seulement) ; la
 *   page peut vider ses caches de tuiles.
 *
 * Options d'`init` facultatives ajoutées par le natif (voir [MapDeviceInfo]) : `refreshHz`, `cores`, `memMb`, `saver`.
 */
private val OPTIONAL_JS = setOf("setSaver", "trimMemory")

/** Appel JavaScript sûr : chaque argument passe par JSON (chaînes échappées), jamais de texte brut évalué. */
internal fun jsCall(fn: String, vararg args: Any?): String {
    require(fn.isNotEmpty() && fn.all { it.isLetterOrDigit() })
    val a = args.joinToString(",") { v ->
        when (v) {
            null -> "null"
            is String -> JSONObject.quote(v)
            is Boolean -> v.toString()
            is Number -> if (v.toDouble().isFinite()) v.toString() else "null"
            is JSONObject, is JSONArray -> v.toString()
            else -> JSONObject.quote(v.toString())
        }
    }
    return if (fn in OPTIONAL_JS) "window.NutkinMap&&NutkinMap.$fn&&NutkinMap.$fn($a);" else "window.NutkinMap&&NutkinMap.$fn($a);"
}

/** Une épingle à coordonnée NaN / infinie est écartée (JSONObject.put lèverait une exception et ferait planter l'écran). */
internal fun pinsJson(pins: List<MapPin>): JSONArray = JSONArray().apply {
    pins.filter { it.lat.isFinite() && it.lon.isFinite() }.forEach { p ->
        put(JSONObject().put("id", p.key).put("lat", p.lat).put("lon", p.lon).put("emoji", p.emoji).put("title", p.title).put("subtitle", p.subtitle).put("photo", p.photo ?: ""))
    }
}
