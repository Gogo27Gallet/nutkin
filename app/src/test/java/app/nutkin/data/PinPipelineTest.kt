package app.nutkin.data

import android.app.Application
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.core.Geocoder
import app.nutkin.core.MetadataFetcher
import app.nutkin.core.PlaceCategory
import app.nutkin.core.PlaceKind
import app.nutkin.core.RateLimiter
import app.nutkin.share.Phase
import app.nutkin.share.ShareViewModel
import app.nutkin.ui.map.pinsJson
import app.nutkin.ui.places.toUi
import app.nutkin.ui.screens.toPin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Régression « ça n'ajoute plus Amsterdam » : toute la chaîne, de la légende à l'épingle envoyée à la carte
 * (feuille de partage ou lien collé -> base -> lieux localisés -> épingles -> JSON de `setPins`), sans réseau réel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PinPipelineTest {
    private lateinit var db: NutkinDb
    private lateinit var repo: SaveRepository
    private lateinit var prefs: Prefs
    private lateinit var fetcher: MetadataFetcher
    private val gaz = Gazetteer(java.io.File("src/main/assets/places.tsv").readText())
    private var nominatim: (String) -> String? = { "[]" }
    private var oembedTitle = ""

    private val screamingBeans = """[{"osm_type":"node","osm_id":7,"lat":"52.3702","lon":"4.8952","category":"amenity","type":"cafe","name":"Screaming Beans",
        "display_name":"Screaming Beans, Amsterdam","address":{"road":"Kerkstraat","city":"Amsterdam","country":"Pays-Bas","country_code":"nl"},
        "extratags":{},"namedetails":{"name":"Screaming Beans"}}]"""

    @Before fun setUp() {
        Gazetteer.loader = { java.io.File("src/main/assets/places.tsv").readText() }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        val fake = Interceptor { chain ->
            val url = chain.request().url.toString()
            val (code, body) = when {
                url.contains("nominatim.test") -> nominatim(url).let { if (it != null) 200 to it else 500 to "" }
                url.contains("tiktok.com/oembed") -> 200 to """{"title":${org.json.JSONObject.quote(oembedTitle)},"author_name":"a","thumbnail_url":"https://img.test/t.jpg"}"""
                else -> 404 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(fake).build()
        prefs = Prefs(ctx, "pins-test").also { it.clear() }
        repo = SaveRepository(
            ctx, db, prefs, http,
            geocoder = Geocoder(http, "https://nominatim.test", RateLimiter(0), { "https://$it.wiki.test" }),
            gazetteer = { gaz }, enqueueEnrich = { },
        )
        fetcher = MetadataFetcher(http)
        runBlocking { repo.seedCollections(setOf("cuisine", "escapades", "tables")) }
    }

    @After fun tearDown() = db.close()

    private fun idleUntil(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!cond()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.currentTimeMillis() > end) error("timeout: $what")
            Thread.sleep(10)
        }
    }

    /** Ce que la carte reçoit : les lieux localisés de la base -> épingles -> JSON de setPins. */
    private fun pinNames(): List<String> = runBlocking {
        val pins = repo.observeLocatedPlaces().first().toUi().filter { it.located }.map { it.toPin() }
        val json = pinsJson(pins)
        (0 until json.length()).map { json.getJSONObject(it).getString("title") }
    }

    private fun share(text: String, caption: String) {
        oembedTitle = caption
        val vm = ShareViewModel(repo, fetcher, prefs, "$caption https://www.tiktok.com/@a/video/${text.hashCode()}", null)
        idleUntil("aperçu") { vm.state.value.fetch != app.nutkin.share.Fetch.Loading && vm.state.value.collectionId != null }
        idleUntil("lieux") { !vm.state.value.placesLoading }
        vm.onRanger()
        idleUntil("rangé") { vm.state.value.phase == Phase.Saved }
    }

    @Test fun share_city_only_caption_gives_a_pin() {
        share("a", "Weekend à Amsterdam 🇳🇱 #amsterdam #voyage")
        assertEquals(listOf("Amsterdam"), pinNames())
    }

    @Test fun share_city_only_caption_gives_a_pin_even_when_geocoder_is_offline() {
        nominatim = { throw java.io.IOException("offline") }
        share("b", "Weekend à Amsterdam 🇳🇱 #amsterdam #voyage")
        assertEquals(listOf("Amsterdam"), pinNames())
    }

    @Test fun share_venue_found_by_nominatim_is_pinned_near_the_city() {
        nominatim = { screamingBeans }
        share("c", "Best brunch in Amsterdam 📍Screaming Beans")
        assertEquals(listOf("Screaming Beans"), pinNames())
    }

    @Test fun share_venue_not_found_falls_back_to_the_city_pin() {
        nominatim = { "[]" }
        share("d", "Best brunch in Amsterdam 📍Screaming Beans")
        runBlocking { repo.locateAll(repo.observeAll().first().single().id) }
        assertEquals(listOf("Amsterdam"), pinNames())
    }

    @Test fun share_venue_while_offline_gets_pinned_once_back_online() {
        nominatim = { throw java.io.IOException("offline") }
        share("e", "Best brunch in Amsterdam 📍Screaming Beans")
        val id = runBlocking { repo.observeAll().first().single().id }
        runBlocking { assertTrue(!repo.locateAll(id)) } // hors ligne : à réessayer
        nominatim = { screamingBeans }
        runBlocking { assertTrue(repo.locateAll(id)) }
        assertEquals(listOf("Screaming Beans"), pinNames())
    }

    @Test fun pasted_link_city_caption_gives_a_pin() = runBlocking {
        oembedTitle = "Weekend à Amsterdam 🇳🇱 #amsterdam #voyage"
        val out = LinkSaver(repo, fetcher).save("https://www.tiktok.com/@a/video/99")
        assertTrue(out is LinkSaver.Result.Done)
        assertEquals(listOf("Amsterdam"), pinNames())
    }

    @Test fun pasted_link_venue_not_found_falls_back_to_the_city_pin() = runBlocking {
        oembedTitle = "Best brunch in Amsterdam 📍Screaming Beans"
        LinkSaver(repo, fetcher).save("https://www.tiktok.com/@a/video/98")
        val id = repo.observeAll().first().single().id
        repo.locateAll(id)
        assertEquals(listOf("Amsterdam"), pinNames())
    }

    @Test fun places_saved_before_and_after_the_map_both_show() = runBlocking {
        share("f", "Weekend à Amsterdam 🇳🇱 #amsterdam")
        // la carte s'ouvre : une collecte vivante de la base
        val seen = ArrayList<List<String>>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            repo.observeLocatedPlaces().collect { l -> seen += l.toUi().map { it.name } }
        }
        idleUntil("première liste") { seen.isNotEmpty() }
        assertEquals(listOf("Amsterdam"), seen.last())
        share("g", "Trois jours à Lisbonne #lisbonne")
        idleUntil("lieu ajouté en direct") { seen.last().sorted() == listOf("Amsterdam", "Lisbonne") }
        job.cancel()
        assertEquals(PlaceKind.AREA, PlaceKind.AREA)
        assertEquals(PlaceCategory.CITY.emoji, repo.observeLocatedPlaces().first().first().place.emoji)
    }
}
