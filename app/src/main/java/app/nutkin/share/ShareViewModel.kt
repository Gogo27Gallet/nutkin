package app.nutkin.share

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.nutkin.core.EnrichResult
import app.nutkin.core.FetchResult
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
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.Draft
import app.nutkin.data.MetaStatus
import app.nutkin.data.Prefs
import app.nutkin.data.SaveOutcome
import app.nutkin.data.SaveRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { Ready, Saved, Duplicate, Limit, NoLink }
enum class Fetch { Loading, Done, Failed, Offline }

data class ShareState(
    val phase: Phase = Phase.Ready,
    val url: String = "",
    val platform: Platform = Platform.Web,
    val title: String = "",
    val caption: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    val music: String = "",
    val transcript: String = "",
    val fetch: Fetch = Fetch.Loading,
    /** Lieu principal (premier lieu coché), pour l'affichage à un seul lieu. Null si aucun lieu coché. */
    val place: Place? = null,
    /**
     * Tous les lieux repérés dans la vidéo, dans l'ordre : cochés ou non, avec l'état de leur géocodage
     * (LOADING → DONE/FAILED, mis à jour au fil des réponses). Seuls les cochés sont rangés.
     */
    val places: List<PlaceChoice> = emptyList(),
    val collections: List<CollectionWithCount> = emptyList(),
    val collectionId: Long? = null,
    val saving: Boolean = false,
    /** Mot ou hashtag qui a fait choisir la playlist (« #recette »), pour le dire à l'écran. */
    val autoReason: String? = null,
) {
    val collection: CollectionWithCount? get() = collections.firstOrNull { it.id == collectionId }

    /** « On a trouvé 4 lieux » / « On a trouvé 1 lieu » ; null sans lieu. */
    val placeSummary: String? get() = PlaceChoices.summary(places)

    val selectedPlaces: List<PlaceChoice> get() = places.filter { it.selected }

    /** Au moins un lieu coché est encore en cours de géocodage. */
    val placesLoading: Boolean get() = places.any { it.selected && it.status == PlaceStatus.LOADING }
}

