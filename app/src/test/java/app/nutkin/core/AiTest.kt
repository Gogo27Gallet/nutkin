package app.nutkin.core

import app.nutkin.core.ai.*
import org.junit.Assert.*
import org.junit.Test

class AiTest {
    private val allowed = setOf("c:1", "c:2", "v:gaming")

    @Test fun parses_scores_places_and_tolerates_wrapping() {
        val raw = "Voici : ```json\n{\"scores\":{\"c:1\":0.87,\"c:2\":0.05,\"zzz\":2},\"places\":[{\"name\":\"Two Sizes\",\"city\":\"Rome\",\"country\":\"Italie\",\"kind\":\"venue\"},{\"name\":\"Lisbonne\",\"kind\":\"area\"},{\"name\":\"x\"}],\"summary\":\"Pâtisseries\",\"tags\":[\"#rome\",\"food\"]}\n```"
        val r = AiCodec.parse(raw)!!
        assertEquals(0.87f, r.scores["c:1"]!!, 0.001f)
        assertEquals(1f, r.scores["zzz"]!!, 0f) // rognée à 1
        assertEquals(listOf("Two Sizes", "Lisbonne"), r.places.map { it.name })
        assertFalse(r.places[1].venue)
        assertEquals(listOf("rome", "food"), r.tags)
    }

    @Test fun garbage_is_ignored() {
        assertNull(AiCodec.parse("pas de json"))
        assertNull(AiCodec.parse("{}"))
    }

    @Test fun ai_wins_only_when_confident() {
        fun res(vararg s: Pair<String, Float>) = AiResult(mapOf(*s))
        assertEquals("c:1", AiChooser.choose(res("c:1" to 0.87f, "c:2" to 0.05f), allowed, null)!!.first)
        assertNull(AiChooser.choose(res("c:1" to 0.4f), allowed, null)) // trop incertain
        assertNull(AiChooser.choose(res("c:1" to 0.58f, "c:2" to 0.5f), allowed, null)) // quasi égalité
        // contredire les règles locales demande plus de certitude
        assertNull(AiChooser.choose(res("c:2" to 0.6f, "c:1" to 0.1f), allowed, "c:1"))
        assertEquals("c:2", AiChooser.choose(res("c:2" to 0.8f, "c:1" to 0.1f), allowed, "c:1")!!.first)
        // une ref inconnue (playlist supprimée) n'est jamais choisie
        assertNull(AiChooser.choose(res("c:99" to 0.95f), allowed, null))
        assertEquals("v:gaming", AiChooser.choose(res("v:gaming" to 0.9f), allowed, null)!!.first)
    }

    @Test fun request_is_bounded() {
        val big = "a".repeat(10_000)
        val j = AiCodec.requestJson(AiRequest(big, null, big, List(100) { AiCategory("c:$it", "N$it") }))
        assertEquals(AiCodec.MAX_TEXT, j.getString("text").length)
        assertEquals(AiCodec.MAX_PAGE, j.getString("pageText").length)
        assertEquals(AiCodec.MAX_CATEGORIES, j.getJSONArray("categories").length())
    }

    @Test fun place_scores_round_trip() {
        val r = AiCodec.parse("""{"scores":{"c:1":0.9},"placeScores":{"Two Sizes":0.93,"farine":0.04}}""")!!
        assertEquals(0.93f, r.placeScores["Two Sizes"]!!, 0.001f)
        assertTrue(r.placeScores["farine"]!! < AiChooser.PLACE_MIN_P)
        val req = AiCodec.requestJson(AiRequest("t", null, null, listOf(AiCategory("c:1", "A")), placeCandidates = List(30) { "p$it" }))
        assertEquals(AiCodec.MAX_PLACES, req.getJSONArray("placeCandidates").length())
    }
}

class JevDecisionsTest {
    @Test fun builds_choice_with_user_playlists_and_place_checks() {
        val req = AiRequest("John Wick: Chapter 4 trailer #movie", "https://tiktok.com/x", null,
            listOf(AiCategory("c:1", "Films d'action"), AiCategory("v:cuisine", "À cuisiner", "Recettes")), placeCandidates = listOf("Paris"))
        val b = JevDecisions.build(req)
        val q = b.body.getJSONObject("questions")
        val crit = q.getJSONObject("playlist").getJSONObject("criteria")
        assertEquals("Films d'action", crit.getString("p0"))
        assertTrue(crit.has("none"))
        assertEquals("noul", q.getJSONObject("place0").getString("type"))
        assertEquals("typesafe/jev-1.14", b.body.getString("model"))
    }

    @Test fun parses_probabilities_back_to_refs() {
        val req = AiRequest("t", null, null, listOf(AiCategory("c:1", "Films d'action"), AiCategory("c:2", "Cuisine")), placeCandidates = listOf("Paris", "farine"))
        val b = JevDecisions.build(req)
        val resp = """{"answers":{"playlist":{"type":"choice","choice":"p0","probabilities":{"p0":0.91,"p1":0.02,"none":0.07}},"place0":{"type":"noul","noul":0.9},"place1":{"type":"noul","noul":0.03}}}"""
        val r = JevDecisions.parse(resp, b)!!
        assertEquals(0.91f, r.scores["c:1"]!!, 0.001f)
        assertEquals(0.9f, r.placeScores["Paris"]!!, 0.001f)
        assertTrue(r.placeScores["farine"]!! < AiChooser.PLACE_MIN_P)
        assertNull(JevDecisions.parse("{}", b))
    }
}
