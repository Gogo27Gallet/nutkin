package app.nutkin.core.ai

import org.json.JSONObject

/**
 * Jev (TypeSafe AI) est un modèle de décision : on lui pose des questions typées sur un texte, il répond par des
 * probabilités calibrées. Même construction que la fonction serveur (supabase/functions/classify), côté appli.
 */
object JevDecisions {
    const val DEFAULT_MODEL = "typesafe/jev-1.14"
    const val ENDPOINT = "https://openrouter.ai/api/alpha/decisions"
    private const val NONE = "none"

    class Built(val body: JSONObject, val keyToRef: Map<String, String>, val places: List<String>)

    fun build(req: AiRequest, model: String = DEFAULT_MODEL): Built {
        val cats = req.categories.take(AiCodec.MAX_CATEGORIES)
        val keyToRef = LinkedHashMap<String, String>()
        val criteria = JSONObject()
        cats.forEachIndexed { i, c ->
            val k = "p$i"
            keyToRef[k] = c.ref
            // description et conditions de la personne comprises (« Y vont : … N'y vont jamais : … »)
            criteria.put(k, c.name.take(60) + if (c.hint.isNotBlank()) " : " + c.hint.take(400) else "")
        }
        criteria.put(NONE, "Aucune des playlists ci-dessus ne convient vraiment.")

        val questions = JSONObject().put(
            "playlist",
            JSONObject().put("type", "choice").put(
                "instructions",
                "Cette sauvegarde (vidéo, publication ou page web : légende, hashtags, titre, description) doit être rangée dans quelle playlist ? " +
                    "Comprends toutes les langues et appuie-toi sur le sens et le contexte, pas sur des mots isolés. " +
                    "Les playlists créées par la personne (ex. « Films d'action ») comptent autant que les autres : un film d'action connu va dans la playlist qui lui correspond.",
            ).put("criteria", criteria),
        )
        val places = req.placeCandidates.take(AiCodec.MAX_PLACES).map { it.take(80) }
        places.forEachIndexed { i, name ->
            questions.put(
                "place$i",
                JSONObject().put("type", "noul").put(
                    "instructions",
                    "Le texte cite-t-il « $name » comme un lieu précis et réel (restaurant, café, bar, boutique, monument, plage, ville, pays…), " +
                        "et non comme un ingrédient, un produit, une personne, une marque ou un mot courant ?",
                ),
            )
        }
        val state = "URL : ${req.url ?: "(aucune)"}\n\n${req.text.take(AiCodec.MAX_TEXT)}" +
            (req.pageText?.let { "\n\nExtrait de la page :\n${it.take(AiCodec.MAX_PAGE)}" } ?: "")
        return Built(JSONObject().put("model", model).put("state", state).put("questions", questions), keyToRef, places)
    }

    fun parse(response: String, built: Built): AiResult? {
        val answers = runCatching { JSONObject(response).optJSONObject("answers") }.getOrNull() ?: return null
        val probs = answers.optJSONObject("playlist")?.optJSONObject("probabilities")
        val scores = HashMap<String, Float>()
        if (probs != null) built.keyToRef.forEach { (k, ref) -> probs.optDouble(k).takeIf { !it.isNaN() }?.let { scores[ref] = it.toFloat().coerceIn(0f, 1f) } }
        val placeScores = HashMap<String, Float>()
        built.places.forEachIndexed { i, name ->
            answers.optJSONObject("place$i")?.optDouble("noul")?.takeIf { !it.isNaN() }?.let { placeScores[name] = it.toFloat().coerceIn(0f, 1f) }
        }
        if (scores.isEmpty() && placeScores.isEmpty()) return null
        return AiResult(scores = scores, placeScores = placeScores)
    }
}