class ShareViewModel(
    private val repo: SaveRepository,
    private val fetcher: MetadataFetcher,
    private val prefs: Prefs,
    sharedText: String?,
    subject: String?,
) : ViewModel() {

    private val _state = MutableStateFlow(ShareState())
    val state: StateFlow<ShareState> = _state.asStateFlow()

    /** Légende envoyée avec le lien (TikTok met le texte avant l'URL). */
    private val sharedCaption: String
    private var titleEdited = false
    private var placeRemoved = false
    private var playlistEdited = false
    private var fetchJob: Job? = null
    private var enrichJob: Job? = null
    /** Lieux retirés par l'utilisateur (clés) : un nouvel aperçu ne les fait pas revenir. */
    private val removedKeys = HashSet<String>()
    /** Lieux déjà envoyés au géocodage (clés). */
    private val tried = HashSet<String>()

    init {
        val url = LinkExtractor.firstUrl(sharedText) ?: LinkExtractor.firstUrl(subject)
        sharedCaption = listOfNotNull(
            LinkExtractor.textAround(sharedText, url),
            subject?.takeIf { LinkExtractor.firstUrl(it) == null },
        ).joinToString(" ")
        if (url == null) {
            _state.value = ShareState(phase = Phase.NoLink)
        } else {
            val platform = PlatformDetector.detect(url)
            val clean = UrlNormalizer.normalize(url, platform)
            _state.value = ShareState(url = clean, platform = platform).withPlaces(PlaceChoices.fromCandidates(PlaceExtractor.extractAll(sharedCaption)))
            viewModelScope.launch {
                repo.ensureCollections()
                val cols = repo.observeCollections().first()
                val last = prefs.lastCollection.takeIf { id -> cols.any { it.id == id } } ?: cols.lastOrNull()?.id
                _state.update { it.copy(collections = cols, collectionId = last) }
                autoPlaylist()
                val existing = repo.findByUrl(clean)
                // déjà rangé : on dit où (« Déjà rangé dans 🍝 À cuisiner »), sans rien recréer
                if (existing != null) _state.update { it.copy(phase = Phase.Duplicate, title = existing.title, collectionId = existing.collectionId ?: it.collectionId, autoReason = null) }
                else startFetch(clean, platform)
            }
        }
    }

    /** Le lieu principal suit toujours la liste (premier lieu coché). */
    private fun ShareState.withPlaces(list: List<PlaceChoice>): ShareState =
        copy(places = list, place = if (placeRemoved) null else list.firstOrNull { it.selected }?.candidate?.toPlace())

    private fun setPlaces(transform: (List<PlaceChoice>) -> List<PlaceChoice>) = _state.update { it.withPlaces(transform(it.places)) }

    private fun startFetch(url: String, platform: Platform) {
        fetchJob = viewModelScope.launch {
            val result = withTimeoutOrNull(FETCH_TIMEOUT_MS) { fetcher.fetch(url, platform) }
            when (result) {
                is FetchResult.Success -> {
                    val md = result.metadata
                    _state.update {
                        it.copy(
                            fetch = Fetch.Done,
                            title = if (titleEdited) it.title else md.title.orEmpty(),
                            caption = md.caption.orEmpty(), author = md.author.orEmpty(), thumbnailUrl = md.thumbnailUrl,
                            music = md.music, transcript = md.transcript,
                        )
                    }
                    // tous les lieux du titre, de la légende, du texte partagé et de la balise de lieu de la page
                    val text = listOfNotNull(md.title, md.caption, sharedCaption).filter { it.isNotBlank() }.distinct().joinToString("\n")
                    val source = if (platform == Platform.TikTok) PlaceSource.TIKTOK_POI else PlaceSource.PAGE
                    val found = PlaceExtractor.extractAll(text, poi = md.place, poiSource = source, author = md.author, transcript = md.transcript)
                    setPlaces { PlaceChoices.merge(it, found, removedKeys) }
                }
                is FetchResult.Failure -> _state.update { it.copy(fetch = if (result.offline) Fetch.Offline else Fetch.Failed) }
                null -> _state.update { it.copy(fetch = Fetch.Offline) }
            }
            if (sharedCaption.isNotBlank() && !titleEdited && _state.value.title.isBlank()) {
                _state.update { it.copy(title = MetadataParser.deriveTitle(sharedCaption)) }
            }
            // Mots, hashtags et genres des lieux : « #recette » choisit « À cuisiner », 4 restos « Bonnes tables ».
            autoPlaylist()
            startEnrich()
        }
    }

    /**
     * Géocode les lieux cochés un par un (Nominatim, 1 requête/s), en publiant chaque résultat dès qu'il arrive.
     * Ne bloque jamais « Ranger » : ce qui n'est pas fini à l'enregistrement est repris en arrière-plan.
     */
    private fun startEnrich() {
        if (enrichJob?.isActive == true) return
        enrichJob = viewModelScope.launch {
            var changed = false
            while (true) {
                val next = _state.value.places.firstOrNull { it.selected && it.status == PlaceStatus.LOADING && it.key !in tried } ?: break
                tried += next.key
                val r = try { repo.geocoder.enrich(next.candidate) } catch (e: CancellationException) { throw e } catch (e: Exception) { EnrichResult.NotFound }
                setPlaces { PlaceChoices.apply(it, next.key, r) }
                changed = true
            }
            if (changed) autoPlaylist()
        }
    }

    fun onTitleChange(value: String) { titleEdited = true; _state.update { it.copy(title = value) } }
    fun onCollection(id: Long) {
        playlistEdited = true
        _state.update { it.copy(collectionId = id, autoReason = null) }
    }

    /** Coche / décoche le lieu [index] de [ShareState.places]. */
    fun onTogglePlace(index: Int) {
        if (index !in _state.value.places.indices) return
        placeRemoved = false
        setPlaces { PlaceChoices.toggle(it, index) }
        startEnrich()
        viewModelScope.launch { autoPlaylist() }
    }

    /** Retire le lieu [index] de la liste (il ne reviendra pas avec l'aperçu). */
    fun onRemovePlace(index: Int) {
        val c = _state.value.places.getOrNull(index) ?: return
        removedKeys += c.key
        setPlaces { PlaceChoices.remove(it, index) }
        viewModelScope.launch { autoPlaylist() }
    }

    /** Lieu cherché à la main (résultat de [app.nutkin.core.Geocoder.search]) : ajouté coché, puis enrichi. */
    fun onAddPlace(place: Place) {
        if (place.name.isBlank()) return
        placeRemoved = false
        val c = PlaceCandidate.fromPlace(place, PlaceSource.USER)
        removedKeys -= c.key
        tried -= c.key
        setPlaces { PlaceChoices.add(it, c) }
        startEnrich()
        viewModelScope.launch { autoPlaylist() }
    }

    /** Noms des lieux repérés par les règles locales (hors ajouts manuels) : l'IA dit lesquels sont de vrais lieux. */
    private fun aiPlaceCandidates(): List<String> =
        _state.value.places.filter { !it.userSet && it.candidate.source != PlaceSource.USER }.map { it.name }.take(12)

    /**
     * Après analyse IA : décoche d'office les lieux repérés que le modèle juge douteux, et ajoute ceux qu'il a lui-même
     * trouvés (fournisseurs qui extraient). Un lieu coché ou ajouté à la main n'est jamais touché.
     */
    private suspend fun applyAiToPlaces(names: List<String>) {
        val s = _state.value
        val result = repo.aiAnalysis("${s.title} ${s.caption} $sharedCaption", s.url, names) ?: return
        val low = result.placeScores.filterValues { it < app.nutkin.core.ai.AiChooser.PLACE_MIN_P }.keys.map { PlaceCandidate(it).key }.toSet()
        if (low.isNotEmpty()) setPlaces { list -> list.map { if (!it.userSet && it.key in low && it.selected && it.candidate.kind != PlaceKind.AREA) it.copy(selected = false) else it } }
        val fresh = result.places.filter { it.name.isNotBlank() }.map { ap ->
            val ctx = (ap.city.ifBlank { ap.country }).takeIf { it.isNotBlank() && !it.equals(ap.name, true) }?.let { Place(it) }
            PlaceCandidate(
                name = ap.name, kind = if (ap.venue) PlaceKind.VENUE else PlaceKind.AREA, confidence = 0.8f, source = PlaceSource.AI,
                context = ctx, contextIsCountry = ap.city.isBlank() && ap.country.isNotBlank(),
            )
        }.filter { it.key !in removedKeys }
        if (fresh.isEmpty()) return
        setPlaces { PlaceChoices.merge(it, fresh, removedKeys) }
        startEnrich()
    }

    private suspend fun autoPlaylist() {
        val names = aiPlaceCandidates()
        if (!playlistEdited) {
            val s = _state.value
            val cats = s.selectedPlaces.map { it.category }
            val m = repo.suggestPlaylist("${s.title} ${s.caption} $sharedCaption", if (placeRemoved) null else s.place?.name, cats, s.url, names)
            if (m != null && !playlistEdited) _state.update { it.copy(collectionId = m.id, autoReason = m.reason) }
        }
        applyAiToPlaces(names)
    }

    /** Crée une playlist sans quitter la feuille ; elle est aussitôt choisie. */
    fun createPlaylist(name: String, chosenEmoji: String? = null) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val used = _state.value.collections.map { it.emoji }.toSet()
            val emoji = chosenEmoji ?: app.nutkin.core.DefaultCollections.emojiChoices.firstOrNull { it !in used } ?: "🎬"
            val id = repo.createCollection(name, emoji)
            val cols = repo.observeCollections().first()
            playlistEdited = true
            _state.update { it.copy(collections = cols, collectionId = id, autoReason = null) }
        }
    }

    /** Ancienne API (un seul lieu affiché) : plus aucun lieu ne sera rangé. */
    fun removePlace() {
        placeRemoved = true
        setPlaces { list -> list.map { it.copy(selected = false, userSet = true) } }
    }

    /** Un tap range. Jamais bloqué par le réseau : si l'aperçu ou un lieu manque, il sera complété en arrière-plan. */
    fun onRanger() {
        val s = _state.value
        if (s.saving || s.phase != Phase.Ready) return
        _state.update { it.copy(saving = true) }
        fetchJob?.cancel()
        enrichJob?.cancel()
        viewModelScope.launch {
            val status = when (s.fetch) { Fetch.Done -> MetaStatus.DONE; Fetch.Failed -> MetaStatus.FAILED; else -> MetaStatus.PENDING }
            val title = s.title.ifBlank { sharedCaption.takeIf { it.isNotBlank() }?.let { MetadataParser.deriveTitle(it) }.orEmpty() }
            // l'état le plus récent : des géocodages ont pu aboutir depuis le tap
            val chosen = if (placeRemoved) emptyList() else PlaceChoices.selected(_state.value.places)
            val outcome = repo.save(
                Draft(
                    url = s.url, platform = s.platform, title = title, caption = s.caption.ifBlank { sharedCaption },
                    author = s.author, thumbnailUrl = s.thumbnailUrl, collectionId = s.collectionId,
                    place = chosen.firstOrNull()?.toPlace(), places = chosen, metaStatus = status, music = s.music, transcript = s.transcript,
                ),
            )
            s.collectionId?.let { prefs.lastCollection = it }
            app.nutkin.data.Analytics.feature("share")
            if (outcome is SaveOutcome.Saved) app.nutkin.data.Analytics.log("save_added", "platform" to s.platform, "via" to "share")
            val phase = when (outcome) {
                is SaveOutcome.Saved -> Phase.Saved
                is SaveOutcome.Duplicate -> Phase.Duplicate
                SaveOutcome.LimitReached -> Phase.Limit
            }
            val where = (outcome as? SaveOutcome.Duplicate)?.let { repo.get(it.id)?.collectionId }
            _state.update { it.copy(phase = phase, saving = false, collectionId = where ?: it.collectionId) }
        }
    }

    companion object { const val FETCH_TIMEOUT_MS = 12_000L }
}
