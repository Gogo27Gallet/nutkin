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

    @Test fun examplesLandInTheirPlaylists() = runBlocking {
        val r = repo()
        // bibliothèque neuve, sans passer par l'onboarding : les playlists de départ doivent se créer toutes seules
        Examples.addDemo(r)
        val all = r.observeAll().first()
        assertEquals(37, all.size)
        assertTrue(all.all { it.isExample })
        val cols = r.collectionList()
        val inbox = cols.firstOrNull { it.position == app.nutkin.core.DefaultCollections.INBOX_POSITION }?.id
        // aucun exemple dans « En vrac », tous dans une playlist
        assertTrue("des exemples sont restés en vrac", all.none { it.collectionId == null || it.collectionId == inbox })
        val byName = all.groupBy { it.collectionId }.mapKeys { (id, _) -> cols.first { it.id == id }.slug }
        assertTrue((byName["escapades"]?.size ?: 0) >= 10)
        assertTrue((byName["cuisine"]?.size ?: 0) >= 5)
        assertTrue(all.all { it.hasPlace })
    }

    @Test fun addTwiceDoesNotDoubleAndRemoveClears() = runBlocking {
        val r = repo()
        Examples.addDemo(r); Examples.addDemo(r)
        assertEquals(37, r.observeAll().first().size)
        Examples.remove(r)
        assertEquals(0, r.observeAll().first().size)
    }
}
