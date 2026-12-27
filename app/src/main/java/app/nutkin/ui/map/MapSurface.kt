package app.nutkin.ui.map

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.nutkin.ui.components.Globe
import app.nutkin.ui.components.GlobeFocus
import app.nutkin.ui.components.GlobePin

/** Une épingle : un lieu (plusieurs par vidéo possibles). */
data class MapPin(
    val key: String,
    val lat: Double,
    val lon: Double,
    val emoji: String,
    val title: String,
    val subtitle: String,
    /** Vignette de la trouvaille (épingle photo), servie par [ThumbPathHandler] ; null = épingle emoji. */
    val photo: String? = null,
)

/** Ce que la carte sait faire, quelle que soit la surface (MapLibre ou globe dessiné). */
internal interface MapEngine {
    fun flyTo(lat: Double, lon: Double, zoom: Double?)
    fun fit(points: List<Pair<Double, Double>>, animate: Boolean)
    fun resetNorth()
    fun setTilt(tilted: Boolean)
    fun showMe(lat: Double, lon: Double)
    /** Viser un point sans arrêter la rotation du globe (premier affichage). */
    fun lookAt(lat: Double, lon: Double)
    /** Hauteur (dp) couverte par les cartes du bas : les épingles visées restent au-dessus. */
    fun setPadding(bottomDp: Float)
    /** Glissement court vers un lieu (carrousel), sans changer d'échelle sauf de très loin. */
    fun panTo(lat: Double, lon: Double)
    /** Itinéraire pointillé entre des lieux, dans l'ordre (vide = aucun). */
    fun setRoute(points: List<Pair<Double, Double>>)
    /** Pays débloqués, coloriés sous les épingles (contours en latitude, longitude). Globe natif seulement. */
    fun setCountries(rings: List<List<Pair<Double, Double>>>) {}
}

enum class MapStatus { Loading, Ready, Offline }

/**
 * Pilote de la carte, partagé entre l'écran (boutons, recherche, sélection) et la surface affichée.
 * Les ordres donnés avant que la carte soit prête sont rejoués dès qu'elle l'est.
 */
class MapController {
    internal var engine: MapEngine? = null
        set(v) {
            field = v
            if (v != null) { padding?.let(v::setPadding); pending.forEach { it(v) } }
            pending.clear()
        }
    private var padding: Float? = null
    /** Ordres reçus avant la carte (vol de caméra, itinéraire…), rejoués dans l'ordre ; les plus anciens tombent au-delà de 8. */
    private val pending = ArrayList<(MapEngine) -> Unit>()

    /** Cap (degrés) : la boussole tourne avec, et ramène au nord d'un tap. */
    var bearing by mutableFloatStateOf(0f)
    var tilted by mutableStateOf(false)
        private set
    /** La carte est passée d'elle-même en qualité légère (téléphone lent). */
    var liteAuto by mutableStateOf(false)
    var status by mutableStateOf(MapStatus.Loading)
    /** Incrémenté pour relancer une carte hors ligne (« Réessayer »). */
    var retry by mutableIntStateOf(0)
        private set
    var me by mutableStateOf<Pair<Double, Double>?>(null)
        private set

    private fun run(block: (MapEngine) -> Unit) {
        val e = engine
        if (e != null) { block(e); return }
        pending += block
        if (pending.size > 8) pending.removeAt(0)
    }

    fun flyTo(lat: Double, lon: Double, zoom: Double? = 13.5) = run { it.flyTo(lat, lon, zoom) }
    fun fit(points: List<Pair<Double, Double>>, animate: Boolean = true) { if (points.isNotEmpty()) run { it.fit(points, animate) } }
    fun resetNorth() = run { it.resetNorth() }
    fun toggleTilt() { tilted = !tilted; val t = tilted; run { it.setTilt(t) } }
    fun showMe(lat: Double, lon: Double) { me = lat to lon; run { it.showMe(lat, lon) } }
    fun lookAt(lat: Double, lon: Double) = run { it.lookAt(lat, lon) }
    fun panTo(lat: Double, lon: Double) = run { it.panTo(lat, lon) }
    fun setRoute(points: List<Pair<Double, Double>>) = run { it.setRoute(points) }
    fun setCountries(rings: List<List<Pair<Double, Double>>>) = run { it.setCountries(rings) }
    fun setPadding(bottomDp: Float) { padding = bottomDp; engine?.setPadding(bottomDp) }
    fun reload() { status = MapStatus.Loading; retry++ }
}

