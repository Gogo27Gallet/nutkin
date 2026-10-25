package app.nutkin.ui.map

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Le globe embarqué (assets/map/basemap, fonts) : complet, léger, et la page ne passe jamais en carte plate d'elle-même. */
class MapAssetsTest {
    private val root = File("src/main/assets/map").takeIf { it.exists() } ?: File("app/src/main/assets/map")

    @Test fun every_tile_from_zoom_0_to_3_is_bundled_and_the_whole_basemap_is_light() {
        var n = 0
        for (z in 0..3) for (x in 0 until (1 shl z)) for (y in 0 until (1 shl z)) {
            val f = File(root, "basemap/$z/$x/$y.webp")
            assertTrue("tuile manquante : $f", f.isFile && f.length() > 100)
            n++
        }
        assertEquals(85, n)
        val bytes = listOf("basemap", "fonts").sumOf { d -> File(root, d).walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        assertTrue("fond embarqué trop lourd : $bytes octets", bytes < 3_000_000)
    }

    @Test fun labels_borders_and_latin_glyphs_are_bundled() {
        val labels = JSONObject(File(root, "basemap/labels.geojson").readText()).getJSONArray("features")
        assertTrue(labels.length() > 100)
        val names = (0 until labels.length()).map { labels.getJSONObject(it).getJSONObject("properties").getString("n") }
        assertTrue("France" in names && "Japon" in names)       // noms français
        assertTrue(File(root, "basemap/borders.geojson").length() in 10_000..400_000)
        listOf("Regular", "Bold").forEach { assertTrue(File(root, "fonts/NotoSans-$it/0-255.pbf").length() > 10_000) }
    }

    @Test fun page_is_always_the_globe_never_a_flat_map() {
        val js = File(root, "map.js").readText()
        // seule projection demandée : globe (la bascule vers Mercator de près est celle de MapLibre)
        assertFalse(Regex("""type:\s*'mercator'""").containsMatchIn(js))
        assertTrue(js.contains("projection: { type: 'globe' }"))
        // aucune mise à jour du style par setStyle : le globe et les épingles ne sont jamais recréés
        assertFalse(Regex("""map\.setStyle\(""").containsMatchIn(js))
    }
}
