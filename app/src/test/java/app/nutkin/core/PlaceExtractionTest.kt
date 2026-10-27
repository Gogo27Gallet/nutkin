package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [PlaceExtractor.extractAll] : plusieurs lieux par vidéo, sans IA. */
class PlaceExtractionTest {
    private val g = Gazetteer(java.io.File("src/main/assets/places.tsv").readText())

    private fun all(text: String, poi: Place? = null) = PlaceExtractor.extractAll(text, g, poi)
    private fun venues(text: String) = all(text).filter { it.kind == PlaceKind.VENUE && it.confidence >= 0.5f }.map { it.name }
    private fun selected(text: String): List<String> {
        val c = all(text)
        val sel = PlaceExtractor.defaultSelection(c)
        return c.filterIndexed { i, _ -> sel[i] }.map { it.name }
    }

    // ---------- listes de lieux ----------

    @Test fun rome_numbered_list_on_lines() {
        val text = """
            Best places to eat in Rome 🍝
            1. Two Sizes – the best tiramisu
            2. Tonnarello: carbonara
            3. All'Antico Vinaio
            4. Mariuccia
            #rome #romefood #foodtok
        """.trimIndent()
        assertEquals(listOf("Two Sizes", "Tonnarello", "All'Antico Vinaio", "Mariuccia"), venues(text))
        val c = all(text)
        val two = c.first { it.name == "Two Sizes" }
        assertEquals("Rome", two.context?.name)
        assertEquals(PlaceSource.LIST, two.source)
        assertEquals(PlaceCategory.RESTAURANT, two.category)
        // Rome est proposée, mais pas cochée : les 4 restos suffisent
        assertTrue(c.any { it.name == "Rome" && it.kind == PlaceKind.AREA })
        assertEquals(listOf("Two Sizes", "Tonnarello", "All'Antico Vinaio", "Mariuccia"), selected(text))
        assertEquals("On a trouvé 4 lieux", PlaceChoices.summary(PlaceChoices.fromCandidates(c)))
    }

    @Test fun rome_inline_tiktok_caption() {
        val text = "Best places to eat in Rome 🇮🇹🍝 1. Two Sizes 2. Tonnarello 3. All'Antico Vinaio 4. Mariuccia #rome #italy #foodtok"
        assertEquals(listOf("Two Sizes", "Tonnarello", "All'Antico Vinaio", "Mariuccia"), venues(text))
        assertTrue(all(text).any { it.name == "Italie" })
    }

    @Test fun keycap_emoji_list_italian() {
        val text = "Dove mangiare a Napoli 🍕\n1️⃣ L'Antica Pizzeria da Michele\n2️⃣ Gino Sorbillo\n3️⃣ Pizzeria Starita\n#napoli #pizza"
        assertEquals(listOf("L'Antica Pizzeria da Michele", "Gino Sorbillo", "Pizzeria Starita"), venues(text))
        assertEquals("Naples", all(text).first { it.name == "Gino Sorbillo" }.context?.name)
    }

    @Test fun circled_numbers_and_bullets() {
        assertEquals(
            listOf("Manteigaria", "Cervejaria Ramiro", "Time Out Market"),
            venues("Onde comer em Lisboa: • Manteigaria • Cervejaria Ramiro • Time Out Market"),
        )
        assertEquals(
            listOf("Café de Flore", "Holybelly", "Ten Belles"),
            venues("Mes cafés préférés à Paris ☕\n① Café de Flore\n② Holybelly\n③ Ten Belles"),
        )
        assertEquals(
            listOf("All'Antico Vinaio", "Mariuccia"),
            venues("Spots à Florence :\n- All'Antico Vinaio\n• Mariuccia"),
        )
    }

    @Test fun spanish_inline_list() {
        val v = venues("Los 3 mejores sitios para comer en Madrid: 1. Casa Lucio 2. Sobrino de Botín 3. Mercado de San Miguel")
        assertEquals(listOf("Casa Lucio", "Sobrino de Botín", "Mercado de San Miguel"), v)
    }

