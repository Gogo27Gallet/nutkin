package app.nutkin.data

import android.content.Context
import android.net.Uri
import app.nutkin.core.ImportParser
import app.nutkin.core.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Import de tous les enregistrés (TikTok, Instagram, YouTube, Pinterest) depuis les fichiers d'export officiels.
 *
 * Tout se fait sans rien demander : chaque lien passe par la même chaîne qu'un partage (aperçu, lieux, playlist
 * choisie automatiquement ; dans le doute « En vrac »). La seule question vient à la toute fin : garder ou annuler.
 * L'état est écrit sur le disque après chaque lien : si l'app est fermée, l'import reprend à la prochaine ouverture.
 */
class Importer(
    private val context: Context,
    private val repo: SaveRepository,
    private val saver: LinkSaver,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    enum class Phase { IDLE, READING, RUNNING, DONE }

    data class Recent(val id: Long, val title: String, val thumb: String?, val platform: Platform, val collectionId: Long?)

    data class State(
        val phase: Phase = Phase.IDLE,
        val total: Int = 0,
        val processed: Int = 0,
        val saved: Int = 0,
        val duplicates: Int = 0,
        val failed: Int = 0,
        /** Au-delà des [FREE_IMPORT] gratuits : en attente de Nutkin Pro. */
        val locked: Int = 0,
        val perPlatform: Map<Platform, Int> = emptyMap(),
        /** Nombre de liens rangés par playlist (id ; null = En vrac). */
        val perCollection: Map<Long?, Int> = emptyMap(),
        val recent: List<Recent> = emptyList(),
        val error: String? = null,
    ) {
        val remaining get() = (total - processed - locked).coerceAtLeast(0)
        val fraction get() = if (total - locked <= 0) 0f else processed / (total - locked).toFloat()
    }

    private data class Pending(val url: String, val platform: Platform, val savedAt: Long?)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val file = File(context.filesDir, "import.json")
    private val lock = Mutex()
    private var queue = ArrayDeque<Pending>()
    private val createdIds = mutableListOf<Long>()
    private var job: Job? = null

    private var startedAt = 0L
    private var startedProcessed = 0
    private val restored = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        scope.launch(Dispatchers.IO) {
            restore()
            restored.complete(Unit)
            if (_state.value.phase == Phase.RUNNING) start()
        }
        // Nutkin Pro pris pendant ou après l'import : la suite se range sans rien demander
        scope.launch { prefs.isPro.drop(1).filter { it }.collect { unlockAll() } }
    }

    /** Fichiers choisis ou partagés (zip, json, csv, html, txt) : lus tout de suite, puis rangés en arrière-plan. */
    fun addFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        scope.launch {
            val before = _state.value
            _state.value = before.copy(phase = if (before.phase == Phase.RUNNING) Phase.RUNNING else Phase.READING, error = null)
            val items = withContext(Dispatchers.IO) {
                uris.flatMap { uri ->
                    runCatching {
                        val name = displayName(uri)
                        context.contentResolver.openInputStream(uri)?.use { ImportParser.parse(name, it) }.orEmpty()
                    }.getOrDefault(emptyList())
                }
            }
            addItems(items)
        }
    }

    suspend fun addItems(items: List<ImportParser.Item>) {
        lock.withLock {
            val known = queue.map { it.url }.toHashSet()
            // les plus récents d'abord : ce sont eux que les 100 gratuits doivent couvrir
            val fresh = ImportParser.dedup(items).filter { it.url !in known && repo.findByUrl(it.url) == null }
                .sortedByDescending { it.savedAt ?: 0L }
                .map { Pending(it.url, it.platform, it.savedAt) }
            val s = _state.value
            if (fresh.isEmpty() && s.phase != Phase.RUNNING) {
                _state.value = s.copy(
                    phase = if (s.total > 0) Phase.DONE else Phase.IDLE,
                    error = if (items.isEmpty()) ERR_NOTHING else ERR_ALREADY,
                )
                return
            }
            queue.addAll(fresh)
            Analytics.log("feature_used", "feature" to "import", "count" to fresh.size)
            val per = s.perPlatform.toMutableMap()
            fresh.forEach { per[it.platform] = (per[it.platform] ?: 0) + 1 }
            val freeLeft = if (prefs.isPro.value || !prefs.limitEnabled) Int.MAX_VALUE else (FREE_IMPORT - prefs.importedFree).coerceAtLeast(0)
            _state.value = s.copy(phase = Phase.RUNNING, total = s.total + fresh.size, perPlatform = per, error = null, locked = (queue.size - freeLeft).coerceAtLeast(0))
            persist()
        }
        start()
    }

    private fun start() {
        if (job?.isActive == true) return
        startedAt = System.currentTimeMillis(); startedProcessed = _state.value.processed
        job = scope.launch(Dispatchers.IO) { runQueue() }
        // garde le processus en vie (notification de progression) même si l'app est fermée
        runCatching { ImportWorker.enqueue(context) }
    }


    /** Temps restant estimé (ms), d'après la vitesse depuis le démarrage ; null tant qu'on ne sait pas. */
    fun etaMs(): Long? {
        val s = _state.value
        val done = s.processed - startedProcessed
        if (s.phase != Phase.RUNNING || done < 5 || startedAt == 0L) return null
        val per = (System.currentTimeMillis() - startedAt) / done.toDouble()
        return (per * s.remaining).toLong()
    }

    /** Pour le travail de fond : l'état restauré du disque est lu, et l'import relancé s'il était en cours. */
    suspend fun ensureRunning() {
        restored.await()
        if (_state.value.phase == Phase.RUNNING) start()
    }


    private suspend fun runQueue() = coroutineScope {
        val ch = Channel<Pending>(Channel.UNLIMITED)
        val workers = List(PARALLEL) {
            launch {
                for (p in ch) process(p)
            }
        }
        while (true) {
            val next = lock.withLock {
                val s = _state.value
                val freeLeft = if (prefs.isPro.value || !prefs.limitEnabled) Int.MAX_VALUE else FREE_IMPORT - prefs.importedFree
                if (freeLeft <= 0) {
                    // la suite attend Nutkin Pro
                    _state.value = s.copy(locked = queue.size)
                    null
                } else queue.removeFirstOrNull()?.also { if (!prefs.isPro.value && prefs.limitEnabled) prefs.importedFree = prefs.importedFree + 1 }
            } ?: break
            ch.send(next)
        }
        ch.close()
        workers.forEach { it.join() }
        lock.withLock {
            val s = _state.value
            _state.value = s.copy(phase = Phase.DONE, locked = queue.size)
            persist()
        }
    }

    private suspend fun process(p: Pending) {
        val r = runCatching { saver.save(p.url, enrichBudgetMs = 0, ignoreLimit = true, savedAt = p.savedAt) }.getOrNull()
        val outcome = (r as? LinkSaver.Result.Done)?.outcome
        val saved = (outcome as? SaveOutcome.Saved)?.id?.let { repo.get(it) }
        lock.withLock {
            val s = _state.value
            _state.value = when {
                saved != null -> {
                    createdIds += saved.id
                    val rec = Recent(saved.id, saved.title, saved.thumbnailUrl, p.platform, saved.collectionId)
                    val per = s.perCollection.toMutableMap().also { it[saved.collectionId] = (it[saved.collectionId] ?: 0) + 1 }
                    s.copy(processed = s.processed + 1, saved = s.saved + 1, perCollection = per, recent = (listOf(rec) + s.recent).take(12))
                }
                outcome is SaveOutcome.Duplicate -> s.copy(processed = s.processed + 1, duplicates = s.duplicates + 1)
                else -> s.copy(processed = s.processed + 1, failed = s.failed + 1)
            }
            persist()
        }
        // les réseaux n'aiment pas les rafales : un petit souffle entre deux liens
        delay(80)
    }

    private suspend fun unlockAll() {
        val s = lock.withLock { _state.value }
        if (s.locked > 0 || queue.isNotEmpty()) {
            lock.withLock { _state.value = _state.value.copy(phase = Phase.RUNNING, locked = 0) }
            start()
        }
    }

    /** « Garder » : l'import est terminé, on oublie son suivi (les liens restent). */
    fun finish() {
        scope.launch {
            lock.withLock {
                if (queue.isNotEmpty()) {
                    // des liens attendent Nutkin Pro : on les garde de côté sans bloquer l'écran
                    _state.value = State(phase = Phase.IDLE, locked = queue.size, total = queue.size)
                } else {
                    _state.value = State()
                }
                createdIds.clear()
                persist()
            }
        }
    }

    /** « Annuler l'import » : retire tout ce que cet import a rangé. */
    fun cancel() {
        scope.launch {
            job?.cancel()
            job?.join()
            val ids = lock.withLock {
                queue.clear()
                createdIds.toList().also { createdIds.clear() }
            }
            if (!prefs.isPro.value) prefs.importedFree = prefs.importedFree - ids.size
            withContext(Dispatchers.IO) { ids.forEach { runCatching { repo.delete(it) } } }
            lock.withLock { _state.value = State(); persist() }
        }
    }

    private fun displayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) return c.getString(0) ?: ""
            }
        }
        return uri.lastPathSegment.orEmpty()
    }

    private fun persist() {
        val s = _state.value
        if (s.phase == Phase.IDLE && queue.isEmpty()) { file.delete(); return }
        val o = JSONObject()
            .put("phase", s.phase.name).put("total", s.total).put("processed", s.processed).put("saved", s.saved)
            .put("duplicates", s.duplicates).put("failed", s.failed)
            .put("perPlatform", JSONObject(s.perPlatform.mapKeys { it.key.name }))
            .put("perCollection", JSONObject(s.perCollection.mapKeys { (it.key ?: -1L).toString() }))
            .put("created", JSONArray(createdIds))
            .put("queue", JSONArray(queue.map { JSONObject().put("u", it.url).put("p", it.platform.name).put("t", it.savedAt ?: 0L) }))
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        }
    }

    private suspend fun restore() = lock.withLock {
        val o = runCatching { JSONObject(file.readText()) }.getOrNull() ?: return@withLock
        runCatching {
            val q = o.optJSONArray("queue") ?: JSONArray()
            queue = ArrayDeque((0 until q.length()).map { i ->
                val j = q.getJSONObject(i)
                Pending(j.getString("u"), runCatching { Platform.valueOf(j.getString("p")) }.getOrDefault(Platform.Web), j.optLong("t").takeIf { it > 0 })
            })
            val c = o.optJSONArray("created") ?: JSONArray()
            createdIds.clear(); for (i in 0 until c.length()) createdIds += c.getLong(i)
            val pp = o.optJSONObject("perPlatform") ?: JSONObject()
            val pc = o.optJSONObject("perCollection") ?: JSONObject()
            val phase = runCatching { Phase.valueOf(o.getString("phase")) }.getOrDefault(Phase.IDLE)
            _state.value = State(
                phase = if (phase == Phase.READING) Phase.RUNNING else phase,
                total = o.optInt("total"), processed = o.optInt("processed"), saved = o.optInt("saved"),
                duplicates = o.optInt("duplicates"), failed = o.optInt("failed"),
                perPlatform = pp.keys().asSequence().mapNotNull { k -> runCatching { Platform.valueOf(k) to pp.getInt(k) }.getOrNull() }.toMap(),
                perCollection = pc.keys().asSequence().map { k -> k.toLong().takeIf { it >= 0 } to pc.getInt(k) }.toMap(),
            )
        }
    }

    companion object {
        /** Sans Nutkin Pro : les 100 enregistrés les plus récents sont rangés, la suite attend. */
        const val FREE_IMPORT = 100
        private const val PARALLEL = 5
        const val ERR_NOTHING = "nothing"
        const val ERR_ALREADY = "already"
    }
}

