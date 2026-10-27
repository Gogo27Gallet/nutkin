package app.nutkin.ui.map

import app.nutkin.core.Lang
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.animation.core.tween
import android.content.MutableContextWrapper
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebViewAssetLoader
import app.nutkin.ui.components.Globe
import app.nutkin.ui.components.GlobePin
import app.nutkin.ui.theme.NK
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** Origine sûre des fichiers de la carte (WebViewAssetLoader) : pas de file://. */
internal const val MAP_HOST = "appassets.androidplatform.net"
internal const val MAP_URL = "https://$MAP_HOST/assets/map/map.html"

/** Ce que la WebView remonte à l'écran affiché (null quand l'onglet Carte n'est pas là). */
internal interface MapHostListener { fun onMapEvent(e: MapEvent) }

/**
 * Une seule WebView pour toute l'appli, gardée d'une visite de l'onglet à l'autre : recréer un contexte WebGL
 * à chaque passage coûte cher et fait planter certains téléphones. Hors de l'écran elle est détachée et en pause
 * (aucune image), et libérée si Android manque de mémoire. Elle vit dans un MutableContextWrapper : on lui donne
 * l'activité courante quand elle s'affiche, le contexte de l'appli sinon (pas de fuite d'activité).
 */
@SuppressLint("SetJavaScriptEnabled", "StaticFieldLeak")
internal class MapWebHost private constructor(private val app: Context) {
    private val wrapper = MutableContextWrapper(app)
    private val main = Handler(Looper.getMainLooper())
    var listener: MapHostListener? = null
    var webView: WebView? = null
        private set
    val queue = MapCommandQueue { call -> webView?.takeIf { !destroyed }?.evaluateJavascript(call, null) }
    private var destroyed = false
    var initialized = false
    var lastPins: List<MapPin>? = null
    /** Dernière caméra vue : gardée même si la WebView est libérée puis recréée. */
    var camera: MapCamera? = savedCamera
    var ready = false
        private set
    /** Première image complète déjà dessinée (le fond provisoire n'est plus utile). */
    var drawn = false
        private set
    var liteAuto = false
        private set
    /** Apparence déjà envoyée à la page (évite de la redessiner à l'affichage d'une carte préchauffée). */
    var lastLook: Triple<Boolean, MapLook, String>? = null
    private val http = MapHttpCache.get(app)
    private var pendingPrefetch: (() -> Unit)? = null

