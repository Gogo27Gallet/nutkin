package app.nutkin.ui.map

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.view.animation.LinearInterpolator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelChildren
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.nutkin.BuildConfig
import app.nutkin.core.Lang
import com.mapbox.common.MapboxOptions
import com.mapbox.geojson.Feature
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.LineString
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.MapInitOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.MapboxMap
import com.mapbox.maps.RenderedQueryGeometry
import com.mapbox.maps.RenderedQueryOptions
import com.mapbox.maps.ScreenBox
import com.mapbox.maps.ScreenCoordinate
import com.mapbox.maps.Style
import com.mapbox.maps.extension.style.expressions.dsl.generated.literal
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.generated.symbolLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
import com.mapbox.maps.extension.style.layers.generated.SymbolLayer
import com.mapbox.maps.extension.style.layers.properties.generated.IconAnchor
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.ProjectionName
import com.mapbox.maps.extension.style.atmosphere.generated.atmosphere
import com.mapbox.maps.extension.style.atmosphere.generated.setAtmosphere
import com.mapbox.maps.extension.style.projection.generated.projection
import com.mapbox.maps.extension.style.projection.generated.setProjection
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.extension.style.layers.generated.fillLayer
import com.mapbox.maps.extension.localization.localizeLabels
import com.mapbox.maps.plugin.animation.MapAnimationOptions
import com.mapbox.maps.plugin.animation.easeTo
import com.mapbox.maps.plugin.animation.flyTo
import com.mapbox.maps.plugin.gestures.addOnMapClickListener
import com.mapbox.maps.plugin.gestures.addOnMoveListener
import com.mapbox.maps.plugin.gestures.OnMoveListener
import com.mapbox.maps.plugin.gestures.OnRotateListener
import com.mapbox.maps.plugin.gestures.OnScaleListener
import com.mapbox.maps.plugin.gestures.OnShoveListener
import com.mapbox.maps.plugin.gestures.addOnRotateListener
import com.mapbox.maps.plugin.gestures.addOnScaleListener
import com.mapbox.maps.plugin.gestures.addOnShoveListener
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.plugin.scalebar.scalebar
import com.mapbox.maps.plugin.compass.compass
import com.mapbox.maps.plugin.logo.logo
import com.mapbox.maps.plugin.attribution.attribution
import com.mapbox.maps.extension.style.layers.addLayerAbove
import com.mapbox.maps.extension.style.layers.addLayerAt
import com.mapbox.maps.extension.style.layers.generated.rasterLayer
import com.mapbox.maps.extension.style.sources.generated.rasterSource
import com.mapbox.android.gestures.MoveGestureDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Le globe NATIF (Mapbox, rendu OpenGL comme Google Maps) : plus de WebView, plus de globe en points.
 * Ouverture immédiate, zoom fluide jusqu'à la rue, imagerie satellite avec routes et noms, vrai globe 3D avec étoiles.
 * Actif dès qu'un jeton public Mapbox est fourni (MAPBOX_TOKEN) ; sinon l'ancienne carte (WebView) reste.
 */
object NativeGlobe {
    val enabled: Boolean get() = BuildConfig.MAPBOX_TOKEN.isNotBlank()

    /** Dernière caméra vue : la carte rouvre exactement là (même après avoir changé d'écran). */
    @Volatile internal var lastCamera: CameraOptions? = null

    internal const val SRC = "nk-places"
    internal const val SRC_ROUTE = "nk-route"
    internal const val SRC_WORLD = "nk-world"
    internal const val SRC_ME = "nk-me"
    internal const val L_PINS = "nk-pins"
    internal const val L_CLUSTER = "nk-cluster-photo"
    internal const val L_BADGE = "nk-cluster-badge"
    internal const val L_COUNT = "nk-cluster-count"
    internal const val L_ROUTE = "nk-route"
    internal const val L_ME = "nk-me"
}

