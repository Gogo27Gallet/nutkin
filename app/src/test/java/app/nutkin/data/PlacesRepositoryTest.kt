package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.core.Geocoder
import app.nutkin.core.Place
import app.nutkin.core.PlaceCandidate
import app.nutkin.core.PlaceCategory
import app.nutkin.core.PlaceDetails
import app.nutkin.core.PlaceExtractor
import app.nutkin.core.PlaceKind
import app.nutkin.core.PlaceSource
import app.nutkin.core.Platform
import app.nutkin.core.RateLimiter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Lieux multiples d'une sauvegarde : base Room en mémoire, Nominatim simulé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlacesRepositoryTest {
    private lateinit var db: NutkinDb
    private lateinit var repo: SaveRepository
    private val scheduled = ArrayList<Long>()
    private val gaz = Gazetteer(java.io.File("src/main/assets/places.tsv").readText())
    private var nominatim: (String) -> String? = { "[]" }

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        val fake = Interceptor { chain ->
            val body = nominatim(chain.request().url.toString())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(if (body != null) 200 else 404).message("x")
                .body((body ?: "").toResponseBody("application/json".toMediaType())).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(fake).build()
        repo = SaveRepository(
            ctx, db, Prefs(ctx, "places-test").also { it.clear() }, http,
            geocoder = Geocoder(http, "https://nominatim.test", RateLimiter(0), { "https://$it.wiki.test" }),
            gazetteer = { gaz }, enqueueEnrich = { scheduled += it },
        )
        runBlocking { repo.seedCollections(setOf("cuisine", "escapades", "tables")) }
    }

    @After fun tearDown() = db.close()

    private val caption = "Best places to eat in Rome 🍝\n1. Two Sizes\n2. Tonnarello\n3. Mariuccia\n#rome"

    private fun saveRome(): Long = runBlocking {
        val found = PlaceExtractor.extractAll(caption, gaz)
        val sel = PlaceExtractor.defaultSelection(found)
        val chosen = found.filterIndexed { i, _ -> sel[i] }
        val out = repo.save(Draft(url = "https://www.tiktok.com/@a/video/1", platform = Platform.TikTok, title = "Rome", caption = caption, metaStatus = MetaStatus.DONE, places = chosen))
        (out as SaveOutcome.Saved).id
    }

    @Test fun save_stores_all_places_and_the_primary() = runBlocking {
        val id = saveRome()
        val places = repo.placesOf(id)
        assertEquals(listOf("Two Sizes", "Tonnarello", "Mariuccia"), places.map { it.name })
        assertEquals(listOf(0, 1, 2), places.map { it.position })
        assertTrue(places.all { it.enrichStatus == PlaceEnrich.PENDING && it.context == "Rome" && it.source == PlaceSource.LIST.name })
        assertEquals("Two Sizes", repo.get(id)!!.placeName)
        assertTrue(id in scheduled)
        assertEquals(mapOf(id to 3), repo.observePlaceCountsBySave().first())
        assertEquals(3, repo.observePlaces().first().size)
        assertEquals(id, repo.observePlaces().first().first().save.id)
    }

    @Test fun legacy_single_place_draft_still_works() = runBlocking {
        val out = repo.save(Draft(url = "https://x.test", platform = Platform.Web, place = Place("Lisbonne"), metaStatus = MetaStatus.DONE))
        val id = (out as SaveOutcome.Saved).id
        val p = repo.placesOf(id).single()
        assertEquals("Lisbonne", p.name)
        assertEquals(PlaceKind.AREA.name, p.kind)
        assertTrue(p.located) // coordonnées du dictionnaire
        assertTrue(repo.get(id)!!.onMap)
    }

    @Test fun primary_follows_reorder_and_removal() = runBlocking {
        val id = saveRome()
        val places = repo.placesOf(id)
        repo.setPrimaryPlace(places[2].id)
        assertEquals(listOf("Mariuccia", "Two Sizes", "Tonnarello"), repo.placesOf(id).map { it.name })
        assertEquals("Mariuccia", repo.get(id)!!.placeName)
        repo.removePlace(places[2].id)
        assertEquals("Two Sizes", repo.get(id)!!.placeName)
        assertEquals(listOf(0, 1), repo.placesOf(id).map { it.position })
        repo.setPlace(id, null) // ancienne API : retire le principal
        assertEquals("Tonnarello", repo.get(id)!!.placeName)
        repo.setPlace(id, Place("Roscioli", "Via dei Giubbonari 21", 41.89, 12.47))
        assertEquals("Roscioli", repo.get(id)!!.placeName)
        assertEquals(41.89, repo.get(id)!!.lat!!, 1e-9)
        assertEquals(1, repo.placesOf(id).size)
    }

    @Test fun add_ignores_duplicates_and_note_update() = runBlocking {
        val id = saveRome()
        val ids = repo.addPlaces(id, listOf(PlaceCandidate("tonnarello"), PlaceCandidate("Supplizio")))
        assertEquals(1, ids.size)
        repo.setPlaceNote(ids.single(), "  le supplì  ")
        assertEquals("le supplì", repo.getPlace(ids.single())!!.note)
        assertEquals(4, repo.placesOf(id).size)
    }

    @Test fun locate_all_enriches_and_marks_not_found() = runBlocking {
        val id = saveRome()
        nominatim = { u ->
            if (u.contains("Tonnarello")) """[{"osm_type":"node","osm_id":1,"lat":"41.8899","lon":"12.4706","category":"amenity","type":"restaurant","name":"Tonnarello",
                "display_name":"Tonnarello","address":{"road":"Via della Paglia","house_number":"1","city":"Roma","country":"Italia","country_code":"it"},
                "extratags":{"opening_hours":"Mo-Su 12:00-23:30"},"namedetails":{"name":"Tonnarello"}}]""" else "[]"
        }
        val before = repo.get(id)!!.updatedAt
        assertTrue(repo.locateAll(id))
        val p = repo.placesOf(id)
        val t = p.first { it.name == "Tonnarello" }
        assertEquals(PlaceEnrich.DONE, t.enrichStatus)
        assertEquals(PlaceCategory.RESTAURANT.name, t.category)
        assertEquals("🍽️", t.emoji)
        assertEquals("Mo-Su 12:00-23:30", t.openingHours)
        assertEquals("node/1", t.osmId)
        assertTrue(t.located)
        assertEquals(listOf(PlaceEnrich.FAILED, PlaceEnrich.FAILED), p.filter { it.name != "Tonnarello" }.map { it.enrichStatus })
        assertTrue(repo.get(id)!!.updatedAt >= before)
        assertEquals(1, repo.observeLocatedPlaces().first().size)
        // rien à refaire
        assertTrue(repo.locateAll(id))
        val near = repo.placesNear(41.89, 12.47, 2.0)
        assertEquals("Tonnarello", near.single().item.place.name)
        assertTrue(repo.placesNear(48.85, 2.35, 5.0).isEmpty())
    }

    @Test fun locate_all_reports_offline() = runBlocking {
        val id = saveRome()
        nominatim = { throw java.io.IOException("offline") }
        assertFalse(repo.locateAll(id))
        assertTrue(repo.placesOf(id).all { it.enrichStatus == PlaceEnrich.PENDING })
    }

    @Test fun places_found_later_are_extracted() = runBlocking {
        val out = repo.save(Draft(url = "https://www.tiktok.com/@a/video/2", platform = Platform.TikTok, metaStatus = MetaStatus.PENDING))
        val id = (out as SaveOutcome.Saved).id
        assertTrue(repo.placesOf(id).isEmpty())
        repo.applyMetadata(id, app.nutkin.core.Metadata(title = "Rome", caption = caption))
        assertEquals(3, repo.extractPlaces(id))
        assertEquals(listOf("Two Sizes", "Tonnarello", "Mariuccia"), repo.placesOf(id).map { it.name })
        assertEquals(0, repo.extractPlaces(id)) // deuxième passage : rien de neuf
    }

    @Test fun favorite_and_done() = runBlocking {
        val id = saveRome()
        repo.setFavorite(id, true)
        repo.setDone(id, true)
        assertTrue(repo.get(id)!!.favorite && repo.get(id)!!.done)
        assertEquals(listOf(id), repo.observeFavorites().first().map { it.id })
        assertEquals(listOf(id), repo.observeDone().first().map { it.id })
        repo.setFavorite(id, false)
        assertTrue(repo.observeFavorites().first().isEmpty())
    }

    @Test fun delete_cascades_and_counts_by_collection() = runBlocking {
        val id = saveRome()
        val col = repo.get(id)!!.collectionId
        assertEquals(3, repo.observePlaceCountsByCollection().first()[col])
        repo.delete(id)
        assertTrue(db.places().getAll().isEmpty())
    }

    @Test fun exports_include_places() = runBlocking {
        val id = saveRome()
        val json = JSONObject(repo.exportJson())
        val s = json.getJSONArray("saves").getJSONObject(0)
        assertEquals(3, s.getJSONArray("places").length())
        assertEquals("Two Sizes", s.getJSONArray("places").getJSONObject(0).getString("name"))
        val col = repo.get(id)!!.collectionId!!
        val text = repo.sharePlaylistText(col)!!
        assertTrue(text.contains("Tonnarello") && text.contains("Mariuccia"))
        val csv = repo.sharePlaylistCsv(col)!!
        assertEquals(4, csv.trim().lines().size) // en-tête + 3 lieux
        assertTrue(repo.sharePlaylistMarkdown(col)!!.contains("  - "))
    }

    @Test fun playlist_uses_place_categories() = runBlocking {
        val tables = db.collections().getAll().first { it.slug == "tables" }.id
        val escapades = db.collections().getAll().first { it.slug == "escapades" }.id
        assertEquals(tables, repo.suggestPlaylist("Rome en 3 jours #travel #rome", "Rome", listOf(PlaceCategory.RESTAURANT, PlaceCategory.CAFE))?.id)
        assertEquals(escapades, repo.suggestPlaylist("trop beau", null, listOf(PlaceCategory.CITY, PlaceCategory.BEACH))?.id)
        assertNull(repo.suggestPlaylist("trop beau", null, emptyList()))
    }
}
