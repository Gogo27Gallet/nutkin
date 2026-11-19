package app.nutkin.data

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.nutkin.BuildConfig
import app.nutkin.NutkinApp
import app.nutkin.core.ImportParser
import app.nutkin.core.Platform
import app.nutkin.core.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

/**
 * Connexion directe aux comptes, pour importer ses enregistrés sans fichier :
 * - Pinterest : API officielle (épingles), instantané ;
 * - YouTube : connexion Google (playlists + « J'aime »), instantané ;
 * - TikTok : API de portabilité des données (UE / Royaume-Uni) : TikTok prépare l'export (souvent quelques heures),
 *   Nutkin vérifie en arrière-plan, le télécharge, range les favoris tout seul et prévient par une notification.
 * Les secrets des apps Pinterest / TikTok restent sur le serveur (supabase/functions/connect).
 */
class Connectors(
    private val context: Context,
    private val http: OkHttpClient,
    private val importer: Importer,
    private val scope: CoroutineScope,
) {
    enum class Kind { PINTEREST, YOUTUBE, TIKTOK }

    sealed interface Status {
        data object Idle : Status
        data class Working(val text: String) : Status
        data class Found(val count: Int) : Status
        /** TikTok prépare l'export : [since] = date de la demande. */
        data class Waiting(val since: Long) : Status
        data class Failed(val text: String) : Status
    }

    private val sp = context.getSharedPreferences("connect", Context.MODE_PRIVATE)
    private val _status = MutableStateFlow<Map<Kind, Status>>(
        buildMap { if (sp.getLong(K_TT_REQUEST, 0L) != 0L) put(Kind.TIKTOK, Status.Waiting(sp.getLong(K_TT_SINCE, 0L))) },
    )
    val status: StateFlow<Map<Kind, Status>> = _status.asStateFlow()

    private val server get() = BuildConfig.SUPABASE_URL.trimEnd('/')
    val pinterestReady get() = BuildConfig.PINTEREST_CLIENT_ID.isNotBlank() && server.isNotBlank()
    val tiktokReady get() = BuildConfig.TIKTOK_CLIENT_KEY.isNotBlank() && server.isNotBlank()

    fun set(kind: Kind, s: Status) { _status.value = _status.value + (kind to s) }

    // ---------- OAuth (Pinterest, TikTok) : navigateur → page « connect » du site → nutkin://connect ----------

    /** Adresse de la page de connexion du réseau ; le retour arrive dans [handleCallback]. */
    fun authorizeUrl(kind: Kind): String {
        val state = kind.name.lowercase() + "." + ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        sp.edit().putString(K_STATE, state).apply()
        val redirect = BuildConfig.CONNECT_REDIRECT
        return when (kind) {
            Kind.PINTEREST -> "https://www.pinterest.com/oauth/".toHttpUrl().newBuilder()
                .addQueryParameter("client_id", BuildConfig.PINTEREST_CLIENT_ID)
                .addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("response_type", "code")
                .addQueryParameter("scope", "boards:read,pins:read,user_accounts:read")
                .addQueryParameter("state", state).build().toString()
            Kind.TIKTOK -> "https://www.tiktok.com/v2/auth/authorize/".toHttpUrl().newBuilder()
                .addQueryParameter("client_key", BuildConfig.TIKTOK_CLIENT_KEY)
                .addQueryParameter("response_type", "code")
                // les « Favourite Videos » ne sont que dans l'archive complète ; Nutkin n'y lit QUE cette liste
                .addQueryParameter("scope", "user.info.basic,portability.all.single")
                .addQueryParameter("redirect_uri", redirect)
                .addQueryParameter("state", state).build().toString()
            Kind.YOUTUBE -> error("YouTube passe par la connexion Google")
        }
    }

    fun open(kind: Kind, from: Context) {
        set(kind, Status.Working(tr("Connexion…", "Connecting…")))
        runCatching { from.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(authorizeUrl(kind))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { set(kind, Status.Failed(tr("Impossible d'ouvrir le navigateur.", "Couldn't open the browser."))) }
    }

    /** nutkin://connect?code=…&state=… (ou error=…). */
    fun handleCallback(uri: Uri) {
        val state = uri.getQueryParameter("state").orEmpty()
        val kind = when (state.substringBefore('.')) { "pinterest" -> Kind.PINTEREST; "tiktok" -> Kind.TIKTOK; else -> return }
        val expected = sp.getString(K_STATE, null)
        val code = uri.getQueryParameter("code")
        if (expected == null || state != expected || code.isNullOrBlank()) {
            set(kind, if (uri.getQueryParameter("error") != null) Status.Idle else Status.Failed(tr("La connexion n'a pas abouti. Réessaie.", "The connection didn't go through. Try again.")))
            return
        }
        sp.edit().remove(K_STATE).apply()
        set(kind, Status.Working(tr("C'est connecté…", "Connected…")))
        scope.launch(Dispatchers.IO) {
            runCatching {
                val tok = token(kind, "exchange", code)
                when (kind) {
                    Kind.PINTEREST -> importPinterest(tok.getString("access_token"))
                    Kind.TIKTOK -> startTikTok(tok)
                    Kind.YOUTUBE -> Unit
                }
            }.onFailure { set(kind, Status.Failed(tr("La connexion n'a pas abouti. Réessaie dans un instant.", "The connection didn't go through. Try again in a moment."))) }
        }
    }

    private fun token(kind: Kind, action: String, value: String): JSONObject {
        val body = JSONObject().put("provider", kind.name.lowercase()).put("action", action)
            .put(if (action == "exchange") "code" else "refresh_token", value)
        val req = Request.Builder().url("$server/functions/v1/connect")
            .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
            .post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            val j = JSONObject(r.body?.string().orEmpty())
            // TikTok renvoie parfois le jeton dans « data »
            val t = j.optJSONObject("data")?.takeIf { it.has("access_token") } ?: j
            require(r.isSuccessful && t.optString("access_token").isNotBlank()) { "token ${r.code}" }
            return t
        }
    }

    // ---------- Pinterest ----------

    private suspend fun importPinterest(access: String) {
        set(Kind.PINTEREST, Status.Working(tr("Je récupère tes épingles…", "Fetching your pins…")))
        val items = mutableListOf<ImportParser.Item>()
        var bookmark: String? = null
        do {
            val url = "https://api.pinterest.com/v5/pins".toHttpUrl().newBuilder().addQueryParameter("page_size", "250")
                .apply { bookmark?.let { addQueryParameter("bookmark", it) } }.build()
            val j = getJson(url.toString(), access)
            val arr = j.optJSONArray("items") ?: break
            for (i in 0 until arr.length()) {
                val p = arr.getJSONObject(i)
                val id = p.optString("id")
                if (id.isNotBlank()) items += ImportParser.Item("https://www.pinterest.com/pin/$id", Platform.Pinterest, iso(p.optString("created_at")))
            }
            set(Kind.PINTEREST, Status.Working(tr("${items.size} épingles trouvées…", "${items.size} pins found…")))
            bookmark = j.optString("bookmark").takeIf { it.isNotBlank() && it != "null" }
        } while (bookmark != null && items.size < MAX_ITEMS)
        finishFetch(Kind.PINTEREST, items)
    }

    // ---------- YouTube (jeton donné par la connexion Google) ----------

    fun importYouTube(access: String) {
        set(Kind.YOUTUBE, Status.Working(tr("Je récupère tes playlists…", "Fetching your playlists…")))
        scope.launch(Dispatchers.IO) {
            runCatching {
                val api = "https://www.googleapis.com/youtube/v3"
                val playlists = mutableListOf<String>()
                getJson("$api/channels?part=contentDetails&mine=true", access).optJSONArray("items")?.optJSONObject(0)
                    ?.optJSONObject("contentDetails")?.optJSONObject("relatedPlaylists")?.optString("likes")?.takeIf { it.isNotBlank() }?.let { playlists += it }
                var page: String? = null
                do {
                    val j = getJson("$api/playlists?part=id&mine=true&maxResults=50" + (page?.let { "&pageToken=$it" } ?: ""), access)
                    j.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) playlists += a.getJSONObject(i).getString("id") }
                    page = j.optString("nextPageToken").takeIf { it.isNotBlank() }
                } while (page != null)
                val items = mutableListOf<ImportParser.Item>()
                for (pl in playlists.distinct()) {
                    var token: String? = null
                    do {
                        val j = getJson("$api/playlistItems?part=snippet,contentDetails&maxResults=50&playlistId=$pl" + (token?.let { "&pageToken=$it" } ?: ""), access)
                        j.optJSONArray("items")?.let { a ->
                            for (i in 0 until a.length()) {
                                val it = a.getJSONObject(i)
                                val vid = it.optJSONObject("contentDetails")?.optString("videoId").orEmpty()
                                if (vid.isNotBlank()) items += ImportParser.Item("https://www.youtube.com/watch?v=$vid", Platform.YouTube, iso(it.optJSONObject("snippet")?.optString("publishedAt")))
                            }
                        }
                        set(Kind.YOUTUBE, Status.Working(tr("${items.size} vidéos trouvées…", "${items.size} videos found…")))
                        token = j.optString("nextPageToken").takeIf { it.isNotBlank() }
                    } while (token != null && items.size < MAX_ITEMS)
                }
                finishFetch(Kind.YOUTUBE, items)
            }.onFailure { set(Kind.YOUTUBE, Status.Failed(tr("YouTube n'a pas répondu. Réessaie, ou passe par le fichier Takeout.", "YouTube didn't respond. Try again, or use the Takeout file."))) }
        }
    }

    // ---------- TikTok (portabilité des données) ----------

    private suspend fun startTikTok(tok: JSONObject) {
        saveTikTokToken(tok)
        set(Kind.TIKTOK, Status.Working(tr("Je demande tes favoris à TikTok…", "Asking TikTok for your favourites…")))
        val req = Request.Builder().url("https://open.tiktokapis.com/v2/user/data/add/?fields=request_id")
            .header("Authorization", "Bearer ${tok.getString("access_token")}")
            .post(JSONObject().put("data_format", "json").put("category_selection_list", org.json.JSONArray(listOf("all_data"))).toString().toRequestBody(JSON))
            .build()
        val id = http.newCall(req).execute().use { r -> JSONObject(r.body?.string().orEmpty()).optJSONObject("data")?.optLong("request_id") ?: 0L }
        require(id != 0L) { "tiktok add" }
        val now = System.currentTimeMillis()
        sp.edit().putLong(K_TT_REQUEST, id).putLong(K_TT_SINCE, now).apply()
        set(Kind.TIKTOK, Status.Waiting(now))
        schedule()
        // parfois prêt en quelques minutes : un premier coup d'œil tout de suite
        runCatching { pollTikTok() }
    }

    private fun saveTikTokToken(tok: JSONObject) {
        sp.edit()
            .putString(K_TT_ACCESS, tok.getString("access_token"))
            .putString(K_TT_REFRESH, tok.optString("refresh_token"))
            .putLong(K_TT_EXPIRES, System.currentTimeMillis() + tok.optLong("expires_in", 7200) * 1000)
            .apply()
    }

    private fun tiktokAccess(): String {
        val exp = sp.getLong(K_TT_EXPIRES, 0L)
        val access = sp.getString(K_TT_ACCESS, null)
        if (access != null && exp > System.currentTimeMillis() + 60_000) return access
        val refresh = sp.getString(K_TT_REFRESH, null) ?: error("no refresh")
        return token(Kind.TIKTOK, "refresh", refresh).also(::saveTikTokToken).getString("access_token")
    }

    /** Appelé par [TikTokExportWorker] : vrai quand il n'y a plus rien à attendre. */
    suspend fun pollTikTok(): Boolean = withContext(Dispatchers.IO) {
        val id = sp.getLong(K_TT_REQUEST, 0L)
        if (id == 0L) return@withContext true
        val access = tiktokAccess()
        val status = Request.Builder().url("https://open.tiktokapis.com/v2/user/data/check/?fields=request_id,status")
            .header("Authorization", "Bearer $access")
            .post(JSONObject().put("request_id", id).toString().toRequestBody(JSON)).build()
            .let { http.newCall(it).execute().use { r -> JSONObject(r.body?.string().orEmpty()).optJSONObject("data")?.optString("status").orEmpty() } }
        when (status) {
            "downloading" -> {
                set(Kind.TIKTOK, Status.Working(tr("Tes favoris sont prêts, je les télécharge…", "Your favourites are ready, downloading…")))
                val file = File(context.cacheDir, "tiktok-export.zip")
                val dl = Request.Builder().url("https://open.tiktokapis.com/v2/user/data/download/")
                    .header("Authorization", "Bearer $access")
                    .post(JSONObject().put("request_id", id).toString().toRequestBody(JSON)).build()
                http.newBuilder().readTimeout(10, TimeUnit.MINUTES).build().newCall(dl).execute().use { r ->
                    require(r.isSuccessful) { "download ${r.code}" }
                    r.body!!.byteStream().use { input -> file.outputStream().use { input.copyTo(it) } }
                }
                // l'archive complète contient aussi l'historique et les messages : on n'en garde QUE les favoris, et on l'efface
                val items = runCatching { file.inputStream().use { ImportParser.parse("tiktok.zip", it) } }.getOrDefault(emptyList())
                    .filter { it.platform == Platform.TikTok }
                file.delete()
                forgetTikTok()
                finishFetch(Kind.TIKTOK, items)
                notify(
                    if (items.isEmpty()) tr("TikTok : aucun favori trouvé", "TikTok: no favourites found")
                    else tr("Tes ${items.size} favoris TikTok sont arrivés 🎉", "Your ${items.size} TikTok favourites are here 🎉"),
                    if (items.isEmpty()) tr("Ton export ne contenait pas de vidéos favorites.", "Your export had no favourite videos.")
                    else tr("Je les range dans tes playlists. Viens voir !", "I'm sorting them into your playlists. Come and see!"),
                )
                true
            }
            "expired", "cancelled" -> {
                forgetTikTok()
                set(Kind.TIKTOK, Status.Failed(tr("L'export TikTok a expiré. Reconnecte TikTok pour relancer.", "The TikTok export expired. Connect TikTok again to restart.")))
                true
            }
            else -> false
        }
    }

    private fun forgetTikTok() {
        sp.edit().remove(K_TT_REQUEST).remove(K_TT_SINCE).remove(K_TT_ACCESS).remove(K_TT_REFRESH).remove(K_TT_EXPIRES).apply()
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(TikTokExportWorker.NAME) }
    }

    fun cancelTikTok() {
        forgetTikTok()
        set(Kind.TIKTOK, Status.Idle)
    }

    private fun schedule() {
        val req = PeriodicWorkRequestBuilder<TikTokExportWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(TikTokExportWorker.NAME, ExistingPeriodicWorkPolicy.UPDATE, req) }
    }

    // ---------- commun ----------

    private suspend fun finishFetch(kind: Kind, items: List<ImportParser.Item>) {
        set(kind, if (items.isEmpty()) Status.Failed(tr("Rien trouvé sur ce compte.", "Nothing found on this account.")) else Status.Found(items.size))
        if (items.isNotEmpty()) importer.addItems(items)
    }

    private fun getJson(url: String, access: String): JSONObject {
        val req = Request.Builder().url(url).header("Authorization", "Bearer $access").get().build()
        http.newCall(req).execute().use { r ->
            require(r.isSuccessful) { "http ${r.code}" }
            return JSONObject(r.body?.string().orEmpty())
        }
    }

    private fun iso(s: String?): Long? = s?.takeIf { it.length >= 19 }?.let {
        runCatching {
            java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US)
                .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(it.take(19))?.time
        }.getOrNull()
    }

    private fun notify(title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("Import", "Import"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 1,
            Intent(context, app.nutkin.MainActivity::class.java).setAction(ACTION_OPEN_IMPORT).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(app.nutkin.R.mipmap.ic_launcher)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(open).setAutoCancel(true).build()
        runCatching { nm.notify(42, n) }
    }

    companion object {
        private val JSON = "application/json".toMediaType()
        private const val MAX_ITEMS = 20_000
        private const val CHANNEL = "import"
        const val ACTION_OPEN_IMPORT = "app.nutkin.OPEN_IMPORT"
        const val YOUTUBE_SCOPE = "https://www.googleapis.com/auth/youtube.readonly"
        private const val K_STATE = "oauth_state"
        private const val K_TT_REQUEST = "tt_request"
        private const val K_TT_SINCE = "tt_since"
        private const val K_TT_ACCESS = "tt_access"
        private const val K_TT_REFRESH = "tt_refresh"
        private const val K_TT_EXPIRES = "tt_expires"
    }
}

/** Toutes les 15 minutes (réseau requis) tant que TikTok prépare l'export : vérifie, télécharge, range. */
class TikTokExportWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as NutkinApp).container.connectors
        return runCatching { c.pollTikTok(); Result.success() }.getOrElse { Result.success() }
    }

    companion object { const val NAME = "tiktok-export" }
}
