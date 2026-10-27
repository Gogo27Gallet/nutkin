package app.nutkin.core.ai

import app.nutkin.core.tr
import org.json.JSONArray
import org.json.JSONObject

/**
 * Tri assisté par un modèle de langage (optionnel, désactivé par défaut). On lui donne le texte de la trouvaille
 * et la liste des playlists de la personne ; il répond avec une probabilité par playlist, plus les lieux cités.
 * L'app ne parle jamais directement à un fournisseur : elle passe par une fonction serveur (clé protégée, quotas).
 */
data class AiCategory(
    /** "c:12" = playlist existante (id local) ; "v:gaming" = playlist qui sera créée si elle gagne. */
    val ref: String,
    val name: String,
    val hint: String = "",
)

data class AiRequest(
    val text: String,
    val url: String? = null,
    /** Description ou extrait de la page web (jamais plus de quelques milliers de caractères). */
    val pageText: String? = null,
    val categories: List<AiCategory>,
    val lang: String = "fr",
    /** Lieux déjà repérés par les règles locales : le modèle dit, pour chacun, la probabilité que ce soit un vrai lieu cité. */
    val placeCandidates: List<String> = emptyList(),
)

data class AiPlace(val name: String, val city: String = "", val country: String = "", val venue: Boolean = true)

data class AiResult(
    /** ref → probabilité (0..1) que la trouvaille appartienne à cette playlist. */
    val scores: Map<String, Float>,
    val places: List<AiPlace> = emptyList(),
    val summary: String = "",
    val tags: List<String> = emptyList(),
    /** nom du lieu candidat → probabilité que le texte le cite vraiment comme un lieu précis. */
    val placeScores: Map<String, Float> = emptyMap(),
) {
    val best: Pair<String, Float>? get() = scores.maxByOrNull { it.value }?.toPair()
}

/** Quota atteint (HTTP 429) : on le dit à la personne au lieu d'échouer en silence. */
class AiQuotaException(message: String = tr("Quota d'analyses atteint pour aujourd'hui", "Daily analysis limit reached")) : Exception(message)

interface AiClassifier {
    suspend fun analyze(req: AiRequest): AiResult?
}

object AiCodec {
    const val MAX_TEXT = 4_000
    const val MAX_PAGE = 3_000
    const val MAX_CATEGORIES = 60
    const val MAX_PLACES = 12

    fun requestJson(req: AiRequest): JSONObject = JSONObject()
        .put("text", req.text.take(MAX_TEXT))
        .put("url", req.url ?: JSONObject.NULL)
        .put("pageText", req.pageText?.take(MAX_PAGE) ?: JSONObject.NULL)
        .put("lang", req.lang)
        .put("placeCandidates", JSONArray(req.placeCandidates.take(MAX_PLACES).map { it.take(80) }))
        .put(
            "categories",
            JSONArray(req.categories.take(MAX_CATEGORIES).map {
                JSONObject().put("ref", it.ref).put("name", it.name).put("hint", it.hint)
            }),
        )

    /** Tolérant : le modèle peut entourer le JSON de texte ou de ```; les probabilités hors [0,1] sont rognées. */
    fun parse(raw: String): AiResult? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        val scores = HashMap<String, Float>()
        when (val s = o.opt("scores")) {
            is JSONObject -> s.keys().forEach { k -> s.optDouble(k).takeIf { !it.isNaN() }?.let { scores[k] = it.toFloat().coerceIn(0f, 1f) } }
            is JSONArray -> for (i in 0 until s.length()) {
                val e = s.optJSONObject(i) ?: continue
                val ref = e.optString("ref").ifBlank { e.optString("id") }
                val p = e.optDouble("p", e.optDouble("score", Double.NaN))
                if (ref.isNotBlank() && !p.isNaN()) scores[ref] = p.toFloat().coerceIn(0f, 1f)
            }
        }
        val places = o.optJSONArray("places")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val p = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = p.optString("name").trim().takeIf { it.length >= 2 } ?: return@mapNotNull null
                AiPlace(name, p.optString("city").trim(), p.optString("country").trim(), venue = p.optString("kind", "venue") != "area")
            }.take(12)
        }.orEmpty()
        val tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.optString(it).trim().trimStart('#') }.filter { it.isNotEmpty() }.take(12) }.orEmpty()
        val placeScores = HashMap<String, Float>()
        o.optJSONObject("placeScores")?.let { ps -> ps.keys().forEach { k -> ps.optDouble(k).takeIf { !it.isNaN() }?.let { placeScores[k] = it.toFloat().coerceIn(0f, 1f) } } }
        if (scores.isEmpty() && places.isEmpty() && placeScores.isEmpty()) return null
        return AiResult(scores, places, o.optString("summary").trim().take(300), tags, placeScores)
    }
}

/** Décision : quand l'IA l'emporte sur les règles locales. */
object AiChooser {
    const val MIN_P = 0.55f
    /** Marge exigée pour contredire un tri local déjà trouvé. */
    const val OVERRIDE_P = 0.65f

    /** @param localRef référence de la playlist choisie par les règles locales (ou null). */
    fun choose(result: AiResult, allowed: Set<String>, localRef: String?): Pair<String, Float>? {
        val ranked = result.scores.filterKeys { it in allowed }.entries.sortedByDescending { it.value }
        val top = ranked.firstOrNull() ?: return null
        if (top.value < MIN_P) return null
        if (localRef != null && top.key != localRef && top.value < OVERRIDE_P) return null
        // deux playlists quasi à égalité : l'IA n'est pas sûre, on garde les règles
        val second = ranked.getOrNull(1)?.value ?: 0f
        if (top.value - second < 0.1f && top.key != localRef) return null
        return top.key to top.value
    }

    /** Sous ce seuil, un lieu repéré par les règles est décoché d'office (la personne peut le recocher). */
    const val PLACE_MIN_P = 0.35f

    fun reason(p: Float) = app.nutkin.core.tr("l'IA · ${(p * 100).toInt()} %", "AI · ${(p * 100).toInt()}%")
}
