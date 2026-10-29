package app.nutkin.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Calcul des tuiles autour d'un point, plan de préchargement, garde-fous et bornes (logique pure). */
class MapTilesTest {
    private val sat = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    private val vec = "https://tiles.openfreemap.org/planet/20250101/{z}/{x}/{y}.pbf"
    private val paris = 48.8566 to 2.3522
    private val lyon = 45.7640 to 4.8357
    private val tokyo = 35.68 to 139.69

    @Test fun tile_coordinates_match_the_web_mercator_scheme() {
        assertEquals(518, TileMath.x(paris.second, 10)); assertEquals(352, TileMath.y(paris.first, 10))
        assertEquals(16598, TileMath.x(paris.second, 15)); assertEquals(11273, TileMath.y(paris.first, 15))
        assertEquals(1, TileMath.x(0.0, 1)); assertEquals(1, TileMath.y(0.0, 1))
        // coordonnées hors du monde : ramenées aux bords, jamais d'index hors tableau
        assertEquals(7, TileMath.y(-89.0, 3)); assertEquals(0, TileMath.y(89.0, 3))
        assertEquals(7, TileMath.x(180.0, 3)); assertEquals(0, TileMath.x(-180.0, 3))
        assertEquals("https://x/5/7/3", TileMath.fill("https://x/{z}/{y}/{x}", 5, 3, 7))
    }

    @Test fun window_is_centered_first_wraps_longitude_and_stops_at_the_poles() {
        val w = TileMath.around(paris.first, paris.second, 10, 1, 1)
        assertEquals(9, w.size)
        assertEquals(518 to 352, w.first())            // la tuile du lieu d'abord
        assertEquals(setOf(517, 518, 519), w.map { it.first }.toSet())
        assertEquals(setOf(351, 352, 353), w.map { it.second }.toSet())
        // anti-méridien : la colonne de l'autre bord, pas d'index négatif
        val edge = TileMath.around(0.0, -179.99, 4, 1, 0)
        assertEquals(setOf(0, 1, 15), edge.map { it.first }.toSet())
        // pôle : pas de ligne au-dessus de 0
        assertTrue(TileMath.around(85.0, 0.0, 5, 0, 2).all { it.second in 0 until 32 })
        // zoom très bas : pas de doublons (le monde entier tient dans la fenêtre)
        assertEquals(4, TileMath.around(0.0, 0.0, 1, 3, 3).size)
    }

    @Test fun nearby_pins_make_one_site_ordered_by_weight() {
        val pts = listOf(tokyo, paris, paris.first + 0.01 to paris.second + 0.01, lyon, paris.first - 0.02 to paris.second)
        val sites = PrefetchPlanner.sites(pts, 5)
        assertEquals(3, sites.size)
        assertEquals(3, sites[0].weight)                        // Paris : trois épingles dans la même case
        assertEquals(paris.first, sites[0].lat, 0.05)
        assertEquals(tokyo.first, sites[1].lat, 0.001)           // à égalité, l'ordre d'arrivée
        assertEquals(lyon.first, sites[2].lat, 0.001)
        assertEquals(2, PrefetchPlanner.sites(pts, 2).size)
        assertTrue(PrefetchPlanner.sites(pts, 0).isEmpty())
    }

    @Test fun invalid_coordinates_are_ignored() {
        val sites = PrefetchPlanner.sites(listOf(Double.NaN to 1.0, 91.0 to 0.0, 0.0 to 181.0, Double.POSITIVE_INFINITY to 0.0, lyon), 5)
        assertEquals(1, sites.size)
    }

    @Test fun plan_is_bounded_per_site_and_deduplicated() {
        val site = PrefetchSite(paris.first, paris.second, 1)
        val one = PrefetchPlanner.plan(listOf(site), sat, null, 0)
        assertEquals(35 + 15 + 9 + 9 + 9, one.size)             // 77 tuiles satellite par lieu
        assertEquals(one.size, one.toSet().size)
        assertTrue(one.first().endsWith("/tile/15/${TileMath.y(paris.first, 15)}/${TileMath.x(paris.second, 15)}")) // la vue de rue d'abord
        val withVector = PrefetchPlanner.plan(listOf(site), sat, vec, 1)
        assertEquals(77 + 27, withVector.size)
        assertTrue(withVector.any { it.startsWith("https://tiles.openfreemap.org/planet/20250101/14/") })
        // deux lieux voisins (mêmes tuiles aux petits zooms) : pas de doublon
        val two = PrefetchPlanner.plan(listOf(site, PrefetchSite(paris.first + 0.05, paris.second + 0.05, 1)), sat, null, 0)
        assertEquals(two.size, two.toSet().size)
        assertTrue(two.size < 2 * 77)
    }

    @Test fun worst_case_plan_stays_a_modest_volume() {
        // 5 lieux éloignés, tuiles satellite + vectorielles : le plan complet tient dans le budget d'un passage Wi-Fi
        val far = listOf(paris, tokyo, 40.7 to -74.0, -33.9 to 151.2, -22.9 to -43.2).map { PrefetchSite(it.first, it.second, 1) }
        val b = PrefetchMode.FULL.budget!!
        val plan = PrefetchPlanner.plan(far, sat, vec, b.vectorSites)
        assertEquals(5 * 77 + 3 * 27, plan.size)
        assertTrue(plan.size <= b.maxTiles + 5)
        // à ~30 Ko la tuile, le budget d'octets d'un passage couvre le plan
        assertTrue(plan.size * 30L * 1024 <= b.maxBytes)
        assertTrue(b.maxBytes <= 20L * 1024 * 1024)
    }