@Composable
internal fun NativeGlobeMap(
    pins: List<MapPin>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    controller: MapController,
    modifier: Modifier = Modifier,
    ornamentsBottomDp: Float = 0f,
    ornamentsLeftDp: Float = 8f,
) {
    val context = LocalContext.current
    val select by rememberUpdatedState(onSelect)
    val state = remember { GlobeState(context) }
    val mapView = remember {
        MapboxOptions.accessToken = BuildConfig.MAPBOX_TOKEN
        val start = NativeGlobe.lastCamera ?: CameraOptions.Builder()
            .center(Point.fromLngLat(10.0, 30.0)).zoom(1.4).pitch(0.0).bearing(0.0).build()
        MapView(context, MapInitOptions(context, cameraOptions = start, styleUri = Style.SATELLITE_STREETS))
    }
    val map = mapView.mapboxMap
    // pas d'échelle ni de boussole Mapbox (l'app a sa boussole) ; logo et crédits en bas, à côté du bouton « i »
    remember(mapView) {
        runCatching {
            mapView.scalebar.enabled = false
            mapView.compass.enabled = false
            // navigation libre : tourner, incliner (jusqu'à voir l'horizon et l'espace au-dessus du globe), zoomer, inertie
            mapView.gestures.apply {
                pitchEnabled = true; rotateEnabled = true; scrollEnabled = true; pinchToZoomEnabled = true
                doubleTapToZoomInEnabled = true; doubleTouchToZoomOutEnabled = true; quickZoomEnabled = true
                simultaneousRotateAndPinchToZoomEnabled = true; pinchScrollEnabled = true
                scrollDecelerationEnabled = true; rotateDecelerationEnabled = true; pinchToZoomDecelerationEnabled = true
            }
            mapView.mapboxMap.setBounds(com.mapbox.maps.CameraBoundsOptions.Builder().minPitch(0.0).maxPitch(70.0).minZoom(0.6).build())
            val dp = context.resources.displayMetrics.density
            mapView.logo.marginBottom = ornamentsBottomDp * dp
            mapView.logo.marginLeft = ornamentsLeftDp * dp
            mapView.attribution.marginBottom = ornamentsBottomDp * dp
            mapView.attribution.marginLeft = ornamentsLeftDp * dp + 92 * dp
        }
        true
    }

    DisposableEffect(mapView) {
        state.attach(map, controller) { select(it) }
        controller.engine = state.engine
        onDispose {
            controller.engine = null
            runCatching {
                NativeGlobe.lastCamera = map.cameraState.let {
                    CameraOptions.Builder().center(it.center).zoom(it.zoom).bearing(it.bearing).pitch(it.pitch).build()
                }
            }
            state.detach()
            // arrêt et libération : le module « lifecycle » de Mapbox s'en charge quand la vue quitte l'écran
        }
    }
    LaunchedEffect(pins, state.styleReady) { if (state.styleReady) state.setPins(pins) }
    LaunchedEffect(selectedKey, state.styleReady) { if (state.styleReady) state.setSelected(selectedKey) }
    LaunchedEffect(selectedKey) { state.spinAllowed = selectedKey == null }
    LaunchedEffect(Lang.code, state.styleReady) {
        if (state.styleReady) runCatching { map.style?.localizeLabels(Locale(Lang.code)) }
    }

    AndroidView({ mapView }, modifier, onReset = null)
}

/** Tout l'état de la carte native (sources, images d'épingles, rotation du globe, caméra). */
internal class GlobeState(private val context: Context) {
    private var map: MapboxMap? = null
    private var controller: MapController? = null
    private var onSelect: (String?) -> Unit = {}
    var styleReady by androidx.compose.runtime.mutableStateOf(false)
        private set
    var spinAllowed = true
    private var touched = false
    private var spinning = false
    private var bottomPad = 0.0
    private var pins: List<MapPin> = emptyList()
    private var world: List<List<Pair<Double, Double>>> = emptyList()
    private var selected: String? = null
    private val images = HashMap<String, String>()   // clé d'épingle → id d'image déjà ajoutée
    private val density = context.resources.displayMetrics.density
    private val thumbs by lazy { ThumbPathHandler(context.applicationContext) }
    private val cancels = ArrayList<com.mapbox.common.Cancelable>()