/**
 * Travail de fond de l'import : une notification qui montre la progression (« 128 sur 640 ») garde Nutkin en vie
 * même app fermée ; à la fin, « 640 trouvailles rangées 🎉 ». Si Android avait arrêté l'app, il reprend l'import.
 */
class ImportWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {

    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo = info(applicationContext, null)

    override suspend fun doWork(): Result {
        val imp = (applicationContext as app.nutkin.NutkinApp).container.importer
        imp.ensureRunning()
        runCatching { setForeground(info(applicationContext, imp.state.value)) }
        var last = 0L
        imp.state.takeWhile { it.phase == Importer.Phase.RUNNING || it.phase == Importer.Phase.READING }.collect { s ->
            val now = System.currentTimeMillis()
            if (now - last > 1_500) { last = now; runCatching { setForeground(info(applicationContext, s, imp.etaMs())) } }
        }
        val s = imp.state.value
        if (s.phase == Importer.Phase.DONE && s.saved > 0) ImportNotifs.done(applicationContext, s)
        return Result.success()
    }

    companion object {
        private const val NAME = "import"

        fun enqueue(context: Context) {
            val req = androidx.work.OneTimeWorkRequestBuilder<ImportWorker>()
                .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(NAME, androidx.work.ExistingWorkPolicy.KEEP, req)
        }

        private fun info(context: Context, s: Importer.State?, eta: Long? = null): androidx.work.ForegroundInfo {
            val n = ImportNotifs.progress(context, s, eta)
            return if (android.os.Build.VERSION.SDK_INT >= 29) androidx.work.ForegroundInfo(ImportNotifs.PROGRESS_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else androidx.work.ForegroundInfo(ImportNotifs.PROGRESS_ID, n)
        }
    }
}

/** Notifications de l'import : progression (silencieuse) et fin. */
object ImportNotifs {
    const val PROGRESS_ID = 41
    private const val DONE_ID = 43
    private const val CH_PROGRESS = "import-progress"
    private const val CH_DONE = "import"

