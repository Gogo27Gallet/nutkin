package app.nutkin.data

import android.content.Context
import app.nutkin.core.Telemetry
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener

/**
 * Affiliation par lien Play Store (…&referrer=utm_source%3DCODE) : lu une seule fois. Sans Play Store
 * (APK installé à la main), il ne se passe rien ; il reste le code à saisir.
 */
object InstallRef {
    fun read(context: Context) {
        val sp = context.getSharedPreferences("nutkin_install", Context.MODE_PRIVATE)
        if (sp.getBoolean("read", false)) return
        runCatching {
            val client = InstallReferrerClient.newBuilder(context).build()
            client.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(code: Int) {
                    if (code == InstallReferrerClient.InstallReferrerResponse.OK) {
                        val found = runCatching { client.installReferrer.installReferrer }.getOrNull()
                        val ref = found?.let(Telemetry::refFromReferrer)
                        if (ref != null && Analytics.ref.isEmpty()) Analytics.ref = ref
                        sp.edit().putBoolean("read", true).apply()
                    }
                    runCatching { client.endConnection() }
                }
                override fun onInstallReferrerServiceDisconnected() {}
            })
        }
    }
}