    /** Vignettes des trouvailles pour les épingles photo (même origine que la page). */
    val thumbs = ThumbPathHandler(app)
    private val loader = WebViewAssetLoader.Builder()
        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(app))
        .addPathHandler("/thumbs/", thumbs)
        .build()

    fun view(context: Context): WebView {
        wrapper.baseContext = context
        webView?.let {
            if (parked) { parked = false; it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO; it.isFocusable = true }
            (it.parent as? ViewGroup)?.removeView(it); return it
        }
        destroyed = false
        initialized = false
        ready = false
        drawn = false
        lastLook = null
        queue.reset()
        return create().also { webView = it }
    }

    /**
     * Préchauffage : la WebView, la page de la carte et le style sont chargés en arrière-plan (depuis l'accueil), hors
     * écran. Quand l'onglet Carte s'ouvre, [view] rend cette même WebView, déjà prête. Sans effet si elle existe déjà.
     * Les fonds sont aussi préchargés dans le cache disque ([MapHttpCache.prefetch]).
     */
    fun warmUp(context: Context, dark: Boolean, look: MapLook, quality: String, hiDpi: Boolean) {
        if (webView != null || destroyed) return
        val q = quality
        // le globe embarqué n'a besoin d'aucun réseau : la page est préparée même hors ligne. Le style détaillé (cache disque)
        // n'est préchargé qu'après la première image, en tâche de fond, et seulement en ligne (voir [runPrefetch])
        val styleUrl = MapStyles.url(dark || look == MapLook.Satellite)
        pendingPrefetch = { runCatching { http.prefetch(styleUrl, hiDpi) } }
        val w = view(context.applicationContext)
        (w.parent as? ViewGroup)?.removeView(w)
        // taille réelle de l'écran : la carte se dessine à la bonne dimension dès qu'on l'affiche
        val dm = context.resources.displayMetrics
        w.layout(0, 0, dm.widthPixels, dm.heightPixels)
        // Une WebView hors fenêtre charge la page mais ne dessine rien (pas d'image, pas de tuiles) : on la glisse
        // derrière le contenu de l'écran, invisible sous l'interface et sans toucher, le temps de sa première image.
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<android.app.Activity>().firstOrNull()
            ?.findViewById<ViewGroup>(android.R.id.content)
            ?.let { root ->
                runCatching {
                    w.isFocusable = false
                    w.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    root.addView(w, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    parked = true
                }
            }
        val eff = look.effective(q)
        queue.send("init", initOptions(dark, eff, q, warm = true))
        initialized = true
        lastLook = Triple(dark, look, q)
        // la page est restée sans écouteur : on la suspend dès qu'elle est dessinée (ou après 6 s), jamais en plein chargement
        main.postDelayed({ if (listener == null) park() }, WARM_MS)
    }

    /** Glissée derrière l'écran pour le préchauffage (voir [warmUp]). */
    private var parked = false

    /** Préchauffage fini : en pause et retirée de la fenêtre (pas d'activité retenue). */
    private fun park() {
        pause()
        if (parked) {
            parked = false
            webView?.let { w ->
                w.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                w.isFocusable = true
                (w.parent as? ViewGroup)?.removeView(w)
            }
        }
    }

    fun initOptions(dark: Boolean, eff: MapLook, quality: String, warm: Boolean = false): JSONObject {
        val cam = camera
        val mode = if (eff == MapLook.Satellite) "satellite" else "plan"
        return JSONObject()
            .put("styles", JSONObject().put("dark", MapStyles.DARK).put("light", MapStyles.LIGHT))
            .put("satellite", MapStyles.SATELLITE_TILES).put("dem", MapStyles.DEM_TILES)
            .put("dark", dark).put("mode", mode).put("relief", eff == MapLook.Relief).put("quality", quality)
            .put("spin", cam == null).put("warm", warm).put("lang", Lang.code)
            .put("zoom", cam?.zoom ?: 1.75).put("pitch", cam?.pitch ?: 20.0).put("bearing", cam?.bearing ?: 0.0)
            .put("center", JSONArray().put(cam?.lat ?: 30.0).put(cam?.lon ?: 10.0))
    }

    private fun create(): WebView = WebView(wrapper).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        setLayerType(View.LAYER_TYPE_HARDWARE, null)
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFocusable = false
        isFocusableInTouchMode = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            setGeolocationEnabled(false)
            offscreenPreRaster = false
        }
        // les gestes sur la carte restent à la carte (aucun parent ne les intercepte) ; les puces et cartes Compose
        // posées au-dessus reçoivent leurs touches avant la WebView
        setOnTouchListener { v, ev ->
            // garée derrière l'écran (préchauffage) : un doigt qui traverse l'interface ne la touche pas
            if (parked) return@setOnTouchListener true
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) v.parent?.requestDisallowInterceptTouchEvent(true)
            false
        }
        // pont JS → Kotlin : un objet sans référence à l'écran (l'écouteur est remplacé à chaque affichage)
        addJavascriptInterface(Bridge(this@MapWebHost), "NutkinBridge")
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // fichiers de l'APK d'abord (page, moteur, globe embarqué : tuiles, frontières, étiquettes, glyphes) : jamais de réseau
                // ni de cache disque pour eux (MapHttpCache ne traite que les hôtes de fonds distants)
                loader.shouldInterceptRequest(request.url)?.let { return it }
                // fonds de carte détaillés (style, sprites, polices, tuiles) : cache disque OkHttp, cf. MapHttpCache
                val r = http.serve(request.url.toString(), request.method, request.requestHeaders.orEmpty()) ?: return null
                return WebResourceResponse(r.mime, r.charset, r.status, r.reason, r.headers, r.body)
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == MAP_HOST) return false
                if (request.url.scheme == "https" || request.url.scheme == "http") {
                    runCatching { app.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
                return true
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // moteur de rendu tué (mémoire) : on jette cette WebView ; l'écran passe au globe dessiné
                destroy()
                main.post { listener?.onMapEvent(MapEvent.Fail("renderer")) }
                return true
            }
        }
        loadUrl(MAP_URL)
    }

    private class Bridge(host: MapWebHost) {
        private val ref = java.lang.ref.WeakReference(host)
        private var lastSelect = ""
        private var lastSelectAt = 0L

        @JavascriptInterface
        fun onEvent(json: String) {
            val host = ref.get() ?: return
            val e = MapEvent.parse(json.take(4_000))
            // anti-doublon : un même tap peut remonter deux fois
            if (e is MapEvent.Select) {
                val now = System.currentTimeMillis()
                if (e.id == lastSelect && now - lastSelectAt < 300) return
                lastSelect = e.id; lastSelectAt = now
            }
            host.main.post { host.handle(e) }
        }
    }

    private fun handle(e: MapEvent) {
        if (destroyed) return
        when (e) {
            MapEvent.Loaded -> queue.open()
            is MapEvent.Ready -> ready = true
            MapEvent.Idle -> { drawn = true; runPrefetch(); if (listener == null) main.postDelayed({ if (listener == null) park() }, 400) }
            is MapEvent.Camera -> { camera = e.camera; savedCamera = e.camera }
            is MapEvent.Lite -> liteAuto = e.on && e.auto
            else -> Unit
        }
        listener?.onMapEvent(e)
    }

    /** Préchargement du style détaillé : une fois, après la première image, hors ligne jamais, sans gêner l'interface. */
    private fun runPrefetch() {
        val job = pendingPrefetch ?: return
        pendingPrefetch = null
        if (!app.isOnline()) return
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            job()
        }, "map-prefetch").start()
    }

    fun pause() {
        if (destroyed) return
        queue.send("pause")
        webView?.let { it.onPause(); it.pauseTimers() }
    }

    fun resume() {
        if (destroyed) return
        webView?.let { it.onResume(); it.resumeTimers() }
        queue.send("resume")
    }

    /** Sortie de l'écran : détachée, en pause, rendue au contexte de l'appli. */
    fun detach(from: MapHostListener) {
        // un nouvel écran a déjà pris la place (rotation, thème) : on ne touche pas à lui
        if (listener != null && listener !== from) return
        pause()
        webView?.let { (it.parent as? ViewGroup)?.removeView(it) }
        wrapper.baseContext = app
        listener = null
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        ready = false
        initialized = false
        queue.close()
        webView?.let { w ->
            runCatching {
                w.removeJavascriptInterface("NutkinBridge")
                w.stopLoading()
                (w.parent as? ViewGroup)?.removeView(w)
                w.removeAllViews()
                w.destroy()
            }
        }
        webView = null
        // la prochaine visite recrée une page et une file neuves
        queueReplace()
    }

    private fun queueReplace() { instance = null }

    companion object {
        @Volatile private var instance: MapWebHost? = null
        @Volatile private var savedCamera: MapCamera? = null

        private const val WARM_MS = 6_000L

        /** Appelé depuis l'accueil : prépare la carte pour qu'elle s'ouvre tout de suite. Sans effet sur un téléphone modeste (marche aussi hors ligne : le globe est embarqué). */
        fun warmUp(context: Context, dark: Boolean, pref: MapQuality, look: MapLook) {
            val q = quality(context, pref)
            if (pref == MapQuality.Auto && q == "lite") return          // téléphone modeste : on ne garde pas une WebView en réserve
            val hiDpi = context.resources.displayMetrics.density > 1f
            runCatching { get(context).warmUp(context, dark, look, q, hiDpi) }
        }

        fun get(context: Context): MapWebHost {
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: MapWebHost(app).also { h ->
                    instance = h
                    app.registerComponentCallbacks(object : ComponentCallbacks2 {
                        @Deprecated("Deprecated in Java")
                        override fun onTrimMemory(level: Int) {
                            // en arrière-plan ou mémoire basse, et carte pas à l'écran : on libère tout
                            val h2 = instance ?: return
                            if (h2.listener == null && level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) h2.destroy()
                        }
                        override fun onConfigurationChanged(newConfig: Configuration) = Unit
                        @Deprecated("Deprecated in Java")
                        override fun onLowMemory() { instance?.takeIf { it.listener == null }?.destroy() }
                    })
                }
            }
        }

        /** Qualité de départ selon le téléphone et le réglage de Profil. */
        fun quality(context: Context, pref: MapQuality): String {
            val am = context.getSystemService(ActivityManager::class.java)
            return MapQualityPolicy.resolve(pref, am?.isLowRamDevice == true, am?.memoryClass ?: 0, Build.VERSION.SDK_INT)
        }
    }
}

