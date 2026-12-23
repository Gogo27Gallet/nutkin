package app.nutkin.data.sync

import app.nutkin.core.tr
import app.nutkin.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class SyncException(message: String, val code: Int = 0) : Exception(message)

/**
 * Connexion sans mot de passe : Supabase envoie un code à 6 chiffres par e-mail (modèle « Magic Link » à
 * remplacer par {{ .Token }}, voir docs/supabase/README.md). Un code marche partout : mobile, extension, ordinateur.
 */
class SupabaseAuth(
    private val http: OkHttpClient,
    private val baseUrl: String,
    private val anonKey: String,
    private val prefs: Prefs,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val signedIn get() = prefs.syncRefreshToken.isNotBlank()
    val userId get() = prefs.syncUserId

    suspend fun sendCode(email: String) {
        post("/auth/v1/otp", JSONObject().put("email", email).put("create_user", true), null)
        prefs.syncEmail = email
    }

    suspend fun verify(email: String, code: String) {
        val r = post("/auth/v1/verify", JSONObject().put("type", "email").put("email", email).put("token", code.trim()), null)
        store(r)
    }

    /** « Continuer avec Google » : le jeton d'identité Google (et son nonce brut) contre une session Supabase. */
    suspend fun signInWithGoogle(idToken: String, nonce: String, email: String?) {
        val r = post("/auth/v1/token?grant_type=id_token", JSONObject().put("provider", "google").put("id_token", idToken).put("nonce", nonce), null)
        store(r)
        (r.optJSONObject("user")?.optString("email")?.takeIf { it.isNotBlank() } ?: email)?.let { prefs.syncEmail = it }
    }

    /** Les façons de se connecter activées sur le serveur (« email », « google », « apple »). */
    suspend fun providers(): Set<String> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(baseUrl.trimEnd('/') + "/auth/v1/settings").header("apikey", anonKey).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw SyncException("settings", resp.code)
            val external = JSONObject(resp.body?.string().orEmpty()).optJSONObject("external") ?: JSONObject()
            external.keys().asSequence().filter { external.optBoolean(it) }.toSet()
        }
    }

    /** Connexion Google ou Apple par le navigateur (PKCE) : l'adresse à ouvrir, le secret reste ici. */
    fun browserUrl(provider: String): String {
        val random = ByteArray(48).also { java.security.SecureRandom().nextBytes(it) }
        val verifier = base64Url(random)
        prefs.syncVerifier = verifier
        val challenge = base64Url(java.security.MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return baseUrl.trimEnd('/') + "/auth/v1/authorize?provider=" + provider +
            "&redirect_to=" + java.net.URLEncoder.encode(REDIRECT, "UTF-8") +
            "&code_challenge=" + challenge + "&code_challenge_method=s256"
    }

    suspend fun exchange(code: String) {
        val r = post("/auth/v1/token?grant_type=pkce", JSONObject().put("auth_code", code).put("code_verifier", prefs.syncVerifier), null)
        store(r)
        prefs.syncVerifier = ""
        prefs.syncEmail = r.optJSONObject("user")?.optString("email").orEmpty()
    }

    /** Supprime le compte et tout ce qu'il contient sur le serveur (fonction `delete_account` du schéma). */
    suspend fun deleteAccount() {
        post("/rest/v1/rpc/delete_account", JSONObject(), token())
    }

    /** Jeton d'accès valable, rafraîchi si besoin. */
    suspend fun token(): String {
        if (prefs.syncRefreshToken.isBlank()) throw SyncException(tr("Pas connecté", "Not signed in"))
        if (prefs.syncAccessToken.isNotBlank() && now() < prefs.syncExpiresAt - 60_000) return prefs.syncAccessToken
        val r = post("/auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", prefs.syncRefreshToken), null)
        store(r)
        return prefs.syncAccessToken
    }

    fun signOut() = prefs.clearSyncSession()

    private fun base64Url(bytes: ByteArray) =
        android.util.Base64.encodeToString(bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)

    private fun store(r: JSONObject) {
        prefs.syncAccessToken = r.getString("access_token")
        prefs.syncRefreshToken = r.getString("refresh_token")
        prefs.syncExpiresAt = now() + r.optLong("expires_in", 3600) * 1000
        r.optJSONObject("user")?.optString("id")?.takeIf { it.isNotBlank() }?.let { prefs.syncUserId = it }
    }

    private suspend fun post(path: String, body: JSONObject, bearer: String?): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(baseUrl.trimEnd('/') + path)
            .header("apikey", anonKey)
            .apply { bearer?.let { header("Authorization", "Bearer $it") } }
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = runCatching { JSONObject(text).let { it.optString("msg").ifBlank { it.optString("error_description") } } }.getOrNull().orEmpty()
                throw SyncException(msg.ifBlank { app.nutkin.core.tr("Erreur ${resp.code}", "Error ${resp.code}") }, resp.code)
            }
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }
    }

    companion object {
        const val REDIRECT = "nutkin://auth"
    }
}
