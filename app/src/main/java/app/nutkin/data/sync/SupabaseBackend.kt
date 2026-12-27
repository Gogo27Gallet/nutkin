package app.nutkin.data.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Supabase via son API REST (PostgREST), sans SDK : même contrat pour Android, extension web et ordinateur. */
class SupabaseBackend(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val anonKey: String,
    private val auth: SupabaseAuth,
) : SyncBackend {

    override suspend fun pullCollections(since: Long) = pull("collections", since).map(::collectionOf)
    override suspend fun pullSaves(since: Long) = pull("saves", since).map(::saveOf)

    override suspend fun pushCollections(items: List<RemoteCollection>) = upsert("collections", items.map(::row))

    override suspend fun pushSaves(items: List<RemoteSave>) = upsert("saves", items.map(::row))

    override suspend fun markDeleted(kind: String, uids: List<String>, at: Long) {
        val table = if (kind == Kind.COLLECTION) "collections" else "saves"
        uids.chunked(100).forEach { chunk ->
            val filter = "uid=in.(" + chunk.joinToString(",") + ")"
            call("PATCH", "$table?$filter", JSONObject().put("deleted_at", at).put("updated_at", at), "return=minimal")
        }
    }

    /** Publie un instantané en lecture seule d'une playlist ; renvoie le jeton du lien public. */
    suspend fun createShare(token: String, title: String, emoji: String, items: JSONArray) {
        val row = JSONObject().put("token", token).put("user_id", auth.userId).put("title", title).put("emoji", emoji)
            .put("items", items).put("created_at", System.currentTimeMillis())
        call("POST", "playlist_shares", JSONArray().put(row), "return=minimal")
    }

    // ---------- HTTP ----------

    private suspend fun pull(table: String, since: Long): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        var cursor = since
        while (true) {
            val text = call("GET", "$table?select=*&synced_at=gt.$cursor&order=synced_at.asc&limit=$PAGE", null, null)
            val arr = JSONArray(text)
            for (i in 0 until arr.length()) out += arr.getJSONObject(i)
            if (arr.length() < PAGE) return out
            cursor = arr.getJSONObject(arr.length() - 1).getLong("synced_at")
        }
    }

    private suspend fun upsert(table: String, rows: List<JSONObject>) {
        if (rows.isEmpty()) return
        val uid = auth.userId
        rows.chunked(200).forEach { chunk ->
            val body = JSONArray(chunk.map { it.put("user_id", uid) })
            call("POST", "$table?on_conflict=user_id,uid", body, "resolution=merge-duplicates,return=minimal")
        }
    }

    private suspend fun call(method: String, pathAndQuery: String, body: Any?, prefer: String? = null): String = withContext(Dispatchers.IO) {
        val token = auth.token()
        val rb = body?.toString()?.toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url(baseUrl.trimEnd('/') + "/rest/v1/" + pathAndQuery)
            .header("apikey", anonKey).header("Authorization", "Bearer $token")
            .apply { prefer?.let { header("Prefer", it) } }
            .method(method, rb ?: if (method == "GET") null else "".toRequestBody()).build()
        http.newCall(req).execute().use { r ->
            val text = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw SyncException(app.nutkin.core.tr("Erreur ${r.code} sur $pathAndQuery", "Error ${r.code} on $pathAndQuery"), r.code)
            text
        }
    }

    companion object {
        private const val PAGE = 1000

        private fun JSONObject.str(k: String) = if (isNull(k)) null else getString(k)
        private fun JSONObject.dbl(k: String) = if (isNull(k)) null else getDouble(k)
        private fun JSONObject.lng(k: String) = if (isNull(k)) null else getLong(k)

        fun row(c: RemoteCollection): JSONObject = JSONObject().put("uid", c.uid).put("name", c.name).put("emoji", c.emoji)
            .put("slug", c.slug).put("position", c.position).put("created_at", c.createdAt).put("updated_at", c.updatedAt)
            .put("rules", c.rules).put("deleted_at", JSONObject.NULL)

        fun row(s: RemoteSave): JSONObject = JSONObject().put("uid", s.uid).put("url", s.url).put("platform", s.platform)
            .put("title", s.title).put("caption", s.caption).put("author", s.author)
            .put("thumbnail_url", s.thumbnailUrl ?: JSONObject.NULL).put("note", s.note)
            .put("collection_uid", s.collectionUid ?: JSONObject.NULL).put("place_name", s.placeName)
            .put("place_address", s.placeAddress).put("lat", s.lat ?: JSONObject.NULL).put("lon", s.lon ?: JSONObject.NULL)
            .put("meta_status", s.metaStatus).put("created_at", s.createdAt).put("updated_at", s.updatedAt)
            .put("favorite", s.favorite).put("done", s.done).put("places", RemotePlace.listToJson(s.places))
            .put("music", s.music).put("transcript", s.transcript).put("also", s.also)
            .put("deleted_at", JSONObject.NULL)

        fun collectionOf(j: JSONObject) = RemoteCollection(
            uid = j.getString("uid"), name = j.optString("name"), emoji = j.optString("emoji", "📁"),
            slug = j.optString("slug"), position = j.optInt("position"), createdAt = j.optLong("created_at"),
            updatedAt = j.getLong("updated_at"), syncedAt = j.optLong("synced_at"), deletedAt = j.lng("deleted_at"),
            rules = j.optString("rules"),
        )

        fun saveOf(j: JSONObject) = RemoteSave(
            uid = j.getString("uid"), url = j.getString("url"), platform = j.optString("platform", "WEB"),
            title = j.optString("title"), caption = j.optString("caption"), author = j.optString("author"),
            thumbnailUrl = j.str("thumbnail_url"), note = j.optString("note"), collectionUid = j.str("collection_uid"),
            placeName = j.optString("place_name"), placeAddress = j.optString("place_address"),
            lat = j.dbl("lat"), lon = j.dbl("lon"), metaStatus = j.optString("meta_status", "DONE"),
            createdAt = j.optLong("created_at"), updatedAt = j.getLong("updated_at"),
            syncedAt = j.optLong("synced_at"), deletedAt = j.lng("deleted_at"),
            favorite = j.optBoolean("favorite", false), done = j.optBoolean("done", false),
            places = RemotePlace.listFrom(j.opt("places")),
            music = j.optString("music"), transcript = j.optString("transcript"), also = j.optString("also"),
        )
    }
}