    @Test fun separators_keep_the_venue_name() {
        val text = """
            Mes 4 adresses à Lisbonne
            1. Pastéis de Belém – le meilleur flan
            2. Carbonara chez Mimi
            3. Best coffee at Fábrica Coffee Roasters
            4. Taberna da Rua das Flores (Chiado) : petits plats
        """.trimIndent()
        val c = all(text).filter { it.kind == PlaceKind.VENUE }
        assertEquals(listOf("Pastéis de Belém", "Mimi", "Fábrica Coffee Roasters", "Taberna da Rua das Flores"), c.map { it.name })
        assertEquals("Chiado", c.last().address)
        assertTrue(c.all { it.context?.name == "Lisbonne" })
    }

    @Test fun hashtag_numbers_and_spot_labels() {
        val v = venues("Top brunch Paris\n#1 Holybelly\n#2 Café Mericourt\nSpot 3 : Ten Belles")
        assertEquals(listOf("Holybelly", "Café Mericourt", "Ten Belles"), v)
    }

    @Test fun emoji_prefixed_lines() {
        val text = "Où manger à Rome ?\n🍝 Tonnarello\n🍕 Pizzeria da Remo\n☕ Sant'Eustachio Il Caffè"
        assertEquals(listOf("Tonnarello", "Pizzeria da Remo", "Sant'Eustachio Il Caffè"), all(text).filter { it.kind == PlaceKind.VENUE }.map { it.name })
        assertEquals(PlaceCategory.CAFE, all(text).first { it.name.startsWith("Sant") }.category)
    }

    @Test fun beaches_with_venue_words() {
        val c = all("Top 3 des plages en Algarve 🏖️\n1️⃣ Praia da Marinha\n2️⃣ Praia de Benagil\n3️⃣ Praia do Camilo")
        assertEquals(listOf("Praia da Marinha", "Praia de Benagil", "Praia do Camilo"), c.filter { it.kind == PlaceKind.VENUE }.map { it.name })
        assertEquals(PlaceCategory.BEACH, c.first { it.name == "Praia da Marinha" }.category)
    }

    // ---------- repères ----------

    @Test fun several_pins() {
        val text = "Weekend à Lisbonne 🇵🇹\n📍 Pastéis de Belém\n📍 Miradouro de Santa Catarina\n📍 Time Out Market"
        assertEquals(listOf("Pastéis de Belém", "Miradouro de Santa Catarina", "Time Out Market"), venues(text))
        assertTrue(all(text).first().source == PlaceSource.GAZETTEER || all(text).first().name == "Lisbonne")
    }

    @Test fun pin_on_next_line_is_the_address() {
        val text = "Les restos de Rome\n1. Tonnarello\n📍 Via della Paglia 1, Roma\n2. Da Enzo al 29\nAdresse : Via dei Vascellari 29"
        val c = all(text).filter { it.kind == PlaceKind.VENUE }
        assertEquals(listOf("Tonnarello", "Da Enzo al 29"), c.map { it.name })
        assertEquals("Via della Paglia 1, Roma", c[0].address)
        assertEquals("Via dei Vascellari 29", c[1].address)
    }

    @Test fun labels_in_several_languages() {
        assertEquals(listOf("Café Lomi"), venues("Lieu : Café Lomi."))
        assertEquals(listOf("Joe's Pizza"), venues("Where: Joe's Pizza #nyc"))
        val a = all("Location: Lisbonne, Portugal")
        assertEquals("Lisbonne", a.first().name)
        assertEquals(PlaceKind.AREA, a.first().kind)
        assertTrue(a.first().located)
        val addr = all("Un bar à tapas. Adresse : 14 rue Saint-Sauveur, 75002 Paris #paris").first { it.kind == PlaceKind.VENUE }
        assertEquals("14 rue Saint-Sauveur, 75002 Paris", addr.name)
        assertEquals("14 rue Saint-Sauveur, 75002 Paris", addr.address)
    }

    @Test fun pin_with_city_gives_context() {
        val c = all("Le meilleur flan 📍 Pastéis de Belém, Lisbonne #foodtok").first()
        assertEquals("Pastéis de Belém", c.name)
        assertEquals("Lisbonne", c.context?.name)
        assertEquals(0.85f, c.confidence, 0.01f)
    }

    // ---------- villes, pays, hashtags ----------

