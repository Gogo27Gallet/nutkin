package app.nutkin.data.sync

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/*
 * Synchro sans serveur : un fichier dans le Drive de la personne joue le serveur. Mêmes lignes et mêmes champs
 * que l'iPhone et l'extension : { "app": "nutkin", "version": 1, "collections": [...], "saves": [...] }.
 */

/** Ce fichier n'est pas à nous : on n'y touche pas. */
class NotNutkin : Exception()

class DriveException(val code: Int) : IOException("drive $code")

class SyncDoc(
    val collections: LinkedHashMap<String, JSONObject> = LinkedHashMap(),
    val saves: LinkedHashMap<String, JSONObject> = LinkedHashMap(),
) {
    /** Réunit deux fichiers : pour chaque ligne, la plus récente gagne ; à égalité, la suppression. */
    fun absorb(other: SyncDoc) {
        merge(collections, other.collections)
        merge(saves, other.saves)
    }

    private fun merge(into: LinkedHashMap<String, JSONObject>, from: Map<String, JSONObject>) {
        for ((uid, row) in from) {
            val old = into[uid]
            val newer = old == null || row.optLong("updated_at") > old.optLong("updated_at") ||
                (row.optLong("updated_at") == old.optLong("updated_at") && !row.isNull("deleted_at") && old.isNull("deleted_at"))
            if (newer) into[uid] = row
        }
    }

    fun text(): String = JSONObject().put("app", "nutkin").put("version", 1)
        .put("collections", JSONArray(collections.toSortedMap().values.toList()))
        .put("saves", JSONArray(saves.toSortedMap().values.toList()))
        .toString()

    companion object {
        /** Un fichier vide (tout juste créé) vaut une bibliothèque vide ; tout autre contenu illisible arrête tout. */
        fun parse(text: String): SyncDoc {
            if (text.isBlank()) return SyncDoc()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (json == null || json.optString("app") != "nutkin") throw NotNutkin()
            val doc = SyncDoc()
            fun read(name: String, into: LinkedHashMap<String, JSONObject>) {
                val list = json.optJSONArray(name) ?: return
                for (i in 0 until list.length()) {
                    val row = list.optJSONObject(i) ?: continue
                    val uid = row.optString("uid")
                    if (uid.isNotBlank()) into[uid] = row
                }
            }
            read("collections", doc.collections)
            read("saves", doc.saves)
            return doc
        }
    }
}

interface DocStore {
    /** Tous les fichiers de synchro réunis. */
    suspend fun read(): SyncDoc
    /** Réécrit le fichier de cet appareil. */
    suspend fun write(text: String)
}

/** Le fichier vu par [SyncEngine] comme un serveur. Chaque envoi est écrit tout de suite : un échec arrête la synchro. */
class DocBackend(private val store: DocStore) : SyncBackend {
    private var cached: SyncDoc? = null
    private suspend fun doc() = cached ?: store.read().also { cached = it }

    override suspend fun pullCollections(since: Long) = doc().collections.values.map(SupabaseBackend::collectionOf)
    override suspend fun pullSaves(since: Long) = doc().saves.values.map(SupabaseBackend::saveOf)

    override suspend fun pushCollections(items: List<RemoteCollection>) =
        push(doc().collections, items.map { it.uid to SupabaseBackend.row(it) })

    // les exemples restent sur le téléphone, comme sur iPhone : ailleurs ils passeraient pour de vraies trouvailles
    override suspend fun pushSaves(items: List<RemoteSave>) =
        push(doc().saves, items.filterNot { it.url.startsWith(app.nutkin.ui.Examples.PREFIX) }.map { it.uid to SupabaseBackend.row(it) })

    private suspend fun push(into: LinkedHashMap<String, JSONObject>, rows: List<Pair<String, JSONObject>>) {
        var changed = false
        for ((uid, row) in rows) {
            val old = into[uid]
            if (old == null || row.getLong("updated_at") > old.optLong("updated_at")) { into[uid] = row; changed = true }
        }
        if (changed) store.write(doc().text())
    }

