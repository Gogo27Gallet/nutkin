package app.nutkin.ui.map

import java.util.concurrent.TimeUnit

/**
 * Politique du cache disque des fonds de carte (logique pure, testée en JVM). Trois idées :
 *
 * - une seule entrée par adresse (la clé de cache d'OkHttp est l'adresse complète ; les en-têtes `Vary` sont retirés
 *   des réponses, sinon le préchargement et la WebView, qui n'envoient pas les mêmes en-têtes, auraient chacun la leur) ;
 * - « sers vite, rafraîchis après » : une entrée du cache est toujours servie tout de suite, même vieille ; si elle a plus
 *   de [Kind.refreshAfterMs] on la revalide en arrière-plan (requête conditionnelle), si elle a plus de [Kind.hardMaxMs]
 *   on passe d'abord par le réseau (et on retombe sur l'ancienne copie s'il échoue) ;
 * - une taille bornée à l'espace disque libre ([cacheBytes]).
 */
internal object MapCachePolicy {
    /** Ce qu'on met en cache : les tuiles changent rarement (imagerie, tuiles versionnées), le style et ses annexes plus souvent. */
    enum class Kind(val freshSeconds: Long, val refreshAfterMs: Long, val hardMaxMs: Long) {
        /** Tuiles satellite et vectorielles. */
        TILE(TimeUnit.DAYS.toSeconds(30), TimeUnit.DAYS.toMillis(7), TimeUnit.DAYS.toMillis(180)),
        /** Style, TileJSON, sprites, polices. */
        META(TimeUnit.HOURS.toSeconds(12), TimeUnit.HOURS.toMillis(12), TimeUnit.DAYS.toMillis(14)),
    }

    /** Que faire d'une requête de la WebView, selon ce que le cache contient. */
    enum class Use {
        /** Servir la copie du cache, sans réseau. */
        CACHE,
        /** Servir la copie du cache tout de suite et la revalider en arrière-plan. */
        CACHE_AND_REFRESH,
        /** Rien en cache : réseau. */
        NETWORK,
        /** Copie trop vieille : réseau d'abord, ancienne copie si le réseau échoue. */
        NETWORK_OR_CACHE,
    }

    /** [ageMs] : âge de la copie en cache (null = absente). Hors ligne, la copie sert toujours, quel que soit son âge. */
    fun decide(kind: Kind, ageMs: Long?, online: Boolean): Use = when {
        ageMs == null -> Use.NETWORK
        !online -> Use.CACHE
        ageMs < kind.refreshAfterMs -> Use.CACHE
        ageMs < kind.hardMaxMs -> Use.CACHE_AND_REFRESH
        else -> Use.NETWORK_OR_CACHE
    }

    /** Style, TileJSON, sprites et polices (`.json`, `/styles/`, `/sprites/`, `/fonts/`, `/planet`) ; tout le reste est une tuile. */
    fun kind(path: String): Kind {
        val p = path.lowercase().trimEnd('/')
        return if (p.endsWith(".json") || p.contains("/styles/") || p.contains("/sprites/") || p.contains("/fonts/") || p.endsWith("/planet")) Kind.META else Kind.TILE
    }

    /** Durée de fraîcheur écrite dans la réponse : celle du serveur si elle est plus longue que la nôtre, jamais moins. */
    fun freshSeconds(kind: Kind, serverMaxAge: Long?): Long = maxOf(kind.freshSeconds, serverMaxAge ?: 0L)

    private val MAX_AGE = Regex("""max-age\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)

    /** `max-age` d'un en-tête `Cache-Control` (null si absent ou illisible). */
    fun maxAge(cacheControl: String?): Long? = cacheControl?.let { MAX_AGE.find(it)?.groupValues?.get(1)?.toLongOrNull() }

    const val MIN_CACHE_BYTES = 64L * 1024 * 1024
    const val MAX_CACHE_BYTES = 256L * 1024 * 1024
    /** Sous ce seuil d'espace libre, le cache est vidé (le téléphone est presque plein : on rend l'espace). */
    const val PURGE_BELOW_FREE_BYTES = 150L * 1024 * 1024

    /**
     * Taille du cache disque : un huitième de l'espace libre, entre 64 et 256 Mo (téléphone bien rempli : 64 Mo ;
     * 2 Go libres ou plus : 256 Mo). OkHttp évince les entrées les plus anciennes au-delà.
     */
    fun cacheBytes(freeBytes: Long): Long =
        if (freeBytes <= 0) MIN_CACHE_BYTES else (freeBytes / 8).coerceIn(MIN_CACHE_BYTES, MAX_CACHE_BYTES)

    fun shouldPurge(freeBytes: Long): Boolean = freeBytes in 1 until PURGE_BELOW_FREE_BYTES
}