    fun attach(m: MapboxMap, c: MapController, select: (String?) -> Unit) {
        map = m; controller = c; onSelect = select
        cancels += m.subscribeStyleLoaded { onStyle() }
        cancels += m.subscribeCameraChanged { ev ->
            val b = ev.cameraState.bearing.toFloat()
            if (kotlin.math.abs((controller?.bearing ?: 0f) - b) > 0.5f) controller?.bearing = b
        }
        cancels += m.subscribeStyleImageMissing { ev -> clusterImage(ev.imageId) }
        cancels += m.subscribeMapIdle { if (!touched && spinAllowed && !spinning) spin() }
        m.addOnMapClickListener { p -> onClick(p); true }
        m.addOnRotateListener(object : OnRotateListener {
            override fun onRotateBegin(detector: com.mapbox.android.gestures.RotateGestureDetector) { stopSpin() }
            override fun onRotate(detector: com.mapbox.android.gestures.RotateGestureDetector) = Unit
            override fun onRotateEnd(detector: com.mapbox.android.gestures.RotateGestureDetector) = Unit
        })
        m.addOnScaleListener(object : OnScaleListener {
            override fun onScaleBegin(detector: com.mapbox.android.gestures.StandardScaleGestureDetector) { stopSpin() }
            override fun onScale(detector: com.mapbox.android.gestures.StandardScaleGestureDetector) = Unit
            override fun onScaleEnd(detector: com.mapbox.android.gestures.StandardScaleGestureDetector) = Unit
        })
        m.addOnShoveListener(object : OnShoveListener {
            override fun onShoveBegin(detector: com.mapbox.android.gestures.ShoveGestureDetector) { stopSpin() }
            override fun onShove(detector: com.mapbox.android.gestures.ShoveGestureDetector) = Unit
            override fun onShoveEnd(detector: com.mapbox.android.gestures.ShoveGestureDetector) = Unit
        })
        m.addOnMoveListener(object : OnMoveListener {
            override fun onMoveBegin(detector: MoveGestureDetector) { touched = true; spinning = false }
            override fun onMove(detector: MoveGestureDetector) = false
            override fun onMoveEnd(detector: MoveGestureDetector) = Unit
        })
        if (m.style?.isStyleLoaded() == true) onStyle()
    }