/**
 * La carte : MapLibre GL JS (globe 3D quand on dézoome) dans la WebView partagée. Un fond « espace » s'affiche
 * jusqu'au premier rendu ; sans rendu au bout de 8 s, ou en cas de plantage, [onFail] passe au globe dessiné.
 */
@Composable
internal fun WebMap(
    pins: List<MapPin>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    controller: MapController,
    dark: Boolean,
    quality: MapQuality,
    onFail: () -> Unit,
    modifier: Modifier = Modifier,
    dottedPlaceholder: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val ui = remember { app.nutkin.ui.UiPrefs.get(context) }
    val lookPref = ui.mapLook
    // « Réessayer » sur une carte qui n'a jamais chargé : on repart d'une page neuve
    val host = remember(controller.retry) {
        MapWebHost.get(context).let { h -> if (controller.retry > 0 && !h.ready) { h.destroy(); MapWebHost.get(context) } else h }
    }
    val currentSelect by rememberUpdatedState(onSelect)
    val currentFail by rememberUpdatedState(onFail)
    var ready by remember(host) { mutableStateOf(host.ready) }
    var drawn by remember(host) { mutableStateOf(host.drawn) }
    val webView = remember(host) { host.view(context) }

    DisposableEffect(host, lifecycle) {
        val mine = object : MapHostListener {
            override fun onMapEvent(e: MapEvent) {
                when (e) {
                    is MapEvent.Ready -> { ready = true; controller.status = MapStatus.Ready }
                    MapEvent.Idle -> drawn = true
                    is MapEvent.Select -> currentSelect(e.id)
                    MapEvent.Deselect -> currentSelect(null)
                    is MapEvent.Camera -> controller.bearing = e.camera.bearing.toFloat()
                    is MapEvent.Bearing -> controller.bearing = e.bearing
                    is MapEvent.Lite -> controller.liteAuto = e.on && e.auto
                    is MapEvent.Fail -> currentFail()
                    else -> Unit
                }
            }
        }
        host.listener = mine
        controller.liteAuto = host.liteAuto
        if (host.ready) controller.status = MapStatus.Ready
        val obs = LifecycleEventObserver { _, ev ->
            when (ev) {
                Lifecycle.Event.ON_RESUME -> host.resume()
                Lifecycle.Event.ON_PAUSE -> host.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host.resume()
        controller.engine = WebEngine(host.queue)
        onDispose {
            lifecycle.removeObserver(obs)
            controller.engine = null
            host.detach(mine)
        }
    }

    // premier affichage : init (une fois par page, sauf si la carte a été préchauffée) ; ensuite apparence et qualité
    // changées à chaud, sans recharger. Relief en Légère : Plan, sans le dire.
    val q = remember(quality) { MapWebHost.quality(context, quality) }
    val eff = lookPref.effective(q)
    LaunchedEffect(dark, eff, q) {
        val mode = if (eff == MapLook.Satellite) "satellite" else "plan"
        if (!host.initialized) {
            host.queue.send("init", host.initOptions(dark, eff, q))
            host.initialized = true
        } else if (host.lastLook != Triple(dark, lookPref, q)) {
            host.queue.send("setLook", dark, mode, eff == MapLook.Relief)
            host.queue.send("setQuality", if (q == "lite") "lite" else "full")
        }
        host.lastLook = Triple(dark, lookPref, q)
    }
    // langue changée dans Profil : étiquettes de la carte à chaud (l'init porte déjà la langue du moment)
    val lang = Lang.code
    LaunchedEffect(lang) { if (host.initialized) host.queue.send("setLang", lang) }
    LaunchedEffect(pins) {
        if (pins != host.lastPins) { host.queue.send("setPins", pinsJson(pins)); host.lastPins = pins }
    }
    LaunchedEffect(selectedKey) { host.queue.send("setSelected", selectedKey) }
    // aucun rendu au bout de 8 s (réseau coupé, style injoignable, WebGL absent) : globe dessiné
    LaunchedEffect(host) {
        delay(8_000)
        if (!ready) currentFail()
    }
    // style chargé mais aucune image au bout de 4 s de plus : on montre quand même la WebView
    LaunchedEffect(ready) {
        if (ready && !drawn) { delay(4_000); drawn = true }
    }

    Box(modifier) {
        AndroidView({ webView }, Modifier.fillMaxSize())
        // jusqu'à la première image complète : le petit globe dessiné dans l'app (les épingles déjà là), jamais un écran vide
        AnimatedVisibility(!drawn, exit = fadeOut(tween(300))) { Placeholder(pins, dottedPlaceholder) }
    }
}

/** Fond provisoire : dégradé du ciel et globe en points (Canvas) avec les épingles, pendant que la WebView démarre. */
@Composable
private fun Placeholder(pins: List<MapPin>, dotted: Boolean = true) {
    val light = NK.light
    val ids = remember(pins) { pins.mapIndexed { i, p -> p.key to (i + 1).toLong() }.toMap() }
    val globePins = remember(pins) { pins.map { GlobePin(ids.getValue(it.key), it.lat, it.lon, it.emoji) } }
    val startLat = remember(pins) { if (pins.isEmpty()) 0.45 else Math.toRadians(pins.map { it.lat }.average()) }
    val startLon = remember(pins) { if (pins.isEmpty()) 0.1 else Math.toRadians(pins.map { it.lon }.average()) }
    Box(
        Modifier.fillMaxSize().background(
            Brush.radialGradient(
                // les mêmes ciels que la page de la carte (map.css) : crème de jour, crépuscule en sombre
                if (light) listOf(androidx.compose.ui.graphics.Color(0xFFFFFAF2), androidx.compose.ui.graphics.Color(0xFFEAD9C1))
                else listOf(androidx.compose.ui.graphics.Color(0xFF3B2617), androidx.compose.ui.graphics.Color(0xFF0F0B08)),
            ),
        ),
    ) {
        if (dotted) Globe(globePins, selectedId = null, onSelect = {}, modifier = Modifier.fillMaxSize(), autoRotate = true, interactive = false, startLat = startLat, startLon = startLon)
    }
}

private class WebEngine(private val q: MapCommandQueue) : MapEngine {
    override fun flyTo(lat: Double, lon: Double, zoom: Double?) = q.send("flyTo", lat, lon, zoom)
    override fun fit(points: List<Pair<Double, Double>>, animate: Boolean) =
        q.send("fitBounds", JSONArray().apply { points.forEach { put(JSONArray().put(it.first).put(it.second)) } }, animate)
    override fun lookAt(lat: Double, lon: Double) = q.send("lookAt", lat, lon)
    override fun resetNorth() = q.send("resetNorth")
    override fun setTilt(tilted: Boolean) = q.send("setTilt", tilted)
    override fun showMe(lat: Double, lon: Double) = q.send("setUserLocation", lat, lon, 0)
    override fun setPadding(bottomDp: Float) = q.send("setPadding", bottomDp)
    override fun panTo(lat: Double, lon: Double) = q.send("panTo", lat, lon)
    override fun setRoute(points: List<Pair<Double, Double>>) =
        q.send("setRoute", JSONArray().apply { points.forEach { put(JSONArray().put(it.first).put(it.second)) } })
}
