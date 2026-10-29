package app.nutkin.ui.map

import okhttp3.Cache
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.util.Collections

/** Cache disque des fonds de carte : deuxième lancement sans réseau, en-têtes respectés, hôtes limités (serveur local). */
class MapHttpCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: ServerSocket
    private val hits: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private var cacheControl: String? = "public, max-age=86400"
    private var up = true
    private var status = 200
    private var extraHeader: String? = null
    private var delayMs = 0L
    private var now = System.currentTimeMillis()
    private val base get() = "http://127.0.0.1:${server.localPort}"

    private fun style() = """{"version":8,"sprite":"$base/v/1/sprite","glyphs":"$base/v/1/fonts/{fontstack}/{range}.pbf",
        "sources":{"s":{"type":"vector","tiles":["$base/v/1/tiles/{z}/{x}/{y}.mvt"]}},
        "layers":[{"id":"a","type":"symbol","source":"s","layout":{"text-font":["Open Sans Regular"]}}]}"""

    /** Petit serveur HTTP/1.1 local : une réponse par connexion. */
    @Before fun start() {
        server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = try { server.accept() } catch (e: Exception) { break }
                thread(isDaemon = true) { runCatching {
                    sock.use {
                        val reader = it.getInputStream().bufferedReader()
                        val path = reader.readLine().split(" ")[1]
                        while (reader.readLine().orEmpty().isNotEmpty()) { /* en-têtes */ }
                        hits += path
                        if (!up) return@use
                        if (delayMs > 0) Thread.sleep(delayMs)
                        val body = (if (path.endsWith("style.json")) style() else "x").toByteArray()
                        val head = "HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n" +
                            (cacheControl?.let { c -> "Cache-Control: $c\r\n" } ?: "") + (extraHeader?.let { h -> "$h\r\n" } ?: "") + "\r\n"
                        it.getOutputStream().apply { write(head.toByteArray()); write(body); flush() }
                    }
                } }
            }
        }
    }

    @After fun stop() = server.close()

    private fun cache(online: Boolean = true) = MapHttpCache(
        Cache(tmp.newFolder(), 10L * 1024 * 1024), OkHttpClient(), hosts = listOf("127.0.0.1"), httpsOnly = false,
        clock = { now }, online = { online },
    )

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(what, cond())
    }

    @Test fun second_request_is_served_from_disk_without_network() {
        val c = cache()
        val u = "$base/v/1/tiles/1/0/1.mvt"
        val a = c.serve(u, "GET", mapOf("Accept" to "*/*", "Origin" to "https://appassets.androidplatform.net"))
        assertNotNull(a); assertEquals(200, a!!.status); assertEquals("x", a.body.readBytes().decodeToString())
        val b = c.serve(u, "GET", emptyMap())
        assertEquals("x", b!!.body.readBytes().decodeToString())
        assertEquals(1, hits.size)
        assertEquals("*", b.headers["Access-Control-Allow-Origin"])
    }

    @Test fun cached_tiles_still_work_offline() {
        val c = cache()
        val u = "$base/v/1/tiles/1/1/1.mvt"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        up = false
        assertEquals("x", c.serve(u, "GET", emptyMap())!!.body.readBytes().decodeToString())
        // une ressource jamais vue, hors ligne : null, la WebView fait sa propre requête
        assertNull(c.serve("$base/v/1/tiles/2/0/0.mvt", "GET", emptyMap()))
    }

    @Test fun answers_without_cache_headers_get_a_default_freshness() {
        cacheControl = null
        val c = cache()
        val u = "$base/elevation-tiles-prod/terrarium/2/2/1.png"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        assertEquals(1, hits.size)
    }

    @Test fun old_copy_is_served_at_once_and_refreshed_in_the_background() {
        val c = cache()
        val u = "$base/v/1/tiles/9/3/4.mvt"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        assertEquals(1, hits.size)
        now += 8L * 24 * 3600 * 1000                                // la copie a 8 jours : on la sert d'abord, on la revalide après
        assertEquals("x", c.serve(u, "GET", emptyMap())!!.body.readBytes().decodeToString())
        waitFor("revalidation en arrière-plan") { hits.size == 2 }
        // la copie revalidée est neuve : elle n'appelle plus le réseau (l'horloge simulée revient au présent)
        now = System.currentTimeMillis()
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        Thread.sleep(150)
        assertEquals(2, hits.size)
    }

    @Test fun very_old_copy_tries_the_network_first_but_survives_it_failing() {
        val c = cache()
        val u = "$base/v/1/tiles/9/3/5.mvt"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        now += 200L * 24 * 3600 * 1000
        up = false
        assertEquals("x", c.serve(u, "GET", emptyMap())!!.body.readBytes().decodeToString())
        assertEquals(2, hits.size)                                  // le réseau a été tenté une fois
    }

    @Test fun offline_serves_any_age_without_touching_the_network() {
        val c = cache(online = false)
        val u = "$base/v/1/tiles/9/3/6.mvt"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        now += 400L * 24 * 3600 * 1000
        assertEquals("x", c.serve(u, "GET", emptyMap())!!.body.readBytes().decodeToString())
        Thread.sleep(100)
        assertEquals(1, hits.size)
    }

    @Test fun simultaneous_requests_for_the_same_tile_share_one_download() {
        delayMs = 300
        val c = cache()
        val u = "$base/v/1/tiles/9/3/7.mvt"
        val out = Collections.synchronizedList(mutableListOf<String>())
        val ts = List(4) { thread { out += c.serve(u, "GET", emptyMap())!!.body.readBytes().decodeToString() } }
        ts.forEach { it.join(10_000) }
        assertEquals(listOf("x", "x", "x", "x"), out)
        assertEquals(1, hits.size)
    }

    @Test fun vary_headers_do_not_split_the_cache_entry() {
        extraHeader = "Vary: Accept-Language, User-Agent, Accept"
        val c = cache()
        val u = "$base/v/1/tiles/9/3/8.mvt"
        c.serve(u, "GET", mapOf("User-Agent" to "WebView", "Accept" to "image/webp"))!!.body.readBytes()
        val b = c.serve(u, "GET", mapOf("User-Agent" to "autre", "Accept" to "*/*"))!!
        assertEquals("x", b.body.readBytes().decodeToString())
        assertTrue(b.headers.keys.none { it.equals("Vary", true) })
        assertEquals(1, hits.size)
    }

    @Test fun prefetch_tiles_fill_the_cache_once_and_report_server_refusals() {
        val c = cache()
        val u = "$base/tile/15/1/2"
        val first = c.prefetchOne(u)
        assertTrue(first is PrefetchFetch.Downloaded && first.bytes == 1L)
        assertEquals(PrefetchFetch.Cached, c.prefetchOne(u))
        // la WebView trouve la tuile préchargée : aucun réseau
        assertEquals("x", c.serve(u, "GET", mapOf("Accept" to "image/webp"))!!.body.readBytes().decodeToString())
        assertEquals(1, hits.size)
        status = 429
        assertEquals(PrefetchFetch.Failed(fatal = true), c.prefetchOne("$base/tile/15/1/3"))
        assertEquals(PrefetchFetch.Failed(fatal = false), c.prefetchOne("https://example.com/tile/1/1/1"))   // pas un hôte de carte
    }

    @Test fun no_store_is_respected() {
        cacheControl = "no-store"
        val c = cache()
        val u = "$base/live"
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        c.serve(u, "GET", emptyMap())!!.body.readBytes()
        assertEquals(2, hits.size)
    }

    @Test fun only_map_hosts_https_and_get_requests_are_handled() {
        val c = MapHttpCache(Cache(tmp.newFolder(), 1024 * 1024))
        assertNull(c.serve("https://example.com/x", "GET", emptyMap()))
        assertNull(c.serve("http://tiles.basemaps.cartocdn.com/x", "GET", emptyMap())) // pas de http clair
        assertNull(c.serve("https://tiles.basemaps.cartocdn.com/x", "POST", emptyMap()))
        assertNull(c.serve("https://evilcartocdn.com/x", "GET", emptyMap()))
        assertTrue(c.handles(okhttp3.HttpUrl.Builder().scheme("https").host("basemaps.cartocdn.com").build()))
        assertTrue(c.handles(okhttp3.HttpUrl.Builder().scheme("https").host("s3.amazonaws.com").build()))
    }

    @Test fun bundled_globe_assets_never_go_through_the_http_cache() {
        // le fond embarqué (tuiles, frontières, étiquettes, glyphes) est servi par WebViewAssetLoader : ni réseau ni disque en double
        val c = MapHttpCache(null)
        listOf("basemap/0/0/0.webp", "basemap/borders.geojson", "basemap/labels.geojson", "fonts/NotoSans-Regular/0-255.pbf").forEach {
            val u = "https://$MAP_HOST/assets/map/$it"
            assertTrue(!c.handles(okhttp3.HttpUrl.Builder().scheme("https").host(MAP_HOST).addPathSegments("assets/map/$it").build()))
            assertNull(c.serve(u, "GET", emptyMap()))
        }
    }

    @Test fun prefetch_reads_the_style_and_warms_sprite_fonts_and_first_tiles() {
        val c = cache()
        val n = c.prefetch("$base/gl/style.json", hiDpi = true)
        assertEquals(1 + 2 + 1 + 4, n) // style, sprite@2x (json + png), polices 0-255, 4 tuiles de zoom 1
        assertEquals("$base/v/1/tiles/{z}/{x}/{y}.mvt", c.vectorTemplate)   // gardé pour le préchargement autour des lieux
        assertTrue(hits.any { it.endsWith("/sprite@2x.png") })
        assertTrue(hits.any { it.contains("/fonts/Open%20Sans%20Regular/0-255.pbf") })
        assertTrue(hits.any { it.endsWith("/tiles/1/1/1.mvt") })
        // tout est dans le cache : une seconde passe ne retourne pas au réseau
        val before = hits.size
        c.prefetch("$base/gl/style.json", hiDpi = true)
        assertEquals(before, hits.size)
    }
}