    @Test fun several_cities() {
        val c = all("Road trip au Portugal : Lisbonne, Porto et Faro 🚗")
        assertEquals(listOf("Portugal", "Lisbonne", "Porto", "Faro"), c.map { it.name })
        assertTrue(c.all { it.kind == PlaceKind.AREA && it.located })
        // pas de lieu précis : on coche les villes, pas le pays
        assertEquals(listOf("Lisbonne", "Porto", "Faro"), selected("Road trip au Portugal : Lisbonne, Porto et Faro 🚗"))
    }

    @Test fun compound_hashtags() {
        val c = all("Mes pépites #parisfood #visitportugal #romeeats")
        assertEquals(listOf("Paris", "Portugal", "Rome"), c.map { it.name })
        assertTrue(c.all { it.source == PlaceSource.HASHTAG })
    }

    @Test fun duplicates_are_merged() {
        val c = all("Lisbonne en 3 jours ! #lisbonne #lisbon #lisboa")
        assertEquals(1, c.size)
        assertEquals("Lisbonne", c.single().name)
    }

    @Test fun tiktok_poi_comes_first_and_merges() {
        val c = all("10 best things to do in Lisbon #travel", poi = Place("Lisbon", "Lisbon District, Portugal"))
        assertEquals(1, c.size)
        assertEquals(PlaceSource.TIKTOK_POI, c.single().source)
        assertEquals(PlaceKind.AREA, c.single().kind)
        assertTrue(c.single().located)
        val venue = all("Best pizza ever 🍕", poi = Place("Da Michele", "Via Cesare Sersale 1, Napoli", 40.85, 14.26))
        assertEquals("Da Michele", venue.single().name)
        assertEquals(PlaceKind.VENUE, venue.single().kind)
    }

    // ---------- @comptes ----------

    @Test fun mentions_of_venues() {
        val c = all("Les meilleurs restos de Paris 🍽️ chez @septime_paris et @le_comptoir_du_relais, avec @marie_dupont")
        val m = c.filter { it.source == PlaceSource.MENTION }
        assertEquals(listOf("Septime", "Le Comptoir Du Relais"), m.map { it.name })
        assertEquals("Paris", m.first().context?.name)
        assertTrue(m.all { it.confidence >= 0.5f })
    }

    @Test fun mentions_without_venue_cues_are_ignored() {
        assertTrue(all("Trop drôle avec @julie et @paul_martin 😂").isEmpty())
        // cité sans « chez » : proposé, mais pas coché
        val weak = all("Super resto italien @tonnarello_roma")
        assertEquals("Tonnarello", weak.first { it.source == PlaceSource.MENTION }.name)
        assertFalse(PlaceExtractor.defaultSelection(weak).first())
    }

    // ---------- faux positifs ----------

    @Test fun recipe_ingredients_are_not_places() {
        val fr = "Recette des pâtes carbonara 🍝\nIngrédients :\n1. 200 g de spaghetti\n2. 3 jaunes d'œufs\n3. Pecorino Romano\n4. Guanciale\n#recette #rome"
        assertTrue(venues(fr).isEmpty())
        // #rome reste proposé, mais pas coché dans une recette
        assertTrue(selected(fr).isEmpty())
        val en = "Easy banana bread recipe\n1. Preheat the oven to 180°C\n2. Mix 2 cups flour\n3. Add Greek Yogurt\n- Vanilla Extract"
        assertTrue(all(en).isEmpty())
        val es = "Receta de tortilla: 1. Pela 4 patatas 2. Bate 6 huevos 3. Sal y Aceite"
        assertTrue(venues(es).isEmpty())
        val it = "Ricetta tiramisù 1. 500 g di mascarpone 2. Savoiardi 3. Caffè"
        assertTrue(venues(it).isEmpty())
    }

    @Test fun tips_and_products_are_not_places() {
        assertTrue(venues("Travel tips for Rome:\n1. Book in advance\n2. Wear comfy shoes\n3. Avoid tourist traps").isEmpty())
        assertTrue(all("My skincare routine: 1. CeraVe Cleanser 2. The Ordinary Niacinamide 3. La Roche-Posay").isEmpty())
        assertTrue(all("Mes 3 séries du moment\n1. Breaking Bad\n2. The Bear\n3. Lupin").isEmpty())
        assertTrue(all("Leg day 💪\n1. Squats 4x10\n2. Lunges\n3. Hip Thrust").isEmpty())
    }

