package app.nutkin.ui.map

import app.nutkin.ui.map.MapCachePolicy.Kind
import app.nutkin.ui.map.MapCachePolicy.Use
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

/** Politique du cache disque, bornes mémoire / WebView et options d'init (logique pure). */
class MapCachePolicyTest {
    private val day = TimeUnit.DAYS.toMillis(1)

    @Test fun cached_copies_are_served_first_and_refreshed_by_age() {
        assertEquals(Use.NETWORK, MapCachePolicy.decide(Kind.TILE, null, online = true))
        assertEquals(Use.CACHE, MapCachePolicy.decide(Kind.TILE, 2 * day, online = true))
        assertEquals(Use.CACHE_AND_REFRESH, MapCachePolicy.decide(Kind.TILE, 8 * day, online = true))
        assertEquals(Use.NETWORK_OR_CACHE, MapCachePolicy.decide(Kind.TILE, 200 * day, online = true))
        // le style vieillit plus vite que les tuiles
        assertEquals(Use.CACHE_AND_REFRESH, MapCachePolicy.decide(Kind.META, 2 * day, online = true))
        assertEquals(Use.CACHE, MapCachePolicy.decide(Kind.META, day / 4, online = true))
        // hors ligne, une vieille copie vaut mieux que rien ; sans copie, on tente le réseau (échec rapide)
        assertEquals(Use.CACHE, MapCachePolicy.decide(Kind.TILE, 400 * day, online = false))
        assertEquals(Use.NETWORK, MapCachePolicy.decide(Kind.TILE, null, online = false))
    }

    @Test fun style_files_and_tiles_are_told_apart() {
        assertEquals(Kind.META, MapCachePolicy.kind("/styles/liberty"))
        assertEquals(Kind.META, MapCachePolicy.kind("/planet"))
        assertEquals(Kind.META, MapCachePolicy.kind("/sprites/ofm_f384/ofm@2x.png"))
        assertEquals(Kind.META, MapCachePolicy.kind("/fonts/Noto%20Sans%20Regular/0-255.pbf"))
        assertEquals(Kind.META, MapCachePolicy.kind("/x/tiles.json"))
        assertEquals(Kind.TILE, MapCachePolicy.kind("/ArcGIS/rest/services/World_Imagery/MapServer/tile/15/11273/16598"))
        assertEquals(Kind.TILE, MapCachePolicy.kind("/planet/20250101_001001_pt/14/8187/5640.pbf"))
    }

    @Test fun freshness_is_never_shorter_than_ours() {
        assertEquals(TimeUnit.DAYS.toSeconds(30), MapCachePolicy.freshSeconds(Kind.TILE, null))
        assertEquals(TimeUnit.DAYS.toSeconds(30), MapCachePolicy.freshSeconds(Kind.TILE, 60))
        assertEquals(TimeUnit.DAYS.toSeconds(365), MapCachePolicy.freshSeconds(Kind.TILE, TimeUnit.DAYS.toSeconds(365)))
        assertEquals(60L, MapCachePolicy.maxAge("public, MAX-AGE=60, must-revalidate"))
        assertNull(MapCachePolicy.maxAge("no-cache")); assertNull(MapCachePolicy.maxAge(null))
    }

    @Test fun disk_cache_is_bounded_by_free_space() {
        val mb = 1024L * 1024
        assertEquals(256 * mb, MapCachePolicy.cacheBytes(10L * 1024 * mb))
        assertEquals(256 * mb, MapCachePolicy.cacheBytes(2048 * mb))
        assertEquals(128 * mb, MapCachePolicy.cacheBytes(1024 * mb))
        assertEquals(64 * mb, MapCachePolicy.cacheBytes(200 * mb))
        assertEquals(64 * mb, MapCachePolicy.cacheBytes(0))
        assertTrue(MapCachePolicy.shouldPurge(100 * mb))
        assertFalse(MapCachePolicy.shouldPurge(300 * mb))
        assertFalse(MapCachePolicy.shouldPurge(0))                  // espace inconnu : on ne purge pas
    }

    @Test fun device_info_goes_into_init_options_only_when_sensible() {
        val o = MapDeviceInfo(refreshHz = 119.99f, cores = 8, memMb = 7_600, saver = true).putInto(JSONObject().put("quality", "auto"))
        assertEquals(120.0, o.getDouble("refreshHz"), 0.0)
        assertEquals(8, o.getInt("cores")); assertEquals(7_600, o.getInt("memMb")); assertTrue(o.getBoolean("saver"))
        assertEquals("auto", o.getString("quality"))                // les options existantes ne bougent pas
        val bad = MapDeviceInfo(refreshHz = 0f, cores = 0, memMb = 0, saver = false).putInto(JSONObject())
        assertFalse(bad.has("refreshHz")); assertFalse(bad.has("cores")); assertFalse(bad.has("memMb"))
        assertFalse(bad.getBoolean("saver"))
    }

    @Test fun renderer_recovery_is_limited_to_two_per_minute() {
        val b = CrashBudget(max = 2, windowMs = 60_000)
        assertTrue(b.allow(0)); assertTrue(b.allow(10_000))
        assertFalse(b.allow(20_000))                                // trois plantages en moins d'une minute : on abandonne
        assertTrue(b.allow(75_000))                                 // le premier est sorti de la fenêtre
    }

    @Test fun trim_levels() {
        assertFalse(MapTrimPolicy.destroyIdle(5)); assertTrue(MapTrimPolicy.destroyIdle(10)); assertTrue(MapTrimPolicy.destroyIdle(15))
        assertFalse(MapTrimPolicy.destroyIdle(20))                  // simple passage en arrière-plan : carte gardée
        assertTrue(MapTrimPolicy.destroyIdle(40)); assertTrue(MapTrimPolicy.destroyIdle(80))
        assertFalse(MapTrimPolicy.stopPrefetch(5)); assertTrue(MapTrimPolicy.stopPrefetch(20))
        assertFalse(MapTrimPolicy.tellPage(10)); assertTrue(MapTrimPolicy.tellPage(15)); assertFalse(MapTrimPolicy.tellPage(20)); assertTrue(MapTrimPolicy.tellPage(60))
    }

    @Test fun optional_native_calls_are_guarded_and_events_extended() {
        assertEquals("window.NutkinMap&&NutkinMap.setSaver&&NutkinMap.setSaver(true);", jsCall("setSaver", true))
        assertEquals("window.NutkinMap&&NutkinMap.trimMemory&&NutkinMap.trimMemory(15);", jsCall("trimMemory", 15))
        assertEquals("window.NutkinMap&&NutkinMap.pause();", jsCall("pause"))     // le contrat existant est inchangé
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"recovered"}"""))  // Recovered ne vient jamais de la page
    }
}