enum class MapMode { Native, Fallback }

/**
 * Robolectric n'a pas de vraie WebView (ni de GPU) : captures sur JVM.
 * Les tests et les cas hors ligne utilisent le globe dessiné, avec la même interface par-dessus.
 */
val LocalMapMode = staticCompositionLocalOf { if (Build.FINGERPRINT == "robolectric") MapMode.Fallback else MapMode.Native }

fun Context.isOnline(): Boolean = runCatching {
    val cm = getSystemService(ConnectivityManager::class.java) ?: return true
    val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}.getOrDefault(true)

/**
 * La surface de carte : MapLibre GL JS dans une WebView, toujours le globe 3D (embarqué : instantané, même hors ligne),
 * détails (frontières, villes, routes) ajoutés en ligne jusqu'à la rue. WebGL absent, rendu planté ou tests : le globe
 * en points, épingles toujours touchables.
 */
@Composable
fun MapSurface(
    pins: List<MapPin>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    controller: MapController,
    dark: Boolean,
    modifier: Modifier = Modifier,
    /** false : pendant le démarrage, juste le fond « espace » (pas le globe en points), ex. dans l'onboarding. */
    dottedPlaceholder: Boolean = true,
    /** Espace (dp) laissé en bas pour le logo et les crédits de la carte (barre de navigation, boutons). */
    ornamentsBottomDp: Float = 0f,
    ornamentsLeftDp: Float = 8f,
) {
    val context = LocalContext.current
    val mode = LocalMapMode.current
    // le globe 3D est embarqué (aucun réseau pour l'afficher) : hors ligne aussi on garde la WebView ; le globe en points
    // ne sert plus que si WebGL / la WebView échouent (statut Offline) et dans les tests
    val native = mode == MapMode.Native && controller.status != MapStatus.Offline
    LaunchedEffect(mode) {
        if (mode == MapMode.Fallback) controller.status = MapStatus.Ready
    }
    if (mode == MapMode.Native && NativeGlobe.enabled) {
        NativeGlobeMap(pins, selectedKey, onSelect, controller, modifier, ornamentsBottomDp, ornamentsLeftDp)
    } else if (native) {
        WebMap(pins, selectedKey, onSelect, controller, dark, onFail = { controller.status = MapStatus.Offline }, modifier = modifier, dottedPlaceholder = dottedPlaceholder)
    } else {
        FallbackGlobe(pins, selectedKey, onSelect, controller, modifier)
    }
}

/** Le globe en points (Canvas) : repli hors ligne et rendu des tests. */
@Composable
internal fun FallbackGlobe(pins: List<MapPin>, selectedKey: String?, onSelect: (String?) -> Unit, controller: MapController, modifier: Modifier = Modifier) {
    var focus by remember { mutableStateOf<GlobeFocus?>(null) }
    val ids = remember(pins) { pins.mapIndexed { i, p -> p.key to (i + 1).toLong() }.toMap() }
    val keys = remember(ids) { ids.entries.associate { (k, v) -> v to k } }
    val engine = remember {
        object : MapEngine {
            override fun flyTo(lat: Double, lon: Double, zoom: Double?) { focus = GlobeFocus(lat, lon) }
            override fun fit(points: List<Pair<Double, Double>>, animate: Boolean) {
                val lat = points.map { it.first }.average(); val lon = points.map { it.second }.average()
                focus = GlobeFocus(lat, lon)
            }
            override fun resetNorth() = Unit
            override fun setTilt(tilted: Boolean) = Unit
            override fun showMe(lat: Double, lon: Double) { focus = GlobeFocus(lat, lon) }
            override fun lookAt(lat: Double, lon: Double) { focus = GlobeFocus(lat, lon) }
            override fun setPadding(bottomDp: Float) = Unit
            override fun panTo(lat: Double, lon: Double) { focus = GlobeFocus(lat, lon) }
            override fun setRoute(points: List<Pair<Double, Double>>) = Unit
        }
    }
    LaunchedEffect(engine) { controller.engine = engine; controller.bearing = 0f }
    Globe(
        pins = pins.map { GlobePin(ids.getValue(it.key), it.lat, it.lon, it.emoji) },
        selectedId = selectedKey?.let { ids[it] },
        onSelect = { id -> onSelect(id?.let { keys[it] }) },
        focus = focus,
        autoRotate = selectedKey == null,
        modifier = modifier,
    )
}
