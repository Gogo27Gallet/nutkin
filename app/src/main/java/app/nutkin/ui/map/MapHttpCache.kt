package app.nutkin.ui.map

import android.content.Context
import android.os.StatFs
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Réponse prête pour `WebResourceResponse` (sans dépendre d'Android : testable en JVM). */
internal class MapHttpResponse(
    val mime: String,
    val charset: String?,
    val status: Int,
    val reason: String,
    val headers: Map<String, String>,
    val body: InputStream,
)

/**
 * Cache HTTP des fonds de carte (style, sprites, polices, tuiles), sur disque, à côté de la WebView.
 * `shouldInterceptRequest` lui passe les requêtes GET vers les hébergeurs de fonds ([hosts]).
 *
 * - **Servir d'abord depuis le disque** : toute copie en cache est servie tout de suite, même vieille ; au-delà de
 *   [MapCachePolicy.Kind.refreshAfterMs] elle est revalidée en arrière-plan (requête conditionnelle, une seule à la fois par
 *   adresse), au-delà de [MapCachePolicy.Kind.hardMaxMs] on passe d'abord par le réseau. Hors ligne, la zone déjà vue reste affichée.
 * - **Pas de téléchargement en double** : deux demandes simultanées de la même adresse (écran + préchargement, ou deux
 *   tuiles identiques) partagent un seul téléchargement.
 * - **Connexions réutilisées** : un seul pool OkHttp (HTTP/2 vers Esri et OpenFreeMap, une connexion multiplexée), ouvert
 *   à l'avance par [preconnect] dès le préchauffage.
 * - **Concurrence bornée** : au plus [NET_SLOTS] téléchargements en parallèle pour l'écran ; le préchargement (3 fils) se met en
 *   pause quand l'écran en a besoin ([foregroundBusy]).
 * - **Une entrée par adresse** : `Vary` est retiré, la fraîcheur est écrite par [MapCachePolicy] (30 jours pour une tuile).
 *
 * Toute erreur renvoie null : la WebView fait alors elle-même la requête.
 */
internal class MapHttpCache(
    val cache: Cache?,
    base: OkHttpClient = OkHttpClient(),
    val hosts: List<String> = DEFAULT_HOSTS,
    /** Faux seulement en test (serveur local en http). */
    private val httpsOnly: Boolean = true,
    /** Horloge pour l'âge des copies (remplacée en test pour vieillir le cache). */
    private val clock: () -> Long = System::currentTimeMillis,
    /** Réseau disponible ? Hors ligne, une copie périmée vaut mieux que rien. */
    private val online: () -> Boolean = { true },
) {
    val client: OkHttpClient = base.newBuilder()
        .cache(cache)
        .connectionPool(ConnectionPool(8, 5, TimeUnit.MINUTES))
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .addNetworkInterceptor(Normalize)
        .build()

    /** Même pool de connexions, sans cache : pour ouvrir des connexions à l'avance. */
    private val connClient: OkHttpClient = client.newBuilder().cache(null).callTimeout(6, TimeUnit.SECONDS).build()

    private val inflight = ConcurrentHashMap<String, CountDownLatch>()
    private val netSlots = Semaphore(NET_SLOTS)
    private val foreground = AtomicInteger()
    private val refresher = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, ArrayBlockingQueue(64)) { r ->
        Thread(r, "map-refresh").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }.apply { allowCoreThreadTimeOut(true); setRejectedExecutionHandler { _, _ -> /* file pleine : le rafraîchissement attendra la prochaine visite */ } }

    /** Modèle d'adresse des tuiles vectorielles (routes, noms), lu dans le style par [prefetch] ; null avant. */
    @Volatile var vectorTemplate: String? = null
        private set

    fun handles(url: HttpUrl): Boolean =
        (url.isHttps || !httpsOnly) && hosts.any { url.host == it || url.host.endsWith(".$it") }

    /** L'écran attend des fonds en ce moment : le préchargement s'efface (voir [PrefetchRunner]). */
    fun foregroundBusy(): Boolean = foreground.get() > 2

    /** null si la requête n'est pas pour nous (autre hôte, autre méthode) ou en cas d'échec réseau. */
    fun serve(url: String, method: String, requestHeaders: Map<String, String>): MapHttpResponse? {
        if (!method.equals("GET", true)) return null
        val u = url.toHttpUrlOrNull()?.takeIf(::handles) ?: return null
        return try {
            val req = Request.Builder().url(u).apply {
                // pas d'Accept-Encoding ni d'Origin : OkHttp gère la compression, et la réponse est servie à l'origine de la page
                requestHeaders.forEach { (k, v) -> if (k.lowercase() in FORWARDED) header(k, v) }
            }.build()
            val res = obtain(req, foreground = true) ?: return null
            if (res.code in 300..399) { res.close(); return null }
            val body = res.body ?: run { res.close(); return null }
            val type = body.contentType()
            val headers = HashMap<String, String>()
            res.headers.names().forEach { n -> if (n.lowercase() !in DROPPED) headers[n] = res.headers[n].orEmpty() }
            if (headers.keys.none { it.equals("Access-Control-Allow-Origin", true) }) headers["Access-Control-Allow-Origin"] = "*"
            MapHttpResponse(
                mime = type?.let { "${it.type}/${it.subtype}" } ?: "application/octet-stream", charset = type?.charset()?.name(),
                status = res.code, reason = res.message.ifBlank { "OK" }, headers = headers, body = body.byteStream(),
            )
        } catch (e: Exception) {
            null
        }
    }

    // ---- cache d'abord, réseau ensuite ----

    private fun kindOf(url: HttpUrl) = MapCachePolicy.kind(url.encodedPath)

    /** La copie du cache (même périmée), ou null. Aucun réseau. */
    private fun lookup(req: Request): Response? {
        if (cache == null) return null
        val r = client.newCall(req.newBuilder().cacheControl(CacheControl.FORCE_CACHE).build()).execute()
        if (r.cacheResponse == null) { r.close(); return null }
        return r
    }

    private fun obtain(req: Request, foreground: Boolean): Response? {
        val cached = lookup(req)
        val age = cached?.let { clock() - it.receivedResponseAtMillis }
        return when (MapCachePolicy.decide(kindOf(req.url), age, online())) {
            MapCachePolicy.Use.CACHE -> cached
            MapCachePolicy.Use.CACHE_AND_REFRESH -> { refreshLater(req); cached }
            MapCachePolicy.Use.NETWORK -> { cached?.close(); network(req, foreground) }
            MapCachePolicy.Use.NETWORK_OR_CACHE -> {
                val n = try { network(req.revalidating(), foreground) } catch (e: IOException) { null }
                if (n != null && n.isSuccessful) { cached?.close(); n } else { n?.close(); cached }
            }
        }
    }

    private fun Request.revalidating(): Request = newBuilder().cacheControl(CacheControl.Builder().maxAge(0, TimeUnit.SECONDS).build()).build()

    /** Revalidation en arrière-plan d'une copie vieille (une seule par adresse). */
    private fun refreshLater(req: Request) {
        val key = req.url.toString()
        val mine = CountDownLatch(1)
        if (inflight.putIfAbsent(key, mine) != null) return
        try {
            refresher.execute {
                try {
                    runCatching { download(req.revalidating(), foreground = false).close() }
                } finally { inflight.remove(key, mine); mine.countDown() }
            }
        } catch (e: Exception) { inflight.remove(key, mine); mine.countDown() }
    }

    /** Téléchargement partagé : si la même adresse est déjà en route, on attend son résultat dans le cache. */
    private fun network(req: Request, foreground: Boolean): Response {
        val key = req.url.toString()
        val mine = CountDownLatch(1)
        val other = inflight.putIfAbsent(key, mine)
        if (other != null) {
            other.await(NET_WAIT_S, TimeUnit.SECONDS)
            lookup(req)?.let { return it }
        }
        try {
            return download(req, foreground)
        } finally {
            if (other == null) { inflight.remove(key, mine); mine.countDown() }
        }
    }

    /**
     * Le réseau, sous la borne de concurrence. Le corps (petit : tuile, glyphes, sprite) est lu en entier tout de suite : la
     * copie est alors écrite sur le disque avant que la réponse soit rendue, et les demandes en attente la trouvent.
     */
    private fun download(req: Request, foreground: Boolean): Response {
        if (!netSlots.tryAcquire(NET_WAIT_S, TimeUnit.SECONDS)) throw IOException("trop de téléchargements en cours")
        if (foreground) this.foreground.incrementAndGet()
        try {
            val res = client.newCall(req).execute()
            val body = res.body ?: run { res.close(); throw IOException("réponse sans corps") }
            val src = body.source()
            src.request(MAX_BUFFERED + 1)
            if (src.buffer.size > MAX_BUFFERED) return res // gros : en flux, sans copie mémoire
            val bytes = src.readByteArray()
            body.close()
            return res.newBuilder().body(bytes.toResponseBody(body.contentType())).build()
        } finally {
            if (foreground) this.foreground.decrementAndGet()
            netSlots.release()
        }
    }

    // ---- préchauffage ----

    /** Ouvre le disque du cache (journal) : à appeler hors du fil principal. */
    fun initialize() { runCatching { cache?.initialize() } }

    /** Vide le cache si le téléphone est presque plein. */
    fun purgeIfLowDisk(freeBytes: Long) { if (MapCachePolicy.shouldPurge(freeBytes)) runCatching { cache?.evictAll() } }

    /**
     * Ouvre les connexions TLS / HTTP/2 vers les hébergeurs de fonds avant la première vraie requête (la poignée de main
     * coûte 100 à 400 ms sur mobile). À appeler hors du fil principal.
     */
    fun preconnect(urls: List<String> = PRECONNECT) {
        val ts = urls.map { u ->
            Thread({
                runCatching { connClient.newCall(Request.Builder().url(u).head().build()).execute().close() }
            }, "map-preconnect").apply { isDaemon = true; start() }
        }
        ts.forEach { runCatching { it.join(7_000) } }
    }

    /** Télécharge sans rien en faire : la réponse reste dans le cache (préchargement du style et du premier écran). */
    fun warm(url: String): ByteArray? = try {
        val req = Request.Builder().url(url).header("Accept", "*/*").build()
        obtain(req, foreground = false)?.use { r -> if (r.isSuccessful) r.body?.bytes() else null }
    } catch (e: Exception) {
        null
    }

    /**
     * Réponses du réseau avant leur mise en cache : retire `Vary` (une seule entrée par adresse, quel que soit l'appelant)
     * et écrit la fraîcheur de [MapCachePolicy] (30 jours pour une tuile, 12 h pour le style), sauf `no-store`.
     */
    private object Normalize : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val res = chain.proceed(chain.request())
            val cc = res.header("Cache-Control").orEmpty()
            val b = res.newBuilder().removeHeader("Vary")
            if (res.isSuccessful && !cc.contains("no-store", true)) {
                val kind = MapCachePolicy.kind(res.request.url.encodedPath)
                b.header("Cache-Control", "public, max-age=${MapCachePolicy.freshSeconds(kind, MapCachePolicy.maxAge(cc))}")
                b.removeHeader("Expires").removeHeader("Pragma")
            }
            return b.build()
        }
    }

    /** Une tuile du préchargement (satellite ou vectorielle) : déjà là, téléchargée, ou échec. Politesse : pas de cookies, agent identifié. */
    fun prefetchOne(url: String): PrefetchFetch {
        val u = url.toHttpUrlOrNull()?.takeIf(::handles) ?: return PrefetchFetch.Failed(fatal = false)
        val req = Request.Builder().url(u).header("User-Agent", PREFETCH_UA).header("Accept", "image/*,*/*;q=0.8").build()
        return try {
            lookup(req)?.let { it.close(); return PrefetchFetch.Cached }
            network(req, foreground = false).use { r ->
                if (r.isSuccessful) PrefetchFetch.Downloaded((r.body?.bytes()?.size ?: 0).toLong())
                else PrefetchFetch.Failed(fatal = r.code == 429 || r.code == 403 || r.code == 503)
            }
        } catch (e: Exception) {
            PrefetchFetch.Failed(fatal = false)
        }
    }

    /**
     * Préchargement du premier écran : style, sprites, polices du globe et tuiles de zoom 1, d'après le style lui-même
     * (aucune URL en dur). Renvoie le nombre de ressources mises en cache. Retient aussi le modèle d'adresse des tuiles
     * vectorielles ([vectorTemplate]) pour le préchargement autour des lieux.
     */
    fun prefetch(styleUrl: String, hiDpi: Boolean): Int {
        val style = warm(styleUrl)?.let { runCatching { JSONObject(String(it)) }.getOrNull() } ?: return 0
        var n = 1
        fun go(u: String?) { if (u != null && handles(u.toHttpUrlOrNull() ?: return) && warm(u) != null) n++ }
        style.optString("sprite").takeIf { it.isNotBlank() }?.let { s ->
            val suffix = if (hiDpi) "@2x" else ""
            go("$s$suffix.json"); go("$s$suffix.png")
        }
        val glyphs = style.optString("glyphs")
        if (glyphs.isNotBlank()) {
            val stacks = LinkedHashSet<String>()
            style.optJSONArray("layers")?.let { ls ->
                for (i in 0 until ls.length()) {
                    val f = ls.optJSONObject(i)?.optJSONObject("layout")?.optJSONArray("text-font") ?: continue
                    if (f.length() > 0 && (0 until f.length()).all { f.opt(it) is String }) stacks += (0 until f.length()).joinToString(",") { f.getString(it) }
                }
            }
            stacks.take(2).forEach { s -> go(glyphs.replace("{fontstack}", java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")).replace("{range}", "0-255")) }
        }
        val sources = style.optJSONObject("sources")
        sources?.keys()?.forEach { k ->
            val src = sources.optJSONObject(k) ?: return@forEach
            if (src.optString("type") != "vector") return@forEach
            val tiles = src.optJSONArray("tiles")?.optString(0)?.takeIf { it.isNotBlank() }
                ?: src.optString("url").takeIf { it.isNotBlank() }?.let { tj -> warm(tj)?.let { b -> runCatching { JSONObject(String(b)).optJSONArray("tiles")?.optString(0) }.getOrNull() } }
            if (tiles != null) {
                if (vectorTemplate == null && tiles.contains("{z}") && handles(tiles.replace("{z}", "0").replace("{x}", "0").replace("{y}", "0").toHttpUrlOrNull() ?: return@forEach)) vectorTemplate = tiles
                for (x in 0..1) for (y in 0..1) go(tiles.replace("{z}", "1").replace("{x}", "$x").replace("{y}", "$y"))
            }
        }
        return n
    }

    companion object {
        /** Téléchargements simultanés pour l'écran : HTTP/2 multiplexe, mais on ne sature ni la radio ni l'appareil. */
        const val NET_SLOTS = 24
        private const val NET_WAIT_S = 12L
        /** Au-delà, une réponse n'est pas lue en entier avant d'être rendue (pas de copie en mémoire). */
        private const val MAX_BUFFERED = 4L * 1024 * 1024
        const val PREFETCH_UA = "Nutkin-Android (precache modeste autour des lieux de l'utilisateur)"
        const val DIR = "map-tiles"
        private const val LEGACY_DIR = "map-http"
        val DEFAULT_HOSTS = listOf("cartocdn.com", "openfreemap.org", "arcgisonline.com", "s3.amazonaws.com")
        /** Hébergeurs ouverts à l'avance : imagerie et style/tuiles vectorielles. */
        val PRECONNECT = listOf("https://server.arcgisonline.com/", "https://tiles.openfreemap.org/")
        private val FORWARDED = setOf("accept", "user-agent")
        private val DROPPED = setOf("content-length", "content-encoding", "transfer-encoding", "connection", "set-cookie")

        @Volatile private var shared: MapHttpCache? = null

        /** Espace libre du stockage interne (octets), 0 si inconnu. */
        fun freeBytes(context: Context): Long =
            runCatching { StatFs(context.applicationContext.cacheDir.path).availableBytes }.getOrDefault(0L)

        fun get(context: Context): MapHttpCache = shared ?: synchronized(this) {
            shared ?: run {
                val app = context.applicationContext
                val free = freeBytes(app)
                val size = MapCachePolicy.cacheBytes(free)
                MapHttpCache(Cache(File(app.cacheDir, DIR), size), online = { app.isOnline() }).also { shared = it }
            }
        }

        /** Travaux disque du démarrage, à lancer hors du fil principal : ouverture du journal, purge si presque plein, ancien cache supprimé. */
        fun housekeeping(context: Context) {
            val app = context.applicationContext
            get(app).apply { initialize(); purgeIfLowDisk(freeBytes(app)) }
            runCatching { File(app.cacheDir, LEGACY_DIR).takeIf { it.exists() }?.deleteRecursively() }
        }
    }
}
