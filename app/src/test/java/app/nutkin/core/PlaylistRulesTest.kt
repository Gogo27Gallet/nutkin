package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRulesTest {
    private val posters = PlaylistRules(
        description = "Affiches à accrocher",
        include = listOf("des idées de posters", "concerne la décoration murale"),
        exclude = listOf("peintures originales", "cadres vides"),
    )

    @Test fun round_trip() {
        assertEquals(posters, PlaylistRules.decode(posters.encode()))
        assertEquals("", PlaylistRules().encode())
        assertEquals(PlaylistRules(), PlaylistRules.decode(""))
        assertEquals(PlaylistRules(), PlaylistRules.decode("pas du json"))
    }

    @Test fun include_and_exclude_by_meaningful_words() {
        assertEquals("des idées de posters", posters.includeHit("Mes 5 posters minimalistes préférés #poster #deco"))
        assertEquals("concerne la décoration murale", posters.includeHit("Idée de décoration murale pour un salon"))
        assertNull(posters.includeHit("Recette de pâtes au citron"))
        assertTrue(posters.excludes("Ma collection de peintures originales à l'huile"))
        assertTrue(posters.excludes("Des cadres vides dorés en galerie"))
        assertFalse(posters.excludes("Poster vintage à encadrer"))
    }

    @Test fun no_auto_add_means_no_include_hit() {
        assertNull(posters.copy(autoAdd = false).includeHit("posters"))
    }

    @Test fun ai_hint_lists_conditions() {
        val h = posters.aiHint("")
        assertTrue(h.startsWith("Affiches à accrocher"))
        assertTrue("Y vont : des idées de posters ; concerne la décoration murale" in h)
        assertTrue("N'y vont jamais : peintures originales ; cadres vides" in h)
    }
}
