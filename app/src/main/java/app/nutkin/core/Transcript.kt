package app.nutkin.core

import org.json.JSONObject

/** Une phrase de la vidéo : dite à telle seconde, ou affichée à l'écran (seconds = -1). */
data class TimedLine(val seconds: Int, val text: String)

/**
 * Ce qui est dit (sous-titres) et écrit à l'écran dans une vidéo. Stocké en texte : une ligne par phrase,
 * « secondes⇥texte », les textes à l'écran avec -1. Même format sur iPhone.
 */
object Transcript {
    const val MAX_CHARS = 8_000

    fun encode(lines: List<TimedLine>): String {
        val out = StringBuilder()
        for (l in lines) {
            val t = l.text.replace('\t', ' ').replace('\n', ' ').trim()
            if (t.isEmpty()) continue
            if (out.length + t.length > MAX_CHARS) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(l.seconds).append('\t').append(t)
        }
        return out.toString()
    }

    fun parse(stored: String): List<TimedLine> = stored.split('\n').mapNotNull { row ->
        val tab = row.indexOf('\t')
        if (tab < 0) return@mapNotNull null
        TimedLine(row.substring(0, tab).toIntOrNull() ?: return@mapNotNull null, row.substring(tab + 1))
    }

    /** Le texte seul, pour la recherche et le classement. */
    fun plain(stored: String): String = parse(stored).joinToString(" ") { it.text }

    /** Sous-titres TikTok : WebVTT, ou JSON {"utterances":[…]} pour ceux ajoutés par le créateur. */
    fun fromSubtitles(body: String): List<TimedLine> =
        // les sous-titres du créateur sont déjà découpés en phrases ; la reconnaissance vocale en petits bouts
        if (body.trimStart().startsWith("{")) utterances(body) else merge(vtt(body))

    private fun utterances(body: String): List<TimedLine> {
        val arr = runCatching { JSONObject(body).optJSONArray("utterances") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val text = o.optString("text").trim()
            if (text.isEmpty()) null else TimedLine((o.optLong("start_time") / 1000).toInt(), text)
        }
    }

    private val cueTime = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,]\d+\s*-->""")

    private fun vtt(body: String): List<TimedLine> {
        val out = ArrayList<TimedLine>()
        var at = -1
        val text = StringBuilder()
        fun flush() {
            if (at >= 0 && text.isNotBlank()) out += TimedLine(at, text.toString().trim())
            text.clear()
            at = -1
        }
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            val m = cueTime.find(line)
            when {
                m != null -> {
                    flush()
                    at = (m.groupValues[1].toIntOrNull() ?: 0) * 3600 + m.groupValues[2].toInt() * 60 + m.groupValues[3].toInt()
                }
                line.isEmpty() -> flush()
                at >= 0 -> text.append(line.replace(Regex("<[^>]+>"), "")).append(' ')
            }
        }
        flush()
        return out
    }

    /** Les sous-titres arrivent en petits bouts : on recolle les phrases, en gardant l'heure de leur début. */
    fun merge(lines: List<TimedLine>): List<TimedLine> {
        val out = ArrayList<TimedLine>()
        var start = 0
        val text = StringBuilder()
        for (l in lines) {
            if (text.isNotEmpty() && (l.seconds - start > 7 || text.length > 120)) {
                out += TimedLine(start, text.toString()); text.clear()
            }
            if (text.isEmpty()) start = l.seconds else text.append(' ')
            text.append(l.text.trim())
            if (l.text.trimEnd().lastOrNull() in setOf('.', '!', '?', '。')) {
                out += TimedLine(start, text.toString()); text.clear()
            }
        }
        if (text.isNotEmpty()) out += TimedLine(start, text.toString())
        return out
    }

    /** À quelle seconde ce nom est dit (orthographe approchée : les sous-titres écorchent les noms). */
    fun timeOf(name: String, lines: List<TimedLine>): Int? {
        val spoken = lines.filter { it.seconds >= 0 }
        if (spoken.isEmpty()) return null
        val words = TextFold.fold(name).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        // le nom entier d'abord, puis sans le dernier mot (« Marave Gelateria » dit « Marave »)
        // puis son mot le plus parlant (« La leggenda di Avalon » dit « all'Avalon »)
        val telling = words.filter { it.length >= 5 }.maxByOrNull { it.length }
        val candidates = ((words.size downTo 1).map { words.take(it).joinToString("") } + listOfNotNull(telling)).filter { it.length >= 4 }
        for (target in candidates) {
            val slack = if (target.length >= 8) 2 else if (target.length >= 6) 1 else 0
            spoken.forEachIndexed { i, line ->
                // un nom peut être coupé entre deux phrases : on lit la suivante avec
                val here = TextFold.fold(line.text + " " + (spoken.getOrNull(i + 1)?.text ?: "")).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
                val ownWords = TextFold.fold(line.text).split(Regex("[^\\p{L}\\p{N}]+")).count { it.isNotEmpty() }
                for (from in 0 until ownWords) {
                    var joined = ""
                    for (to in from until minOf(here.size, from + words.size + 2)) {
                        joined += here[to]
                        if (kotlin.math.abs(joined.length - target.length) <= slack && FuzzySearch.distance(joined, target, slack) <= slack) return line.seconds
                        if (joined.length > target.length + slack) break
                    }
                }
            }
        }
        return null
    }

    fun clock(seconds: Int): String = "%d:%02d".format(seconds / 60, seconds % 60)
}
