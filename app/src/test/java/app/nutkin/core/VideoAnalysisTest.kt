package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce qui est dit dans la vidéo, la musique, les recettes et la recherche tolérante. */
class VideoAnalysisTest {
    private val g = Gazetteer(java.io.File("src/main/assets/places.tsv").readText())

    private fun selected(text: String, transcript: String = ""): List<String> {
        val c = PlaceExtractor.extractAll(text, g, transcript = transcript)
        val sel = PlaceExtractor.defaultSelection(c)
        return c.filterIndexed { i, _ -> sel[i] }.map { it.name }
    }

    private fun said(vararg lines: Pair<Int, String>) = Transcript.encode(lines.map { TimedLine(it.first, it.second) })

    @Test fun placesOnlySpoken() {
        val t = said(
            0 to "My favourite restaurants in Rome",
            6 to "first up is Da Marco al 12",
            14 to "for carbonara go to Osteria della Luna",
            22 to "my favourite place for pizza is Forno Bianco",
            38 to "head to Colle Verde for dinner",
            52 to "last but not least we have Piccolo Sole",
            61 to "Gelato Nonna is located near the river",
        )
        val found = selected("Best restaurants in Rome #rome", t)
        assertEquals(listOf("Da Marco al 12", "Osteria della Luna", "Forno Bianco", "Colle Verde", "Piccolo Sole", "Gelato Nonna"), found)
        assertEquals(14, Transcript.timeOf("Osteria della Luna", Transcript.parse(t)))
        assertEquals("0:52", Transcript.clock(Transcript.timeOf("Piccolo Sole", Transcript.parse(t))!!))
    }

    @Test fun captionSpellingWinsOverSpeechRecognition() {
        val t = said(3 to "Restaurants in Rome. head to Casamonco for pizza")
        val found = selected("Best restaurants in Rome (my list) Da Enzo (book) Roma Bella (cheap) Casa Manco (at the market)", t)
        assertEquals(listOf("Da Enzo", "Roma Bella", "Casa Manco"), found)
    }

    @Test fun numberedListWithStreets() {
        val found = PlaceExtractor.extractAll(
            "7 ristoranti a Roma! 📍Ecco tutti gli indirizzi: 1️⃣ Movie Restaurant Via Jaspers 54 (Ponte Mammolo) 2️⃣ La leggenda di Avalon Via Terni 21 (San Giovanni) 📍Seguimi per altre curiosità!",
            g,
        ).filter { it.kind == PlaceKind.VENUE }
        assertEquals(listOf("Movie Restaurant", "La leggenda di Avalon"), found.map { it.name })
        assertEquals("Via Terni 21, San Giovanni", found[1].address)
    }

    @Test fun markerNoteIsNotPartOfTheName() {
        assertEquals(listOf("Trapizzino", "Bonci"), selected("Rome food spots 📍Trapizzino (multiple locations) 📍Bonci (near the Vatican)"))
    }

    @Test fun subtitlesAndMusic() {
        val vtt = "WEBVTT\n\n\n00:00:00.020 --> 00:00:03.140\nSecond on the list is\n\n00:00:03.200 --> 00:00:05.000\nNannarella in Trastevere.\n\n00:01:05.000 --> 00:01:08.000\nSave this video.\n"
        val lines = Transcript.fromSubtitles(vtt)
        assertEquals(listOf(TimedLine(0, "Second on the list is Nannarella in Trastevere."), TimedLine(65, "Save this video.")), lines)
        val json = """{"utterances":[{"text":"add two eggs","start_time":4100},{"text":"and mix","start_time":6000}]}"""
        assertEquals(listOf(TimedLine(4, "add two eggs"), TimedLine(6, "and mix")), Transcript.fromSubtitles(json))
        assertEquals("", MetadataParser.musicName("original sound", "tiff", false))
        assertEquals("", MetadataParser.musicName("son original - Léa", "Léa", false))
        assertEquals("Thunder — Gabry Ponte", MetadataParser.musicName("Thunder", "Gabry Ponte", false))
    }

    @Test fun instagramEmbed() {
        val data = org.json.JSONObject().put(
            "gql_data",
            org.json.JSONObject().put(
                "shortcode_media",
                org.json.JSONObject()
                    .put("edge_media_to_caption", org.json.JSONObject("""{"edges":[{"node":{"text":"Brunch 📍Café Lune"}}]}"""))
                    .put("owner", org.json.JSONObject().put("username", "lea"))
                    .put("display_url", "https://cdn.example/a.jpg")
                    .put("clips_music_attribution_info", org.json.JSONObject().put("song_name", "Sunny").put("artist_name", "Bo")),
            ),
        )
        val html = "<script>{\"contextJSON\":" + org.json.JSONObject.quote(data.toString()) + "}</script>"
        val m = MetadataParser.parseInstagramEmbed(html)!!
        assertEquals("Brunch 📍Café Lune", m.caption)
        assertEquals("Sunny — Bo", m.music)
        assertEquals("lea", m.author)
        assertNull(MetadataParser.parseInstagramEmbed("<html>{\"contextJSON\":null}</html>"))
    }

    @Test fun recipeFromCaption() {
        val r = RecipeParser.parse(
            "Gâteau au yaourt",
            "Recette facile 🍰\nIngrédients :\n- 1 pot de yaourt\n- 3 œufs\n- 200 g de farine\nPréparation :\n1. Mélange le yaourt et les œufs\n2. Ajoute la farine\n3. Enfourne 30 min\n#recette",
            "",
        )!!
        assertEquals(listOf("1 pot de yaourt", "3 œufs", "200 g de farine"), r.ingredients)
        assertEquals(listOf("Mélange le yaourt et les œufs", "Ajoute la farine", "Enfourne 30 min"), r.steps.map { it.text })
    }

    @Test fun recipeSpokenOnly() {
        val t = said(
            2 to "today we make my favourite pasta recipe.",
            5 to "add 200 grams of spaghetti to boiling water.",
            12 to "whisk two eggs with 50 grams of parmesan.",
            20 to "pour it over the pasta and serve.",
        )
        val r = RecipeParser.parse("Carbonara", "so good #pasta", t)!!
        assertTrue(r.ingredients.toString(), r.ingredients.any { it.startsWith("200 grams of spaghetti") })
        assertTrue(r.ingredients.toString(), "two eggs" in r.ingredients)
        assertEquals(listOf(5, 12, 20), r.steps.map { it.seconds })
    }

    @Test fun restaurantVideoIsNotARecipe() {
        assertNull(RecipeParser.parse("Best restaurants in Rome", "Add this to your list! Serve yourself. 1. Da Enzo 2. Bonci", said(3 to "you have to try this place.")))
    }

    @Test fun fuzzySearch() {
        val items = listOf("Trattoria Da Enzo à Rome", "Recette de gâteau au chocolat", "Plage cachée au Portugal", "Casa Manco pizza")
        fun find(q: String) = FuzzySearch.rank(q, items) { listOf(FuzzySearch.Field(it, 1f)) }
        assertEquals(items[0], find("resto rome").first())
        assertEquals(items[1], find("chocolat gateau").first())
        assertEquals(items[1], find("gataeu choco").first())
        assertEquals(items[2], find("beach portugal").first())
        assertEquals(items[3], find("casamanco").first())
        assertEquals(items[3], find("piza").first())
        assertTrue(find("zzzzqqq").isEmpty())
        assertNotNull(find("pizza inconnue").firstOrNull())
    }
}
