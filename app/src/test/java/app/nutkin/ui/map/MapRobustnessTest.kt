package app.nutkin.ui.map

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * Robustesse du pont Kotlin ↔ carte, sur la logique pure (sans WebView) : lecture des événements venus de la page
 * (JSON mal formé, tronqué, hors norme), file des appels avant « loaded » (ordre, regroupement, fermeture, rechargement),
 * échappement des arguments JavaScript, et cohérence entre ce que Kotlin appelle / attend et ce que `map.js` expose.
 *
 */
class MapRobustnessTest {
    private val assets = File("src/main/assets/map").takeIf { it.exists() } ?: File("app/src/main/assets/map")
    private val sources = File("src/main/java/app/nutkin/ui/map").takeIf { it.exists() } ?: File("app/src/main/java/app/nutkin/ui/map")

    private fun queue(sent: MutableList<String>) = MapCommandQueue { sent += it }
    private fun names(sent: List<String>) = sent.map { Regex("NutkinMap\\.(\\w+)").find(it)!!.groupValues[1] }

    // ---------- MapEvent.parse : tolérance aux messages abîmés ----------

    @Test fun malformed_json_never_throws_and_is_ignored() {
        listOf("", " ", "null", "[]", "[1,2]", "{", "}", "{\"type\":", "{\"type\":\"select\",\"id\":", "\u0000", "undefined", "NaN", "'quoted'", "{type:select}x", "<html>", "{\"type\":\"idle\"")
            .forEach { assertEquals("« $it »", MapEvent.Ignored, MapEvent.parse(it)) }
    }

    @Test fun every_truncation_of_a_valid_message_is_safe() {
        // le pont coupe à 4 000 caractères : un message tronqué ne doit jamais faire planter ni passer pour un autre
        val msgs = listOf(
            """{"type":"camera","lat":41.9,"lon":12.5,"zoom":13.25,"bearing":-10.5,"pitch":40}""",
            """{"type":"select","id":"p-12"}""", """{"type":"ready","dark":true,"mode":"satellite","quality":"full"}""",
            """{"type":"fatal","reason":"context"}""",
        )
        for (m in msgs) for (n in 0 until m.length) {
            val e = MapEvent.parse(m.take(n))
            assertNotNull(e)
            // une coupure ne fabrique pas de position : seule une coupure juste après l'accolade pourrait être lue
            if (e is MapEvent.Camera) assertTrue(m.take(n).endsWith("}"))
        }
        assertEquals(MapEvent.Camera(MapCamera(41.9, 12.5, 13.25, -10.5, 40.0)), MapEvent.parse(msgs[0]))
    }

    @Test fun random_garbage_never_throws() {
        val r = Random(42)
        val alphabet = "{}[]\":,0123456789.-eEtruefalsnultypeidselctcamra \n\\é🍝"
        repeat(3000) {
            val s = buildString { repeat(r.nextInt(80)) { append(alphabet[r.nextInt(alphabet.length)]) } }
            assertNotNull(MapEvent.parse(s))
        }
    }

    @Test fun unknown_wrong_type_or_missing_type_is_ignored() {
        listOf("""{}""", """{"type":null}""", """{"type":7}""", """{"type":["idle"]}""", """{"type":"IDLE"}""", """{"type":"Idle "}""", """{"type":"explode"}""", """{"kind":"idle"}""")
            .forEach { assertEquals(it, MapEvent.Ignored, MapEvent.parse(it)) }
    }

    @Test fun page_events_that_kotlin_does_not_use_are_ignored() {
        listOf("tilesError", "contextLost", "userInteracted").forEach {
            assertEquals(it, MapEvent.Ignored, MapEvent.parse("""{"type":"$it","message":"x","count":2}"""))
        }
    }

