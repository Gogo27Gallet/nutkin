package app.nutkin.core

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** Enrichissement Nominatim/Wikipédia : réponses en dur, aucun réseau. */
class GeocoderEnrichTest {

    private val tonnarello = """[
      {"place_id":1,"osm_type":"node","osm_id":4242,"lat":"41.8899","lon":"12.4706","category":"amenity","type":"restaurant",
       "addresstype":"amenity","name":"Tonnarello","display_name":"Tonnarello, Via della Paglia, Trastevere, Roma, Italia","importance":0.1,
       "address":{"amenity":"Tonnarello","house_number":"1","road":"Via della Paglia","suburb":"Trastevere","city":"Roma","postcode":"00153","country":"Italia","country_code":"it"},
       "extratags":{"opening_hours":"Mo-Su 12:00-23:30","website":"https://tonnarello.it","phone":"+39 06 580 6404","cuisine":"italian;pasta"},
       "namedetails":{"name":"Tonnarello"}},
      {"place_id":2,"osm_type":"way","osm_id":99,"lat":"45.46","lon":"9.19","category":"amenity","type":"restaurant",
       "name":"Tonnarello Milano","display_name":"Tonnarello Milano, Milano, Italia","address":{"city":"Milano","country":"Italia","country_code":"it"},
       "extratags":{},"namedetails":{"name":"Tonnarello Milano"}}
    ]"""

    private val rome = Place("Rome", lat = 41.8919, lon = 12.5113)

    @Test fun parses_detailed_response() {
        val hits = Geocoder.parseDetailed(tonnarello)
        assertEquals(2, hits.size)
        val h = hits.first()
        assertEquals("Tonnarello", h.name)
        assertEquals("node/4242", h.osmId)
        assertEquals(PlaceCategory.RESTAURANT, h.category)
        assertEquals("Via della Paglia 1, 00153 Roma, Italia", h.address)
        assertEquals("Roma", h.city)
        assertEquals("Mo-Su 12:00-23:30", h.extratags["opening_hours"])
        assertTrue(Geocoder.parseDetailed("oops").isEmpty())
    }

    @Test fun french_address_has_number_first() {
        val json = """[{"lat":"48.86","lon":"2.34","category":"amenity","type":"bar","name":"Le Bar","display_name":"x",
            "address":{"house_number":"14","road":"Rue Saint-Sauveur","postcode":"75002","city":"Paris","country":"France","country_code":"fr"}}]"""
        assertEquals("14 Rue Saint-Sauveur, 75002 Paris, France", Geocoder.parseDetailed(json).single().address)
    }

    @Test fun picks_the_close_match_and_rejects_far_results() {
        val c = PlaceCandidate("Tonnarello", context = rome, category = PlaceCategory.RESTAURANT)
        val hits = Geocoder.parseDetailed(tonnarello)
        assertEquals("node/4242", Geocoder.pickBest(c, rome, 60.0, hits)?.osmId)
        // seul le résultat de Milan : trop loin de Rome
        assertNull(Geocoder.pickBest(c, rome, 60.0, hits.drop(1)))
        // nom trop différent
        assertNull(Geocoder.pickBest(PlaceCandidate("Two Sizes"), rome, 60.0, hits))
    }

    @Test fun details_from_tags() {
        val d = Geocoder.toDetails(Geocoder.parseDetailed(tonnarello).first(), PlaceCandidate("Tonnarello"))
        assertEquals("https://tonnarello.it", d.website)
        assertEquals("+39 06 580 6404", d.phone)
        assertEquals("italian, pasta", d.cuisine)
        assertEquals(PlaceCategory.RESTAURANT, d.category)
    }

    @Test fun name_similarity() {
        assertEquals(1.0, Geocoder.nameSimilarity("Café de Flore", "cafe de flore"), 1e-9)
        assertTrue(Geocoder.nameSimilarity("Da Michele", "L'Antica Pizzeria da Michele") >= 0.85)
        assertTrue(Geocoder.nameSimilarity("Tonnarello", "Gino Sorbillo") < 0.5)
        // le type de lieu ne suffit pas à confondre deux restaurants
        assertTrue(Geocoder.nameSimilarity("Karv Steakhouse", "London Steakhouse Co") < 0.5)
        assertTrue(Geocoder.nameSimilarity("Karv Steakhouse", "MR PORTER Steakhouse, Bar & Lounge London") < 0.5)
        assertTrue(Geocoder.nameSimilarity("Karv Steakhouse", "KARV Steakhouse London") >= 0.85)
    }

