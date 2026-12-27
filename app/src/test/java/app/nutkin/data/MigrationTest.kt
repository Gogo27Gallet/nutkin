package app.nutkin.data

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v3 → v4 : les sauvegardes et leur lieu unique survivent (le lieu devient le premier de save_places). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MigrationTest {

    @Test fun v3_saves_keep_their_place() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val name = "migration-test.db"
        ctx.deleteDatabase(name)
        val schema = JSONObject(java.io.File("schemas/app.nutkin.data.NutkinDb/3.json").readText()).getJSONObject("database")
        val raw = SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            raw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            e.optJSONArray("indices")?.let { idx -> for (j in 0 until idx.length()) raw.execSQL(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) raw.execSQL(setup.getString(i))
        raw.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '${schema.getString("identityHash")}')")
        raw.execSQL("INSERT INTO saves (url, platform, title, caption, author, note, placeName, placeAddress, lat, lon, metaStatus, createdAt, uid, updatedAt) VALUES ('https://a.test', 'Web', 'A', '', '', '', 'Lisbonne', '', 38.7, -9.1, 'DONE', 1, 'u-a', 1)")
        raw.execSQL("INSERT INTO saves (url, platform, title, caption, author, note, placeName, placeAddress, lat, lon, metaStatus, createdAt, uid, updatedAt) VALUES ('https://b.test', 'Web', 'B', '', '', '', '', '', NULL, NULL, 'DONE', 2, 'u-b', 2)")
        raw.version = 3
        raw.close()

        val db = Room.databaseBuilder(ctx, NutkinDb::class.java, name).addMigrations(NutkinDb.MIGRATION_3_4, NutkinDb.MIGRATION_4_5, NutkinDb.MIGRATION_5_6).allowMainThreadQueries().build()
        runBlocking {
            val saves = db.saves().getAll()
            assertEquals(2, saves.size)
            assertFalse(saves.any { it.favorite || it.done })
            val a = saves.first { it.uid == "u-a" }
            val p = db.places().getOf(a.id).single()
            assertEquals("Lisbonne", p.name)
            assertEquals("u-a-p0", p.uid)
            assertEquals(PlaceEnrich.DONE, p.enrichStatus)
            assertTrue(db.places().getOf(saves.first { it.uid == "u-b" }.id).isEmpty())
        }
        db.close()
        ctx.deleteDatabase(name)
    }

    /** v4 → v5 : les playlists gardent tout, l'ajout automatique est actif par défaut (règles vides). */
    @Test fun v4_playlists_get_default_rules() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val name = "migration-test-5.db"
        ctx.deleteDatabase(name)
        val schema = JSONObject(java.io.File("schemas/app.nutkin.data.NutkinDb/4.json").readText()).getJSONObject("database")
        val raw = SQLiteDatabase.openOrCreateDatabase(ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }, null)
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val table = e.getString("tableName")
            raw.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", table))
            e.optJSONArray("indices")?.let { idx -> for (j in 0 until idx.length()) raw.execSQL(idx.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table)) }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) raw.execSQL(setup.getString(i))
        raw.execSQL("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42, '${schema.getString("identityHash")}')")
        raw.execSQL("INSERT INTO collections (name, emoji, slug, position, createdAt, uid, updatedAt) VALUES ('Posters', '🖼️', '', 0, 1, 'c-p', 1)")
        raw.version = 4
        raw.close()

        val db = Room.databaseBuilder(ctx, NutkinDb::class.java, name).addMigrations(NutkinDb.MIGRATION_3_4, NutkinDb.MIGRATION_4_5, NutkinDb.MIGRATION_5_6).allowMainThreadQueries().build()
        runBlocking {
            val c = db.collections().getAll().single()
            assertEquals("Posters", c.name)
            assertEquals("", c.rules)
            assertTrue(app.nutkin.core.PlaylistRules.decode(c.rules).autoAdd)
        }
        db.close()
        ctx.deleteDatabase(name)
    }
}
