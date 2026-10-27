package app.nutkin.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * « Ajout automatique » d'une playlist : si elle reçoit d'elle-même les nouvelles trouvailles, une description, et
 * des conditions à inclure / exclure (« des idées de posters », « exclure : cadres vides »).
 * L'IA les lit pour choisir ; sans IA, [includeHit] et [excludes] font un tri par mots. Rangé en JSON compact
 * (colonne `rules` de la playlist, et du serveur), vide = réglages par défaut.
 */
data class PlaylistRules(
    val autoAdd: Boolean = true,
    val description: String = "",
    val include: List<String> = emptyList(),
    val exclude: List<String> = emptyList(),
) {
    val isDefault: Boolean get() = this == PlaylistRules()

    fun encode(): String = if (isDefault) "" else JSONObject()
        .put("auto", autoAdd)
        .put("desc", description.trim())
        .put("in", JSONArray(include.map { it.trim() }.filter { it.isNotEmpty() }))
        .put("out", JSONArray(exclude.map { it.trim() }.filter { it.isNotEmpty() }))
        .toString()

    /** Ce que l'IA lit à côté du nom de la playlist : description, puis ce qui y va et ce qui n'y va pas. */
    fun aiHint(base: String): String = buildList {
        description.trim().ifEmpty { base.trim() }.takeIf { it.isNotEmpty() }?.let(::add)
        include.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { add("Y vont : " + it.joinToString(" ; ")) }
        exclude.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { add("N'y vont jamais : " + it.joinToString(" ; ")) }
    }.joinToString(". ")

    /** Le texte tombe sous une condition « à exclure ». */
    fun excludes(text: String): Boolean {
        val folded = " " + TextFold.fold(text.replace('#', ' ')) + " "
        return exclude.any { matches(it, folded) }
    }

    /** La condition « à inclure » que le texte remplit (affichée comme raison), ou null. */
    fun includeHit(text: String): String? {
        if (!autoAdd) return null
        val folded = " " + TextFold.fold(text.replace('#', ' ')) + " "
        return include.firstOrNull { matches(it, folded) }?.trim()
    }

    companion object {
        fun decode(raw: String?): PlaylistRules {
            if (raw.isNullOrBlank()) return PlaylistRules()
            return runCatching {
                val j = JSONObject(raw)
                fun list(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
                PlaylistRules(j.optBoolean("auto", true), j.optString("desc"), list("in"), list("out"))
            }.getOrDefault(PlaylistRules())
        }

        /** Mots de liaison d'une condition (« des idées de », « concerne la ») : seuls les mots qui portent le sens comptent. */
        private val filler = setOf(
            "de", "des", "du", "la", "le", "les", "un", "une", "et", "ou", "a", "au", "aux", "en", "sur", "avec", "pour", "par",
            "qui", "que", "dans", "idee", "idees", "concerne", "parle", "parlent", "video", "videos", "contenu", "contenus",
            "truc", "trucs", "chose", "choses", "tout", "tous", "ce", "ca", "cela", "of", "the", "and", "or", "about", "with",
            "ideas", "idea", "content", "anything", "stuff", "pas", "ne", "sans", "non", "no", "not",
        )

        /** Tous les mots porteurs de la condition sont dans le texte (début de mot : « poster » trouve « posters »). */
        internal fun matches(condition: String, foldedText: String): Boolean {
            val words = TextFold.fold(condition).split(' ').filter { it.length >= 3 && it !in filler }
            if (words.isEmpty()) return false
            return words.all { w ->
                val stem = if (w.length > 6) w.take(6) else w.trimEnd('s', 'x')
                Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(stem)).containsMatchIn(foldedText)
            }
        }
    }
}