    @Test fun wikipedia_thumbnail() {
        assertEquals("https://upload.wikimedia.org/a.jpg", Geocoder.parseWikiThumb("""{"type":"standard","thumbnail":{"source":"https://upload.wikimedia.org/a.jpg"}}"""))
        assertNull(Geocoder.parseWikiThumb("""{"type":"disambiguation","thumbnail":{"source":"https://x/a.jpg"}}"""))
        assertNull(Geocoder.parseWikiThumb("nope"))
    }

    @Test fun viewbox_and_distance() {
        val vb = Geocoder.viewbox(rome, 60.0).split(',').map { it.toDouble() }
        assertTrue(vb[0] < 12.51 && vb[2] > 12.51 && vb[1] > 41.89 && vb[3] < 41.89)
        assertEquals(477.0, Geocoder.distanceKm(41.8919, 12.5113, 45.4642, 9.19), 15.0)
    }

    // ---------- appels complets, réseau simulé ----------

    private class Fake(val routes: (String) -> String?) : Interceptor {
        val urls = ArrayList<String>()
        override fun intercept(chain: Interceptor.Chain): Response {
            val u = chain.request().url.toString()
            urls += u
            val body = routes(u)
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(if (body != null) 200 else 404).message("x")
                .body((body ?: "").toResponseBody("application/json".toMediaType())).build()
        }
    }

    private fun geocoder(fake: Interceptor) =
        Geocoder(OkHttpClient.Builder().addInterceptor(fake).build(), "https://nominatim.test", RateLimiter(0), { "https://$it.wiki.test" })

    @Test fun enrich_uses_viewbox_around_the_context_city() = runBlocking {
        val fake = Fake { u -> if (u.contains("nominatim.test")) tonnarello else null }
        val r = geocoder(fake).enrich(PlaceCandidate("Tonnarello", context = rome, category = PlaceCategory.RESTAURANT))
        val d = (r as EnrichResult.Found).details
        assertEquals(41.8899, d.lat!!, 1e-6)
        assertEquals("Mo-Su 12:00-23:30", d.openingHours)
        val first = fake.urls.first()
        assertTrue(first.contains("viewbox=") && first.contains("bounded=1") && first.contains("namedetails=1") && first.contains("extratags=1"))
        // pas de photo Wikipédia pour un resto
        assertTrue(fake.urls.none { it.contains("wiki.test") })
    }

    @Test fun enrich_falls_back_to_name_and_city_then_not_found() = runBlocking {
        val fake = Fake { u -> if (u.contains("nominatim.test")) "[]" else null }
        val r = geocoder(fake).enrich(PlaceCandidate("Two Sizes", context = rome))
        assertEquals(EnrichResult.NotFound, r)
        assertEquals(2, fake.urls.size)
        assertTrue(fake.urls[1].contains("Two%20Sizes%2C%20Rome"))
    }

    @Test fun known_city_costs_no_nominatim_request_and_gets_a_photo() = runBlocking {
        val fake = Fake { u -> if (u.contains("fr.wiki.test")) """{"thumbnail":{"source":"https://upload.wikimedia.org/lisbon.jpg"}}""" else null }
        val c = PlaceCandidate("Lisbonne", lat = 38.7, lon = -9.1, kind = PlaceKind.AREA, category = PlaceCategory.CITY)
        val d = (geocoder(fake).enrich(c) as EnrichResult.Found).details
        assertEquals("https://upload.wikimedia.org/lisbon.jpg", d.photoUrl)
        assertTrue(fake.urls.none { it.contains("nominatim") })
    }

    @Test fun offline_is_reported() = runBlocking {
        val failing = Interceptor { throw IOException("offline") }
        assertEquals(EnrichResult.Offline, geocoder(failing).enrich(PlaceCandidate("Tonnarello", context = rome)))
    }

    @Test fun rate_limiter_spaces_calls() = runBlocking {
        var now = 0L
        val waits = ArrayList<Long>()
        val l = RateLimiter(1_100, clock = { now }, sleep = { waits += it; now += it })
        l.run { }
        now += 300
        l.run { }
        l.run { }
        assertEquals(listOf(800L, 1_100L), waits)
    }
}
