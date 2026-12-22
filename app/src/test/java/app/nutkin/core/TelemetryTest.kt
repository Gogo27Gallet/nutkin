package app.nutkin.core

import java.time.DayOfWeek
import java.time.LocalDateTime
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class TelemetryTest {
    @Test fun body_is_anonymous_and_carries_common_props() {
        val json = JSONObject(Telemetry.body("phc_x", "abc", listOf(TelemetryEvent("onboarding_done", mapOf("goals" to listOf("cuisine")), 0L)), mapOf("platform" to "android")))
        assertEquals("phc_x", json.getString("api_key"))
        val e = json.getJSONArray("batch").getJSONObject(0)
        assertEquals("onboarding_done", e.getString("event"))
        assertEquals("1970-01-01T00:00:00Z", e.getString("timestamp"))
        val p = e.getJSONObject("properties")
        assertEquals("abc", p.getString("distinct_id"))
        assertEquals("android", p.getString("platform"))
        assertEquals("cuisine", p.getJSONArray("goals").getString(0))
        assertFalse(p.getBoolean("\$process_person_profile"))
    }

    @Test fun affiliate_codes() {
        assertEquals("LEA10", Telemetry.refCode(" lea 10 "))
        assertNull(Telemetry.refCode("a"))
        assertNull(Telemetry.refCode("<script>"))
        assertEquals("LEA", Telemetry.refFromReferrer("utm_source=lea&utm_medium=x"))
        assertNull(Telemetry.refFromReferrer("utm_source=google-play&utm_medium=organic"))
    }

    @Test fun next_slot_is_strictly_later() {
        val friday18 = LocalDateTime.of(2026, 12, 25, 18, 0)
        assertEquals(friday18, Nudges.next(LocalDateTime.of(2026, 12, 22, 9, 0), DayOfWeek.FRIDAY, 18))
        assertEquals(friday18.plusWeeks(1), Nudges.next(friday18, DayOfWeek.FRIDAY, 18))
    }
}
