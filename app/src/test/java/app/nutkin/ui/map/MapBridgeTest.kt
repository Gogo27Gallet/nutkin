package app.nutkin.ui.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logique du pont Kotlin ↔ carte : file d'attente avant « loaded », lecture des événements, qualité de départ. */
class MapBridgeTest {

    @Test fun calls_wait_until_page_loaded_then_init_runs_first() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.send("setPins", org.json.JSONArray())
        q.send("flyTo", 1.0, 2.0, 3.0)
        q.send("init", org.json.JSONObject().put("dark", true))
        assertTrue(sent.isEmpty())
        q.open()
        assertEquals(3, sent.size)
        assertTrue(sent[0].startsWith("window.NutkinMap&&NutkinMap.init("))
        q.send("resetNorth")
        assertEquals(4, sent.size) // une fois prête, plus d'attente
    }

    @Test fun state_calls_collapse_and_only_last_camera_order_is_kept() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        repeat(5) { q.send("setPins", org.json.JSONArray().put(it)) }
        q.send("setSelected", "a"); q.send("setSelected", "b")
        q.send("flyTo", 1.0, 1.0, 5.0); q.send("fitBounds", org.json.JSONArray(), true); q.send("lookAt", 2.0, 2.0)
        assertEquals(3, q.size)
        q.open()
        assertTrue(sent.any { it.contains("setPins([4])") })
        assertTrue(sent.any { it.contains("setSelected(\"b\")") })
        assertTrue(sent.single { it.contains("lookAt") || it.contains("flyTo") || it.contains("fitBounds") }.contains("lookAt"))
    }

    @Test fun nothing_is_sent_after_close() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.open(); q.close()
        q.send("flyTo", 1.0, 1.0, 1.0)
        q.open()
        assertTrue(sent.isEmpty())
    }

    @Test fun events_are_parsed_defensively() {
        assertEquals(MapEvent.Select("p1"), MapEvent.parse("""{"type":"select","id":"p1"}"""))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"select","id":""}"""))
        assertEquals(MapEvent.Ignored, MapEvent.parse("not json"))
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"camera","lat":"x"}"""))
        assertEquals(MapEvent.Camera(MapCamera(1.0, 2.0, 3.0, 4.0, 5.0)), MapEvent.parse("""{"type":"camera","lat":1,"lon":2,"zoom":3,"bearing":4,"pitch":5}"""))
        assertEquals(MapEvent.Lite(on = true, auto = true), MapEvent.parse("""{"type":"lite","on":true,"auto":true}"""))
        assertEquals(MapEvent.Fail("webgl"), MapEvent.parse("""{"type":"fatal","reason":"webgl"}"""))
        assertEquals(MapEvent.Fail("style"), MapEvent.parse("""{"type":"styleError"}"""))
    }

    @Test fun quality_policy() {
        assertEquals("lite", MapQualityPolicy.resolve(MapQuality.Auto, lowRam = true, memoryClassMb = 512, sdk = 34))
        assertEquals("lite", MapQualityPolicy.resolve(MapQuality.Auto, lowRam = false, memoryClassMb = 192, sdk = 34))
        assertEquals("lite", MapQualityPolicy.resolve(MapQuality.Auto, lowRam = false, memoryClassMb = 512, sdk = 28))
        assertEquals("auto", MapQualityPolicy.resolve(MapQuality.Auto, lowRam = false, memoryClassMb = 512, sdk = 34))
        assertEquals("full", MapQualityPolicy.resolve(MapQuality.Full, lowRam = true, memoryClassMb = 64, sdk = 26))
        assertEquals("lite", MapQualityPolicy.resolve(MapQuality.Lite, lowRam = false, memoryClassMb = 512, sdk = 34))
    }

    @Test fun js_arguments_are_json_escaped() {
        val call = jsCall("setSelected", "x\");alert(1);//")
        assertFalse(call.contains("x\");"))
        assertEquals("window.NutkinMap&&NutkinMap.flyTo(null,1.0,null);", jsCall("flyTo", Double.NaN, 1.0, null))
    }

    @Test fun pins_set_before_load_are_replayed_after_init_in_order() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.send("setPins", org.json.JSONArray().put(1))
        q.send("setSelected", "a")
        q.send("setPadding", 120f)
        q.send("init", org.json.JSONObject())
        q.open()
        assertEquals(4, sent.size)
        assertTrue(sent[0].contains("init("))
        assertTrue(sent.drop(1).any { it.contains("setPins") } && sent.any { it.contains("setPadding(120.0)") })
    }

    @Test fun reset_waits_for_a_new_load_and_forgets_old_calls() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.open()
        q.send("setPins", org.json.JSONArray())
        assertEquals(1, sent.size)
        q.reset()
        q.send("setPins", org.json.JSONArray().put(2))
        assertEquals(1, sent.size)
        assertEquals(1, q.size)
        q.open()
        assertEquals(2, sent.size)
    }

    @Test fun pause_then_resume_while_loading_keep_their_order() {
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.send("pause"); q.send("resume")
        q.open()
        assertTrue(sent.indexOfFirst { it.contains("pause") } < sent.indexOfFirst { it.contains("resume") })
    }

    @Test fun malformed_function_names_are_rejected() {
        val r = runCatching { jsCall("a;b", 1) }
        assertTrue(r.isFailure)
    }

    @Test fun pins_json_carries_every_field() {
        val a = pinsJson(listOf(MapPin("k", 1.5, 2.5, "🍜", "Ichiran", "Restaurant")))
        val o = a.getJSONObject(0)
        assertEquals("k", o.getString("id")); assertEquals(2.5, o.getDouble("lon"), 0.0); assertEquals("🍜", o.getString("emoji"))
    }

    @Test fun other_events_are_ignored_or_typed() {
        assertEquals(MapEvent.Ignored, MapEvent.parse("""{"type":"contextLost","count":1}"""))
        assertEquals(MapEvent.Deselect, MapEvent.parse("""{"type":"deselect"}"""))
        assertEquals(MapEvent.Loaded, MapEvent.parse("""{"type":"loaded"}"""))
        assertEquals(MapEvent.Bearing(12f), MapEvent.parse("""{"type":"bearing","bearing":12}"""))
    }

    @Test fun idle_event_is_typed_and_look_is_relief_by_default() {
        assertEquals(MapEvent.Idle, MapEvent.parse("""{"type":"idle","ms":812}"""))
        assertEquals(MapLook.Relief, MapLook.Default)
        assertEquals(MapLook.Relief, MapLook.fromName(null))
        assertEquals(MapLook.Relief, MapLook.fromName("n'importe quoi"))
        assertEquals(MapLook.Satellite, MapLook.fromName("Satellite"))
    }

    @Test fun detail_event_is_typed_and_quality_never_leaves_the_globe() {
        assertEquals(MapEvent.Detail, MapEvent.parse("""{"type":"detail"}"""))
        // la qualité ne choisit que les extras (relief, halo, étiquettes) : aucune valeur ne désigne une carte plate
        MapQuality.entries.forEach { q ->
            listOf(true, false).forEach { low -> listOf(24, 29, 34).forEach { sdk ->
                assertTrue(MapQualityPolicy.resolve(q, low, 256, sdk) in setOf("auto", "lite", "full"))
            } }
        }
        // le style Satellite et Plan restent des fonds du même globe : seul « Relief » devient « Plan » en légère
        assertEquals(MapLook.Satellite, MapLook.Satellite.effective("lite"))
    }

    @Test fun relief_silently_becomes_plan_in_lite_only() {
        assertEquals(MapLook.Plan, MapLook.Relief.effective("lite"))
        assertEquals(MapLook.Relief, MapLook.Relief.effective("full"))
        assertEquals(MapLook.Relief, MapLook.Relief.effective("auto"))
        assertEquals(MapLook.Plan, MapLook.Plan.effective("lite"))
        assertEquals(MapLook.Satellite, MapLook.Satellite.effective("lite"))
    }

    @Test fun warm_up_init_then_pins_then_show_replays_in_order() {
        // préchauffage : init (warm) avant l'affichage ; l'écran n'envoie ensuite que les épingles et « resume »
        val sent = mutableListOf<String>()
        val q = MapCommandQueue { sent += it }
        q.send("init", org.json.JSONObject().put("warm", true))
        q.send("pause")
        q.open()
        q.send("setPins", org.json.JSONArray().put(org.json.JSONObject().put("id", "p1")))
        q.send("resume")
        assertTrue(sent[0].contains("\"warm\":true"))
        assertEquals(listOf("init", "pause", "setPins", "resume"), sent.map { Regex("NutkinMap\\.(\\w+)").find(it)!!.groupValues[1] })
    }
}