    @Test fun camera_with_missing_or_null_fields_is_ignored_and_defaults_are_zero() {
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"camera"}"""))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"camera","lat":1,"lon":2}"""))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"camera","lat":null,"lon":2,"zoom":3}"""))   // JSON.stringify(NaN) donne null
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"camera","lat":"abc","lon":2,"zoom":3}"""))
        assertEquals(MapEvent.Camera(MapCamera(1.0, 2.0, 3.0, 0.0, 0.0)), MapEvent.parse("""{"type":"camera","lat":1,"lon":2,"zoom":3}"""))
        assertEquals(MapEvent.Camera(MapCamera(-33.9, 151.2, 0.6, -180.0, 50.0)), MapEvent.parse("""{"type":"camera","lat":-33.9,"lon":151.2,"zoom":0.6,"bearing":-180,"pitch":50}"""))
    }

    @Test fun camera_numbers_may_arrive_as_strings() {
        assertEquals(MapEvent.Camera(MapCamera(1.5, 2.5, 3.0)), MapEvent.parse("""{"type":"camera","lat":"1.5","lon":"2.5","zoom":"3"}"""))
    }

    @Test fun select_ids_keep_their_exact_text() {
        assertEquals(MapEvent.Select("12-3"), MapEvent.parse("""{"type":"select","id":"12-3"}"""))
        assertEquals(MapEvent.Select("é\"\\ 🍝"), MapEvent.parse(JSONObject().put("type", "select").put("id", "é\"\\ 🍝").toString()))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"select"}"""))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"select","id":""}"""))
    }

    @Test fun simple_events_have_safe_defaults() {
        assertEquals(MapEvent.Ready("full"), MapEvent.parse("""{"type":"ready"}"""))
        assertEquals(MapEvent.Ready("lite"), MapEvent.parse("""{"type":"ready","quality":"lite"}"""))
        assertEquals(MapEvent.Lite(false, false), MapEvent.parse("""{"type":"lite"}"""))
        assertEquals(MapEvent.Bearing(0f), MapEvent.parse("""{"type":"bearing"}"""))
        assertEquals(MapEvent.Fail("fatal"), MapEvent.parse("""{"type":"fatal"}"""))
        assertEquals(MapEvent.Fail("context"), MapEvent.parse("""{"type":"fatal","reason":"context"}"""))
        assertEquals(MapEvent.Fail("style"), MapEvent.parse("""{"type":"styleError","message":"x"}"""))
    }

    @Test fun oversized_message_is_cut_by_the_bridge_and_then_ignored() {
        // WebMap.Bridge.onEvent : MapEvent.parse(json.take(4_000))
        val big = """{"type":"tilesError","message":"${"x".repeat(10_000)}"}"""
        assertEquals(MapEvent.Ignored, MapEvent.parse(big.take(4_000)))
        val cam = """{"type":"camera","lat":1,"lon":2,"zoom":3,"pad":"${"y".repeat(5_000)}"}"""
        assertEquals("un message trop long est écarté plutôt que lu à moitié", MapEvent.Ignored, MapEvent.parse(cam.take(4_000)))
    }

    @Test fun truncated_surrogate_pair_in_a_long_message_is_safe() {
        val s = """{"type":"select","id":"${"🍝".repeat(3000)}"}"""
        assertNotNull(MapEvent.parse(s.take(4_000)))
    }

    // ---------- MapCommandQueue ----------

    @Test fun init_always_goes_first_even_when_sent_last() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("setPins", JSONArray()); q.send("setSelected", "a"); q.send("setLang", "en"); q.send("flyTo", 1.0, 2.0, 3.0)
        q.send("init", JSONObject().put("dark", true))
        q.open()
        assertEquals("init", names(sent).first())
        assertEquals(5, sent.size)
    }

    @Test fun a_second_init_replaces_the_first() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("init", JSONObject().put("dark", true)); q.send("init", JSONObject().put("dark", false))
        q.open()
        assertEquals(1, sent.size)
        assertTrue(sent[0].contains("\"dark\":false"))
    }

    @Test fun every_state_call_keeps_only_its_latest_value_before_ready() {
        val state = listOf("setPins", "setSelected", "setPadding", "setLook", "setQuality", "setLang", "setTilt", "setUserLocation", "pause", "resume")
        val sent = mutableListOf<String>(); val q = queue(sent)
        state.forEach { fn -> repeat(7) { i -> q.send(fn, i) } }
        assertEquals(state.size, q.size)
        q.open()
        assertEquals(state.size, sent.size)
        sent.forEach { assertTrue(it, it.endsWith("(6);")) }
    }

    @Test fun only_the_last_camera_order_survives_but_a_later_state_call_is_not_lost() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("flyTo", 1.0, 1.0, 5.0); q.send("setPins", JSONArray()); q.send("fitBounds", JSONArray(), false); q.send("resetNorth"); q.send("lookAt", 3.0, 4.0)
        q.open()
        assertEquals(listOf("setPins", "lookAt"), names(sent))
    }

    @Test fun distinct_commands_that_are_not_coalesced_never_overwrite_each_other() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("setPins", JSONArray()); q.send("panTo", 1.0, 1.0); q.send("setRoute", JSONArray()); q.send("panTo", 2.0, 2.0); q.send("setRoute", JSONArray().put(1)); q.send("setPadding", 10f)
        q.open()
        // la dernière valeur de chaque ordre arrive toujours (les doublons plus anciens peuvent être regroupés ou non)
        assertTrue(sent.any { it.contains("panTo(2.0,2.0)") })
        assertTrue(sent.any { it.contains("setRoute([1])") })
        assertTrue(sent.any { it.contains("setPadding(10.0)") })
        assertTrue(sent.indexOfFirst { it.contains("panTo(1.0") }.let { it == -1 || it < sent.indexOfFirst { s -> s.contains("panTo(2.0") } })
    }

    @Test fun the_queue_stays_bounded_whatever_is_sent_before_loaded() {
        val q = queue(mutableListOf())
        repeat(10_000) { q.send("panTo", it.toDouble(), 0.0); q.send("setRoute", JSONArray().put(it)) }
        assertTrue("file de ${q.size}", q.size <= 64)
    }

    @Test fun pan_to_and_set_route_keep_only_their_latest_value_before_loaded() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        repeat(100) { q.send("panTo", it.toDouble(), 0.0); q.send("setRoute", JSONArray().put(it)) }
        assertEquals(2, q.size)
        q.open()
        assertTrue(sent.single { it.contains("panTo") }.contains("panTo(99.0,0.0)"))
        assertTrue(sent.single { it.contains("setRoute") }.contains("setRoute([99])"))
    }

    @Test fun uncoalesced_calls_are_capped_and_init_is_never_dropped() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("init", JSONObject().put("dark", true))
        repeat(1_000) { q.send("trimMemory", it) }
        assertEquals(64, q.size)
        q.open()
        assertEquals("init", names(sent).first())
        assertTrue("le plus récent est gardé", sent.last().contains("trimMemory(999)"))
    }

    // ---------- reprise après plantage du moteur de rendu ----------

    @Test fun replay_after_a_renderer_crash_restores_route_padding_tilt_lang_and_location() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("init", JSONObject()); q.open()
        q.send("setRoute", JSONArray().put(1)); q.send("setRoute", JSONArray().put(2))
        q.send("setPadding", 120f); q.send("setTilt", true); q.send("setLang", "en"); q.send("setUserLocation", 1.0, 2.0, 0)
        q.send("flyTo", 1.0, 2.0, 3.0)
        sent.clear()
        // plantage : page neuve, init, puis ce que l'hôte garde
        q.reset()
        q.send("init", JSONObject()); q.send("setPins", JSONArray())
        q.replayRemembered()
        q.open()
        assertEquals("init", names(sent).first())
        assertTrue(sent.any { it.contains("setRoute([2])") } && sent.none { it.contains("setRoute([1])") })
        assertTrue(sent.any { it.contains("setPadding(120.0)") })
        assertTrue(sent.any { it.contains("setTilt(true)") })
        assertTrue(sent.any { it.contains("setLang(\"en\")") })
        assertTrue(sent.any { it.contains("setUserLocation(1.0,2.0,0)") })
        assertTrue("un ordre de caméra n'est pas rejoué", sent.none { it.contains("flyTo") })
    }

    @Test fun replay_does_nothing_when_nothing_was_set_or_after_close() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.open(); q.replayRemembered()
        assertTrue(sent.isEmpty())
        q.send("setPadding", 10f); sent.clear()
        q.close(); q.replayRemembered()
        assertTrue(sent.isEmpty())
    }

    // ---------- apparence à chaud (toujours satellite) ----------

    @Test fun a_theme_change_alone_sends_nothing_to_the_page() {
        assertTrue(MapLookPolicy.calls(true to "auto", "auto").isEmpty())
        assertTrue(MapLookPolicy.calls(false to "auto", "auto").isEmpty())
        assertTrue(MapLookPolicy.calls(null, "auto").isEmpty())
    }

    @Test fun only_a_quality_change_is_sent_and_never_set_look() {
        assertEquals(listOf("setQuality" to "lite"), MapLookPolicy.calls(true to "auto", "lite"))
        assertEquals(listOf("setQuality" to "full"), MapLookPolicy.calls(true to "lite", "auto"))
    }

    @Test fun once_ready_every_call_goes_straight_through_in_order() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.open()
        q.send("setPins", JSONArray()); q.send("setPins", JSONArray().put(1)); q.send("panTo", 1.0, 2.0); q.send("panTo", 1.0, 2.0)
        assertEquals(listOf("setPins", "setPins", "panTo", "panTo"), names(sent))
        assertEquals(0, q.size)
    }

    @Test fun open_twice_replays_nothing_twice() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("setPins", JSONArray()); q.send("init", JSONObject())
        q.open(); q.open(); q.open()
        assertEquals(2, sent.size)
    }

    @Test fun a_call_made_while_replaying_is_not_lost_nor_duplicated() {
        val sent = mutableListOf<String>()
        lateinit var q: MapCommandQueue
        q = MapCommandQueue { call ->
            sent += call
            if (call.contains("init(")) q.send("setSelected", "re-entrant")   // ex. un événement qui répond à init
        }
        q.send("init", JSONObject()); q.send("setPins", JSONArray())
        q.open()
        assertEquals(3, sent.size)
        assertEquals(1, sent.count { it.contains("re-entrant") })
    }

    @Test fun close_is_final_even_after_reset_or_open() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("setPins", JSONArray())
        q.close()
        assertTrue(q.closed); assertFalse(q.ready); assertEquals(0, q.size)
        q.send("setPins", JSONArray()); q.open(); q.reset(); q.open(); q.send("pause")
        assertTrue(sent.isEmpty())
        assertEquals(0, q.size)
        assertFalse(q.ready)
    }

    @Test fun reset_for_a_new_page_forgets_old_calls_and_waits_for_loaded_again() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("init", JSONObject()); q.open()
        q.send("setPins", JSONArray().put(1))
        q.reset()
        assertFalse(q.ready)
        q.send("setPins", JSONArray().put(2)); q.send("init", JSONObject().put("dark", true))
        assertEquals(1 + 1, sent.size)
        q.open()
        assertEquals(listOf("init", "setPins", "init", "setPins"), names(sent))
        assertTrue(sent.last().contains("[2]"))
    }

    @Test fun a_throwing_page_does_not_leave_the_queue_half_open() {
        // evaluateJavascript ne lève pas, mais le rappel pourrait (WebView détruite) : la file doit rester cohérente
        var calls = 0
        val q = MapCommandQueue { calls++; if (calls == 2) error("webview détruite") }
        q.send("init", JSONObject()); q.send("setPins", JSONArray()); q.send("setLang", "fr")
        runCatching { q.open() }
        assertTrue(q.ready)
        assertEquals("rien n'est rejoué une seconde fois", 0, q.size)
    }

    @Test fun warm_up_then_screen_attach_replays_in_a_sensible_order() {
        // préchauffage : init(warm) + pause avant « loaded » ; à l'affichage : épingles, sélection, reprise
        val sent = mutableListOf<String>(); val q = queue(sent)
        q.send("init", JSONObject().put("warm", true)); q.send("pause")
        q.open()
        q.send("setPins", JSONArray()); q.send("setSelected", null); q.send("resume")
        assertEquals(listOf("init", "pause", "setPins", "setSelected", "resume"), names(sent))
        assertTrue(sent[3].endsWith("setSelected(null);"))
    }

    @Test fun pause_resume_pairs_sent_before_ready_end_on_the_last_one() {
        val sent = mutableListOf<String>(); val q = queue(sent)
        repeat(50) { q.send("pause"); q.send("resume") }
        q.send("pause")
        q.open()
        assertEquals(listOf("resume", "pause"), names(sent))   // la dernière consigne (pause) est rejouée en dernier
    }

    // ---------- jsCall : arguments toujours inertes ----------

    @Test fun hostile_strings_stay_inside_their_string_literal() {
        val hostile = listOf("\");alert(1);//", "\\\"; evil()", "line1\nline2", "  ", "</script><script>x()</script>", "'; drop()", "\u0000", "a\rb", "`${'$'}{x}`")
        hostile.forEach { h ->
            val call = jsCall("setSelected", h)
            assertTrue(call, call.startsWith("window.NutkinMap&&NutkinMap.setSelected(\"") && call.endsWith("\");"))
            assertFalse("saut de ligne brut dans $call", call.contains('\n') || call.contains('\r') || call.contains(' ') || call.contains(' '))
            // la chaîne se relit à l'identique
            val literal = call.removePrefix("window.NutkinMap&&NutkinMap.setSelected(").removeSuffix(");")
            assertEquals(h, JSONArray("[$literal]").getString(0))
        }
    }

    @Test fun numbers_booleans_and_nulls_are_serialised_safely() {
        assertEquals("window.NutkinMap&&NutkinMap.f(null,null,null,null);", jsCall("f", Double.NaN, Double.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, null))
        assertEquals("window.NutkinMap&&NutkinMap.f(1,2.5,true,false);", jsCall("f", 1, 2.5, true, false))
        assertEquals("window.NutkinMap&&NutkinMap.f(9007199254740993);", jsCall("f", 9007199254740993L))
        assertEquals("window.NutkinMap&&NutkinMap.f();", jsCall("f"))
    }

    @Test fun function_names_must_be_plain_identifiers() {
        listOf("a;b", "a b", "a.b", "a(b)", "a-b", "é;", "a\n", "\$x", "_x").forEach {
            assertTrue("« $it » doit être refusé", runCatching { jsCall(it) }.isFailure)
        }
        listOf("setPins", "flyTo", "x1").forEach { assertTrue(jsCall(it).contains("NutkinMap.$it(")) }
    }

    @Test fun empty_function_name_is_rejected() {
        assertTrue(runCatching { jsCall("") }.isFailure)
    }

    @Test fun nested_json_and_odd_objects_are_embedded_or_quoted_never_evaluated() {
        val o = JSONObject().put("a", "x\"y").put("n", JSONArray().put(1).put("</script>"))
        val call = jsCall("init", o)
        assertEquals(o.toString(), call.removePrefix("window.NutkinMap&&NutkinMap.init(").removeSuffix(");"))
        // un objet inattendu (liste Kotlin) devient une chaîne, jamais du code
        val c = jsCall("setPins", listOf(1, 2))
        assertTrue(c, c.contains("(\"[1, 2]\")"))
    }

    // ---------- pinsJson ----------

    @Test fun pins_json_survives_special_text_and_missing_photo() {
        val pins = listOf(
            MapPin("a", 1.0, 2.0, "🍜", "Chez \"Léa\" \\ <b>", "Café\nBar "), MapPin("b", -90.0, 180.0, "👨‍👩‍👧", "", "", photo = null),
            MapPin("c", 0.0, 0.0, "🇯🇵", "日本語", "x", photo = "https://appassets.androidplatform.net/thumbs/12"),
        )
        val a = JSONArray(pinsJson(pins).toString())
        assertEquals(3, a.length())
        assertEquals("Chez \"Léa\" \\ <b>", a.getJSONObject(0).getString("title"))
        assertEquals("", a.getJSONObject(1).getString("photo"))
        assertEquals("https://appassets.androidplatform.net/thumbs/12", a.getJSONObject(2).getString("photo"))
        assertFalse(pinsJson(pins).toString().contains(' '))
        val call = jsCall("setPins", pinsJson(pins))
        assertFalse(call.contains('\n'))
    }

    @Test fun five_hundred_pins_make_a_reasonable_message() {
        val pins = (0 until 500).map { MapPin("key-$it", 41.9 + it * 1e-4, 12.5 + it * 1e-4, "🍝", "Restaurant numéro $it", "Restaurant", photo = "https://appassets.androidplatform.net/thumbs/$it") }
        val call = jsCall("setPins", pinsJson(pins))
        assertTrue("message de ${call.length} caractères", call.length < 200_000)
        assertEquals(500, JSONArray(call.removePrefix("window.NutkinMap&&NutkinMap.setPins(").removeSuffix(");")).length())
    }

    @Test fun pins_json_skips_non_finite_coordinates_instead_of_throwing() {
        val a = pinsJson(listOf(MapPin("ok", 1.0, 2.0, "🍝", "t", "s"), MapPin("nan", Double.NaN, 2.0, "🍝", "t", "s"), MapPin("inf", 1.0, Double.POSITIVE_INFINITY, "🍝", "t", "s")))
        assertEquals(1, a.length())
    }

    // ---------- politique de qualité et caméra ----------

    @Test fun quality_policy_boundaries() {
        assertEquals("auto", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 0, sdk = 34))      // classe mémoire inconnue : pas de « lite » d'office
        assertEquals("lite", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 1, sdk = 34))
        assertEquals("lite", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 192, sdk = 34))
        assertEquals("auto", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 193, sdk = 34))
        assertEquals("auto", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 256, sdk = 29))
        assertEquals("lite", MapQualityPolicy.resolve(lowRam = false, memoryClassMb = 256, sdk = 28))
        assertEquals("lite", MapQualityPolicy.resolve(lowRam = true, memoryClassMb = 0, sdk = 36))
    }

    @Test fun camera_defaults_and_copy() {
        val c = MapCamera(10.0, 20.0, 5.0)
        assertEquals(0.0, c.bearing, 0.0); assertEquals(0.0, c.pitch, 0.0)
        assertEquals(MapCamera(10.0, 20.0, 5.0, 90.0, 30.0), c.copy(bearing = 90.0, pitch = 30.0))
    }

    // ---------- cohérence avec map.js (le pont est fait de chaînes : une faute de frappe ne se voit qu'à l'exécution) ----------

    @Test fun every_function_kotlin_calls_exists_in_the_page_api() {
        val js = File(assets, "map.js").readText()
        val kotlin = sources.listFiles { f -> f.extension == "kt" }!!.joinToString("\n") { it.readText() }
        val called = Regex("""\b(?:queue|q)\.send\(\s*"(\w+)"""").findAll(kotlin).map { it.groupValues[1] }.toSet()
        assertTrue("appels Kotlin trouvés : $called", called.size >= 15)
        called.forEach { fn ->
            assertTrue("NutkinMap.$fn est appelée par Kotlin mais absente de map.js", Regex("""\b$fn\s*:\s*(function|[A-Za-z_$])|NutkinMap\.$fn\s*=""").containsMatchIn(js))
        }
        // et la file connaît bien les noms qu'elle regroupe (une faute de frappe dans CAMERA / STATE passerait inaperçue)
        val queueSrc = File(sources, "MapBridge.kt").readText()
        val grouped = Regex("""setOf\(([^)]*)\)""").findAll(queueSrc).flatMap { m -> Regex(""""(\w+)"""").findAll(m.groupValues[1]).map { it.groupValues[1] } }.toSet()
        grouped.forEach { fn -> assertTrue("« $fn » est regroupé par MapCommandQueue mais absent de map.js", Regex("""\b$fn\s*:\s*(function|[A-Za-z_$])""").containsMatchIn(js)) }
    }

    @Test fun every_event_kotlin_reads_is_still_sent_by_the_page() {
        val js = File(assets, "map.js").readText()
        val sentByPage = Regex("""type:\s*'(\w+)'""").findAll(js).map { it.groupValues[1] }.toSet()
        listOf("loaded", "ready", "idle", "detail", "select", "deselect", "camera", "bearing", "lite", "styleError", "fatal").forEach {
            assertTrue("Kotlin lit l'événement « $it » que map.js n'envoie plus", it in sentByPage)
        }
    }

    @Test fun the_page_announces_loaded_after_defining_its_api() {
        val js = File(assets, "map.js").readText()
        val api = js.indexOf("window.NutkinMap = {")
        val loaded = js.lastIndexOf("send({ type: 'loaded' })")
        assertTrue("« loaded » doit partir une fois NutkinMap défini (Kotlin vide sa file dès qu'il le reçoit)", api > 0 && loaded > api)
    }
}
