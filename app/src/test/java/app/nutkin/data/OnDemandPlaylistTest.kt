package app.nutkin.data

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.nutkin.core.DefaultCollections
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Catégories créées à la demande par le tri automatique (Gaming, Animaux…), base Room en mémoire. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OnDemandPlaylistTest {
    private lateinit var db: NutkinDb
    private lateinit var repo: SaveRepository

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(ctx, NutkinDb::class.java).allowMainThreadQueries().build()
        repo = SaveRepository(ctx, db, Prefs(ctx, "ondemand-test").also { it.clear() }, OkHttpClient())
        runBlocking { repo.seedCollections(setOf("cuisine")) }
    }

    @After fun tearDown() = db.close()

    private fun cols() = runBlocking { db.collections().getAll() }

    @Test fun seeding_creates_only_the_default_playlists() {
        val slugs = cols().map { it.slug }
        assertEquals(DefaultCollections.seededKeys.toSet() + "", slugs.toSet())
        assertTrue(DefaultCollections.onDemand.none { it.key in slugs })
    }

    @Test fun a_winning_on_demand_category_is_created_before_the_inbox() = runBlocking {
        val inbox = repo.inboxId()
        val m = repo.suggestPlaylist("Gameplay Fortnite sur PS5 #gaming #ps5")!!
        assertFalse(m.virtual)
        assertEquals("gaming", m.key)
        val gaming = cols().single { it.slug == "gaming" }
        assertEquals(m.id, gaming.id)
        assertEquals("Gaming", gaming.name)
        assertEquals("🎮", gaming.emoji)
        assertEquals("default-gaming", gaming.uid)
        assertEquals(DefaultCollections.seededKeys.size, gaming.position) // juste après les playlists de départ
        assertEquals(inbox, repo.inboxId()) // « En vrac » reste la dernière
        assertEquals(DefaultCollections.INBOX_POSITION, cols().last().position)

        // deuxième vidéo du même genre : même playlist, pas de doublon
        assertEquals(m.id, repo.suggestPlaylist("Nouvelle saison #fortnite #gamer")?.id)
        assertEquals(1, cols().count { it.slug == "gaming" })

        // une autre catégorie se crée à la suite
        val pets = repo.suggestPlaylist("Mon chiot apprend un tour #dog #puppy")!!
        assertEquals("animaux", pets.key)
        assertEquals(gaming.position + 1, cols().single { it.id == pets.id }.position)
    }

    @Test fun existing_playlists_are_preferred_and_weak_evidence_creates_nothing() = runBlocking {
        val cuisine = cols().single { it.slug == "cuisine" }.id
        assertEquals(cuisine, repo.suggestPlaylist("Recette de pâtes #recette")?.id)
        assertNull(repo.suggestPlaylist("regarde ce chien")) // un seul mot : pas de nouvelle playlist
        assertEquals(DefaultCollections.seededKeys.size + 1, cols().size)
    }

    @Test fun multilingual_caption_creates_the_right_category() = runBlocking {
        val m = repo.suggestPlaylist("우리 강아지 너무 귀여워요 #강아지 #멍스타그램")!!
        assertEquals("animaux", m.key)
        assertNotNull(cols().singleOrNull { it.slug == "animaux" && it.name == "Animaux" })
    }

    @Test fun a_deleted_on_demand_playlist_is_not_recreated() = runBlocking {
        val id = repo.suggestPlaylist("Gameplay #gaming #ps5")!!.id
        repo.deleteCollection(id)
        val again = repo.suggestPlaylist("Gameplay #gaming #ps5")!!
        assertTrue(cols().none { it.slug == "gaming" })
        assertEquals("culture", again.key) // ses vidéos reviennent à « À voir et à écouter »
    }

    // ---------- ajout automatique et conditions ----------

    @Test fun include_condition_wins_and_exclude_or_off_blocks() = runBlocking {
        val posters = repo.createCollection("Murs", "🖼️", app.nutkin.core.PlaylistRules(include = listOf("posters"), exclude = listOf("cadres vides")))
        assertEquals(posters, repo.suggestPlaylist("Mes posters préférés pour le salon")?.id)
        assertTrue(repo.suggestPlaylist("Des posters et des cadres vides")?.id != posters)
        repo.editCollection(posters, "Murs", "🖼️", app.nutkin.core.PlaylistRules(autoAdd = false, include = listOf("posters")))
        assertTrue(repo.suggestPlaylist("Mes posters préférés pour le salon")?.id != posters)
    }
}