    private fun channels(context: Context) {
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(android.app.NotificationManager::class.java) ?: return
        nm.createNotificationChannel(android.app.NotificationChannel(CH_PROGRESS, app.nutkin.core.tr("Import en cours", "Import in progress"), android.app.NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(android.app.NotificationChannel(CH_DONE, app.nutkin.core.tr("Import", "Import"), android.app.NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun openApp(context: Context) = android.app.PendingIntent.getActivity(
        context, 2,
        android.content.Intent(context, app.nutkin.MainActivity::class.java).setAction(Connectors.ACTION_OPEN_IMPORT).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun progress(context: Context, s: Importer.State?, eta: Long?): android.app.Notification {
        channels(context)
        val total = s?.let { (it.total - it.locked).coerceAtLeast(0) } ?: 0
        val done = s?.processed ?: 0
        val left = eta?.let { ms ->
            val min = (ms / 60_000).toInt()
            if (min < 1) app.nutkin.core.tr("moins d'une minute", "under a minute") else app.nutkin.core.tr("≈ $min min", "≈ $min min")
        }
        return androidx.core.app.NotificationCompat.Builder(context, CH_PROGRESS)
            .setSmallIcon(app.nutkin.R.mipmap.ic_launcher)
            .setContentTitle(app.nutkin.core.tr("Nutkin range tes enregistrés", "Nutkin is sorting your saved posts"))
            .setContentText(if (total > 0) app.nutkin.core.tr("$done sur $total", "$done of $total") + (left?.let { " · $it" } ?: "") else app.nutkin.core.tr("Préparation…", "Getting ready…"))
            .setProgress(total, done, total == 0)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setContentIntent(openApp(context))
            .build()
    }

    fun done(context: Context, s: Importer.State) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        channels(context)
        val lists = s.perCollection.size
        val n = androidx.core.app.NotificationCompat.Builder(context, CH_DONE)
            .setSmallIcon(app.nutkin.R.mipmap.ic_launcher)
            .setContentTitle(app.nutkin.core.tr("${s.saved} trouvailles rangées 🎉", "${s.saved} finds sorted 🎉"))
            .setContentText(
                if (lists > 1) app.nutkin.core.tr("Dans $lists playlists. Viens voir !", "Into $lists playlists. Come and see!")
                else app.nutkin.core.tr("Viens voir !", "Come and see!"),
            )
            .setContentIntent(openApp(context)).setAutoCancel(true).build()
        runCatching { context.getSystemService(android.app.NotificationManager::class.java)?.notify(DONE_ID, n) }
    }
}