    @Test fun gate_allows_wifi_limits_mobile_and_refuses_the_rest() {
        val ok = PrefetchConditions(online = true, metered = false, roaming = false, dataSaver = false, powerSave = false, batteryPct = 80, charging = false, freeBytes = 5L shl 30)
        assertEquals(PrefetchMode.FULL, PrefetchGate.mode(ok))
        assertEquals(PrefetchMode.METERED, PrefetchGate.mode(ok.copy(metered = true)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(online = false)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(roaming = true)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(dataSaver = true)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(dataSaver = true, metered = true)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(powerSave = true)))
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(batteryPct = 19)))
        assertEquals(PrefetchMode.FULL, PrefetchGate.mode(ok.copy(batteryPct = 19, charging = true)))
        assertEquals(PrefetchMode.FULL, PrefetchGate.mode(ok.copy(batteryPct = -1)))           // batterie inconnue
        assertEquals(PrefetchMode.OFF, PrefetchGate.mode(ok.copy(freeBytes = 100L shl 20)))
        // mobile : budget nettement plus petit que le Wi-Fi, pas de vectoriel
        val m = PrefetchMode.METERED.budget!!; val f = PrefetchMode.FULL.budget!!
        assertTrue(m.maxTiles < f.maxTiles && m.maxBytes < f.maxBytes && m.maxSites < f.maxSites)
        assertEquals(0, m.vectorSites)
        assertNull(PrefetchMode.OFF.budget)
    }

    @Test fun daily_ledger_caps_the_total_and_resets_each_day() {
        val full = PrefetchMode.FULL.budget!!
        var l = PrefetchLedger.EMPTY
        assertEquals(full, l.remaining(full, 100))
        l = l.plus(100, 480, 15L shl 20)
        val second = l.remaining(full, 100)!!
        assertEquals(480, second.maxTiles)
        assertEquals(20L shl 20, second.maxBytes)
        l = l.plus(100, 480, 15L shl 20)
        assertEquals(40, l.remaining(full, 100)!!.maxTiles)       // 1000 - 960
        assertNull(l.plus(100, 40, 1L shl 20).remaining(full, 100)) // plafond atteint
        assertEquals(full, l.remaining(full, 101))                  // le lendemain
        assertEquals(PrefetchLedger(101, 5, 10), l.plus(101, 5, 10))
    }

    @Test fun runner_stops_at_the_tile_budget_and_skips_cached_for_free() {
        val urls = (1..100).map { "u$it" }
        val calls = AtomicInteger()
        val r = PrefetchRunner.run(urls, maxTiles = 10, maxBytes = Long.MAX_VALUE, workers = 1, fetch = {
            calls.incrementAndGet()
            if (it.removePrefix("u").toInt() % 2 == 0) PrefetchFetch.Cached else PrefetchFetch.Downloaded(1000)
        })
        assertEquals(10, r.tiles)
        assertEquals(10_000L, r.bytes)
        assertTrue(r.cached >= 9)                                   // les tuiles déjà là ne comptent pas dans le budget
        assertTrue(calls.get() < 30)
        assertFalse(r.aborted)
    }

    @Test fun runner_stops_at_the_byte_budget() {
        val r = PrefetchRunner.run((1..50).map { "u$it" }, maxTiles = 1000, maxBytes = 5_000, workers = 1, fetch = { PrefetchFetch.Downloaded(2_000) })
        assertEquals(3, r.tiles)
    }

    @Test fun runner_gives_up_on_fatal_errors_and_repeated_failures() {
        val a = PrefetchRunner.run((1..20).map { "u$it" }, 100, Long.MAX_VALUE, 1, fetch = { PrefetchFetch.Failed(fatal = true) })
        assertTrue(a.aborted); assertEquals(0, a.tiles)
        val n = AtomicInteger()
        val b = PrefetchRunner.run((1..20).map { "u$it" }, 100, Long.MAX_VALUE, 1, fetch = { n.incrementAndGet(); PrefetchFetch.Failed(fatal = false) })
        assertTrue(b.aborted); assertEquals(PrefetchRunner.MAX_CONSECUTIVE_FAILURES, n.get())
        // un succès remet le compteur à zéro
        val k = AtomicInteger()
        val c = PrefetchRunner.run((1..12).map { "u$it" }, 100, Long.MAX_VALUE, 1, fetch = { if (k.incrementAndGet() % 4 == 0) PrefetchFetch.Downloaded(1) else PrefetchFetch.Failed(false) })
        assertFalse(c.aborted); assertEquals(3, c.tiles)
    }

    @Test fun runner_honours_stop_and_works_with_several_workers() {
        val seen = AtomicInteger()
        val r = PrefetchRunner.run((1..200).map { "u$it" }, 1000, Long.MAX_VALUE, 3, fetch = { seen.incrementAndGet(); PrefetchFetch.Downloaded(10) }, stop = { seen.get() >= 20 })
        assertTrue(r.aborted); assertTrue(seen.get() in 20..24)
        val all = PrefetchRunner.run((1..60).map { "u$it" }, 1000, Long.MAX_VALUE, 3, fetch = { PrefetchFetch.Downloaded(10) })
        assertEquals(60, all.tiles)
    }

    @Test fun saved_sites_round_trip_and_garbage_is_dropped() {
        val s = listOf(PrefetchSite(48.85, 2.35, 3), PrefetchSite(-33.9, 151.2, 1))
        assertEquals(listOf(48.85 to 2.35, -33.9 to 151.2), MapPrefetcher.decodeSites(MapPrefetcher.encodeSites(s)))
        assertTrue(MapPrefetcher.decodeSites(null).isEmpty())
        assertTrue(MapPrefetcher.decodeSites("x,y;1;999,0;;").isEmpty())
    }
}
