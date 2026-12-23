package app.nutkin.data.sync

import app.nutkin.core.tr
import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.nutkin.NutkinApp
import app.nutkin.data.NutkinDb
import app.nutkin.data.Prefs
import app.nutkin.data.SaveRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit

sealed interface SyncState {
    /** Pas de serveur configuré : base locale seule (c'est le mode par défaut). */
    data object Disabled : SyncState
    data object SignedOut : SyncState
    data class CodeSent(val email: String) : SyncState
    data class Idle(val email: String, val lastSyncAt: Long) : SyncState
    data class Syncing(val email: String) : SyncState
    data class Error(val message: String, val signedIn: Boolean) : SyncState
}

/** Chef d'orchestre : connexion par code, synchro déclenchée après chaque modification, et en tâche de fond. */
class SyncManager(
    private val context: Context,
    private val db: NutkinDb,
    private val prefs: Prefs,
    private val repo: SaveRepository,
    private val scope: CoroutineScope,
    private val auth: SupabaseAuth?,
    private val backend: SyncBackend,
) {
    val enabled get() = auth != null
    private val _state = MutableStateFlow<SyncState>(initial())
    val state: StateFlow<SyncState> = _state.asStateFlow()
    private val mutex = Mutex()
    private var pending: Job? = null

    private fun initial(): SyncState = when {
        auth == null -> SyncState.Disabled
        auth.signedIn -> SyncState.Idle(prefs.syncEmail, prefs.lastSyncAt)
        else -> SyncState.SignedOut
    }

    fun start() {
        if (!enabled) return
        repo.onChanged = { if (auth!!.signedIn) syncSoon() }
        if (auth!!.signedIn) {
            schedulePeriodic()
            syncSoon(0)
        }
    }

    fun requestCode(email: String) = scope.launch {
        runCatching { auth!!.sendCode(email.trim()) }
            .onSuccess { _state.value = SyncState.CodeSent(email.trim()) }
            .onFailure { _state.value = SyncState.Error(it.message ?: tr("Envoi impossible", "Couldn't send"), false) }
    }

    fun verify(code: String) = scope.launch {
        val email = prefs.syncEmail
        runCatching { auth!!.verify(email, code) }
            .onSuccess { schedulePeriodic(); syncNow() }
            .onFailure { _state.value = SyncState.Error(tr("Code incorrect ou expiré", "Wrong or expired code"), false) }
    }

    /** Connexion Google réussie côté téléphone : session Supabase, puis première synchro. */
    fun signInWithGoogle(idToken: String, nonce: String, email: String?) = scope.launch {
        _state.value = SyncState.Syncing(email.orEmpty())
        runCatching { auth!!.signInWithGoogle(idToken, nonce, email) }
            .onSuccess { schedulePeriodic(); syncNow() }
            .onFailure { _state.value = SyncState.Error(tr("Connexion Google impossible pour l'instant. Essaie avec ton e-mail.", "Google sign-in isn't available right now. Try with your email."), false) }
    }

    fun cancelCode() { _state.value = SyncState.SignedOut }

    private val _providers = MutableStateFlow<Set<String>>(setOf("email"))
    /** Les boutons Google et Apple n'apparaissent que si le serveur les accepte. */
    val providers: StateFlow<Set<String>> = _providers.asStateFlow()

    fun loadProviders() = scope.launch {
        if (enabled) runCatching { auth!!.providers() }.onSuccess { _providers.value = it }
    }

    fun browserUrl(provider: String): String? = auth?.browserUrl(provider)

    /** Retour du navigateur : nutkin://auth?code=… */
    fun finishSignIn(uri: android.net.Uri) = scope.launch {
        if (!enabled) return@launch
        val code = uri.getQueryParameter("code")
        if (code == null) {
            _state.value = SyncState.Error(uri.getQueryParameter("error_description") ?: tr("Connexion impossible", "Couldn't sign in"), false)
            return@launch
        }
        _state.value = SyncState.Syncing("")
        runCatching { auth!!.exchange(code) }
            .onSuccess { app.nutkin.data.Analytics.feature("account"); schedulePeriodic(); syncNow() }
            .onFailure { _state.value = SyncState.Error(tr("Connexion impossible. Réessaie.", "Couldn't sign in. Try again."), false) }
    }

    /** Le compte et ses données sur le serveur disparaissent ; ce qui est sur le téléphone reste. */
    fun deleteAccount(done: (Boolean) -> Unit) = scope.launch {
        val ok = mutex.withLock { runCatching { auth!!.deleteAccount() }.isSuccess }
        if (ok) signOut()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { done(ok) }
    }

    fun signOut() {
        auth?.signOut()
        WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        _state.value = if (enabled) SyncState.SignedOut else SyncState.Disabled
    }

    /** Regroupe les écritures rapprochées en une seule synchro. */
    fun syncSoon(delayMs: Long = 4_000) {
        if (!enabled || !auth!!.signedIn) return
        pending?.cancel()
        pending = scope.launch { delay(delayMs); syncNow() }
    }

    suspend fun syncNow(): SyncReport? {
        if (!enabled || !auth!!.signedIn) return null
        return mutex.withLock {
            val email = prefs.syncEmail
            _state.value = SyncState.Syncing(email)
            try {
                val report = SyncEngine(db, prefs, backend).run()
                report.newSaveIds.forEach { repo.scheduleEnrich(it) }
                _state.value = SyncState.Idle(email, prefs.lastSyncAt)
                report
            } catch (e: SyncException) {
                if (e.code == 401) { auth.signOut(); _state.value = SyncState.Error(tr("Reconnecte-toi pour synchroniser", "Sign in again to sync"), false) }
                else _state.value = SyncState.Error(e.message ?: tr("Synchro impossible", "Sync failed"), true)
                null
            } catch (e: java.io.IOException) {
                _state.value = SyncState.Error(tr("Hors ligne : on réessaie plus tard", "Offline, we'll try again later"), true)
                null
            }
        }
    }

    /**
     * Lien public (lecture seule) vers un instantané de la playlist, ou null sans serveur / sans connexion.
     * Le lien reste valable même si la playlist change ensuite : c'est une photo du moment.
     */
    suspend fun shareLink(collectionId: Long): String? {
        val b = backend as? SupabaseBackend ?: return null
        if (!enabled || !auth!!.signedIn) return null
        val (c, list) = repo.playlistForShare(collectionId) ?: return null
        val token = java.util.UUID.randomUUID().toString().replace("-", "").take(12)
        val byId = repo.placesBySave()
        val items = org.json.JSONArray(list.take(app.nutkin.data.PlaylistShare.MAX_ITEMS).map {
            org.json.JSONObject().put("url", it.url).put("title", it.title).put("author", it.author).put("platform", it.platform)
                .put("thumbnail", it.thumbnailUrl ?: org.json.JSONObject.NULL).put("place", it.placeName)
                .put("lat", it.lat ?: org.json.JSONObject.NULL).put("lon", it.lon ?: org.json.JSONObject.NULL)
                .put("places", org.json.JSONArray(byId[it.id].orEmpty().map { p -> SaveRepository.placeJson(p) }))
        })
        b.createShare(token, c.name, c.emoji, items)
        return app.nutkin.BuildConfig.SHARE_BASE_URL.trimEnd('/') + "/#" + token
    }

    private fun schedulePeriodic() {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    private companion object { const val PERIODIC = "sync-periodic" }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val sync = (applicationContext as NutkinApp).container.sync
        sync.syncNow()
        return if (sync.state.value is SyncState.Error && (sync.state.value as SyncState.Error).signedIn) Result.retry() else Result.success()
    }
}
