package app.nutkin.core

/**
 * Relit une valeur voilée à la compilation (voir app/build.gradle.kts), pour qu'elle ne se lise pas dans l'APK.
 * Ce n'est pas un coffre : qui démonte le programme retrouve le masque. La vraie protection d'une clé est un serveur.
 */
object Veil {
    private val pad = "reserve-d-ecureuil".toByteArray()

    fun reveal(veiled: String): String {
        val data = runCatching { java.util.Base64.getDecoder().decode(veiled) }.getOrNull() ?: return ""
        return String(ByteArray(data.size) { (data[it].toInt() xor pad[it % pad.size].toInt()).toByte() })
    }
}