    fun detach() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancelChildren(); cancels.forEach { runCatching { it.cancel() } }; cancels.clear(); map = null; styleReady = false; images.clear() }

    private fun onStyle() {
        val style = map?.style ?: return
        runCatching {
            // le vrai globe, un ciel d'espace étoilé autour
            style.setProjection(projection(ProjectionName.GLOBE))
            style.setAtmosphere(atmosphere {
                color(Color.rgb(186, 210, 235)); highColor(Color.rgb(36, 92, 223)); horizonBlend(0.02)
                spaceColor(Color.rgb(4, 8, 18)); starIntensity(0.65)
            })
        }
        if (!style.styleSourceExists("nk-sat")) runCatching {
            // La source satellite du style utilise l'API « v4 », refusée sur ce compte (gris à l'écran) : on prend la même
            // imagerie par l'API « Styles », posée juste au-dessus de la couche d'origine, sous les routes et les noms.
            style.addSource(rasterSource("nk-sat") {
                tiles(listOf("https://api.mapbox.com/styles/v1/mapbox/satellite-v9/tiles/512/{z}/{x}/{y}@2x?access_token=" + BuildConfig.MAPBOX_TOKEN))
                tileSize(512); maxzoom(19)
            })
            val sat = rasterLayer("nk-sat-l", "nk-sat") { rasterFadeDuration(120.0) }
            if (style.styleLayerExists("satellite")) style.addLayerAbove(sat, "satellite") else style.addLayerAt(sat, 1)
        }
        if (!style.styleSourceExists(NativeGlobe.SRC)) {
            style.addSource(geoJsonSource(NativeGlobe.SRC) {
                featureCollection(FeatureCollection.fromFeatures(emptyList()))
                cluster(true); clusterRadius(48); clusterMaxZoom(14)
                // la photo du groupe : celle du lieu le plus récent (rang le plus haut)
                clusterProperty("ci", Expression.max(Expression.accumulated(), Expression.get("ci")), Expression.get("r"))
            })
            style.addSource(geoJsonSource(NativeGlobe.SRC_ROUTE) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
            // les pays débloqués : un voile orange et leur contour, sous tout le reste
            style.addSource(geoJsonSource(NativeGlobe.SRC_WORLD) { featureCollection(worldFeatures(world)) })
            style.addLayer(fillLayer("nk-world-fill", NativeGlobe.SRC_WORLD) { fillColor(Color.rgb(255, 138, 61)); fillOpacity(0.26) })
            style.addLayer(lineLayer("nk-world-line", NativeGlobe.SRC_WORLD) { lineColor(Color.rgb(255, 176, 110)); lineWidth(1.4); lineOpacity(0.95) })
            style.addSource(geoJsonSource(NativeGlobe.SRC_ME) { featureCollection(FeatureCollection.fromFeatures(emptyList())) })
            style.addLayer(lineLayer(NativeGlobe.L_ROUTE, NativeGlobe.SRC_ROUTE) {
                lineColor(Color.WHITE); lineWidth(3.0); lineDasharray(listOf(1.2, 1.6)); lineCap(LineCap.ROUND); lineOpacity(0.9)
            })
            style.addLayer(circleLayer(NativeGlobe.L_ME, NativeGlobe.SRC_ME) {
                circleRadius(8.0); circleColor(Color.rgb(61, 123, 255)); circleStrokeColor(Color.WHITE); circleStrokeWidth(3.0)
            })
            style.addLayer(symbolLayer(NativeGlobe.L_CLUSTER, NativeGlobe.SRC) {
                filter(Expression.has("point_count"))
                // la pastille du nombre est dessinée DANS l'image du groupe : elle ne peut plus se décaler
                iconImage(Expression.concat(
                    Expression.literal("nk-c-"), Expression.toString(Expression.get("ci")),
                    Expression.literal("-"), Expression.toString(Expression.get("point_count")),
                ))
                iconAllowOverlap(true); iconIgnorePlacement(true); iconAnchor(IconAnchor.BOTTOM)
            })
            style.addLayer(symbolLayer(NativeGlobe.L_PINS, NativeGlobe.SRC) {
                filter(Expression.not(Expression.has("point_count")))
                iconImage(Expression.concat(Expression.literal("nk-p-"), Expression.toString(Expression.get("r"))))
                iconAllowOverlap(true); iconIgnorePlacement(true); iconAnchor(IconAnchor.BOTTOM)
                symbolSortKey(Expression.get("r"))
            })
        }
        runCatching { style.localizeLabels(Locale(Lang.code)) }
        images.clear()
        styleReady = true
        controller?.status = MapStatus.Ready
        // épingles arrivées avant le style : posées maintenant (le style rechargé perd les images)
        if (pins.isNotEmpty()) { val p = pins; scope.launch { setPins(p) } }
    }

    private val scope = kotlinx.coroutines.MainScope()

    private fun worldFeatures(rings: List<List<Pair<Double, Double>>>) = FeatureCollection.fromFeatures(
        rings.filter { it.size >= 4 }.map { r -> Feature.fromGeometry(com.mapbox.geojson.Polygon.fromLngLats(listOf(r.map { Point.fromLngLat(it.second, it.first) }))) },
    )

    /** Épingles : d'abord l'emoji (immédiat), puis la photo dès qu'elle est décodée (hors du fil principal). */
    suspend fun setPins(list: List<MapPin>) {
        val style = map?.style ?: run { pins = list; return }
        pins = list
        if (list.map { it.key } != pins.map { it.key }) { photos.clear(); clusterIds.clear() }
        list.forEachIndexed { i, p ->
            val id = "nk-p-$i"
            if (images[p.key] != "e:$id" && images[p.key] != "p:$id") {
                style.addImage(id, drawPin(null, p.emoji, false))
                images[p.key] = "e:$id"
            }
        }
        style.getSourceAs<GeoJsonSource>(NativeGlobe.SRC)?.featureCollection(features(list))
        // les photos, par lots, sans bloquer les gestes
        for ((i, p) in list.withIndex()) {
            if (map == null) return
            val id = "nk-p-$i"
            if (images[p.key] == "p:$id") continue
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    val ph = p.photo
                    if (ph != null && ph.startsWith("res:")) {
                        // photo embarquée (exemples de l'onboarding)
                        val raw = android.graphics.BitmapFactory.decodeResource(context.resources, ph.removePrefix("res:").toInt())
                        ThumbPathHandler.centerSquare(raw, ThumbPathHandler.SIZE)
                    } else {
                        val saveId = ph?.removePrefix(ThumbPathHandler.PREFIX)?.toLongOrNull()
                        saveId?.let { thumbs.bitmap(it) }
                    }
                }.getOrNull()
            } ?: continue
            val s = map?.style ?: return
            s.addImage(id, drawPin(bmp, p.emoji, false))
            images[p.key] = "p:$id"
            photos[i] = bmp
            // les groupes déjà dessinés avec l'emoji de ce lieu prennent sa photo
            clusterIds.filter { it.startsWith("nk-c-$i-") }.forEach { cid -> clusterImage(cid, force = true) }
        }
    }

    private val photos = HashMap<Int, Bitmap>()
    private val clusterIds = HashSet<String>()

    /** « nk-c-<rang de la photo>-<nombre> » : la photo du lieu le plus récent du groupe, pastille blanche avec le nombre. */
    private fun clusterImage(id: String, force: Boolean = false) {
        if (!id.startsWith("nk-c-")) return
        val parts = id.removePrefix("nk-c-").split('-')
        val rank = parts.getOrNull(0)?.toDoubleOrNull()?.toInt() ?: return
        val count = parts.getOrNull(1)?.toDoubleOrNull()?.toInt() ?: return
        val style = map?.style ?: return
        if (!force && style.hasStyleImage(id)) return
        val pin = pins.getOrNull(rank)
        runCatching { style.addImage(id, drawPin(photos[rank], pin?.emoji.orEmpty(), true, count)) }
        clusterIds += id
    }

    private fun features(list: List<MapPin>) = FeatureCollection.fromFeatures(list.mapIndexed { i, p ->
        Feature.fromGeometry(Point.fromLngLat(p.lon, p.lat)).apply {
            addStringProperty("id", p.key); addNumberProperty("r", i); addNumberProperty("ci", i)
        }
    })

    fun setSelected(key: String?) {
        val had = selected != null
        selected = key
        // le lieu choisi se centre au-dessus des cartes du bas ; sans sélection, le globe est recentré à l'écran
        if ((key != null) != had) {
            map?.easeTo(CameraOptions.Builder().padding(if (key != null) pad() else EdgeInsets(0.0, 0.0, 0.0, 0.0)).build(), anim(350))
        }
        val layer = map?.style?.getLayerAs<SymbolLayer>(NativeGlobe.L_PINS) ?: return
        // l'épingle choisie grossit et passe devant
        layer.iconSize(Expression.switchCase(Expression.eq(Expression.get("id"), Expression.literal(key ?: "")), Expression.literal(1.3), Expression.literal(1.0)))
        layer.symbolSortKey(Expression.switchCase(Expression.eq(Expression.get("id"), Expression.literal(key ?: "")), Expression.literal(1e6), Expression.get("r")))
    }

    private fun onClick(p: Point) {
        val m = map ?: return
        val s = m.pixelForCoordinate(p)
        val r = 28.0 * density
        val box = ScreenBox(ScreenCoordinate(s.x - r, s.y - r), ScreenCoordinate(s.x + r, s.y + r))
        m.queryRenderedFeatures(RenderedQueryGeometry(box), RenderedQueryOptions(listOf(NativeGlobe.L_PINS, NativeGlobe.L_CLUSTER), null)) { res ->
            val f = res.value?.firstOrNull()?.queriedFeature?.feature
            if (f == null) { if (selected != null) onSelect(null); return@queryRenderedFeatures }
            if (f.hasProperty("point_count")) {
                m.getGeoJsonClusterExpansionZoom(NativeGlobe.SRC, f) { ext ->
                    val z = (ext.value?.value?.contents as? Number)?.toDouble() ?: (m.cameraState.zoom + 2)
                    m.easeTo(cam(f.geometry() as Point, minOf(z + 0.5, 16.0)), anim(650))
                }
            } else {
                val id = f.getStringProperty("id") ?: return@queryRenderedFeatures
                if (id != selected) onSelect(id)
            }
        }
    }

    // ---------- rotation douce du globe au repos (comme l'appli Mapbox / Google Earth) ----------

    private fun spin() {
        val m = map ?: return
        val z = m.cameraState.zoom
        if (z > 3.0 || touched || !spinAllowed) return
        spinning = true
        val c = m.cameraState.center
        m.easeTo(
            CameraOptions.Builder().center(Point.fromLngLat(c.longitude() - 6.0, c.latitude())).build(),
            MapAnimationOptions.mapAnimationOptions { duration(1_000); interpolator(LinearInterpolator()) },
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { spinning = false; if (!touched && spinAllowed) spin() }
                // annulée = un geste (pincer, tourner) : la rotation ne revient pas
                override fun onAnimationCancel(animation: Animator) { spinning = false; touched = true }
            },
        )
    }

    private fun stopSpin() { touched = true; spinning = false }

    // ---------- caméra ----------

    private fun pad() = EdgeInsets(0.0, 0.0, bottomPad * density, 0.0)
    // le décalage bas (cartes du lieu) n'existe que le temps d'une sélection (voir setSelected) : il ne reste jamais collé,
    // sinon le globe restait décentré après avoir regardé un lieu
    private fun cam(p: Point, zoom: Double?) = CameraOptions.Builder().center(p).apply { zoom?.let { zoom(it) } }.build()
    private fun anim(ms: Long) = MapAnimationOptions.mapAnimationOptions { duration(ms) }

    val engine = object : MapEngine {
        override fun flyTo(lat: Double, lon: Double, zoom: Double?) { stopSpin(); map?.flyTo(cam(Point.fromLngLat(lon, lat), zoom ?: 13.5), anim(1_800)) }
        override fun fit(points: List<Pair<Double, Double>>, animate: Boolean) {
            val m = map ?: return
            stopSpin()
            if (points.size == 1) { flyTo(points[0].first, points[0].second, 13.5); return }
            val pts = points.map { Point.fromLngLat(it.second, it.first) }
            val edge = 64.0 * density
            m.cameraForCoordinates(pts, CameraOptions.Builder().build(), EdgeInsets(edge, edge, edge + bottomPad * density, edge), 15.0, null) { c ->
                val clean = CameraOptions.Builder().center(c.center).zoom(c.zoom).bearing(c.bearing).pitch(c.pitch).padding(EdgeInsets(0.0, 0.0, 0.0, 0.0)).build()
                if (animate) m.flyTo(clean, anim(1_600)) else m.setCamera(clean)
            }
        }
        override fun resetNorth() { map?.easeTo(CameraOptions.Builder().bearing(0.0).build(), anim(500)) }
        override fun setTilt(tilted: Boolean) { map?.easeTo(CameraOptions.Builder().pitch(if (tilted) 55.0 else 0.0).build(), anim(600)) }
        override fun showMe(lat: Double, lon: Double) {
            map?.style?.getSourceAs<GeoJsonSource>(NativeGlobe.SRC_ME)?.feature(Feature.fromGeometry(Point.fromLngLat(lon, lat)))
            flyTo(lat, lon, 14.0)
        }
        override fun lookAt(lat: Double, lon: Double) { map?.setCamera(CameraOptions.Builder().center(Point.fromLngLat(lon, lat)).build()) }
        override fun setPadding(bottomDp: Float) { bottomPad = bottomDp.toDouble() }
        override fun panTo(lat: Double, lon: Double) {
            val m = map ?: return
            stopSpin()
            val z = m.cameraState.zoom
            m.easeTo(cam(Point.fromLngLat(lon, lat), if (z < 9) 13.0 else null), anim(if (z < 9) 1_200 else 500))
        }
        override fun setCountries(rings: List<List<Pair<Double, Double>>>) {
            world = rings
            map?.style?.getSourceAs<GeoJsonSource>(NativeGlobe.SRC_WORLD)?.featureCollection(worldFeatures(rings))
        }
        override fun setRoute(points: List<Pair<Double, Double>>) {
            val src = map?.style?.getSourceAs<GeoJsonSource>(NativeGlobe.SRC_ROUTE) ?: return
            if (points.size < 2) src.featureCollection(FeatureCollection.fromFeatures(emptyList()))
            else src.geometry(LineString.fromLngLats(points.map { Point.fromLngLat(it.second, it.first) }))
        }
    }

    // ---------- dessin des épingles : photo ronde (ou emoji) dans une goutte blanche avec ombre ----------

    private fun drawPin(photo: Bitmap?, emoji: String, big: Boolean, count: Int = 0): Bitmap {
        val d = density
        val size = (if (big) 62 else 54) * d
        val badgeR = if (count > 0) 13 * d else 0f
        val w = size + 8 * d + badgeR
        val h = size + 16 * d + badgeR * 0.6f
        val bmp = Bitmap.createBitmap(w.toInt(), h.toInt(), Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = (size + 8 * d) / 2
        val cy = 4 * d + badgeR * 0.6f + size / 2
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; setShadowLayer(5 * d, 0f, 2 * d, Color.argb(110, 0, 0, 0)) }
        // la pointe
        val tip = android.graphics.Path().apply {
            moveTo(cx - 8 * d, cy + size / 2 - 4 * d); lineTo(cx, h - 2 * d); lineTo(cx + 8 * d, cy + size / 2 - 4 * d); close()
        }
        c.drawPath(tip, shadow)
        c.drawCircle(cx, cy, size / 2, shadow)
        val inner = size / 2 - 3 * d
        if (photo != null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            val m = android.graphics.Matrix()
            val s = (inner * 2) / minOf(photo.width, photo.height)
            m.setScale(s, s); m.postTranslate(cx - photo.width * s / 2, cy - photo.height * s / 2)
            p.shader = BitmapShader(photo, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
            c.drawCircle(cx, cy, inner, p)
        } else {
            c.drawCircle(cx, cy, inner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(255, 244, 232) })
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = inner * 1.05f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT }
            val fm = t.fontMetrics
            c.drawText(emoji.ifBlank { "📍" }, cx, cy - (fm.ascent + fm.descent) / 2, t)
        }
        if (count > 0) {
            // pastille blanche en haut à droite, nombre en noir
            val bx = cx + size / 2 - 4 * d
            val by = cy - size / 2 + 4 * d
            c.drawCircle(bx, by, badgeR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; setShadowLayer(3 * d, 0f, 1 * d, Color.argb(90, 0, 0, 0)) })
            val label = if (count > 99) "99+" else count.toString()
            val t = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.rgb(17, 17, 17); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
                textSize = if (label.length > 2) 9.5f * d else 12.5f * d
            }
            val fm = t.fontMetrics
            c.drawText(label, bx, by - (fm.ascent + fm.descent) / 2, t)
        }
        return bmp
    }
}
