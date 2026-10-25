package app.nutkin.core

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Passe de vérification sur de vrais liens, avec le même code que la feuille de partage.
 * Désactivée par défaut (réseau) :  ./gradlew :app:testDebugUnitTest -Dlinkcheck=true --tests '*LiveLinkCheck*'
 * Ajoute tes propres liens dans app/src/test/resources/links.txt (un par ligne).
 */
class LiveLinkCheck {

    @Test fun real_links() {
        assumeTrue("linkcheck non demandé", System.getProperty("linkcheck") == "true")
        val links = javaClass.getResource("/links.txt")!!.readText().lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val fetcher = MetadataFetcher()
        println("\n=== LIVE LINK CHECK ===")
        var ok = 0
        links.forEach { raw ->
            val url = LinkExtractor.firstUrl(raw) ?: raw
            val platform = PlatformDetector.detect(url)
            val clean = UrlNormalizer.normalize(url, platform)
            val t0 = System.currentTimeMillis()
            val r = runBlocking { fetcher.fetch(clean, platform) }
            val ms = System.currentTimeMillis() - t0
            when (r) {
                is FetchResult.Success -> {
                    ok++
                    val m = r.metadata
                    val place = m.place ?: PlaceExtractor.fromCaption(m.caption)
                    println("OK   %-9s %5d ms  via %-12s titre=%s | image=%s | lieu=%s".format(
                        platform.label, ms, r.source, m.title?.take(50)?.let { "\"$it\"" } ?: "-", if (m.thumbnailUrl != null) "oui" else "non", place?.name ?: "-"))
                }
                is FetchResult.Failure -> println("ECHEC %-9s %5d ms  %s%s  -> %s".format(
                    platform.label, ms, r.reason, if (r.offline) " (réseau)" else "", clean))
            }
        }
        println("=== $ok/${links.size} avec aperçu ===\n")
    }
}
