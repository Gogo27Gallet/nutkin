package app.nutkin.data.sync

/** Une playlist telle que le serveur la connaît. Les dates sont en millisecondes. */
data class RemoteCollection(
    val uid: String,
    val name: String,
    val emoji: String,
    val slug: String,
    val position: Int,
    val createdAt: Long,
    val updatedAt: Long,
    /** Posé par le serveur à chaque écriture : sert de curseur de lecture, sans souci d'horloge entre appareils. */
    val syncedAt: Long = 0,
    val deletedAt: Long? = null,
    /** Ajout automatique et conditions (JSON de [app.nutkin.core.PlaylistRules]) ; vide = par défaut. */
    val rules: String = "",
)

/** Une sauvegarde telle que le serveur la connaît. Elle référence sa playlist par uid, jamais par id local. */
data class RemoteSave(
    val uid: String,
    val url: String,
    val platform: String,
    val title: String,
    val caption: String,
    val author: String,
    val thumbnailUrl: String?,
    val note: String,
    val collectionUid: String?,
    val placeName: String,
    val placeAddress: String,
    val lat: Double?,
    val lon: Double?,
    val metaStatus: String,
    val createdAt: Long,
    val updatedAt: Long,
    val syncedAt: Long = 0,
    val deletedAt: Long? = null,
    val favorite: Boolean = false,
    val done: Boolean = false,
    /** Tous les lieux de la vidéo (colonne `places jsonb`) ; vide pour un client ancien (seul placeName compte). */
    val places: List<RemotePlace> = emptyList(),
    val music: String = "",
    val transcript: String = "",
    /** Uid des playlists « en plus », séparés par des virgules. */
    val also: String = "",
)

/** Un lieu d'une sauvegarde, tel qu'il voyage dans la colonne JSON `places` de `saves`. */
data class RemotePlace(
    val uid: String,
    val name: String,
    val address: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    val category: String = "OTHER",
    val emoji: String = "📍",
    val kind: String = "VENUE",
    val context: String = "",
    val osmId: String? = null,
    val website: String = "",
    val phone: String = "",
    val openingHours: String = "",
    val cuisine: String = "",
    val photoUrl: String? = null,
    val note: String = "",
    val position: Int = 0,
    val confidence: Float = 1f,
    val source: String = "USER",
    val enrichStatus: String = "DONE",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("uid", uid).put("name", name).put("address", address)
        .put("lat", lat ?: org.json.JSONObject.NULL).put("lon", lon ?: org.json.JSONObject.NULL)
        .put("category", category).put("emoji", emoji).put("kind", kind).put("context", context)
        .put("osm_id", osmId ?: org.json.JSONObject.NULL).put("website", website).put("phone", phone)
        .put("opening_hours", openingHours).put("cuisine", cuisine).put("photo_url", photoUrl ?: org.json.JSONObject.NULL)
        .put("note", note).put("position", position).put("confidence", confidence.toDouble()).put("source", source)
        .put("enrich_status", enrichStatus).put("created_at", createdAt).put("updated_at", updatedAt)

    companion object {
        private fun org.json.JSONObject.str(k: String) = if (!has(k) || isNull(k)) null else optString(k)
        private fun org.json.JSONObject.dbl(k: String) = if (!has(k) || isNull(k)) null else optDouble(k).takeUnless { it.isNaN() }

        fun fromJson(j: org.json.JSONObject): RemotePlace? {
            val name = j.optString("name").takeIf { it.isNotBlank() } ?: return null
            return RemotePlace(
                uid = j.optString("uid").ifBlank { java.util.UUID.randomUUID().toString() }, name = name,
                address = j.optString("address"), lat = j.dbl("lat"), lon = j.dbl("lon"),
                category = j.optString("category", "OTHER"), emoji = j.optString("emoji", "📍"), kind = j.optString("kind", "VENUE"),
                context = j.optString("context"), osmId = j.str("osm_id"), website = j.optString("website"), phone = j.optString("phone"),
                openingHours = j.optString("opening_hours"), cuisine = j.optString("cuisine"), photoUrl = j.str("photo_url"),
                note = j.optString("note"), position = j.optInt("position"), confidence = j.optDouble("confidence", 1.0).toFloat(),
                source = j.optString("source", "USER"), enrichStatus = j.optString("enrich_status", "DONE"),
                createdAt = j.optLong("created_at"), updatedAt = j.optLong("updated_at"),
            )
        }

        fun listToJson(list: List<RemotePlace>) = org.json.JSONArray(list.map { it.toJson() })

        /** Accepte un tableau JSON, sa forme texte, ou rien. */
        fun listFrom(v: Any?): List<RemotePlace> {
            val arr = when (v) {
                is org.json.JSONArray -> v
                is String -> runCatching { org.json.JSONArray(v) }.getOrNull()
                else -> null
            } ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::fromJson) }
        }
    }
}

/**
 * Le serveur, vu de l'app. [LocalOnlyBackend] ne fait rien (base locale seule) ; [SupabaseBackend] parle à Supabase.
 * Toute autre implémentation (extension web, appli ordinateur, tests) respecte le même contrat.
 */
interface SyncBackend {
    /** Lignes dont `syncedAt > since`, suppressions comprises (deletedAt non nul). */
    suspend fun pullCollections(since: Long): List<RemoteCollection>
    suspend fun pullSaves(since: Long): List<RemoteSave>
    suspend fun pushCollections(items: List<RemoteCollection>)
    suspend fun pushSaves(items: List<RemoteSave>)
    /** Marque comme supprimées (suppression douce) les lignes de ce type. */
    suspend fun markDeleted(kind: String, uids: List<String>, at: Long)
}

object Kind {
    const val SAVE = "save"
    const val COLLECTION = "collection"
}

/** Mode « base temporaire » : tout reste sur l'appareil, la synchro est un no-op. */
object LocalOnlyBackend : SyncBackend {
    override suspend fun pullCollections(since: Long) = emptyList<RemoteCollection>()
    override suspend fun pullSaves(since: Long) = emptyList<RemoteSave>()
    override suspend fun pushCollections(items: List<RemoteCollection>) = Unit
    override suspend fun pushSaves(items: List<RemoteSave>) = Unit
    override suspend fun markDeleted(kind: String, uids: List<String>, at: Long) = Unit
}