    override suspend fun markDeleted(kind: String, uids: List<String>, at: Long) {
        val rows = if (kind == Kind.COLLECTION) doc().collections else doc().saves
        var changed = false
        for (uid in uids) {
            val row = rows[uid] ?: continue
            if (row.optLong("updated_at") <= at) { row.put("deleted_at", at).put("updated_at", at); changed = true }
        }
        if (changed) store.write(doc().text())
    }
}

/** Google Drive, dossier caché de Nutkin : un fichier par appareil, donc jamais deux écritures qui s'écrasent. */
class DriveStore(private val http: OkHttpClient, private val token: String, deviceId: String) : DocStore {
    private val name = "nutkin-sync-android-$deviceId.json"
    private var mine: String? = null

    /** Les autres appareils qui ont écrit dans ce Drive : « android », « ios » ou « web », et leur nombre de trouvailles. */
    var seen: List<Pair<String, Int>> = emptyList()
        private set

    /** (identifiant, nom) des fichiers de synchro de tous les appareils. */
    private fun files(): List<Pair<String, String>> {
        val json = JSONObject(call("GET", "$API/files?spaces=appDataFolder&pageSize=100&fields=files(id,name)"))
        val list = json.getJSONArray("files")
        return (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optString("name").startsWith("nutkin-sync-") }
            .map { it.getString("id") to it.getString("name") }
    }

    override suspend fun read(): SyncDoc = withContext(Dispatchers.IO) {
        val all = SyncDoc()
        val devices = ArrayList<Pair<String, Int>>()
        for ((id, fileName) in files()) {
            val text = call("GET", "$API/files/$id?alt=media")
            // dossier caché à nous : un fichier abîmé est simplement ignoré
            runCatching { SyncDoc.parse(text) }.getOrNull()?.let { doc ->
                all.absorb(doc)
                if (fileName != name) devices += fileName.split("-").getOrElse(2) { "?" } to doc.saves.values.count { it.isNull("deleted_at") }
            }
            if (fileName == name) mine = id
        }
        seen = devices
        all
    }

    override suspend fun write(text: String) = withContext(Dispatchers.IO) {
        val id = mine
        if (id != null) {
            call("PATCH", "$UPLOAD/files/$id?uploadType=media", text.toRequestBody(JSON))
        } else {
            val boundary = "nutkin" + System.nanoTime()
            val meta = JSONObject().put("name", name).put("parents", JSONArray(listOf("appDataFolder")))
            val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                "--$boundary\r\nContent-Type: application/json\r\n\r\n$text\r\n--$boundary--"
            val made = call("POST", "$UPLOAD/files?uploadType=multipart", body.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
            mine = JSONObject(made).optString("id").ifBlank { null }
        }
        Unit
    }

    /** Même sans rien à envoyer, les autres appareils doivent voir que celui-ci est là. */
    suspend fun announce() {
        if (mine == null) write(SyncDoc().text())
    }

    /** Le compte Google relié : « displayName » et « emailAddress ». */
    suspend fun user(): JSONObject = withContext(Dispatchers.IO) {
        JSONObject(call("GET", "$API/about?fields=user(displayName,emailAddress)")).optJSONObject("user") ?: JSONObject()
    }

    /** Efface la copie de tous les appareils. */
    suspend fun erase() = withContext(Dispatchers.IO) { files().forEach { (id, _) -> call("DELETE", "$API/files/$id") } }

    private fun call(method: String, url: String, body: okhttp3.RequestBody? = null): String {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").method(method, body).build()
        return http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw DriveException(r.code)
            r.body?.string().orEmpty()
        }
    }

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        val JSON = "application/json".toMediaType()
    }
}

/** Un fichier choisi par la personne avec le sélecteur du téléphone (n'importe quel service qui s'y propose). */
class FileStore(private val context: Context, private val uri: Uri) : DocStore {
    override suspend fun read(): SyncDoc = withContext(Dispatchers.IO) {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("read")
        SyncDoc.parse(String(bytes))
    }

    override suspend fun write(text: String) = withContext(Dispatchers.IO) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: throw IOException("write")
        Unit
    }
}
