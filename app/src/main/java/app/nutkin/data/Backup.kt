package app.nutkin.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.nutkin.NutkinApp
import app.nutkin.core.tr
import app.nutkin.data.sync.DocBackend
import app.nutkin.data.sync.DriveException
import app.nutkin.data.sync.DriveStore
import app.nutkin.data.sync.FileStore
import app.nutkin.data.sync.NotNutkin
import app.nutkin.data.sync.SyncEngine
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Sauvegarde et synchro dans le Drive de la personne : aucun compte Nutkin, aucun serveur à nous.
 * Google Drive (dossier caché « appDataFolder », rien d'autre du Drive n'est visible), ou un fichier qu'elle
 * choisit avec le sélecteur du téléphone.
 */
class Backup(
    private val context: Context,
    private val http: OkHttpClient,
    private val db: NutkinDb,
    private val prefs: Prefs,
    private val repo: SaveRepository,
    private val scope: CoroutineScope,
) {
    enum class Mode { OFF, DRIVE, FILE }

    data class State(val mode: Mode, val fileName: String, val lastAt: Long, val working: Boolean = false, val problem: String? = null, val seen: String = "")

    private val sp = context.getSharedPreferences("drive", Context.MODE_PRIVATE)

    // l'ancienne sauvegarde quotidienne activée vaut « Google Drive connecté »
    private var mode: Mode
        get() = runCatching { Mode.valueOf(sp.getString("mode", null) ?: if (sp.getBoolean("enabled", false)) "DRIVE" else "OFF") }.getOrDefault(Mode.OFF)
        set(v) { sp.edit().putString("mode", v.name).apply() }

    private val _state = MutableStateFlow(State(mode, sp.getString("name", "").orEmpty(), sp.getLong("last", 0L), seen = sp.getString("seen", "").orEmpty()))
    val state: StateFlow<State> = _state.asStateFlow()
    private val mutex = Mutex()
    private var pending: Job? = null

    private val deviceId: String
        get() = sp.getString("device", null) ?: java.util.UUID.randomUUID().toString().also { sp.edit().putString("device", it).apply() }

    fun start() {
        val before = repo.onChanged
        repo.onChanged = { before(); syncSoon() }
        if (mode != Mode.OFF) {
            schedule()
            syncSoon(0)
        }
    }

    fun request(): AuthorizationRequest = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE))).build()

    /** Jeton sans rien demander (déjà autorisé) ; null s'il faut la feuille de Google (à l'écran seulement). */
    private suspend fun silentToken(): String? = runCatching {
        val r = Identity.getAuthorizationClient(context).authorize(request()).await()
        if (r.hasResolution()) null else r.accessToken
    }.getOrNull()

    fun connecting() = _state.update { it.copy(working = true, problem = null) }
    fun stopped(problem: String? = null) = _state.update { it.copy(working = false, problem = problem) }

    fun connectDrive(token: String) {
        choose(Mode.DRIVE, "")
        Analytics.feature("drive_backup")
        scope.launch { syncNow(token) }
    }

    /** Un fichier créé ou choisi dans le sélecteur du téléphone. */
    fun useFile(uri: Uri) {
        pick(uri)
        scope.launch { syncNow() }
    }

    /** À l'accueil : connecte Google Drive et attend que tout soit rapatrié. */
    suspend fun restoreDrive(token: String): Boolean {
        choose(Mode.DRIVE, "")
        Analytics.feature("drive_backup")
        return syncNow(token) && mode == Mode.DRIVE
    }

    /** À l'accueil : reprend un fichier Nutkin et attend qu'il soit lu. */
    suspend fun restoreFile(uri: Uri): Boolean {
        pick(uri)
        return syncNow() && mode == Mode.FILE
    }

    /** Prénom du compte Google, pour ne pas le redemander ; vide si on ne l'a pas. */
    suspend fun accountFirstName(token: String): String =
        runCatching { DriveStore(http, token, deviceId).user().optString("displayName").trim().substringBefore(' ') }.getOrDefault("")

    private fun pick(uri: Uri) {
        runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        val name = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: "Nutkin.json"
        sp.edit().putString("uri", uri.toString()).apply()
        choose(Mode.FILE, name)
        Analytics.feature("file_backup")
    }

    /** Le compte relié puis les autres appareils : pour voir d'un coup d'œil qui est bien arrivé. */
    private suspend fun describe(store: DriveStore): String {
        val email = runCatching { store.user().optString("emailAddress") }.getOrDefault("")
        val names = mapOf("android" to "Android", "ios" to "iPhone", "web" to tr("Ordinateur", "Computer"))
        val others = store.seen.joinToString(" · ") { (kind, count) -> "${names[kind] ?: kind} $count" }
        val line = if (others.isEmpty()) tr("Aucun autre appareil pour l'instant", "No other device yet")
        else tr("Autres appareils : $others", "Other devices: $others")
        return listOf(email, line).filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun choose(m: Mode, name: String) {
        mode = m
        sp.edit().putString("name", name).putLong("last", 0L).remove("seen").apply()
        _state.value = State(m, name, 0L)
        schedule()
    }

    /** Arrête la sauvegarde ; ce qui est déjà dans le Drive et sur le téléphone ne bouge pas. */
    fun disconnect(problem: String? = null) {
        pending?.cancel()
        mode = Mode.OFF
        sp.edit().remove("uri").remove("name").remove("last").remove("enabled").remove("seen").apply()
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
        _state.value = State(Mode.OFF, "", 0L, problem = problem)
    }

    fun eraseDrive(token: String) = scope.launch {
        mutex.withLock {
            connecting()
            runCatching { DriveStore(http, token, deviceId).erase() }
                .onSuccess { disconnect() }
                .onFailure { stopped(tr("La copie n'a pas pu être effacée. Réessaie.", "The copy couldn't be erased. Try again.")) }
        }
    }

    /** Regroupe les écritures rapprochées en une seule synchro. */
    fun syncSoon(delayMs: Long = 4_000) {
        if (mode == Mode.OFF) return
        pending?.cancel()
        pending = scope.launch { delay(delayMs); scope.launch { syncNow() } }
    }

    /** false : à réessayer plus tard. */
    suspend fun syncNow(token: String? = null): Boolean = mutex.withLock {
        val m = mode
        if (m == Mode.OFF) return@withLock true
        connecting()
        try {
            val store = if (m == Mode.DRIVE) {
                val t = token ?: silentToken()
                if (t == null) {
                    stopped(tr("Touche « Synchroniser » pour reconnecter Google Drive.", "Tap “Sync” to reconnect Google Drive."))
                    return@withLock true
                }
                DriveStore(http, t, deviceId)
            } else {
                FileStore(context, Uri.parse(sp.getString("uri", "")))
            }
            // le fichier est relu et comparé en entier : ce qu'il aurait perdu repart d'ici
            prefs.syncPullCursor = 0
            prefs.syncPushCursor = 0
            val report = SyncEngine(db, prefs, DocBackend(store)).run()
            report.newSaveIds.forEach { repo.scheduleEnrich(it) }
            val now = System.currentTimeMillis()
            val seen = (store as? DriveStore)?.let { it.announce(); describe(it) }.orEmpty()
            sp.edit().putLong("last", now).putString("seen", seen).apply()
            _state.update { it.copy(working = false, problem = null, lastAt = now, seen = seen) }
            true
        } catch (e: NotNutkin) {
            disconnect(tr("Ce fichier n'est pas une sauvegarde Nutkin : je n'y ai pas touché.", "That file isn't a Nutkin backup: I left it untouched."))
            true
        } catch (e: DriveException) {
            stopped(tr("Google Drive a refusé (${e.code}). Réessaie plus tard.", "Google Drive refused (${e.code}). Try again later."))
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped()
            throw e
        } catch (e: Exception) {
            stopped(
                if (m == Mode.DRIVE) tr("Hors ligne : on réessaiera.", "Offline: we'll try again.")
                else tr("Fichier de sauvegarde inaccessible. On réessaiera.", "Can't reach the backup file. We'll try again."),
            )
            false
        }
    }

    private fun schedule() {
        val work = WorkManager.getInstance(context)
        runCatching {
            work.cancelUniqueWork("drive-backup") // l'ancienne tâche quotidienne
            val req = PeriodicWorkRequestBuilder<BackupWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }

    companion object {
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val WORK = "backup-sync"
    }
}

/** Quelques fois par jour : la bibliothèque part dans le Drive, sans rien demander. */
class BackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        if ((applicationContext as NutkinApp).container.backup.syncNow()) Result.success() else Result.retry()
}
