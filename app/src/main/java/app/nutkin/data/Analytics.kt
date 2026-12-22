package app.nutkin.data

import android.content.Context
import android.content.SharedPreferences
import app.nutkin.BuildConfig
import app.nutkin.core.Lang
import app.nutkin.core.Telemetry
import app.nutkin.core.TelemetryEvent
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Statistiques d'usage, envoyées à PostHog (serveurs en Europe) UNIQUEMENT après un « oui » clair.
 * Avant la réponse, les mesures restent en mémoire : « oui » les envoie, « non » les jette.
 * Jamais de contenu (liens, titres, noms, lieux). Sans clé POSTHOG_KEY, rien ne part.
 */
object Analytics {
    private var sp: SharedPreferences? = null
    private var client: OkHttpClient? = null
    private var isPro: () -> Boolean = { false }
    private val queue = ArrayList<TelemetryEvent>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var screen: String? = null
    private var screenSince = 0L
    private var started = 0

    private val _consent = MutableStateFlow<Boolean?>(null)
    /** null : pas encore demandé. */
    val consent: StateFlow<Boolean?> = _consent

    fun init(context: Context, http: OkHttpClient, pro: () -> Boolean) {
        val prefs = context.getSharedPreferences("nutkin_stats", Context.MODE_PRIVATE)
        sp = prefs
        client = http
        isPro = pro
        _consent.value = if (prefs.contains("consent")) prefs.getBoolean("consent", false) else null
    }

    fun setConsent(yes: Boolean) {
        sp?.edit()?.putBoolean("consent", yes)?.apply()
        _consent.value = yes
        if (yes) flush() else synchronized(queue) { queue.clear() }
    }

    /** Identifiant aléatoire, propre à cette installation : sert aussi à demander l'effacement. */
    val id: String
        get() {
            val prefs = sp ?: return ""
            return prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
        }

    var ref: String
        get() = sp?.getString("ref", "") ?: ""
        set(v) { sp?.edit()?.putString("ref", v)?.apply() }

    /** « Comment tu as connu Nutkin ? » */
    var source: String
        get() = sp?.getString("source", "") ?: ""
        set(v) { sp?.edit()?.putString("source", v)?.apply() }

    fun log(name: String, vararg props: Pair<String, Any>) {
        if (sp == null || _consent.value == false) return
        synchronized(queue) {
            queue.add(TelemetryEvent(name, mapOf(*props), System.currentTimeMillis()))
            while (queue.size > Telemetry.MAX_QUEUE) queue.removeAt(0)
        }
        if (queue.size >= 20) flush()
    }

    fun feature(name: String) = log("feature_used", "feature" to name)

    /** Écran affiché : note le temps passé sur le précédent. null : plus aucun écran. */
    fun screen(name: String?) {
        if (name == screen) return
        val now = System.currentTimeMillis()
        screen?.let { previous ->
            val seconds = ((now - screenSince) / 1000).toInt()
            if (seconds in 1..3600) log("screen_time", "screen" to previous, "seconds" to seconds)
        }
        screen = name
        screenSince = now
    }

    private var resume: String? = null

    fun activityStarted() {
        if (started++ == 0) {
            log("app_opened")
            screenSince = System.currentTimeMillis()
            screen = resume
        }
    }

    fun activityStopped() {
        if (--started <= 0) {
            started = 0
            resume = screen
            screen(null)
            flush()
        }
    }

    fun flush() {
        if (_consent.value != true || BuildConfig.POSTHOG_KEY.isBlank()) return
        val http = client ?: return
        val batch = synchronized(queue) { queue.toList().also { queue.clear() } }
        if (batch.isEmpty()) return
        val common = buildMap<String, Any> {
            put("platform", "android")
            put("app_version", BuildConfig.VERSION_NAME)
            put("lang", if (Lang.fr) "fr" else "en")
            put("pro", isPro())
            if (ref.isNotEmpty()) put("ref", ref)
            if (source.isNotEmpty()) put("source", source)
        }
        scope.launch {
            val ok = runCatching {
                val body = Telemetry.body(BuildConfig.POSTHOG_KEY, id, batch, common).toRequestBody("application/json".toMediaType())
                http.newCall(Request.Builder().url("${BuildConfig.POSTHOG_HOST}/batch/").post(body).build()).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (!ok) synchronized(queue) { queue.addAll(0, batch); while (queue.size > Telemetry.MAX_QUEUE) queue.removeAt(0) }
        }
    }

    /** Efface tout : accord, identifiant, code, mesures en attente. */
    fun reset() {
        synchronized(queue) { queue.clear() }
        sp?.edit()?.clear()?.apply()
        _consent.value = null
    }
}
