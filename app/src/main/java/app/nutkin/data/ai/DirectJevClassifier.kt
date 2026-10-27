package app.nutkin.data.ai

import app.nutkin.core.tr
import app.nutkin.core.ai.AiClassifier
import app.nutkin.core.ai.AiQuotaException
import app.nutkin.core.ai.AiRequest
import app.nutkin.core.ai.AiResult
import app.nutkin.core.ai.JevDecisions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Raccourci de TEST : appelle Jev directement avec une clé OpenRouter lue dans local.properties (donc lisible dans l'APK).
 * Pour une vraie diffusion, utiliser [EdgeAiClassifier] (la clé reste sur le serveur).
 */
class DirectJevClassifier(
    http: OkHttpClient,
    private val apiKey: String,
    private val model: String = JevDecisions.DEFAULT_MODEL,
) : AiClassifier {
    private val client = http.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()

    override suspend fun analyze(req: AiRequest): AiResult? = withContext(Dispatchers.IO) {
        val built = JevDecisions.build(req, model)
        val call = Request.Builder().url(JevDecisions.ENDPOINT)
            .header("Authorization", "Bearer $apiKey")
            .post(built.body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(call).execute().use { r ->
            val body = r.body?.string().orEmpty()
            when {
                r.code == 429 || r.code == 402 -> throw AiQuotaException(if (r.code == 402) tr("Plus de crédits sur le compte IA", "The AI account is out of credits") else tr("Trop de demandes, réessaie plus tard", "Too many requests, try again later"))
                !r.isSuccessful -> null
                else -> JevDecisions.parse(body, built)
            }
        }
    }
}
