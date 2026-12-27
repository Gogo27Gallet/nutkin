package app.nutkin.data

import app.nutkin.core.FetchResult
import app.nutkin.core.Geocoder
import app.nutkin.core.LinkExtractor
import app.nutkin.core.MetadataFetcher
import app.nutkin.core.MetadataParser
import app.nutkin.core.Place
import app.nutkin.core.PlaceCandidate
import app.nutkin.core.PlaceKind
import app.nutkin.core.PlaceChoice
import app.nutkin.core.PlaceChoices
import app.nutkin.core.PlaceExtractor
import app.nutkin.core.PlaceSource
import app.nutkin.core.PlaceStatus
import app.nutkin.core.Platform
import app.nutkin.core.PlatformDetector
import app.nutkin.core.UrlNormalizer
import kotlinx.coroutines.withTimeoutOrNull

/** Ranger un lien collé dans l'app (onboarding, bouton « Ajouter ») : même chaîne que la feuille de partage. */
class LinkSaver(private val repo: SaveRepository, private val fetcher: MetadataFetcher) {

    sealed interface Result {
        data class Done(val outcome: SaveOutcome) : Result
        data object NoLink : Result
    }

    /**
     * [enrichBudgetMs] : temps laissé au géocodage avant de rendre la main (le reste se fait en arrière-plan) ;
     * l'import en masse passe 0. [ignoreLimit] : l'import gère lui-même sa limite gratuite.
     */
    suspend fun save(text: String, collectionId: Long? = null, enrichBudgetMs: Long = ENRICH_BUDGET_MS, ignoreLimit: Boolean = false, savedAt: Long? = null): Result {
        val raw = LinkExtractor.firstUrl(text, lenient = true) ?: return Result.NoLink
        val platform = PlatformDetector.detect(raw)
        var url = UrlNormalizer.normalize(raw, platform)
        repo.findByUrl(url)?.let { return Result.Done(SaveOutcome.Duplicate(it.id)) }
        val caption = LinkExtractor.textAround(text, raw)
        val result = withTimeoutOrNull(12_000) { fetcher.fetch(url, platform) }
        val md = (result as? FetchResult.Success)?.metadata
        // les exports TikTok ne donnent que l'identifiant : le vrai lien (avec le créateur) une fois l'auteur connu
        if ("/@/video/" in url) md?.author?.trim()?.removePrefix("@")?.takeIf { it.matches(Regex("[A-Za-z0-9._]+")) }?.let { a ->
            url = url.replace("/@/video/", "/@$a/video/")
            repo.findByUrl(url)?.let { return Result.Done(SaveOutcome.Duplicate(it.id)) }
        }
        val title = md?.title ?: caption.takeIf { it.isNotBlank() }?.let { MetadataParser.deriveTitle(it) }.orEmpty()

        // tous les lieux de la vidéo ; ceux qui ne sont pas géocodés à temps le seront en arrière-plan
        val allText = listOfNotNull(md?.title, md?.caption, caption).filter { it.isNotBlank() }.distinct().joinToString("\n")
        val found = PlaceExtractor.extractAll(allText, poi = md?.place, poiSource = if (platform == Platform.TikTok) PlaceSource.TIKTOK_POI else PlaceSource.PAGE, author = md?.author, transcript = md?.transcript.orEmpty())
        val ai = repo.aiAnalysis("${md?.title.orEmpty()} ${md?.caption.orEmpty()} $caption", url, found.map { it.name }.take(12))
        val doubtful = ai?.placeScores?.filterValues { it < app.nutkin.core.ai.AiChooser.PLACE_MIN_P }?.keys?.map { PlaceCandidate(it).key }?.toSet().orEmpty()
        val aiPlaces = ai?.places.orEmpty().filter { it.name.isNotBlank() }.map { ap ->
            val ctx = ap.city.ifBlank { ap.country }.takeIf { it.isNotBlank() && !it.equals(ap.name, true) }?.let { Place(it) }
            PlaceCandidate(
                name = ap.name, kind = if (ap.venue) PlaceKind.VENUE else PlaceKind.AREA, confidence = 0.8f, source = PlaceSource.AI,
                context = ctx, contextIsCountry = ap.city.isBlank() && ap.country.isNotBlank(),
            )
        }.filter { a -> found.none { it.key == a.key } }
        // une ville ou un pays n'est jamais écarté par l'IA (elle juge des adresses précises) : la vidéo garderait sinon son épingle
        val kept = found.filter { it.kind == PlaceKind.AREA || it.key !in doubtful }
        val choices = enrichSelected(repo.geocoder, PlaceChoices.fromCandidates(kept + aiPlaces), enrichBudgetMs)
        val places = PlaceChoices.selected(choices)

        val auto = if (collectionId == null) {
            repo.suggestPlaylist("${md?.title.orEmpty()} ${md?.caption.orEmpty()} $caption", places.firstOrNull()?.name, places.map { it.displayCategory }, url, found.map { it.name }.take(12))
        } else null
        val outcome = repo.save(
            Draft(
                url = url, platform = platform, title = title, caption = md?.caption ?: caption,
                author = md?.author.orEmpty(), thumbnailUrl = md?.thumbnailUrl, place = places.firstOrNull()?.toPlace(),
                places = places, collectionId = collectionId ?: auto?.id, createdAt = savedAt,
                music = md?.music.orEmpty(), transcript = md?.transcript.orEmpty(),
                metaStatus = when {
                    md != null -> MetaStatus.DONE
                    result is FetchResult.Failure && !result.offline -> MetaStatus.FAILED
                    else -> MetaStatus.PENDING
                },
            ),
            ignoreLimit = ignoreLimit,
        )
        return Result.Done(outcome)
    }

    companion object {
        const val ENRICH_BUDGET_MS = 6_000L

        /**
         * Géocode les lieux cochés un par un (Nominatim : 1 requête/s) pendant au plus [budgetMs] ; ce qui n'a pas
         * abouti reste en attente (LOADING) et sera repris par [EnrichWorker]. [onUpdate] reçoit la liste après chaque lieu.
         */
        suspend fun enrichSelected(
            geocoder: Geocoder,
            start: List<PlaceChoice>,
            budgetMs: Long,
            onUpdate: (List<PlaceChoice>) -> Unit = {},
        ): List<PlaceChoice> {
            var list = start
            withTimeoutOrNull(budgetMs) {
                for (key in start.filter { it.selected && it.status == PlaceStatus.LOADING }.map { it.key }) {
                    val c = list.firstOrNull { it.key == key } ?: continue
                    val r = geocoder.enrich(c.candidate)
                    list = PlaceChoices.apply(list, key, r)
                    onUpdate(list)
                }
            }
            return list
        }
    }
}
