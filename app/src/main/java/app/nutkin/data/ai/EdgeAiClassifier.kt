package app.nutkin.data.ai

import app.nutkin.core.tr
import app.nutkin.core.ai.AiClassifier
import app.nutkin.core.ai.AiCodec
import app.nutkin.core.ai.AiQuotaException
import app.nutkin.core.ai.AiRequest
import app.nutkin.core.ai.AiResult
import app.nutkin.data.sync.SupabaseAuth
import app.nutkin.data.sync.SyncException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/** Appelle la fonction Supabase `classify` (supabase/functions/classify) : la clé du modèle reste côté serveur. */
class EdgeAiClassifier(
    http: OkHttpClient,
    private val baseUrl: String,
    private val anonKey: String,
    private val auth: SupabaseAuth,
) : AiClassifier {
    private val client = http.newBuilder().callTimeout(9, TimeUnit.SECONDS).readTimeout(9, TimeUnit.SECONDS).build()

    override suspend fun analyze(req: AiRequest): AiResult? = withContext(Dispatchers.IO) {
        val token = auth.token()
        val call = Request.Builder().url(baseUrl.trimEnd('/') + "/functions/v1/classify")
            .header("apikey", anonKey).header("Authorization", "Bearer $token")
            .post(AiCodec.requestJson(req).toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(call).execute().use { r ->
            val body = r.body?.string().orEmpty()
            when {
                r.code == 429 -> throw AiQuotaException()
                r.code == 401 || r.code == 403 -> throw SyncException(tr("Reconnecte-toi pour utiliser l'IA", "Sign in again to use AI"), r.code)
                !r.isSuccessful -> null
                else -> AiCodec.parse(body)
            }
        }
    }
}
