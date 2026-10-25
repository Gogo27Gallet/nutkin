package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GazetteerTest {
    private val g = Gazetteer(java.io.File("src/main/assets/places.tsv").readText())

    @Test fun loads_cities_countries_and_destinations() {
        assertTrue(g.size > 2000)
        assertEquals("Lisbonne", g.lookup("lisbonne")?.name)
        assertEquals("Lisbonne", g.lookup("Lisbon")?.name)
        assertEquals("Japon", g.lookup("Japon")?.name)
        assertNotNull(g.lookup("Bali"))
    }

    @Test fun finds_a_capitalised_city() {
        val p = g.find("Le meilleur bistrot de Lisbonne, tu vas adorer")!!
        assertEquals("Lisbonne", p.name)
        assertEquals(38.7, p.lat!!, 0.2)
        assertTrue(p.located)
    }

    @Test fun finds_hashtags_even_compact_or_lowercase() {
        assertEquals("Londres", g.find("super week-end #londres #travel")?.name)
        assertEquals("New York", g.find("mes adresses #newyork")?.name)
        assertEquals("Bali", g.find("#bali #voyage")?.name)
    }

    @Test fun lowercase_word_needs_a_cue() {
        assertNull(g.find("on est parti hier soir paris sans rien dire"))
        assertEquals("Paris", g.find("on est parti hier soir à paris sans rien dire")?.name)
    }

    @Test fun ambiguous_names_need_a_hashtag_or_cue() {
        assertNull(g.find("Nice idea, thanks Florence"))
        assertEquals("Nice", g.find("#nice en un week-end")?.name)
        assertEquals("Nice", g.find("un week-end à Nice")?.name)
    }

    @Test fun most_precise_place_wins_over_country() {
        assertEquals("Lisbonne", g.find("Portugal : mes spots à Lisbonne")?.name)
        assertEquals("Oia", g.find("Coucher de soleil à Oia, Grèce")?.name)
        assertEquals("Japon", g.find("Voyage au Japon #japon")?.name)
    }

    @Test fun nothing_to_find() {
        assertNull(g.find("Tacos au poulet #recette #foodtok"))
        assertNull(g.find(""))
        assertNull(g.find(null))
    }

    @Test fun caption_marker_uses_the_dictionary_for_coordinates() {
        val p = PlaceExtractor.fromCaption("Super flan 📍 Lisbonne #foodtok", g)!!
        assertEquals("Lisbonne", p.name)
        assertTrue(p.located)
        val unknown = PlaceExtractor.fromCaption("📍 Café Lomi", g)!!
        assertEquals("Café Lomi", unknown.name)
        assertEquals(false, unknown.located)
    }
}

class PlaylistsTest {
    private val candidates = listOf(
        Playlists.Candidate(1, "cuisine", "À cuisiner"),
        Playlists.Candidate(2, "escapades", "Escapades"),
        Playlists.Candidate(3, "tables", "Bonnes tables"),
        Playlists.Candidate(4, "mouvement", "En mouvement"),
        Playlists.Candidate(5, "", "Bali 2026"),
    )

    @Test fun hashtag_recette_goes_to_cuisine() {
        val m = Playlists.suggest("Pâtes crémeuses #recette #foodtok", candidates)!!
        assertEquals(1L, m.id)
        assertEquals("#recette", m.reason)
    }

    @Test fun words_work_too_without_accents_or_case() {
        assertEquals(2L, Playlists.suggest("Mon ITINÉRAIRE de voyage au Portugal", candidates)?.id)
        assertEquals(4L, Playlists.suggest("Séance de musculation, 20 min", candidates)?.id)
    }

    @Test fun short_keywords_must_be_whole_words() {
        assertEquals(1L, Playlists.suggest("Un barbecue entre amis", candidates)?.id) // « bar » ne doit pas matcher « barbecue » (c'est de la cuisine)
        assertEquals(3L, Playlists.suggest("Le meilleur bar de Lyon", candidates)?.id)
    }

    @Test fun the_best_score_wins() {
        assertEquals(1L, Playlists.suggest("Recette de gâteau pour le voyage #recette", candidates)?.id)
    }

    @Test fun user_playlists_match_their_own_name() {
        assertEquals(5L, Playlists.suggest("Nos spots #bali", candidates)?.id)
    }

    @Test fun nothing_matches() {
        assertNull(Playlists.suggest("Mon chat fait des bêtises", candidates))
        assertNull(Playlists.suggest(null, candidates))
        assertNull(Playlists.suggest("#recette", emptyList()))
    }
}

