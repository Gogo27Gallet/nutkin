package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.core.Place
import app.nutkin.core.Platform
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Sauvegarde Drive : tout part et tout revient (playlists, lieux, favoris, dates), sans doublon au second passage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupRoundTripTest {
    private fun repo(name: String): SaveRepository {
        Gazetteer.loader = { java.io.File("src/main/assets/places.tsv").readText() }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        val prefs = Prefs(ctx, name).also { it.clear() }
        return SaveRepository(ctx, db, prefs, OkHttpClient(), enqueueEnrich = { })
    }

    @Test fun exportThenRestoreOnNewPhone() = runBlocking {
        val a = repo("backup-a")
        val trip = a.createCollection("Japon 2027", "🗾")
        val s1 = (a.save(Draft("https://www.tiktok.com/@a/video/1", Platform.TikTok, "Ramen Tokyo", collectionId = trip, place = Place("Ichiran", "Shibuya", 35.66, 139.70), createdAt = 1_700_000_000_000L)) as SaveOutcome.Saved).id
        a.save(Draft("https://www.youtube.com/watch?v=dQw4w9WgXcQ", Platform.YouTube, "Une vidéo"))
        a.setFavorite(s1, true)
        val json = a.exportJson()

        val b = repo("backup-b")
        assertEquals(2, b.importJson(json))
        val all = b.observeAll().first()
        assertEquals(2, all.size)
        val r = all.first { it.title == "Ramen Tokyo" }
        assertTrue(r.favorite)
        assertEquals(1_700_000_000_000L, r.createdAt)
        assertEquals("Japon 2027", b.collectionList().first { it.id == r.collectionId }.name)
        assertEquals("Ichiran", r.placeName)
        // second passage : rien en double
        assertEquals(0, b.importJson(json))
    }
}
