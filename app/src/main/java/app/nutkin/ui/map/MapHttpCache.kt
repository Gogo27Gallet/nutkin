package app.nutkin.ui.map

import android.content.Context
import okhttp3.Cache
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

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
 * `shouldInterceptRequest` lui passe les requêtes GET vers les hébergeurs de fonds ([hosts]) ; OkHttp les sert depuis
 * le disque tant qu'elles sont fraîches (en-têtes `Cache-Control` / `Expires` / `ETag` respectés), sinon il va au
 * réseau et garde la réponse. Deuxième lancement : plus de réseau pour le globe ; hors ligne : la zone déjà vue reste affichée.
 * Une réponse sans consigne de cache (tuiles d'altitude AWS) est gardée [DEFAULT_TTL_DAYS] jours.
 * Toute erreur renvoie null : la WebView fait alors elle-même la requête.
 */
internal class MapHttpCache(
    val cache: Cache?,
    base: OkHttpClient = OkHttpClient(),
    val hosts: List<String> = DEFAULT_HOSTS,
    /** Faux seulement en test (serveur local en http). */
    private val httpsOnly: Boolean = true,
) {
    val client: OkHttpClient = base.newBuilder()
        .cache(cache)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .addNetworkInterceptor(DefaultFreshness)
        .build()

    fun handles(url: HttpUrl): Boolean =
        (url.isHttps || !httpsOnly) && hosts.any { url.host == it || url.host.endsWith(".$it") }

    /** null si la requête n'est pas pour nous (autre hôte, autre méthode) ou en cas d'échec réseau. */
    fun serve(url: String, method: String, requestHeaders: Map<String, String>): MapHttpResponse? {
        if (!method.equals("GET", true)) return null
        val u = url.toHttpUrlOrNull()?.takeIf(::handles) ?: return null
        return try {
            val req = Request.Builder().url(u).apply {
                // pas d'Accept-Encoding ni d'Origin : OkHttp gère la compression, et la réponse est servie à l'origine de la page
                requestHeaders.forEach { (k, v) -> if (k.lowercase() in FORWARDED) header(k, v) }
            }.build()
            val res = client.newCall(req).execute()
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

    /** Télécharge sans rien en faire : la réponse reste dans le cache (préchargement du style et du premier écran). */
    fun warm(url: String): ByteArray? = try {
        client.newCall(Request.Builder().url(url).header("Accept", "*/*").build()).execute().use { r ->
            if (r.isSuccessful) r.body?.bytes() else null
        }
    } catch (e: Exception) {
        null
    }

    /** Ajoute `Cache-Control` quand le serveur n'en donne pas (et ni `Expires`, ni `no-store`). */
    private object DefaultFreshness : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val res = chain.proceed(chain.request())
            val cc = res.header("Cache-Control").orEmpty()
            if (!res.isSuccessful || cc.isNotEmpty() || res.header("Expires") != null) return res
            return res.newBuilder().header("Cache-Control", "public, max-age=${TimeUnit.DAYS.toSeconds(DEFAULT_TTL_DAYS)}").build()
        }
    }

    /**
     * Préchargement du premier écran : style, sprites, polices du globe et tuiles de zoom 1, d'après le style lui-même
     * (aucune URL en dur). Renvoie le nombre de ressources mises en cache.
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
            if (tiles != null) for (x in 0..1) for (y in 0..1) go(tiles.replace("{z}", "1").replace("{x}", "$x").replace("{y}", "$y"))
        }
        return n
    }

    companion object {
        const val DEFAULT_TTL_DAYS = 7L
        const val MAX_BYTES = 80L * 1024 * 1024
        val DEFAULT_HOSTS = listOf("cartocdn.com", "openfreemap.org", "arcgisonline.com", "s3.amazonaws.com")
        private val FORWARDED = setOf("accept", "accept-language", "user-agent")
        private val DROPPED = setOf("content-length", "content-encoding", "transfer-encoding", "connection", "set-cookie")

        @Volatile private var shared: MapHttpCache? = null

        fun get(context: Context): MapHttpCache = shared ?: synchronized(this) {
            shared ?: MapHttpCache(Cache(File(context.applicationContext.cacheDir, "map-http"), MAX_BYTES)).also { shared = it }
        }
    }
}
