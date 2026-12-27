package app.nutkin.core

import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RewardsTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun date(d: Int, h: Int = 12) = LocalDateTime.of(2026, 3, d, h, 0).atZone(zone).toInstant().toEpochMilli()

    @Test fun `la semaine commence le lundi`() {
        assertEquals(0, Game.weekday(date(2), zone))
        assertEquals(6, Game.weekday(date(8), zone))
        assertEquals(Game.week(date(2, 0), zone), Game.week(date(8, 23), zone))
        assertNotEquals(Game.week(date(8), zone), Game.week(date(9), zone))
    }

    @Test fun `le defi ne paie qu'une fois par week-end`() {
        assertNull(Game().completeChallenge(date(4), zone))
        val g = Game().completeChallenge(date(6), zone)!!
        assertNull(g.completeChallenge(date(7), zone))
        assertEquals(20, g.acorns)
        assertNotNull(g.completeChallenge(date(13), zone))
    }

    @Test fun `un coffre par jour`() {
        val g = Game().openChest(date(3), zone)!!
        assertNull(g.openChest(date(3, 23), zone))
        assertEquals(4, g.openChest(date(4, 0), zone)!!.acorns)
    }

    @Test fun `bilan le dimanche et le lundi`() {
        assertEquals(false, Game().recapReady(date(7), zone))
        assertTrue(Game().recapReady(date(8), zone))
        assertEquals(Game.recapKey(date(8), zone), Game.recapKey(date(9), zone))
        assertEquals(false, Game().seeRecap(date(8), zone).recapReady(date(9), zone))
    }

    @Test fun `rappel de serie`() {
        var g = Game().earn(Game.Action.SAVED, date(2), zone)
        assertNull(g.streakReminder(date(2), zone))
        g = g.earn(Game.Action.SAVED, date(3), zone)
        assertEquals(date(4, 19), g.streakReminder(date(3), zone))
        assertEquals(date(4, 19), g.streakReminder(date(4, 9), zone))
        assertNull(g.streakReminder(date(4, 20), zone))
    }

    @Test fun `serie avec un jour gele`() {
        var g = Game().earn(Game.Action.SAVED, date(2), zone).earn(Game.Action.SAVED, date(4), zone)
        assertEquals(2, g.streak)
        g = g.earn(Game.Action.SAVED, date(8), zone)
        assertEquals(1, g.streak)
        assertEquals(2, g.bestStreak)
    }

    @Test fun `niveau fete une fois et sauvegarde relue`() {
        val g = Game(acorns = 30)
        assertEquals(1, g.pendingLevel)
        assertNull(g.acknowledgeLevel().pendingLevel)
        val full = g.earn(Game.Action.DONE, date(6), zone).openChest(date(6), zone)!!.acknowledgeLevel()
        assertEquals(full, Game.decode(full.encode()))
        assertEquals(Game(), Game.decode(null))
    }

    @Test fun `pays debloques`() {
        val a = Atlas(File("src/main/assets/countries.tsv").readText())
        assertEquals("FR", a.country(48.8566, 2.3522))
        assertEquals("JP", a.country(35.68, 139.69))
        assertEquals("PT", a.country(38.7223, -9.1393))
        assertEquals("SG", a.country(1.29, 103.85))
        assertEquals("AE", a.country(25.2, 55.27))
        assertEquals("US", a.country(40.71, -74.0))
        assertEquals("ID", a.country(-8.65, 115.21))
        assertNull(a.country(30.0, -40.0))
        assertEquals(setOf("FR", "IT"), a.unlocked(listOf(48.85 to 2.35, 43.6 to 1.44, 41.9 to 12.49)))
        assertEquals("🇫🇷", Atlas.flag("FR"))
        assertTrue(a.rings("FR").isNotEmpty())
    }
}
