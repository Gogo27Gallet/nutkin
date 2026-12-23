package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.Gazetteer
import app.nutkin.core.Platform
import app.nutkin.data.sync.DocBackend
import app.nutkin.data.sync.DocStore
import app.nutkin.data.sync.NotNutkin
import app.nutkin.data.sync.SyncDoc
import app.nutkin.data.sync.SyncEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Deux téléphones et un Drive : un fichier par appareil, tout voyage, les suppressions aussi. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DriveSyncTest {
    private val drive = LinkedHashMap<String, String>()

    private inner class Phone(private val name: String) {
        private val ctx = ApplicationProvider.getApplicationContext<Application>()
        private val db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        private val prefs = Prefs(ctx, name).also { it.clear() }
        val repo = SaveRepository(ctx, db, prefs, OkHttpClient(), enqueueEnrich = { })
        var writes = 0

        fun sync() = runBlocking {
            repo.ensureCollections()
            prefs.syncPullCursor = 0
            prefs.syncPushCursor = 0
            val store = object : DocStore {
                override suspend fun read() = SyncDoc().also { all -> drive.values.forEach { all.absorb(SyncDoc.parse(it)) } }
                override suspend fun write(text: String) { drive[name] = text; writes++ }
            }
            SyncEngine(db, prefs, DocBackend(store)).run()
        }

        fun titles() = runBlocking { repo.observeAll().first().map { it.title }.sorted() }
    }

    @Test fun savesEditsAndDeletionsTravel() = runBlocking {
        Gazetteer.loader = { java.io.File("src/main/assets/places.tsv").readText() }
        val a = Phone("sync-a")
        val b = Phone("sync-b")
        a.repo.ensureCollections()
        val trip = a.repo.createCollection("Japon 2027", "🗾")
        val id = (a.repo.save(Draft("https://www.tiktok.com/@a/video/1", Platform.TikTok, "Ramen", collectionId = trip)) as SaveOutcome.Saved).id
        a.sync()
        b.sync()
        assertEquals(listOf("Ramen"), b.titles())
        val copy = b.repo.observeAll().first().single()
        assertEquals("Japon 2027", b.repo.collectionList().first { it.id == copy.collectionId }.name)

        // plus rien à écrire une fois à jour
        a.sync(); b.sync()
        val (wa, wb) = a.writes to b.writes
        a.sync(); b.sync()
        assertEquals(wa to wb, a.writes to b.writes)

        Thread.sleep(5)
        b.repo.setFavorite(copy.id, true)
        b.sync()
        a.sync()
        assertTrue(a.repo.observeAll().first().single().favorite)

        Thread.sleep(5)
        a.repo.delete(id)
        a.sync()
        b.sync()
        assertEquals(emptyList<String>(), b.titles())
        a.sync()
        assertEquals(emptyList<String>(), a.titles())

        // un troisième téléphone, vide, ne fait pas revenir la vidéo supprimée
        val c = Phone("sync-c")
        c.sync()
        assertEquals(emptyList<String>(), c.titles())
        assertTrue(c.repo.collectionList().any { it.name == "Japon 2027" })
    }

    @Test fun aForeignFileIsRefused() {
        assertThrows(NotNutkin::class.java) { SyncDoc.parse("""{"recettes":[]}""") }
        assertThrows(NotNutkin::class.java) { SyncDoc.parse("bonjour") }
        assertTrue(SyncDoc.parse("").saves.isEmpty())
    }
}
