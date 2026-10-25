package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logique de la liste de lieux de la feuille de partage (sans Android). */
class PlaceChoicesTest {
    private val rome = PlaceCandidate("Rome", lat = 41.9, lon = 12.5, kind = PlaceKind.AREA, confidence = 0.65f, source = PlaceSource.GAZETTEER)
    private fun venue(n: String, conf: Float = 0.75f) = PlaceCandidate(n, confidence = conf, source = PlaceSource.LIST, category = PlaceCategory.RESTAURANT)

    @Test fun summary_counts_selected_places() {
        val list = PlaceChoices.fromCandidates(listOf(rome, venue("Two Sizes"), venue("Tonnarello")))
        assertEquals(listOf(false, true, true), list.map { it.selected })
        assertEquals("On a trouvé 2 lieux", PlaceChoices.summary(list))
        assertEquals("On a trouvé 1 lieu", PlaceChoices.summary(PlaceChoices.fromCandidates(listOf(venue("Mariuccia")))))
        assertNull(PlaceChoices.summary(emptyList()))
    }

    @Test fun toggle_is_kept_across_merges() {
        var list = PlaceChoices.fromCandidates(listOf(venue("Two Sizes")))
        list = PlaceChoices.toggle(list, 0)
        assertFalse(list[0].selected)
        list = PlaceChoices.merge(list, listOf(venue("Two Sizes"), venue("Tonnarello")))
        assertEquals(listOf("Two Sizes", "Tonnarello"), list.map { it.name })
        assertEquals(listOf(false, true), list.map { it.selected })
    }

    @Test fun area_is_unselected_when_venues_arrive_and_removed_stay_removed() {
        var list = PlaceChoices.fromCandidates(listOf(rome))
        assertTrue(list.single().selected)
        list = PlaceChoices.merge(list, listOf(venue("Tonnarello"), venue("Supplizio")), removed = setOf("supplizio"))
        assertEquals(listOf("Rome", "Tonnarello"), list.map { it.name })
        assertEquals(listOf(false, true), list.map { it.selected })
    }

    @Test fun enrichment_results_stream_in() {
        var list = PlaceChoices.fromCandidates(listOf(venue("Tonnarello"), venue("Two Sizes")))
        assertTrue(list.all { it.status == PlaceStatus.LOADING })
        val d = PlaceDetails(address = "Via della Paglia 1, Roma", lat = 41.88, lon = 12.47, category = PlaceCategory.RESTAURANT)
        list = PlaceChoices.apply(list, "tonnarello", EnrichResult.Found(d))
        list = PlaceChoices.apply(list, "twosizes", EnrichResult.NotFound)
        assertEquals(PlaceStatus.DONE, list[0].status)
        assertTrue(list[0].located)
        assertEquals("Restaurant · Via della Paglia 1, Roma", list[0].subtitle)
        assertEquals(PlaceStatus.FAILED, list[1].status)
        assertEquals(listOf("Tonnarello", "Two Sizes"), PlaceChoices.selected(list).map { it.name })
    }

    @Test fun add_and_remove() {
        var list = PlaceChoices.fromCandidates(listOf(venue("Tonnarello")))
        list = PlaceChoices.add(list, PlaceCandidate.fromPlace(Place("Roscioli", "Via dei Giubbonari", 41.89, 12.47), PlaceSource.USER, null))
        assertEquals(2, list.size)
        assertTrue(list[1].selected && list[1].userSet)
        list = PlaceChoices.remove(list, 0)
        assertEquals(listOf("Roscioli"), list.map { it.name })
    }

    @Test fun details_override_text_hints() {
        val c = PlaceCandidate("Sant'Eustachio", category = PlaceCategory.RESTAURANT)
            .withDetails(PlaceDetails(lat = 1.0, lon = 2.0, category = PlaceCategory.CAFE, address = "Piazza Sant'Eustachio 82"))
        assertEquals(PlaceCategory.CAFE, c.displayCategory)
        assertEquals("Piazza Sant'Eustachio 82", c.address)
        assertTrue(c.located)
    }
}
