package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.data.sync.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Serveur factice en mémoire : mêmes règles que Supabase (curseur synced_at, suppression douce). */
private class FakeServer : SyncBackend {
    val cols = LinkedHashMap<String, RemoteCollection>()
    val saves = LinkedHashMap<String, RemoteSave>()
    private var clock = 0L
    override suspend fun pullCollections(since: Long) = cols.values.filter { it.syncedAt > since }
    override suspend fun pullSaves(since: Long) = saves.values.filter { it.syncedAt > since }
    override suspend fun pushCollections(items: List<RemoteCollection>) { items.forEach { cols[it.uid] = it.copy(syncedAt = ++clock) } }
    override suspend fun pushSaves(items: List<RemoteSave>) { items.forEach { saves[it.uid] = it.copy(syncedAt = ++clock) } }
    override suspend fun markDeleted(kind: String, uids: List<String>, at: Long) {
        uids.forEach { u ->
            if (kind == Kind.SAVE) saves[u]?.let { saves[u] = it.copy(deletedAt = at, updatedAt = at, syncedAt = ++clock) }
            else cols[u]?.let { cols[u] = it.copy(deletedAt = at, updatedAt = at, syncedAt = ++clock) }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SyncEngineTest {
    private class Device(val db: NutkinDb, val prefs: Prefs)
    private lateinit var a: Device
    private lateinit var b: Device
    private val server = FakeServer()

    private fun device(name: String): Device {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        return Device(db, Prefs(ctx, "sync-test-$name").also { it.clear() })
    }

    @Before fun setUp() { a = device("a"); b = device("b") }
    @After fun tearDown() { a.db.close(); b.db.close() }

    private fun sync(d: Device) = runBlocking { SyncEngine(d.db, d.prefs, server).run() }

    private fun addSave(d: Device, url: String, collectionId: Long? = null, at: Long = System.currentTimeMillis()) = runBlocking {
        d.db.saves().insert(SaveEntity(url = url, platform = "Web", title = url, collectionId = collectionId, updatedAt = at))
    }

    @Test fun savePropagatesToOtherDevice() {
        val col = runBlocking { a.db.collections().insert(CollectionEntity(name = "Cuisine", emoji = "🍝")) }
        addSave(a, "https://a.test/1", col)
        sync(a)
        val r = sync(b)
        assertEquals(1, r.newSaveIds.size)
        val got = runBlocking { b.db.saves().getAll().single() }
        assertEquals("https://a.test/1", got.url)
        val cols = runBlocking { b.db.collections().getAll() }
        assertEquals("Cuisine", cols.single { it.id == got.collectionId }.name)
    }

    @Test fun latestEditWins() {
        addSave(a, "https://x.test", at = 1_000)
        sync(a); sync(b)
        runBlocking {
            val s = b.db.saves().getAll().single()
            b.db.saves().update(s.copy(title = "Modifié sur B", updatedAt = 5_000))
        }
        sync(b); sync(a)
        assertEquals("Modifié sur B", runBlocking { a.db.saves().getAll().single().title })
    }

    @Test fun olderEditDoesNotOverwrite() {
        addSave(a, "https://x.test", at = 9_000)
        sync(a); sync(b)
        runBlocking {
            val s = b.db.saves().getAll().single()
            b.db.saves().update(s.copy(title = "Vieux", updatedAt = 2_000))
        }
        sync(b); sync(a)
        assertNotEquals("Vieux", runBlocking { a.db.saves().getAll().single().title })
    }

    @Test fun deletionPropagates() {
        addSave(a, "https://x.test")
        sync(a); sync(b)
        runBlocking {
            val s = a.db.saves().getAll().single()
            a.db.saves().delete(s.id)
            a.db.tombstones().insert(TombstoneEntity(s.uid, Kind.SAVE, System.currentTimeMillis() + 10))
        }
        sync(a); sync(b)
        assertTrue(runBlocking { b.db.saves().getAll() }.isEmpty())
        assertTrue(runBlocking { a.db.tombstones().getAll() }.isEmpty())
    }

    @Test fun sameLinkOnTwoDevicesIsMerged() {
        addSave(a, "https://same.test", at = 1_000)
        addSave(b, "https://same.test", at = 2_000)
        sync(a); sync(b); sync(a); sync(b)
        assertEquals(1, runBlocking { a.db.saves().getAll() }.size)
        assertEquals(1, runBlocking { b.db.saves().getAll() }.size)
        assertEquals(runBlocking { a.db.saves().getAll().single().uid }, runBlocking { b.db.saves().getAll().single().uid })
    }

    @Test fun lateOfflineEditIsNotMissed() {
        addSave(a, "https://one.test", at = 1_000)
        sync(a); sync(b)
        addSave(a, "https://offline.test", at = 1_500) // modifié « avant » la ligne de B, mais envoyé après
        addSave(b, "https://newer.test", at = 9_000)
        sync(b)       // B pousse une ligne plus récente
        sync(a)       // A tire, puis pousse la ligne ancienne
        sync(b)       // B doit quand même la recevoir
        assertTrue(runBlocking { b.db.saves().getAll() }.any { it.url == "https://offline.test" })
    }

    @Test fun noEchoStorm() {
        addSave(a, "https://x.test")
        sync(a); sync(b)
        val r1 = sync(b)
        assertEquals(0, r1.pushed)
        assertEquals(0, sync(a).pulled.coerceAtMost(0))
    }

    // ---------- lieux, favoris, fait ----------

    private fun addPlaces(d: Device, saveId: Long, vararg names: String) = runBlocking {
        names.forEachIndexed { i, n -> d.db.places().insert(SavePlaceEntity(saveId = saveId, name = n, position = i, lat = 41.0 + i, lon = 12.0)) }
        val s = d.db.saves().get(saveId)!!
        d.db.saves().update(s.copy(placeName = names.first(), updatedAt = s.updatedAt + 1))
    }

    @Test fun placesFavoriteAndDonePropagate() {
        val id = addSave(a, "https://rome.test", at = 1_000)
        addPlaces(a, id, "Two Sizes", "Tonnarello", "Mariuccia")
        runBlocking { a.db.saves().setFavorite(id, true, now = 2_000); a.db.saves().setDone(id, true, now = 2_000) }
        sync(a); sync(b)
        val got = runBlocking { b.db.saves().getAll().single() }
        assertTrue(got.favorite && got.done)
        val places = runBlocking { b.db.places().getOf(got.id) }
        assertEquals(listOf("Two Sizes", "Tonnarello", "Mariuccia"), places.map { it.name })
        assertEquals(runBlocking { a.db.places().getOf(id) }.map { it.uid }, places.map { it.uid })
        assertEquals(1, server.saves.values.single().places.let { l -> l.count { it.name == "Tonnarello" } })
    }

    @Test fun removedPlaceIsRemovedElsewhere() {
        val id = addSave(a, "https://rome.test", at = 1_000)
        addPlaces(a, id, "Two Sizes", "Tonnarello")
        sync(a); sync(b)
        runBlocking {
            val s = b.db.saves().getAll().single()
            val p = b.db.places().getOf(s.id)
            b.db.places().delete(p.first().id)
            b.db.saves().update(s.copy(placeName = "Tonnarello", updatedAt = 9_000))
        }
        sync(b); sync(a)
        assertEquals(listOf("Tonnarello"), runBlocking { a.db.places().getOf(id) }.map { it.name })
        assertEquals("Tonnarello", runBlocking { a.db.saves().get(id)!!.placeName })
    }

    @Test fun oldClientPrimaryPlaceBecomesAPlace() {
        runBlocking {
            server.pushSaves(listOf(RemoteSave(uid = "old-1", url = "https://old.test", platform = "Web", title = "t", caption = "", author = "",
                thumbnailUrl = null, note = "", collectionUid = null, placeName = "Lisbonne", placeAddress = "", lat = 38.7, lon = -9.1,
                metaStatus = "DONE", createdAt = 1, updatedAt = 1_000)))
        }
        sync(b)
        val s = runBlocking { b.db.saves().getAll().single() }
        val p = runBlocking { b.db.places().getOf(s.id) }.single()
        assertEquals("Lisbonne", p.name)
        assertEquals("old-1-p0", p.uid)
        assertEquals(PlaceEnrich.DONE, p.enrichStatus)
    }

    @Test fun deletingASaveDeletesItsPlaces() {
        val id = addSave(a, "https://rome.test")
        addPlaces(a, id, "Two Sizes")
        sync(a); sync(b)
        runBlocking {
            val s = a.db.saves().getAll().single()
            a.db.saves().delete(s.id)
            a.db.tombstones().insert(TombstoneEntity(s.uid, Kind.SAVE, System.currentTimeMillis() + 10))
        }
        sync(a); sync(b)
        assertTrue(runBlocking { b.db.places().getAll() }.isEmpty())
        assertTrue(runBlocking { a.db.places().getAll() }.isEmpty())
    }

    @Test fun remotePlacesJsonRoundTrip() {
        val p = RemotePlace(uid = "u1", name = "Tonnarello", lat = 41.88, lon = null, category = "RESTAURANT", openingHours = "Mo-Su")
        val back = RemotePlace.listFrom(RemotePlace.listToJson(listOf(p)).toString()).single()
        assertEquals(p.copy(confidence = back.confidence), back)
        assertNull(back.lon)
        assertTrue(RemotePlace.listFrom(null).isEmpty())
        val j = org.json.JSONObject().put("uid", "s").put("url", "u").put("updated_at", 5).put("favorite", true)
            .put("places", RemotePlace.listToJson(listOf(p)))
        val r = SupabaseBackend.saveOf(j)
        assertTrue(r.favorite)
        assertEquals("Tonnarello", r.places.single().name)
    }
}
