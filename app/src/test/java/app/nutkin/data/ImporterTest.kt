package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.core.Geocoder
import app.nutkin.core.ImportParser
import app.nutkin.core.MetadataFetcher
import app.nutkin.core.RateLimiter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Un export entier rangé sans rien demander, la limite des 100 offerts, puis « Annuler l'import ». */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ImporterTest {
    private lateinit var db: NutkinDb
    private lateinit var repo: SaveRepository
    private lateinit var prefs: Prefs
    private lateinit var saver: LinkSaver
    private lateinit var ctx: Application

    @Before fun setUp() {
        Gazetteer.loader = { java.io.File("src/main/assets/places.tsv").readText() }
        ctx = ApplicationProvider.getApplicationContext()
        java.io.File(ctx.filesDir, "import.json").delete()
        db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        val fake = Interceptor { chain ->
            val url = chain.request().url.toString()
            val id = Regex("video/(\\d+)").find(url)?.groupValues?.get(1) ?: "x"
            val (code, body) = when {
                url.contains("tiktok.com/oembed") -> 200 to """{"title":"Recette de pâtes carbonara $id","author_name":"chef.paul","thumbnail_url":"https://img.test/$id.jpg"}"""
                else -> 404 to ""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
        val http = OkHttpClient.Builder().addInterceptor(fake).build()
        prefs = Prefs(ctx, "import-test").also { it.clear() }
        repo = SaveRepository(ctx, db, prefs, http, geocoder = Geocoder(http, "https://nominatim.test", RateLimiter(0), { "https://$it.wiki.test" }), enqueueEnrich = { })
        saver = LinkSaver(repo, MetadataFetcher(http))
        runBlocking { repo.seedCollections(setOf("cuisine", "escapades")) }
    }

    private fun items(n: Int) = (1..n).map { ImportParser.Item("https://www.tiktok.com/@/video/${7_300_000_000_000_000_000L + it}", app.nutkin.core.Platform.TikTok, it.toLong() * 1000) }

    private fun waitDone(imp: Importer) = runBlocking {
        withTimeout(120_000) { while (imp.state.value.phase != Importer.Phase.DONE) delay(50) }
    }

    @Test fun importsEverythingWithoutAskingThenCancelRemovesIt() {
        val imp = Importer(ctx, repo, saver, prefs, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        runBlocking { imp.addItems(items(40)) }
        waitDone(imp)
        val s = imp.state.value
        assertEquals(40, s.saved)
        assertEquals(0, s.locked)
        val all = runBlocking { repo.observeAll().first() }
        assertEquals(40, all.size)
        // le vrai lien, avec le créateur, une fois l'aperçu reçu
        assertTrue(all.all { it.url.contains("/@chef.paul/video/") })
        // rangés quelque part (une playlist ou En vrac), jamais de question
        assertTrue(s.perCollection.values.sum() == 40)

        imp.cancel()
        runBlocking { withTimeout(20_000) { while (repo.count() > 0) delay(50) } }
        assertEquals(Importer.Phase.IDLE, imp.state.value.phase)
    }

    @Test fun freeUsersGetTheHundredMostRecentRestWaitsForPro() {
        val imp = Importer(ctx, repo, saver, prefs, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        runBlocking { imp.addItems(items(130)) }
        waitDone(imp)
        val s = imp.state.value
        assertEquals(100, s.saved)
        assertEquals(30, s.locked)
        // les plus récents d'abord : le plus ancien n'est pas rangé
        assertTrue(runBlocking { repo.findByUrl("https://www.tiktok.com/@chef.paul/video/${7_300_000_000_000_000_001L}") } == null)
        // dépasse la limite gratuite habituelle (30) sans la déclencher
        assertEquals(100, runBlocking { repo.count() })
    }
}
