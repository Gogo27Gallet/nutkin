package app.nutkin.ui.map

import app.nutkin.core.Lang
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import app.nutkin.ui.components.Globe
import app.nutkin.ui.components.GlobePin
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
    /** Apparence (thème sombre, qualité) déjà envoyée à la page (évite de la redessiner à l'affichage d'une carte préchauffée). */
    var lastLook: Pair<Boolean, String>? = null
    // ouvert hors du fil principal (journal du cache disque, client OkHttp) : jamais payé au démarrage de l'appli
    private val http: MapHttpCache by lazy { MapHttpCache.get(app) }
    private val prefetcher: MapPrefetcher by lazy { MapPrefetcher(app, http) }
    private var pendingPrefetch: (() -> Unit)? = null
    /** Dernière sélection envoyée à la page (rejouée après une reprise). */
    var lastSelected: String? = null
    /** Épingles vues au dernier affichage : les environs sont préchargés quand elles changent (voir [onPins]). */
    private var prefetchPins: List<Pair<Double, Double>>? = null
    /** Le préchargement de cette page a démarré (style puis environs des lieux). */
    private var prefetchStarted = false
    private val crashes = CrashBudget()
    private var saverReceiver: BroadcastReceiver? = null

    init {
        // la partie disque et réseau du démarrage se fait à côté du fil principal, dès que la carte est évoquée :
        // journal du cache ouvert, ancien cache effacé, poignées de main TLS / HTTP/2 déjà faites quand les premières tuiles partent
        Thread({
            runCatching { MapHttpCache.housekeeping(app) }
            runCatching { http.preconnect() }
        }, "map-cache-init").apply { isDaemon = true; start() }
    }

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
        prefetchStarted = false
        queue.reset()
        // le style détaillé (et le modèle des tuiles vectorielles) est mis en cache après la première image (voir [runPrefetch])
        if (pendingPrefetch == null) {
            val hiDpi = app.resources.displayMetrics.density > 1f
            pendingPrefetch = { runCatching { http.prefetch(MapStyles.ROADS, hiDpi) } }
        }
        return create().also { webView = it }
    }

    /**
     * Préchauffage : la WebView, la page de la carte et le style sont chargés en arrière-plan (depuis l'accueil), hors
     * écran. Quand l'onglet Carte s'ouvre, [view] rend cette même WebView, déjà prête. Sans effet si elle existe déjà.
     * Les fonds sont aussi préchargés dans le cache disque ([MapHttpCache.prefetch]).
     */
    fun warmUp(context: Context, dark: Boolean, quality: String, hiDpi: Boolean) {
        if (webView != null || destroyed) return
        val q = quality
        // le globe embarqué n'a besoin d'aucun réseau : la page est préparée même hors ligne. Le style détaillé (cache disque)
        // n'est préchargé qu'après la première image, en tâche de fond, et seulement en ligne (voir [runPrefetch])
        pendingPrefetch = { runCatching { http.prefetch(MapStyles.ROADS, hiDpi) } }
        // aucune épingle connue au préchauffage : on précharge les environs des lieux du dernier lancement (voir [MapPrefetcher])
        prefetchPins = emptyList()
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
        queue.send("init", initOptions(dark, q, warm = true))
        initialized = true
        lastLook = dark to q
        // la page est restée sans écouteur : on la suspend dès qu'elle est dessinée, jamais en plein chargement (voir [parkWhenDrawn])
        parkWhenDrawn(SystemClock.elapsedRealtime(), WARM_MS)
    }

    /**
     * Suspend la page préchauffée si personne ne l'a prise. Sur un téléphone lent la première image peut tarder : on ne coupe
     * pas la page en plein chargement (pauseTimers figerait son JavaScript), on reprend la vérification toutes les 2 s,
     * jusqu'à [WARM_MAX_MS] au plus.
     */
    private fun parkWhenDrawn(startedAt: Long, delayMs: Long) {
        main.postDelayed({
            if (destroyed || listener != null) return@postDelayed
            if (drawn || SystemClock.elapsedRealtime() - startedAt > WARM_MAX_MS) park() else parkWhenDrawn(startedAt, WARM_RETRY_MS)
        }, delayMs)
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

    fun initOptions(dark: Boolean, quality: String, warm: Boolean = false): JSONObject {
        val cam = camera
        return JSONObject()
            // satellite : la page prend routes et noms dans le style « light »
            .put("styles", JSONObject().put("light", MapStyles.ROADS))
            .put("satellite", MapStyles.SATELLITE_TILES)
            .put("dark", dark).put("mode", "satellite").put("quality", quality)
            .put("spin", cam == null).put("warm", warm).put("lang", Lang.code)
            .put("zoom", cam?.zoom ?: 1.75).put("pitch", cam?.pitch ?: 20.0).put("bearing", cam?.bearing ?: 0.0)
            .put("center", JSONArray().put(cam?.lat ?: 30.0).put(cam?.lon ?: 10.0))
            // infos du téléphone pour le moteur adaptatif de la page (champs optionnels : refreshHz, cores, memMb, saver)
            .also { MapDeviceInfo.read(app).putInto(it) }
    }

    private fun create(): WebView = WebView(wrapper).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        // Couche matérielle : choix par défaut conservé, NON mesuré. Pour un canvas WebGL plein écran qui se redessine en continu,
        // la WebView compose déjà sur le GPU et la couche ajoute une texture hors écran (mémoire GPU en plus, copie à chaque
        // image). Elle évite en revanche un scintillement ou un fond noir au premier affichage / à la rotation sur certains
        // téléphones. À revoir sur appareil (Perfetto / « Profil de rendu GPU », mémoire graphique, téléphone modeste et
        // Android ≤ 9) : comparer avec LAYER_TYPE_NONE avant de changer quoi que ce soit.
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
            // la page est locale et ses fonds passent tous par [MapHttpCache] : le cache HTTP de la WebView ne sert à rien
            // (cacheMode par défaut), pas de contenu mixte, pas de fenêtres, pas de lecture média automatique
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = true
            setNeedInitialFocus(false)
            // la taille de police du téléphone ne doit pas déformer la page de la carte
            textZoom = 100
            // Safe Browsing ne vérifie que des pages distantes : ici seule la page embarquée est chargée (économie d'un aller-retour)
            safeBrowsingEnabled = false
            // pas d'assombrissement automatique de la page (coûteux et faux pour une carte) : Android 10 à 12 (forceDark), 13+ (algorithmique)
            if (Build.VERSION.SDK_INT in Build.VERSION_CODES.Q until Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                forceDark = WebSettings.FORCE_DARK_OFF
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) isAlgorithmicDarkeningAllowed = false
        }
        // moteur de rendu : prioritaire tant que la carte est visible, rétrogradé quand elle est cachée (le système peut alors le
        // reprendre en cas de manque de mémoire, voir [onRenderProcessGone])
        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        registerSaverReceiver()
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
                // moteur de rendu tué (mémoire) ou planté : on jette cette WebView et, si la carte est à l'écran, on en relance
                // une neuve avec la même caméra, les mêmes épingles et la même sélection (voir [recover])
                main.post { recover(view) }
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                // la page embarquée elle-même n'a pas pu se charger : inutile d'attendre les 8 s, on passe au globe dessiné
                if (request.isForMainFrame && request.url.host == MAP_HOST) main.post { if (view === webView) listener?.onMapEvent(MapEvent.Fail("load")) }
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

    /**
     * Préchargement après la première image, hors ligne jamais, sans gêner l'interface : d'abord le style détaillé (une fois),
     * puis les tuiles autour des lieux de l'utilisateur ([MapPrefetcher], bornes et garde-fous documentés là).
     */
    private fun runPrefetch() {
        // « Idle » revient à chaque arrêt de la caméra : une seule fois par page ; les changements d'épingles passent par [onPins]
        if (prefetchStarted || !app.isOnline()) return
        prefetchStarted = true
        val job = pendingPrefetch
        pendingPrefetch = null
        Thread({
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            job?.invoke()
            main.post { requestSitePrefetch() }
        }, "map-prefetch").start()
    }

    /** Les épingles de l'écran ont changé : leurs environs sont à précharger (dès que la première image est dessinée). */
    fun onPins(pins: List<MapPin>) {
        val pts = pins.map { it.lat to it.lon }
        if (pts == prefetchPins) return
        prefetchPins = pts
        if (drawn && prefetchStarted && !destroyed) requestSitePrefetch()
    }

    private fun requestSitePrefetch() {
        val pins = prefetchPins ?: return
        if (destroyed || !app.isOnline()) return
        prefetcher.request(pins, camera)
    }

    /** Économie de batterie : la page en est informée (`NutkinMap.setSaver`, optionnel côté page) pour réduire son travail. */
    private fun registerSaverReceiver() {
        if (saverReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val on = MapDeviceInfo.powerSave(app)
                queue.send("setSaver", on)
                if (on) prefetcher.cancel()
            }
        }
        saverReceiver = r
        runCatching { ContextCompat.registerReceiver(app, r, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    private fun unregisterSaverReceiver() {
        saverReceiver?.let { r -> runCatching { app.unregisterReceiver(r) } }
        saverReceiver = null
    }

    /**
     * Moteur de rendu perdu. Carte à l'écran : une WebView neuve repart tout de suite (au plus 2 fois par minute, ensuite
     * le globe dessiné prend le relais) ; en réserve ou à répétition : on libère tout, la prochaine visite repart de zéro.
     */
    private fun recover(dead: WebView) {
        if (destroyed || dead !== webView) return
        val l = listener
        if (l == null || !crashes.allow(SystemClock.elapsedRealtime())) {
            destroy()
            l?.onMapEvent(MapEvent.Fail("renderer"))
            return
        }
        runCatching {
            dead.removeJavascriptInterface("NutkinBridge")
            (dead.parent as? ViewGroup)?.removeView(dead)
            dead.destroy()
        }
        unregisterSaverReceiver()
        webView = null
        ready = false; drawn = false; initialized = false
        queue.reset()
        webView = create()
        val (dark, q) = lastLook ?: (true to "auto")
        queue.send("init", initOptions(dark, q))
        initialized = true
        lastPins?.let { queue.send("setPins", pinsJson(it)) }
        lastSelected?.let { queue.send("setSelected", it) }
        // itinéraire, marge basse, inclinaison, langue, position de l'utilisateur : la page neuve repart sans eux sinon
        queue.replayRemembered()
        l.onMapEvent(MapEvent.Recovered)
    }

    /** Mémoire : voir [MapTrimPolicy]. */
    fun trim(level: Int) {
        if (MapTrimPolicy.stopPrefetch(level)) prefetcher.cancel()
        thumbs.trim()
        if (listener == null && MapTrimPolicy.destroyIdle(level)) destroy()
        else if (listener != null && MapTrimPolicy.tellPage(level)) queue.send("trimMemory", level)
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
        unregisterSaverReceiver()
        prefetcher.cancel()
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
        private const val WARM_RETRY_MS = 2_000L
        private const val WARM_MAX_MS = 30_000L

        /** Attentes successives du signal « ready » avant d'abandonner pour le globe dessiné (8 s, puis 12 s de plus : démarrage à froid lent). */
        val STARTUP_WAITS_MS = listOf(8_000L, 12_000L)

        /** Appelé depuis l'accueil : prépare la carte pour qu'elle s'ouvre tout de suite. Sans effet sur un téléphone modeste (marche aussi hors ligne : le globe est embarqué). */
        fun warmUp(context: Context, dark: Boolean) {
            if (NativeGlobe.enabled) return            // globe natif : rien à préchauffer
            val q = quality(context)
            if (q == "lite") return          // téléphone modeste : on ne garde pas une WebView en réserve
            if (MapDeviceInfo.powerSave(context)) return   // économie de batterie : on ne prépare rien d'avance
            val hiDpi = context.resources.displayMetrics.density > 1f
            runCatching { get(context).warmUp(context, dark, q, hiDpi) }
        }

        fun get(context: Context): MapWebHost {
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: MapWebHost(app).also { h ->
                    instance = h
                    registerTrimCallbacks(app)
                }
            }
        }

        private val trimRegistered = java.util.concurrent.atomic.AtomicBoolean(false)

        /** Une seule écoute mémoire pour toute la vie du processus (les hôtes se succèdent, l'écoute reste). */
        private fun registerTrimCallbacks(app: Context) {
            if (!trimRegistered.compareAndSet(false, true)) return
            app.registerComponentCallbacks(object : ComponentCallbacks2 {
                @Deprecated("Deprecated in Java")
                override fun onTrimMemory(level: Int) { instance?.trim(level) }
                override fun onConfigurationChanged(newConfig: Configuration) = Unit
                @Deprecated("Deprecated in Java")
                override fun onLowMemory() { instance?.trim(ComponentCallbacks2.TRIM_MEMORY_COMPLETE) }
            })
        }

        /** Qualité de départ selon le téléphone (la carte se réajuste ensuite d'elle-même). */
        fun quality(context: Context): String {
            val am = context.getSystemService(ActivityManager::class.java)
            return MapQualityPolicy.resolve(am?.isLowRamDevice == true, am?.memoryClass ?: 0, Build.VERSION.SDK_INT)
        }
    }
}

