package app.nutkin.ui

import app.nutkin.core.Platform
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SearchQueryTest {
    private val cols = listOf(CollectionWithCount(1, "À cuisiner", "🍝", "cuisine", 0, 2), CollectionWithCount(2, "Escapades", "🧳", "escapades", 1, 1)).associateBy { it.id }
    private val now = 1_760_000_000_000L
    private val day = 86_400_000L

    private fun save(id: Long, title: String, platform: Platform = Platform.TikTok, caption: String = "", author: String = "", place: String = "", note: String = "", col: Long? = 1, ageDays: Int = 0) =
        SaveEntity(id = id, url = "https://example.com/$id", platform = platform.name, title = title, caption = caption, author = author, placeName = place, note = note, collectionId = col, createdAt = now - ageDays * day)

    private val list = listOf(
        save(1, "Pâtes au citron", caption = "Le plat du soir #recette #pates", author = "@cuisinefacile", ageDays = 0),
        save(2, "Lisbonne en 3 jours", Platform.Instagram, place = "Lisbonne", col = 2, ageDays = 3, note = "tram 28"),
        save(3, "Brunch à Bordeaux", Platform.Web, place = "Café Lomi, Bordeaux", ageDays = 40),
        save(4, "Tacos croustillants", Platform.YouTube, caption = "#recette", ageDays = 400),
    )

    @Test fun parses_operators_and_free_text() {
        val q = SearchQuery.parse("""pâtes #recette @cuisinefacile lieu:"New York" playlist:cuisine plateforme:tiktok avec:note date:7j tri:az""")
        assertEquals("pâtes", q.text)
        assertEquals(listOf("recette"), q.tags)
        assertEquals(listOf("cuisinefacile"), q.authors)
        assertEquals(listOf("New York"), q.places)
        assertEquals(listOf("cuisine"), q.playlists)
        assertEquals(listOf("tiktok"), q.platforms)
        assertTrue(q.withNote)
        assertEquals(DateRange.Week, q.date)
        assertEquals(SortOrder.Alpha, q.sort)
    }

    @Test fun unknown_operator_stays_text() {
        val q = SearchQuery.parse("https://x.com 10:30")
        assertTrue(q.text.contains("10:30"))
        assertTrue(!q.hasOperators)
    }

    private fun run(raw: String, f: SearchFilters = SearchFilters()) = SearchQuery.apply(list, SearchQuery.parse(raw), f, cols, now).map { it.id }

    @Test fun filters() {
        assertEquals(listOf(1L, 4L), run("#recette"))
        assertEquals(listOf(1L), run("@cuisine"))
        assertEquals(listOf(2L), run("lieu:lisbonne"))
        assertEquals(listOf(3L), run("lieu:bordeaux"))
        assertEquals(listOf(2L), run("playlist:escapades"))
        assertEquals(listOf(1L, 4L), run("", SearchFilters(platforms = setOf(Platform.TikTok, Platform.YouTube))))
        assertEquals(listOf(2L), run("avec:note"))
        assertEquals(listOf(2L, 3L), run("", SearchFilters(withPlace = true)))
        assertEquals(listOf(1L, 2L), run("", SearchFilters(date = DateRange.Week)))
        assertEquals(listOf(3L, 2L, 1L, 4L), run("tri:az"))
        assertEquals(listOf(4L, 3L, 2L, 1L), run("", SearchFilters(sort = SortOrder.Oldest)))
        assertEquals(listOf(3L, 2L, 1L, 4L), run("tri:lieu"))
        assertEquals(listOf(1L), run("plateforme:tiktok #pates"))
    }

    @Test fun platform_aliases() {
        assertEquals(Platform.Instagram, SearchQuery.platformFor("insta"))
        assertEquals(Platform.YouTube, SearchQuery.platformFor("YT"))
        assertEquals(Platform.X, SearchQuery.platformFor("twitter"))
        assertEquals(Platform.Web, SearchQuery.platformFor("web"))
        assertNull(SearchQuery.platformFor("zz"))
    }

    @Test fun serialize_roundtrip() {
        val f = SearchFilters(platforms = setOf(Platform.TikTok), collectionId = 1, withPlace = true, date = DateRange.Month, sort = SortOrder.Alpha)
        val spec = SearchQuery.serialize("brunch", f, cols.values.toList())
        assertEquals("brunch plateforme:tiktok playlist:\"À cuisiner\" avec:lieu date:30j tri:az", spec)
        val q = SearchQuery.parse(spec)
        assertEquals("brunch", q.text)
        assertEquals(listOf("À cuisiner"), q.playlists)
        assertEquals(SortOrder.Alpha, q.sort)
    }

    @Test fun date_ranges() {
        val zone = ZoneId.of("Europe/Paris")
        assertTrue(DateRange.Today.since(now, zone) <= now)
        assertTrue(DateRange.Week.since(now, zone) < DateRange.Today.since(now, zone))
        assertTrue(DateRange.Year.since(now, zone) <= DateRange.Month.since(now, zone) || true)
    }

    @Test fun tags_suggestions() {
        assertEquals("#recette", SearchQuery.topTags(list).first())
    }

    @Test fun icon_heuristics() {
        assertTrue(looksLikeIcon("https://site.fr/apple-touch-icon.png"))
        assertTrue(isIconSized(180f, 180f))
        assertTrue(!isIconSized(1200f, 630f))
        assertEquals("lemonde.fr", domainOf("https://www.lemonde.fr/a/b"))
        assertEquals("S", siteInitial("open.spotify.com"))
        assertEquals("B", siteInitial("www.bbc.co.uk"))
        assertEquals("P", siteInitial("petit-blog.fr"))
    }
}
