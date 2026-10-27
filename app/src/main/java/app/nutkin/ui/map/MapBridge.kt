package app.nutkin.ui.map

import app.nutkin.core.tr
import org.json.JSONArray
import org.json.JSONObject

/** Réglage « Carte » de Profil. */
enum class MapQuality(private val fr: String, private val en: String) {
    Auto("Auto", "Auto"), Lite("Légère", "Light"), Full("Complète", "Full");

    val label: String get() = tr(fr, en)
}

/**
 * Qualité envoyée à la carte. « Auto » devient « lite » d'office sur un téléphone modeste (peu de mémoire, Android ancien) ;
 * sinon la carte commence en qualité complète et passe d'elle-même en légère si ses premières images sont lentes.
 */
object MapQualityPolicy {
    fun resolve(pref: MapQuality, lowRam: Boolean, memoryClassMb: Int, sdk: Int): String = when (pref) {
        MapQuality.Full -> "full"
        MapQuality.Lite -> "lite"
        MapQuality.Auto -> if (lowRam || memoryClassMb in 1..192 || sdk < 29) "lite" else "auto"
    }
}

/**
 * Réglage « Style » de Profil. Relief (ombrage du terrain) par défaut ; la carte n'a plus de sélecteur.
 * En qualité légère, Relief s'affiche en Plan (pas de tuiles d'altitude) : voir [effective].
 */
enum class MapLook(private val fr: String, private val en: String) {
    Relief("Relief", "Terrain"), Plan("Plan", "Map"), Satellite("Satellite", "Satellite");

    val label: String get() = tr(fr, en)

    /** Ce que la carte dessine vraiment selon la qualité (« lite » : pas de relief). */
    fun effective(quality: String): MapLook = if (this == Relief && quality == "lite") Plan else this

    companion object {
        val Default = Relief
        fun fromName(n: String?) = entries.firstOrNull { it.name == n } ?: Default
    }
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
 * File des appels Kotlin → JS. Tant que la page n'est pas prête, les appels attendent ; un appel « d'état »
 * (épingles, sélection, marge, apparence) remplace le précédent du même nom, les ordres de caméra ne gardent que le
 * dernier. Après [close] plus rien ne part (WebView détruite : pas d'evaluateJavascript sur un objet mort).
 */
class MapCommandQueue(private val run: (String) -> Unit) {
    private val pending = LinkedHashMap<String, String>()
    var ready = false
        private set
    var closed = false
        private set

    fun send(fn: String, vararg args: Any?) {
        if (closed) return
        val call = jsCall(fn, *args)
        if (!ready) {
            val key = when (fn) { in CAMERA -> "camera"; in STATE -> fn; else -> fn + "#" + pending.size }
            pending.remove(key)
            pending[key] = call
            return
        }
        run(call)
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

    fun close() { closed = true; ready = false; pending.clear() }

    val size: Int get() = pending.size

    private companion object {
        val CAMERA = setOf("flyTo", "fitBounds", "lookAt", "resetNorth")
        val STATE = setOf("init", "setPins", "setSelected", "setPadding", "setLook", "setQuality", "pause", "resume", "setUserLocation", "setTilt", "setLang")
    }
}

/** Appel JavaScript sûr : chaque argument passe par JSON (chaînes échappées), jamais de texte brut évalué. */
internal fun jsCall(fn: String, vararg args: Any?): String {
    require(fn.all { it.isLetterOrDigit() })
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
    return "window.NutkinMap&&NutkinMap.$fn($a);"
}

internal fun pinsJson(pins: List<MapPin>): JSONArray = JSONArray().apply {
    pins.forEach { p ->
        put(JSONObject().put("id", p.key).put("lat", p.lat).put("lon", p.lon).put("emoji", p.emoji).put("title", p.title).put("subtitle", p.subtitle).put("photo", p.photo ?: ""))
    }
}