/**
 * La carte : MapLibre GL JS (globe 3D quand on dézoome) dans la WebView partagée. Un fond « espace » s'affiche
 * jusqu'au premier rendu ; sans rendu au bout de 8 s puis 12 s de plus, ou en cas de plantage, [onFail] passe au globe dessiné.
 */
@Composable
internal fun WebMap(
    pins: List<MapPin>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    controller: MapController,
    dark: Boolean,
    onFail: () -> Unit,
    modifier: Modifier = Modifier,
    dottedPlaceholder: Boolean = true,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // « Réessayer » sur une carte qui n'a jamais chargé : on repart d'une page neuve
    val host = remember(controller.retry) {
        MapWebHost.get(context).let { h -> if (controller.retry > 0 && !h.ready) { h.destroy(); MapWebHost.get(context) } else h }
    }
    val currentSelect by rememberUpdatedState(onSelect)
    val currentFail by rememberUpdatedState(onFail)
    var ready by remember(host) { mutableStateOf(host.ready) }
    var drawn by remember(host) { mutableStateOf(host.drawn) }
    // incrémenté quand le moteur de rendu a été remplacé après un plantage : la WebView affichée change (voir [MapWebHost.recover])
    var epoch by remember(host) { mutableIntStateOf(0) }
    // une erreur fatale (page, WebGL, moteur de rendu) a déjà été signalée : le globe dessiné a pris le relais
    var failed by remember(host, epoch) { mutableStateOf(false) }
    val webView = remember(host, epoch) { host.view(context) }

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
                    is MapEvent.Fail -> { failed = true; currentFail() }
                    MapEvent.Recovered -> { ready = false; drawn = false; epoch++ }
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

    // premier affichage : init (une fois par page, sauf si la carte a été préchauffée) ; ensuite thème et qualité
    // changés à chaud, sans recharger. Toujours en satellite.
    val q = remember { MapWebHost.quality(context) }
    LaunchedEffect(dark, q) {
        if (!host.initialized) {
            host.queue.send("init", host.initOptions(dark, q))
            host.initialized = true
        } else {
            // toujours satellite : un changement de thème seul n'envoie rien à la page (voir [MapLookPolicy])
            MapLookPolicy.calls(host.lastLook, q).forEach { (fn, arg) -> host.queue.send(fn, arg) }
        }
        host.lastLook = dark to q
    }
    // langue changée dans Profil : étiquettes de la carte à chaud (l'init porte déjà la langue du moment)
    val lang = Lang.code
    LaunchedEffect(lang) { if (host.initialized) host.queue.send("setLang", lang) }
    LaunchedEffect(pins) {
        if (pins != host.lastPins) { host.queue.send("setPins", pinsJson(pins)); host.lastPins = pins }
        // les environs des lieux sont préchargés en tâche de fond (après la première image, hors ligne jamais)
        host.onPins(pins)
    }
    LaunchedEffect(selectedKey) { host.lastSelected = selectedKey; host.queue.send("setSelected", selectedKey) }
    // aucun rendu au bout de 8 s puis 12 s de plus (réseau coupé, style injoignable, WebGL absent) : globe dessiné. Le second
    // délai laisse sa chance à un démarrage à froid très lent ; après une erreur fatale déjà signalée, le globe a déjà pris
    // le relais (pas de seconde attente). La minuterie repart avec la page neuve après une reprise
    LaunchedEffect(host, epoch) {
        for (wait in MapWebHost.STARTUP_WAITS_MS) {
            delay(wait)
            if (ready || failed) return@LaunchedEffect
        }
        currentFail()
    }
    // style chargé mais aucune image au bout de 4 s de plus : on montre quand même la WebView
    LaunchedEffect(ready, epoch) {
        if (ready && !drawn) { delay(4_000); drawn = true }
    }

    Box(modifier) {
        AndroidView({ webView }, Modifier.fillMaxSize())
        // jusqu'à la première image complète : le petit globe dessiné dans l'app (les épingles déjà là), jamais un écran vide
        // plus de globe en points : un simple fond d'espace le temps de la première image
        AnimatedVisibility(!drawn, exit = fadeOut(tween(300))) { Placeholder(pins, dotted = false) }
    }
}

/** Fond provisoire : l'espace et globe en points (Canvas) avec les épingles, pendant que la WebView démarre. */
@Composable
private fun Placeholder(pins: List<MapPin>, dotted: Boolean = true) {
    val ids = remember(pins) { pins.mapIndexed { i, p -> p.key to (i + 1).toLong() }.toMap() }
    val globePins = remember(pins) { pins.map { GlobePin(ids.getValue(it.key), it.lat, it.lon, it.emoji) } }
    val startLat = remember(pins) { if (pins.isEmpty()) 0.45 else Math.toRadians(pins.map { it.lat }.average()) }
    val startLon = remember(pins) { if (pins.isEmpty()) 0.1 else Math.toRadians(pins.map { it.lon }.average()) }
    Box(
        Modifier.fillMaxSize().background(
            // le même espace que la page de la carte (map.css, satellite), quel que soit le thème
            Brush.radialGradient(listOf(androidx.compose.ui.graphics.Color(0xFF0D1D33), androidx.compose.ui.graphics.Color(0xFF02050B))),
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
