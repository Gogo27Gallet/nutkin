package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.ui.Examples
import app.nutkin.ui.isExample
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Les exemples (7 d'origine, 37 en démo) tombent dans les bonnes playlists, s'ajoutent et se retirent sans rien doubler. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ExamplesInPlaylistsTest {
    private fun repo(): SaveRepository {
        Gazetteer.loader = { java.io.File("src/main/assets/places.tsv").readText() }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        return SaveRepository(ctx, db, Prefs(ctx, "examples-test").also { it.clear() }, OkHttpClient(), enqueueEnrich = { })
    }

    @Test fun demoLibraryMatchesTheDemoCounters() = runBlocking {
        val r = repo()
        // bibliothèque neuve, sans passer par l'onboarding : les playlists de départ se créent toutes seules
        Examples.addDemo(r)
        val all = r.observeAll().first()
        assertEquals(app.nutkin.ui.DemoData.TOTAL, all.size)
        assertTrue(all.all { it.isExample })
        val cols = r.collectionList()
        val inbox = cols.firstOrNull { it.position == app.nutkin.core.DefaultCollections.INBOX_POSITION }?.id
        assertTrue("des exemples sont restés en vrac", all.none { it.collectionId == null || it.collectionId == inbox })
        // exactement les chiffres que la démo annonce : 113, 103, 78, 41, 45, 32
        val per = app.nutkin.ui.DemoData.cats.map { c -> all.count { it.collectionId == cols.first { x -> x.slug == c.slug }.id } }
        assertEquals(app.nutkin.ui.DemoData.counts, per)
        // grande variété : beaucoup de photos différentes, de titres différents, de villes différentes
        assertTrue("trop peu de photos", all.mapNotNull { Examples.photoRes(it) }.distinct().size >= 40)
        assertTrue("titres répétés", all.map { it.title }.distinct().size >= 380)
        assertTrue("trop peu de lieux", all.filter { it.hasPlace }.map { it.placeName }.distinct().size >= 50)
        assertTrue(all.map { it.platform }.distinct().size >= 4)
    }

    @Test fun addTwiceDoesNotDoubleAndRemoveClears() = runBlocking {
        val r = repo()
        Examples.addDemo(r); Examples.addDemo(r)
        assertEquals(app.nutkin.ui.DemoData.TOTAL, r.observeAll().first().size)
        Examples.remove(r)
        assertEquals(0, r.observeAll().first().size)
    }
}