class LenientLinkTest {
    @Test fun bare_domains_are_accepted_when_lenient() {
        assertEquals("https://nike.com", LinkExtractor.firstUrl("nike.com", lenient = true))
        assertEquals("https://www.nike.com/fr/w/hommes", LinkExtractor.firstUrl("www.nike.com/fr/w/hommes", lenient = true))
        assertEquals("https://vm.tiktok.com/ZMabc123/", LinkExtractor.firstUrl("regarde vm.tiktok.com/ZMabc123/", lenient = true))
        assertEquals("https://example.fr/page?a=1", LinkExtractor.firstUrl("Voir example.fr/page?a=1.", lenient = true))
    }

    @Test fun strict_mode_keeps_ignoring_bare_domains() {
        assertNull(LinkExtractor.firstUrl("nike.com"))
        assertNull(LinkExtractor.firstUrl("rdv à 10h.Merci"))
    }

    @Test fun https_wins_over_bare_domain() {
        assertEquals("https://tiktok.com/a", LinkExtractor.firstUrl("nike.com puis https://tiktok.com/a", lenient = true))
    }

    @Test fun not_everything_with_a_dot_is_a_link() {
        assertNull(LinkExtractor.firstUrl("Fin de phrase.Début", lenient = true))
        assertNull(LinkExtractor.firstUrl("version 2.5 sortie", lenient = true))
        assertNull(LinkExtractor.firstUrl("écris à moi@mail.fr", lenient = true))
    }

    @Test fun detected_platform_of_a_bare_tiktok_link() {
        val url = LinkExtractor.firstUrl("tiktok.com/@scout2015/video/6718335390845095173", lenient = true)!!
        assertEquals(Platform.TikTok, PlatformDetector.detect(url))
    }

    private val all = listOf(
        Playlists.Candidate(1, "cuisine", "À cuisiner"), Playlists.Candidate(2, "escapades", "Escapades"),
        Playlists.Candidate(3, "tables", "Bonnes tables"), Playlists.Candidate(4, "mouvement", "En mouvement"),
        Playlists.Candidate(5, "inspirations", "Inspirations"), Playlists.Candidate(6, "style", "Style"),
        Playlists.Candidate(7, "culture", "À voir et à écouter"), Playlists.Candidate(8, "apprendre", "À apprendre"),
        Playlists.Candidate(9, "shopping", "Bons plans"),
    )

    @Test fun vocabulary_is_large() {
        assertTrue(Playlists.keywords.values.sumOf { it.size } > 5000)
        assertEquals(Playlists.order.toSet(), Playlists.keywords.keys)
    }

    @Test fun trip_and_friends() {
        assertEquals(2L, Playlists.suggest("my trip to Lisbon", all)?.id)
        assertEquals(2L, Playlists.suggest("3 jours en road trip #wanderlust", all)?.id)
        assertEquals(1L, Playlists.suggest("Poulet rôti au citron, ultra facile", all)?.id)
        assertEquals(4L, Playlists.suggest("Leg day: hip thrust et squats", all)?.id)
        assertEquals(5L, Playlists.suggest("Idée déco pour un petit appartement", all)?.id)
        assertEquals(6L, Playlists.suggest("GRWM maquillage naturel #skincare", all)?.id)
        assertEquals(7L, Playlists.suggest("Le meilleur film de Nolan, bande annonce", all)?.id)
        assertEquals(8L, Playlists.suggest("Apprendre Python en 10 minutes, tuto débutant", all)?.id)
        assertEquals(9L, Playlists.suggest("Haul soldes, code promo en bio", all)?.id)
        assertEquals(3L, Playlists.suggest("Nouveau coffee shop ouvert, brunch incroyable", all)?.id)
    }

    @Test fun compact_hashtags_match_by_prefix() {
        assertEquals(1L, Playlists.suggest("#recettefacile", all)?.id)
        assertEquals(2L, Playlists.suggest("#voyageenfamille", all)?.id)
    }

    @Test fun a_place_alone_goes_to_escapades() {
        assertEquals(2L, Playlists.suggest("Magnifique !", all, place = "Lisbonne")?.id)
        assertNull(Playlists.suggest("Magnifique !", all))
        assertEquals(1L, Playlists.suggest("Recette de pâtes", all, place = "Lisbonne")?.id)
    }

    @Test fun defaults_keep_all_playlists_chosen_first() {
        val d = DefaultCollections.ordered(setOf("escapades"))
        assertEquals("escapades", d.first().key)
        assertEquals(DefaultCollections.goals.size + DefaultCollections.extras.size, d.size)
        assertEquals(d.size, d.map { it.key }.toSet().size)
    }
}
