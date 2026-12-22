package app.nutkin.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.nutkin.NutkinApp
import app.nutkin.core.tr
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Sauvegarde Google Drive : toute la bibliothèque (liens, notes, lieux, playlists) dans le dossier caché de Nutkin
 * sur le Drive de la personne (« appDataFolder » : invisible dans Drive, inaccessible aux autres apps, ne voit rien
 * d'autre du Drive). Automatique chaque jour une fois activée ; restauration en un tap sur un nouveau téléphone.
 */
class DriveBackup(private val context: Context, private val http: OkHttpClient, private val repo: SaveRepository) {

    sealed interface Status {
        data object Idle : Status
        data class Working(val text: String) : Status
        data class Done(val text: String) : Status
        data class Failed(val text: String) : Status
    }

    private val sp = context.getSharedPreferences("drive", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status.asStateFlow()

    var enabled: Boolean
        get() = sp.getBoolean("enabled", false)
        private set(v) { sp.edit().putBoolean("enabled", v).apply() }
    val lastBackupAt: Long get() = sp.getLong("last", 0L)

    fun set(s: Status) { _status.value = s }

    fun request(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Jeton sans rien demander (déjà autorisé) ; null s'il faut la feuille de Google (à l'écran seulement). */
    suspend fun silentToken(): String? = runCatching {
        val r: AuthorizationResult = Identity.getAuthorizationClient(context).authorize(request()).await()
        if (r.hasResolution()) null else r.accessToken
    }.getOrNull()

    /** Activée depuis Profil : sauvegarde tout de suite, puis chaque jour. */
    suspend fun enableAndBackup(token: String) {
        Analytics.feature("drive_backup")
        enabled = true
        schedule(context)
        backup(token)
    }

    fun disable() {
        enabled = false
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
        _status.value = Status.Idle
    }

    suspend fun backup(token: String): Boolean = withContext(Dispatchers.IO) {
        _status.value = Status.Working(tr("Sauvegarde sur Google Drive…", "Backing up to Google Drive…"))
        runCatching {
            val json = repo.exportJson()
            val id = findBackup(token)?.first
            if (id != null) {
                val req = Request.Builder().url("$UPLOAD/files/$id?uploadType=media")
                    .header("Authorization", "Bearer $token")
                    .patch(json.toRequestBody(JSON)).build()
                http.newCall(req).execute().use { require(it.isSuccessful) { "drive ${it.code}" } }
            } else {
                val boundary = "nutkin" + System.nanoTime()
                val meta = JSONObject().put("name", FILE).put("parents", org.json.JSONArray(listOf("appDataFolder"))).put("mimeType", "application/json")
                val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n" +
                    "--$boundary\r\nContent-Type: application/json\r\n\r\n$json\r\n--$boundary--"
                val req = Request.Builder().url("$UPLOAD/files?uploadType=multipart")
                    .header("Authorization", "Bearer $token")
                    .post(body.toRequestBody("multipart/related; boundary=$boundary".toMediaType())).build()
                http.newCall(req).execute().use { require(it.isSuccessful) { "drive ${it.code}" } }
            }
            sp.edit().putLong("last", System.currentTimeMillis()).apply()
        }.fold(
            onSuccess = { _status.value = Status.Done(tr("Sauvegardé sur Google Drive ✓", "Backed up to Google Drive ✓")); true },
            onFailure = { _status.value = Status.Failed(tr("La sauvegarde n'a pas abouti. Réessaie.", "The backup didn't go through. Try again.")); false },
        )
    }

    /** Remet la sauvegarde Drive dans Nutkin (ce qui est déjà là n'est pas dupliqué). Rend le nombre de trouvailles ajoutées. */
    suspend fun restore(token: String): Int? = withContext(Dispatchers.IO) {
        _status.value = Status.Working(tr("Je récupère ta sauvegarde…", "Fetching your backup…"))
        runCatching {
            val id = findBackup(token)?.first ?: return@runCatching -1
            val req = Request.Builder().url("$API/files/$id?alt=media").header("Authorization", "Bearer $token").get().build()
            val json = http.newCall(req).execute().use { r -> require(r.isSuccessful) { "drive ${r.code}" }; r.body!!.string() }
            repo.importJson(json)
        }.fold(
            onSuccess = { n ->
                _status.value = when {
                    n < 0 -> Status.Failed(tr("Aucune sauvegarde Nutkin sur ce compte Google.", "No Nutkin backup on this Google account."))
                    n == 0 -> Status.Done(tr("Tout était déjà là ✓", "Everything was already here ✓"))
                    else -> Status.Done(tr("$n trouvailles restaurées ✓", "$n finds restored ✓"))
                }
                n.takeIf { it >= 0 }
            },
            onFailure = { _status.value = Status.Failed(tr("La restauration n'a pas abouti. Réessaie.", "The restore didn't go through. Try again.")); null },
        )
    }

    /** (id, date) de la sauvegarde dans le dossier caché, s'il y en a une. */
    private fun findBackup(token: String): Pair<String, String>? {
        val url = "$API/files?spaces=appDataFolder&fields=files(id,modifiedTime)&orderBy=modifiedTime%20desc&q=name%3D%27$FILE%27"
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").get().build()
        http.newCall(req).execute().use { r ->
            require(r.isSuccessful) { "drive ${r.code}" }
            val f = JSONObject(r.body!!.string()).optJSONArray("files")?.optJSONObject(0) ?: return null
            return f.getString("id") to f.optString("modifiedTime")
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val API = "https://www.googleapis.com/drive/v3"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        private const val FILE = "nutkin-backup.json"
        private const val WORK = "drive-backup"
        private val JSON = "application/json".toMediaType()

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DriveBackupWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
                .build()
            runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req) }
        }
    }
}

/** Une fois par jour, en Wi-Fi : la bibliothèque part sur Drive, sans rien demander. */
class DriveBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val drive = (applicationContext as NutkinApp).container.drive
        if (!drive.enabled) return Result.success()
        val token = drive.silentToken() ?: return Result.success()
        return if (drive.backup(token)) Result.success() else Result.retry()
    }
}