    @Test fun plain_text_finds_nothing_or_only_cities() {
        assertTrue(all("Tacos au poulet #recette #foodtok").isEmpty())
        assertTrue(all("").isEmpty())
        assertTrue(all("Nada mejor que un buen café 😍").isEmpty())
        assertEquals(listOf("Japon"), all("Voyage au Japon #japon").map { it.name })
    }

    @Test fun order_follows_the_text() {
        val c = all("1. Tonnarello 2. Two Sizes à Rome, puis Florence : 3. All'Antico Vinaio")
        val v = c.filter { it.kind == PlaceKind.VENUE }
        assertEquals(listOf("Tonnarello", "Two Sizes", "All'Antico Vinaio"), v.map { it.name })
        assertEquals(c.sortedBy { it.position }, c)
    }

    @Test fun name_like_rules() {
        assertTrue(PlaceExtraction.isNameLike("Pizzeria da Remo", false))
        assertTrue(PlaceExtraction.isNameLike("Café de la paix", true))
        assertFalse(PlaceExtraction.isNameLike("200 g de farine", false))
        assertFalse(PlaceExtraction.isNameLike("the best tiramisu", false))
        assertFalse(PlaceExtraction.isNameLike("Book in advance", false))
        assertTrue(PlaceExtraction.looksLikeAddress("Via dei Vascellari 29"))
        assertTrue(PlaceExtraction.looksLikeAddress("14 rue Saint-Sauveur"))
        assertFalse(PlaceExtraction.looksLikeAddress("Tonnarello"))
    }

    @Test fun categories_and_playlists() {
        assertEquals(PlaceCategory.RESTAURANT, PlaceCategory.fromOsm("amenity", "restaurant"))
        assertEquals(PlaceCategory.BAKERY, PlaceCategory.fromOsm("shop", "pastry"))
        assertEquals(PlaceCategory.MUSEUM, PlaceCategory.fromOsm("tourism", "museum"))
        assertEquals(PlaceCategory.CITY, PlaceCategory.fromOsm("place", "city"))
        assertEquals(PlaceCategory.COUNTRY, PlaceCategory.fromOsm("boundary", "administrative", "country"))
        assertEquals(PlaceCategory.BEACH, PlaceCategory.fromOsm("natural", "beach"))
        assertEquals(PlaceCategory.OTHER, PlaceCategory.fromOsm("foo", "bar"))
        assertEquals(PlaceCategory.OTHER, PlaceCategory.fromName("NOPE"))
        assertEquals("tables", PlaceCategory.playlistKey(listOf(PlaceCategory.RESTAURANT, PlaceCategory.CAFE, PlaceCategory.CITY)))
        assertEquals("escapades", PlaceCategory.playlistKey(listOf(PlaceCategory.CITY, PlaceCategory.BEACH)))
        assertEquals(null, PlaceCategory.playlistKey(emptyList()))
        assertNotNull(PlaceCategory.hintFromText("best pizzerias in naples"))
    }

    // ---------- compte de l'auteur ----------

    @Test fun author_handle_is_the_venue() {
        val c = PlaceExtractor.extractAll("The best steakhouse in london 🤩", g, author = "karv_london")
        val sel = PlaceExtractor.defaultSelection(c)
        val picked = c.filterIndexed { i, _ -> sel[i] }
        assertEquals(listOf("Karv Steakhouse"), picked.map { it.name })
        assertEquals("London", picked.first().context?.name?.let { if (it.equals("Londres", true)) "London" else it })
    }

    @Test fun creator_handle_is_not_a_venue() {
        val c = PlaceExtractor.extractAll("Best brunch in Paris ☕", g, author = "foodie_paris")
        assertTrue(c.none { it.kind == PlaceKind.VENUE })
    }

    @Test fun author_without_city_is_ignored() {
        val c = PlaceExtractor.extractAll("Best ramen ever 🍜", g, author = "julie.cooks")
        assertTrue(c.none { it.kind == PlaceKind.VENUE })
    }
}
