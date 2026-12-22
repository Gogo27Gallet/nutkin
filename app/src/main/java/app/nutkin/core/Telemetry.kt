package app.nutkin.core

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters
import org.json.JSONArray
import org.json.JSONObject

/** Une mesure d'usage, sans aucun contenu (ni lien, ni titre, ni nom, ni lieu). Mêmes noms que sur iPhone. */
data class TelemetryEvent(val name: String, val props: Map<String, Any>, val at: Long)

object Telemetry {
    const val MAX_QUEUE = 500

    /** Corps de l'envoi par lot à PostHog : identifiant aléatoire, aucun profil de personne. */
    fun body(key: String, id: String, events: List<TelemetryEvent>, common: Map<String, Any>): String {
        val batch = JSONArray()
        events.forEach { e ->
            val p = JSONObject()
            common.forEach { (k, v) -> p.put(k, v) }
            e.props.forEach { (k, v) -> p.put(k, if (v is Collection<*>) JSONArray(v) else v) }
            p.put("distinct_id", id)
            p.put("\$process_person_profile", false)
            batch.put(JSONObject().put("event", e.name).put("properties", p).put("timestamp", java.time.Instant.ofEpochMilli(e.at).toString()))
        }
        return JSONObject().put("api_key", key).put("batch", batch).toString()
    }

    /** Code d'affiliation : lettres et chiffres, en majuscules, 3 à 20 caractères ; null s'il n'en est pas un. */
    fun refCode(raw: String): String? = raw.trim().uppercase().replace(" ", "").takeIf { Regex("[A-Z0-9_-]{3,20}").matches(it) }

    /** « utm_source=lea&utm_medium=x » (Play Install Referrer) → LEA ; le « organic » de Google Play ne compte pas. */
    fun refFromReferrer(referrer: String): String? {
        val values = referrer.split('&').mapNotNull { it.split('=', limit = 2).takeIf { p -> p.size == 2 } }.associate { it[0] to it[1] }
        val raw = values["ref"] ?: values["utm_source"] ?: return null
        if (raw == "google-play" || raw == "(not%20set)" || raw == "(not set)") return null
        return refCode(raw)
    }
}

/** Idées du week-end : quoi proposer, et quand. */
object Nudges {
    /** Prochain créneau strictement après [now] : le jour [day] à [hour] h [minute]. */
    fun next(now: LocalDateTime, day: DayOfWeek, hour: Int, minute: Int = 0): LocalDateTime {
        val at = now.with(TemporalAdjusters.nextOrSame(day)).withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        return if (at.isAfter(now)) at else at.plusWeeks(1)
    }

    fun tables(count: Int): Pair<String, String> =
        tr("Ce week-end, on sort ? 🍷", "Going out this weekend? 🍷") to
            if (count == 1) tr("Une adresse gardée t'attend.", "A saved spot is waiting for you.")
            else tr("${minOf(count, 3)} adresses à tester parmi les tiennes.", "${minOf(count, 3)} places to try from your list.")

    fun screen(title: String): Pair<String, String> =
        tr("Soirée film ? 🎬", "Movie night? 🎬") to
            if (title.isBlank()) tr("Tu as gardé de quoi voir ce soir.", "You saved something to watch tonight.")
            else tr("« ${title.take(60)} » t'attend.", "“${title.take(60)}” is waiting for you.")
}
