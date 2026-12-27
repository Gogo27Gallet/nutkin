package app.nutkin.data

import app.nutkin.core.tr
import android.content.Context
import androidx.room.withTransaction
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.nutkin.core.DefaultCollections
import app.nutkin.core.EnrichResult
import app.nutkin.core.Gazetteer
import app.nutkin.core.Geocoder
import app.nutkin.core.Metadata
import app.nutkin.core.Place
import app.nutkin.core.PlaceCandidate
import app.nutkin.core.PlaceCategory
import app.nutkin.core.PlaceDetails
import app.nutkin.core.PlaceExtractor
import app.nutkin.core.PlaceKind
import app.nutkin.core.PlaceSource
import app.nutkin.core.Platform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

const val FREE_LIMIT = 30

data class Draft(
    val url: String,
    val platform: Platform,
    val title: String = "",
    val caption: String = "",
    val author: String = "",
    val thumbnailUrl: String? = null,
    val note: String = "",
    val collectionId: Long? = null,
    /** Ancienne API : un seul lieu. Ignoré si [places] n'est pas vide. */
    val place: Place? = null,
    val metaStatus: String = MetaStatus.PENDING,
    /** Lieux retenus (dans l'ordre ; le premier devient le lieu principal), géocodés ou non. */
    val places: List<PlaceCandidate> = emptyList(),
    /** Date d'enregistrement d'origine (import : quand tu l'avais gardée sur TikTok, Insta…) ; null = maintenant. */
    val createdAt: Long? = null,
    val music: String = "",
    val transcript: String = "",
)

/** Un lieu enregistré et sa distance (km) au point demandé. */
data class NearPlace(val item: PlaceWithSave, val distanceKm: Double)

sealed interface SaveOutcome {
    data class Saved(val id: Long) : SaveOutcome
    data class Duplicate(val id: Long) : SaveOutcome
    data object LimitReached : SaveOutcome
}

class SaveRepository(
    private val context: Context,
    private val db: NutkinDb,
    private val prefs: Prefs,
    private val http: OkHttpClient,
    val geocoder: Geocoder = Geocoder(http),
    /** Dictionnaire des villes (remplaçable en test). */
    private val gazetteer: () -> Gazetteer? = { Gazetteer.default },
    /** Programme le travail de fond d'une sauvegarde ; par défaut WorkManager (remplaçable en test). */
    private val enqueueEnrich: ((Long) -> Unit)? = null,
) {
    private val saves get() = db.saves()
    private val collections get() = db.collections()
    private val tombstones get() = db.tombstones()
    private val places get() = db.places()

    /** Toute modification passe par ici : la date de dernière modification sert à la synchro. */
    private suspend fun SaveDao.put(s: SaveEntity) { update(s.copy(updatedAt = System.currentTimeMillis())); onChanged() }

    /** Notifié après chaque écriture locale ; la synchro s'y branche. */
    var onChanged: () -> Unit = {}

    val isPro get() = prefs.isPro
    fun observeAll(): Flow<List<SaveEntity>> = saves.observeAll()
    fun observeOnMap(): Flow<List<SaveEntity>> = saves.observeOnMap()
    fun observeCount(): Flow<Int> = saves.observeCount()
    fun observe(id: Long): Flow<SaveEntity?> = saves.observe(id)
    suspend fun get(id: Long) = saves.get(id)
    suspend fun count() = saves.count()
    suspend fun findByUrl(url: String) = saves.findByUrl(url)

    fun search(query: String): Flow<List<SaveEntity>> {
        val match = ftsQuery(query) ?: return saves.observeAll()
        return saves.search(match)
    }

    // ---------- collections ----------

    /** Crée les collections de départ d'après les envies choisies à l'onboarding (une seule fois). */
    suspend fun seedCollections(goalKeys: Collection<String>) = db.withTransaction {
        if (collections.count() > 0) return@withTransaction
        DefaultCollections.ordered(goalKeys).forEachIndexed { i, d ->
            collections.insert(CollectionEntity(name = d.name, emoji = d.emoji, slug = d.key, position = i, uid = "default-${d.key}", updatedAt = SEED_UPDATED_AT))
        }
        val inbox = DefaultCollections.inbox
        collections.insert(CollectionEntity(name = inbox.name, emoji = inbox.emoji, position = DefaultCollections.INBOX_POSITION, uid = "default-inbox", updatedAt = SEED_UPDATED_AT))
        prefs.seeded = true
    }

    suspend fun ensureCollections() { if (collections.count() == 0) seedCollections(prefs.goals) }

    suspend fun collectionList() = collections.getAll()

    /**
     * Playlist proposée d'après les mots et hashtags d'un texte (« #recette » : À cuisiner).
     * Les catégories à la demande ([DefaultCollections.onDemand] : Gaming, Animaux…) concourent aussi ; si l'une gagne
     * sans exister encore, elle est créée ici (avant « En vrac ») et son id est rendu. Une catégorie supprimée par
     * l'utilisateur (tombstone encore présent) n'est pas recréée.
     */
    suspend fun suggestPlaylist(
        text: String?,
        place: String? = null,
        categories: Collection<PlaceCategory> = emptyList(),
        url: String? = null,
        placeCandidates: List<String> = emptyList(),
    ): app.nutkin.core.Playlists.Match? {
        val all = collections.getAll()
        // « Ajout automatique » coupé : la playlist ne reçoit rien d'elle-même ; une condition « à exclure » l'écarte
        val rules = all.associate { it.id to app.nutkin.core.PlaylistRules.decode(it.rules) }
        val body = listOfNotNull(text, place).joinToString("\n")
        val open = all.filter { it.position != DefaultCollections.INBOX_POSITION }.filter { c ->
            val r = rules.getValue(c.id)
            r.autoAdd && !r.excludes(body)
        }
        val real = open.map { app.nutkin.core.Playlists.Candidate(it.id, it.slug, it.name) }
        val deleted = DefaultCollections.onDemand.map { it.key }.filter { tombstones.find("default-$it") != null }
        val virtual = app.nutkin.core.Playlists.virtualCandidates(all.map { it.slug }.filter { it.isNotEmpty() } + deleted)
        // une condition « à inclure » remplie l'emporte sur les mots-clés (c'est la personne qui l'a écrite)
        val byRule = open.firstNotNullOfOrNull { c -> rules.getValue(c.id).includeHit(body)?.let { app.nutkin.core.Playlists.Match(c.id, it, c.slug) } }
        val found = byRule ?: app.nutkin.core.Playlists.suggest(text, real + virtual, place)
        val local = if (byRule != null) byRule else byPlaceCategories(found, categories, real)
        val m = aiMatch(text, url, real, virtual, local, placeCandidates) ?: local ?: return null
        if (!m.virtual) return m
        val def = DefaultCollections.onDemand.firstOrNull { it.key == m.key } ?: return null
        val id = db.withTransaction {
            val now = collections.getAll()
            now.firstOrNull { it.slug == def.key }?.id ?: collections.findByUid("default-${def.key}")?.id ?: run {
                val position = (now.filter { it.position != DefaultCollections.INBOX_POSITION }.maxOfOrNull { it.position } ?: -1) + 1
                collections.insert(CollectionEntity(name = def.name, emoji = def.emoji, slug = def.key, position = position, uid = "default-${def.key}"))
            }
        }
        onChanged()
        return m.copy(id = id, virtual = false)
    }
    // ---------- tri assisté par IA (optionnel) ----------

    /** Fourni par l'application quand un serveur est configuré ; sans lui (ou sans l'option), tout reste local. */
    var ai: app.nutkin.core.ai.AiClassifier? = null
    /** Vrai quand le quota du jour a été atteint : l'interface peut le dire. */
    @Volatile var aiQuotaHit: Boolean = false
    val aiAvailable: Boolean get() = ai != null
    /** Faux avec la clé directe (test) : pas besoin de compte pour utiliser l'IA. */
    var aiNeedsAccount: Boolean = true
    /** Noisettes et série (absent dans les tests unitaires de la base). */
    var game: GameStore? = null
    private val aiCache = object : LinkedHashMap<String, app.nutkin.core.ai.AiResult?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, app.nutkin.core.ai.AiResult?>?) = size > 32
    }

    private suspend fun aiCategories(): List<app.nutkin.core.ai.AiCategory> {
        val all = collections.getAll()
        // chaque playlist avec sa description et ses conditions ; celles sans ajout automatique ne sont pas proposées
        val real = all.filter { it.position != DefaultCollections.INBOX_POSITION }
            .mapNotNull { c ->
                val r = app.nutkin.core.PlaylistRules.decode(c.rules)
                if (!r.autoAdd) null else app.nutkin.core.ai.AiCategory("c:${c.id}", c.name, r.aiHint(DefaultCollections.hintFor(c.slug)))
            }
        val have = all.map { it.slug }.filter { it.isNotEmpty() }
        val virtual = DefaultCollections.onDemand.filter { it.key !in have }.map { app.nutkin.core.ai.AiCategory("v:${it.key}", it.name, it.hint) }
        return real + virtual
    }

    /** Analyse (mise en cache) : probabilités par playlist + lieux cités. Null si l'IA est désactivée ou injoignable. */
    suspend fun aiAnalysis(text: String, url: String? = null, placeCandidates: List<String> = emptyList()): app.nutkin.core.ai.AiResult? {
        val c = ai ?: return null
        if (!prefs.aiEnabled || text.isBlank()) return null
        val key = (url ?: "") + "|" + text.hashCode() + "|" + placeCandidates.hashCode()
        synchronized(aiCache) { if (aiCache.containsKey(key)) return aiCache[key] }
        val result = try {
            c.analyze(app.nutkin.core.ai.AiRequest(text = text, url = url, categories = aiCategories(), placeCandidates = placeCandidates))
        } catch (e: app.nutkin.core.ai.AiQuotaException) {
            aiQuotaHit = true; null
        } catch (e: Exception) {
            return null // réseau, serveur : on ne met pas en cache, on réessaiera
        }
        synchronized(aiCache) { aiCache[key] = result }
        return result
    }

    private suspend fun aiMatch(
        text: String?,
        url: String?,
        real: List<app.nutkin.core.Playlists.Candidate>,
        virtual: List<app.nutkin.core.Playlists.Candidate>,
        local: app.nutkin.core.Playlists.Match?,
        placeCandidates: List<String>,
    ): app.nutkin.core.Playlists.Match? {
        val result = aiAnalysis(text.orEmpty(), url, placeCandidates) ?: return null
        val allowed = real.map { "c:${it.id}" } + virtual.map { "v:${it.key}" }
        val localRef = local?.let { if (it.virtual) "v:${it.key}" else "c:${it.id}" }
        val (ref, p) = app.nutkin.core.ai.AiChooser.choose(result, allowed.toSet(), localRef) ?: return null
        val reason = app.nutkin.core.ai.AiChooser.reason(p)
        return if (ref.startsWith("v:")) {
            val cand = virtual.firstOrNull { "v:${it.key}" == ref } ?: return null
            app.nutkin.core.Playlists.Match(cand.id, reason, cand.key, virtual = true)
        } else {
            val cand = real.firstOrNull { "c:${it.id}" == ref } ?: return null
            app.nutkin.core.Playlists.Match(cand.id, reason, cand.key)
        }
    }

    /**
     * Les genres des lieux affinent le tri : des restos/cafés/bars → « Bonnes tables » (même si les mots disaient
     * « Escapades », ou « À cuisiner » avec au moins deux adresses) ; des villes, plages, musées → « Escapades » quand
     * les mots ne disent rien.
     */
    private fun byPlaceCategories(
        m: app.nutkin.core.Playlists.Match?,
        categories: Collection<PlaceCategory>,
        real: List<app.nutkin.core.Playlists.Candidate>,
    ): app.nutkin.core.Playlists.Match? {
        val key = PlaceCategory.playlistKey(categories) ?: return m
        val target = real.firstOrNull { it.key == key } ?: return m
        val food = categories.count { it.family == PlaceCategory.Family.FOOD }
        val override = m == null ||
            (key == "tables" && m.key == "escapades") ||
            (key == "tables" && m.key == "cuisine" && food >= 2)
        if (!override) return m
        val top = categories.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: return m
        return app.nutkin.core.Playlists.Match(target.id, "${top.emoji} ${top.label}", target.key)
    }

    suspend fun inboxId(): Long? = collections.getAll().lastOrNull()?.id
    fun observeCollections() = collections.observeAll()
    fun observeCollection(id: Long) = collections.observe(id)
    fun observeInCollection(id: Long) = saves.observeInCollection(id)

    suspend fun createCollection(name: String, emoji: String, rules: app.nutkin.core.PlaylistRules = app.nutkin.core.PlaylistRules()): Long {
        val position = collections.getAll().count { it.position != DefaultCollections.INBOX_POSITION }
        Analytics.feature("new_playlist")
        return collections.insert(CollectionEntity(name = name.trim(), emoji = emoji, position = position, rules = rules.encode())).also { onChanged() }
    }

    suspend fun editCollection(id: Long, name: String, emoji: String) { collections.update(id, name.trim(), emoji); onChanged() }

    suspend fun editCollection(id: Long, name: String, emoji: String, rules: app.nutkin.core.PlaylistRules) {
        collections.update(id, name.trim(), emoji, rules.encode()); onChanged()
    }

    suspend fun deleteCollection(id: Long) {
        val inbox = inboxId()
        db.withTransaction {
            if (inbox != null && inbox != id) {
                saves.getAll().filter { it.collectionId == id }.forEach { saves.put(it.copy(collectionId = inbox)) }
            } else {
                collections.release(id)
            }
            collections.getAll().firstOrNull { it.id == id }?.let { tombstones.insert(TombstoneEntity(it.uid, "collection")) }
            collections.delete(id)
        }
        onChanged()
    }

    // ---------- sauvegarde ----------

    /** Ne dépend jamais du réseau : l'aperçu manquant est complété plus tard par [EnrichWorker]. */
    suspend fun save(draft: Draft, ignoreLimit: Boolean = false): SaveOutcome {
        saves.findByUrl(draft.url)?.let { return SaveOutcome.Duplicate(it.id) }
        if (!ignoreLimit && !prefs.isPro.value && prefs.limitEnabled && saves.count() >= FREE_LIMIT) return SaveOutcome.LimitReached
        ensureCollections()
        val list = draft.places.ifEmpty { listOfNotNull(draft.place?.let { PlaceCandidate.fromPlace(it, PlaceSource.USER, gazetteer()) }) }
        val p = list.firstOrNull()?.let { c -> c.toPlace().let { pl -> pl.copy(address = pl.address.ifBlank { c.details?.address.orEmpty() }) } }
        val id = saves.insert(
            SaveEntity(
                url = draft.url,
                platform = draft.platform.name,
                title = draft.title.trim(),
                caption = draft.caption,
                author = draft.author,
                thumbnailUrl = draft.thumbnailUrl,
                note = draft.note.trim(),
                music = draft.music,
                transcript = draft.transcript,
                collectionId = draft.collectionId ?: inboxId(),
                placeName = p?.name.orEmpty(),
                placeAddress = p?.address.orEmpty(),
                lat = p?.lat,
                lon = p?.lon,
                metaStatus = draft.metaStatus,
                createdAt = draft.createdAt?.takeIf { it in 1_000_000_000_000L..System.currentTimeMillis() } ?: System.currentTimeMillis(),
            ),
        )
        if (id == -1L) return saves.findByUrl(draft.url)?.let { SaveOutcome.Duplicate(it.id) } ?: SaveOutcome.LimitReached
        val inserted = if (list.isNotEmpty()) insertPlaces(id, list, startAt = 0) else emptyList()
        val needsPlace = inserted.any { it.enrichStatus == PlaceEnrich.PENDING }
        // ce que l'analyse a trouvé, jamais quoi : des nombres et des oui / non
        Analytics.log("save_analyzed", "platform" to draft.platform.name, "places" to list.size, "speech" to draft.transcript.isNotBlank(), "music" to draft.music.isNotBlank())
        if (draft.metaStatus != MetaStatus.DONE || draft.thumbnailUrl != null || needsPlace) scheduleEnrich(id)
        if (!draft.url.startsWith(app.nutkin.ui.Examples.PREFIX)) game?.earn(app.nutkin.core.Game.Action.SAVED)
        onChanged()
        return SaveOutcome.Saved(id)
    }

    fun scheduleEnrich(id: Long) {
        enqueueEnrich?.let { it(id); return }
        val request = OneTimeWorkRequestBuilder<EnrichWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .setInputData(workDataOf(EnrichWorker.KEY_ID to id))
            .build()
        // REPLACE : des lieux ajoutés pendant qu'un travail tourne déjà doivent être repris
        runCatching { WorkManager.getInstance(context).enqueueUniqueWork("enrich-$id", ExistingWorkPolicy.APPEND_OR_REPLACE, request) }
    }

    suspend fun updateText(id: Long, title: String, note: String) {
        val cur = saves.get(id) ?: return
        saves.put(cur.copy(title = title.trim(), note = note.trim()))
    }

    suspend fun setCollection(id: Long, collectionId: Long?) {
        val cur = saves.get(id) ?: return
        // la nouvelle playlist principale n'a plus à figurer dans les playlists « en plus »
        val uid = collections.getAll().firstOrNull { it.id == collectionId }?.uid
        Analytics.feature("move_playlist")
        saves.put(cur.copy(collectionId = collectionId, also = cur.alsoUids.filter { it != uid }.joinToString(",")))
    }

    /** Ranger aussi dans cette playlist (ou l'en retirer), sans la déplacer. */
    suspend fun setAlso(id: Long, collectionId: Long, inIt: Boolean) {
        val cur = saves.get(id) ?: return
        if (cur.collectionId == collectionId) return
        val uid = collections.getAll().firstOrNull { it.id == collectionId }?.uid ?: return
        val others = cur.alsoUids.filter { it != uid }
        if (inIt) Analytics.feature("also_playlist")
        saves.put(cur.copy(also = (if (inIt) others + uid else others).joinToString(",")))
    }

    /**
     * Ancienne API (un seul lieu) : remplace le lieu principal, ou le retire si [place] est null (le suivant devient
     * principal). Les autres lieux de la vidéo restent.
     */
    suspend fun setPlace(id: Long, place: Place?) {
        saves.get(id) ?: return
        db.withTransaction {
            val list = places.getOf(id)
            val primary = list.firstOrNull()
            if (place == null) {
                primary?.let { places.delete(it.id) }
            } else if (primary != null) {
                val c = PlaceCandidate.fromPlace(place, PlaceSource.USER, gazetteer())
                places.update(
                    c.toEntity(id, primary.position).copy(
                        id = primary.id, uid = primary.uid, note = primary.note, createdAt = primary.createdAt,
                        enrichStatus = if (place.located) PlaceEnrich.DONE else PlaceEnrich.PENDING,
                    ),
                )
            } else {
                val c = PlaceCandidate.fromPlace(place, PlaceSource.USER, gazetteer())
                places.insert(c.toEntity(id, 0).copy(enrichStatus = if (place.located) PlaceEnrich.DONE else PlaceEnrich.PENDING))
            }
            renumber(id)
            syncPrimary(id)
        }
        if (place != null && !place.located) scheduleEnrich(id)
    }

    suspend fun delete(id: Long) {
        val cur = saves.get(id)
        Analytics.feature("delete")
        cur?.thumbnailPath?.let { File(it).delete() }
        db.withTransaction {
            saves.delete(id)
            cur?.let { tombstones.insert(TombstoneEntity(it.uid, "save")) }
        }
        onChanged()
    }

    /**
     * Complète une sauvegarde avec l'aperçu récupéré, sans écraser ce que l'utilisateur a saisi.
     * Les lieux (dont la balise `md.place`) passent par [extractPlaces].
     */
    suspend fun applyMetadata(id: Long, md: Metadata) = db.withTransaction {
        val cur = saves.get(id) ?: return@withTransaction
        saves.put(
            cur.copy(
                title = cur.title.ifBlank { md.title.orEmpty() },
                caption = cur.caption.ifBlank { md.caption.orEmpty() },
                author = cur.author.ifBlank { md.author.orEmpty() },
                thumbnailUrl = cur.thumbnailUrl ?: md.thumbnailUrl,
                music = cur.music.ifBlank { md.music },
                transcript = cur.transcript.ifBlank { md.transcript },
                metaStatus = MetaStatus.DONE,
            ),
        )
    }

    suspend fun markMetaFailed(id: Long) {
        val cur = saves.get(id) ?: return
        saves.put(cur.copy(metaStatus = MetaStatus.FAILED))
    }

    /**
     * Relit une vidéo déjà rangée (paroles, musique, lieux) : pour celles gardées avant que l'app sache le faire.
     * Rend le nombre de lieux ajoutés, ou null si la page n'a pas répondu.
     */
    suspend fun reanalyze(id: Long, fetcher: app.nutkin.core.MetadataFetcher): Int? {
        val cur = saves.get(id) ?: return null
        val result = fetcher.fetch(cur.url, Platform.fromName(cur.platform))
        val md = (result as? app.nutkin.core.FetchResult.Success)?.metadata ?: return null
        db.withTransaction {
            val now = saves.get(id) ?: return@withTransaction
            saves.put(
                now.copy(
                    // une légende coupée (aperçu court) est remplacée par la complète
                    caption = md.caption?.takeIf { it.length > now.caption.length } ?: now.caption,
                    author = now.author.ifBlank { md.author.orEmpty() },
                    thumbnailUrl = now.thumbnailUrl ?: md.thumbnailUrl,
                    music = md.music.ifBlank { now.music },
                    transcript = md.transcript.ifBlank { now.transcript },
                    metaStatus = MetaStatus.DONE,
                ),
            )
        }
        // ajouter des lieux programme déjà leur localisation
        return extractPlaces(id, md.place).also { Analytics.log("reanalyze", "platform" to cur.platform, "added" to it) }
    }

    /** Ancienne API : place sur la carte les lieux de la sauvegarde. true si c'est réglé (ou rien à faire). */
    suspend fun locatePlace(id: Long): Boolean = locateAll(id)

    // ---------- lieux ----------

    /** Tous les lieux enregistrés, avec leur sauvegarde (vidéos récentes d'abord, puis ordre dans la vidéo). */
    fun observePlaces(): Flow<List<PlaceWithSave>> = places.observeAll()

    /** Seulement les lieux placés sur la carte (lat/lon connus). */
    fun observeLocatedPlaces(): Flow<List<PlaceWithSave>> = places.observeLocated()

    /** Lieux des vidéos d'une playlist. */
    fun observePlacesInCollection(collectionId: Long): Flow<List<PlaceWithSave>> = places.observeInCollection(collectionId)

    /** Lieux d'une sauvegarde, dans l'ordre (le premier est le lieu principal). */
    fun observePlacesOf(saveId: Long): Flow<List<SavePlaceEntity>> = places.observeOf(saveId)

    suspend fun placesOf(saveId: Long): List<SavePlaceEntity> = places.getOf(saveId)

    suspend fun getPlace(placeId: Long): SavePlaceEntity? = places.get(placeId)

    /** Nombre de lieux par sauvegarde (id → n), pour les sous-titres « 4 lieux ». */
    fun observePlaceCountsBySave(): Flow<Map<Long, Int>> =
        places.observeCountsBySave().map { l -> l.mapNotNull { kc -> kc.key?.let { it to kc.count } }.toMap() }

    /** Nombre de lieux par playlist (id de playlist → n ; clé null = sans playlist). */
    fun observePlaceCountsByCollection(): Flow<Map<Long?, Int>> =
        places.observeCountsByCollection().map { l -> l.associate { it.key to it.count } }

    fun observePlaceCount(): Flow<Int> = places.observeCount()

    /**
     * Ajoute des lieux à une sauvegarde (après les existants ; un lieu déjà présent, même nom replié, est ignoré).
     * Les lieux sans géocodage sont complétés en arrière-plan ([locateAll] via [EnrichWorker]). Renvoie les ids créés.
     */
    suspend fun addPlaces(saveId: Long, candidates: List<PlaceCandidate>): List<Long> {
        if (candidates.isEmpty()) return emptyList()
        saves.get(saveId) ?: return emptyList()
        val created = db.withTransaction {
            val existing = places.getOf(saveId)
            val start = (existing.maxOfOrNull { it.position } ?: -1) + 1
            val keys = existing.map { PlaceCandidate.keyOf(it.name) }.toMutableSet()
            val fresh = candidates.filter { keys.add(it.key) }
            insertPlaces(saveId, fresh, start).also { syncPrimary(saveId) }
        }
        if (created.any { it.enrichStatus == PlaceEnrich.PENDING }) scheduleEnrich(saveId)
        return created.map { it.id }
    }

    /** Lieu cherché à la main (fiche) : ajouté en dernier. */
    suspend fun addPlace(saveId: Long, place: Place): Long? =
        addPlaces(saveId, listOf(PlaceCandidate.fromPlace(place, PlaceSource.USER, gazetteer()))).firstOrNull()

    /** Enregistre une modification (nom, note, adresse…) ; le lieu principal est recopié dans la sauvegarde. */
    suspend fun updatePlace(place: SavePlaceEntity) = db.withTransaction {
        val cur = places.get(place.id) ?: return@withTransaction
        places.update(place.copy(saveId = cur.saveId, uid = cur.uid, emoji = PlaceCategory.fromName(place.category).emoji.takeIf { place.category != cur.category } ?: place.emoji, updatedAt = System.currentTimeMillis()))
        syncPrimary(cur.saveId)
    }

    suspend fun setPlaceNote(placeId: Long, note: String) {
        val cur = places.get(placeId) ?: return
        updatePlace(cur.copy(note = note.trim()))
    }

    /** Retire un lieu ; si c'était le principal, le suivant le devient. */
    suspend fun removePlace(placeId: Long) = db.withTransaction {
        val cur = places.get(placeId) ?: return@withTransaction
        places.delete(placeId)
        renumber(cur.saveId)
        syncPrimary(cur.saveId)
    }

    /** Fait de ce lieu le lieu principal (position 0), les autres gardent leur ordre. */
    suspend fun setPrimaryPlace(placeId: Long) = db.withTransaction {
        val cur = places.get(placeId) ?: return@withTransaction
        val ordered = listOf(cur) + places.getOf(cur.saveId).filter { it.id != placeId }
        ordered.forEachIndexed { i, p -> if (p.position != i) places.update(p.copy(position = i, updatedAt = System.currentTimeMillis())) }
        syncPrimary(cur.saveId)
    }

    suspend fun setFavorite(id: Long, value: Boolean) { saves.setFavorite(id, value); onChanged() }
    /** « Fait » : des noisettes la première fois, et le défi du week-end pour une adresse. */
    suspend fun setDone(id: Long, value: Boolean) {
        val before = saves.get(id)
        saves.setDone(id, value)
        if (value && before != null && !before.done && !before.url.startsWith(app.nutkin.ui.Examples.PREFIX)) {
            game?.earn(app.nutkin.core.Game.Action.DONE)
            if (before.hasPlace || places.getOf(id).isNotEmpty()) game?.update { it.completeChallenge() }
        }
        onChanged()
    }
    fun observeFavorites(): Flow<List<SaveEntity>> = saves.observeFavorites()
    fun observeDone(): Flow<List<SaveEntity>> = saves.observeDone()

    /**
     * Lieux enregistrés à moins de [radiusKm] d'un point, du plus proche au plus loin (au plus [limit]).
     * Filtre d'abord par cadre en base, puis par distance réelle.
     */
    suspend fun placesNear(lat: Double, lon: Double, radiusKm: Double = 5.0, limit: Int = 50): List<NearPlace> {
        val dLat = radiusKm / 111.0
        val dLon = radiusKm / (111.0 * kotlin.math.cos(Math.toRadians(lat)).coerceAtLeast(0.05))
        return places.inBox(lat - dLat, lat + dLat, lon - dLon, lon + dLon)
            .map { NearPlace(it, Geocoder.distanceKm(lat, lon, it.place.lat ?: lat, it.place.lon ?: lon)) }
            .filter { it.distanceKm <= radiusKm }
            .sortedBy { it.distanceKm }
            .take(limit)
    }

    /**
     * Cherche dans le titre et la légende les lieux pas encore enregistrés (aperçu arrivé plus tard, hors ligne →
     * en ligne) et ajoute ceux que la feuille aurait cochés par défaut. [poi] : balise de lieu de la page.
     * Renvoie le nombre de lieux ajoutés.
     */
    suspend fun extractPlaces(saveId: Long, poi: Place? = null): Int {
        val s = saves.get(saveId) ?: return 0
        val found = PlaceExtractor.extractAll("${s.title}\n${s.caption}", gazetteer(), poi, author = s.author, transcript = s.transcript)
        if (found.isEmpty()) return 0
        val sel = PlaceExtractor.defaultSelection(found)
        val existing = places.getOf(saveId)
        // une sauvegarde qui a déjà des lieux précis ne reçoit pas de ville en plus (elle n'apporte rien sur la carte)
        val hasVenue = existing.any { it.kind == PlaceKind.VENUE.name }
        val keep = found.filterIndexed { i, c -> sel[i] && !(hasVenue && c.kind == PlaceKind.AREA) }
        return addPlaces(saveId, keep).size
    }

    /**
     * Géocode les lieux pas encore cherchés d'une sauvegarde (au plus [max] par passage, Nominatim à 1 requête/s).
     * true si tout est réglé (trouvé ou introuvable), false s'il manque le réseau (à réessayer).
     */
    suspend fun locateAll(saveId: Long, max: Int = 10): Boolean {
        val todo = places.getOf(saveId).filter { it.enrichStatus == PlaceEnrich.PENDING }.take(max)
        if (todo.isEmpty()) return true
        var offline = false
        for (p in todo) {
            when (val r = geocoder.enrich(p.toCandidate(gazetteer()))) {
                is EnrichResult.Found -> applyDetails(p.id, r.details)
                EnrichResult.NotFound -> places.get(p.id)?.let { places.update(it.copy(enrichStatus = PlaceEnrich.FAILED, updatedAt = System.currentTimeMillis())) }
                EnrichResult.Offline -> { offline = true; break }
            }
        }
        if (!offline) pinCityIfNothingLocated(saveId)
        syncPrimary(saveId)
        return !offline && places.getOf(saveId).none { it.enrichStatus == PlaceEnrich.PENDING }
    }

    /**
     * Une vidéo « brunch à Amsterdam 📍Screaming Beans » dont le resto reste introuvable (OSM ne le connaît pas, quota
     * Nominatim) ne doit pas disparaître de la carte : si aucun de ses lieux n'est placé, on garde la ville du texte
     * (coordonnées du dictionnaire, sans réseau) comme épingle de repli.
     */
    private suspend fun pinCityIfNothingLocated(saveId: Long) {
        val all = places.getOf(saveId)
        if (all.isEmpty() || all.any { it.located }) return
        if (all.any { it.enrichStatus == PlaceEnrich.PENDING }) return
        val city = all.asSequence().mapNotNull { p -> p.context.takeIf { it.isNotBlank() }?.let { gazetteer()?.lookup(it) } }.firstOrNull { it.located } ?: return
        addPlaces(saveId, listOf(PlaceCandidate.fromPlace(city, PlaceSource.GAZETTEER, gazetteer())))
    }

    private suspend fun applyDetails(placeId: Long, d: PlaceDetails) {
        val cur = places.get(placeId) ?: return
        val cat = d.category.takeIf { it != PlaceCategory.OTHER } ?: PlaceCategory.fromName(cur.category)
        places.update(
            cur.copy(
                address = cur.address.ifBlank { d.address },
                lat = cur.lat ?: d.lat, lon = if (cur.lat != null) cur.lon else d.lon,
                category = cat.name, emoji = cat.emoji,
                osmId = cur.osmId ?: d.osmId,
                website = cur.website.ifBlank { d.website }, phone = cur.phone.ifBlank { d.phone },
                openingHours = cur.openingHours.ifBlank { d.openingHours }, cuisine = cur.cuisine.ifBlank { d.cuisine },
                photoUrl = cur.photoUrl ?: d.photoUrl,
                enrichStatus = PlaceEnrich.DONE, updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private suspend fun insertPlaces(saveId: Long, list: List<PlaceCandidate>, startAt: Int): List<SavePlaceEntity> =
        list.mapIndexed { i, c ->
            val e = c.toEntity(saveId, startAt + i)
            e.copy(id = places.insert(e))
        }

    private suspend fun renumber(saveId: Long) {
        places.getOf(saveId).forEachIndexed { i, p -> if (p.position != i) places.update(p.copy(position = i)) }
    }

    /** Recopie le lieu principal dans la sauvegarde (ancien code, recherche, synchro) et date la modification. */
    private suspend fun syncPrimary(saveId: Long) {
        val cur = saves.get(saveId) ?: return
        val first = places.getOf(saveId).firstOrNull()
        saves.put(
            cur.copy(
                placeName = first?.name.orEmpty(), placeAddress = first?.address.orEmpty(),
                lat = first?.lat, lon = first?.lon,
            ),
        )
    }

    /** Télécharge la vignette : les liens d'image TikTok expirent au bout de quelques jours. */
    suspend fun cacheThumbnail(id: Long): Boolean = withContext(Dispatchers.IO) {
        val cur = saves.get(id) ?: return@withContext true
        val url = cur.thumbnailUrl ?: return@withContext true
        if (cur.thumbnailPath != null && File(cur.thumbnailPath).exists()) return@withContext true
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", app.nutkin.core.MetadataFetcher.USER_AGENT).build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@runCatching false
                val bytes = res.body?.byteStream()?.readCapped(3_000_000) ?: return@runCatching false
                val dir = File(context.filesDir, "thumbs").apply { mkdirs() }
                val file = File(dir, "$id.img").apply { writeBytes(bytes) }
                saves.get(id)?.let { saves.update(it.copy(thumbnailPath = file.absolutePath)) }
                true
            }
        }.getOrDefault(false)
    }

    private fun java.io.InputStream.readCapped(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < max) {
            val n = read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    // ---------- partage d'une playlist ----------

    /** Playlist à partager ; id 0 = toute la bibliothèque. Null si elle n'existe pas. */
    suspend fun playlistForShare(collectionId: Long): Pair<CollectionEntity, List<SaveEntity>>? {
        val all = saves.getAll()
        if (collectionId == 0L) return CollectionEntity(id = 0, name = tr("Ma bibliothèque", "My library"), emoji = "📚") to all
        val c = collections.getAll().firstOrNull { it.id == collectionId } ?: return null
        return c to all.filter { it.collectionId == collectionId }
    }

    /** Lieux de chaque sauvegarde (id → lieux dans l'ordre), pour les partages et exports. */
    suspend fun placesBySave(): Map<Long, List<SavePlaceEntity>> = places.getAll().groupBy { it.saveId }

    suspend fun sharePlaylistText(collectionId: Long): String? =
        playlistForShare(collectionId)?.let { (c, list) -> PlaylistShare.text(c.name, c.emoji, list, placesBySave()) }

    suspend fun sharePlaylistMarkdown(collectionId: Long): String? =
        playlistForShare(collectionId)?.let { (c, list) -> PlaylistShare.markdown(c.name, c.emoji, list, placesBySave()) }

    suspend fun sharePlaylistCsv(collectionId: Long): String? =
        playlistForShare(collectionId)?.let { (_, list) -> PlaylistShare.csv(list, placesBySave()) }

    // ---------- export, suppression ----------

    suspend fun exportJson(): String = withContext(Dispatchers.IO) {
        val byId = places.getAll().groupBy { it.saveId }
        val root = JSONObject()
            .put("app", "Nutkin")
            .put("version", 3)
            .put("exportedAt", java.time.Instant.now().toString())
            .put(
                "collections",
                JSONArray(collections.getAll().map {
                    JSONObject().put("id", it.id).put("name", it.name).put("emoji", it.emoji).put("uid", it.uid)
                }),
            )
            .put(
                "saves",
                JSONArray(
                    saves.getAll().map {
                        JSONObject()
                            .put("url", it.url).put("platform", it.platform).put("title", it.title)
                            .put("caption", it.caption).put("author", it.author)
                            .put("thumbnailUrl", it.thumbnailUrl ?: JSONObject.NULL)
                            .put("note", it.note)
                            .put("collectionId", it.collectionId ?: JSONObject.NULL)
                            .put("place", if (it.hasPlace) JSONObject().put("name", it.placeName).put("address", it.placeAddress)
                                .put("lat", it.lat ?: JSONObject.NULL).put("lon", it.lon ?: JSONObject.NULL) else JSONObject.NULL)
                            .put("places", JSONArray(byId[it.id].orEmpty().map { p -> placeJson(p) }))
                            .put("favorite", it.favorite)
                            .put("done", it.done)
                            .put("music", it.music).put("transcript", it.transcript)
                            .put("also", JSONArray(it.alsoUids))
                            .put("createdAt", it.createdAt)
                    },
                ),
            )
        root.toString(2)
    }

    /**
     * Remet un export (sauvegarde Google Drive ou fichier JSON de Nutkin) : playlists retrouvées par leur nom (ou créées),
     * trouvailles déjà présentes ignorées, dates, favoris et « fait » conservés. Rend le nombre de trouvailles ajoutées.
     */
    suspend fun importJson(json: String): Int = withContext(Dispatchers.IO) {
        val root = JSONObject(json)
        ensureCollections()
        val existing = collections.getAll()
        val idMap = HashMap<Long, Long>()
        val uidMap = HashMap<String, Long>()
        root.optJSONArray("collections")?.let { a ->
            for (i in 0 until a.length()) {
                val c = a.getJSONObject(i)
                val name = c.optString("name").trim()
                if (name.isEmpty()) continue
                val local = existing.firstOrNull { it.name.equals(name, true) }?.id ?: createCollection(name, c.optString("emoji").ifBlank { "📁" })
                idMap[c.optLong("id")] = local
                c.optString("uid").takeIf { it.isNotBlank() }?.let { uidMap[it] = local }
            }
        }
        fun place(o: JSONObject?): PlaceCandidate? {
            val name = o?.optString("name")?.takeIf { it.isNotBlank() } ?: return null
            val lat = if (o.isNull("lat")) null else o.optDouble("lat").takeIf { !it.isNaN() }
            val lon = if (o.isNull("lon")) null else o.optDouble("lon").takeIf { !it.isNaN() }
            return PlaceCandidate.fromPlace(Place(name, o.optString("address"), lat, lon), PlaceSource.USER, gazetteer())
        }
        var added = 0
        val arr = root.optJSONArray("saves") ?: return@withContext 0
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("url")
            if (url.isBlank() || saves.findByUrl(url) != null) continue
            val list = o.optJSONArray("places")?.let { a -> (0 until a.length()).mapNotNull { place(a.optJSONObject(it)) } }.orEmpty()
                .ifEmpty { listOfNotNull(place(o.optJSONObject("place"))) }
            val title = o.optString("title")
            val outcome = save(
                Draft(
                    url = url, platform = runCatching { Platform.valueOf(o.optString("platform")) }.getOrDefault(Platform.Web),
                    title = title, caption = o.optString("caption"), author = o.optString("author"),
                    thumbnailUrl = if (o.isNull("thumbnailUrl")) null else o.optString("thumbnailUrl").ifBlank { null },
                    note = o.optString("note"),
                    collectionId = if (o.isNull("collectionId")) null else idMap[o.optLong("collectionId")],
                    music = o.optString("music"), transcript = o.optString("transcript"),
                    places = list, metaStatus = if (title.isNotBlank()) MetaStatus.DONE else MetaStatus.PENDING,
                    createdAt = o.optLong("createdAt").takeIf { it > 0 },
                ),
                ignoreLimit = true,
            )
            if (outcome is SaveOutcome.Saved) {
                added++
                if (o.optBoolean("favorite")) setFavorite(outcome.id, true)
                if (o.optBoolean("done")) saves.setDone(outcome.id, true)
                o.optJSONArray("also")?.let { a -> (0 until a.length()).mapNotNull { uidMap[a.optString(it)] }.forEach { setAlso(outcome.id, it, true) } }
            }
        }
        added
    }

    suspend fun deleteEverything() = withContext(Dispatchers.IO) {
        WorkManager.getInstance(context).cancelAllWork()
        db.clearAllTables()
        File(context.filesDir, "thumbs").deleteRecursively()
        prefs.clear()
        game?.clear()
    }

    companion object {
        fun placeJson(p: SavePlaceEntity): JSONObject = JSONObject()
            .put("name", p.name).put("address", p.address)
            .put("lat", p.lat ?: JSONObject.NULL).put("lon", p.lon ?: JSONObject.NULL)
            .put("category", p.category).put("emoji", p.emoji).put("kind", p.kind)
            .put("website", p.website).put("phone", p.phone).put("openingHours", p.openingHours).put("cuisine", p.cuisine)
            .put("osmId", p.osmId ?: JSONObject.NULL).put("photoUrl", p.photoUrl ?: JSONObject.NULL)
            .put("note", p.note).put("position", p.position)

        /** Playlists de départ : identifiants fixes (identiques sur tous les appareils) et date minimale, pour qu'un renommage distant l'emporte. */
        const val SEED_UPDATED_AT = 1L

        /** « pat* » pour chaque mot : recherche par préfixe, sans caractères spéciaux FTS. */
        fun ftsQuery(raw: String): String? {
            val tokens = Regex("[\\p{L}\\p{N}]+").findAll(raw).map { it.value }.toList()
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" ") { "$it*" }
        }
    }
}

/** Proposition → ligne en base (position [position] dans la sauvegarde [saveId]). */
fun PlaceCandidate.toEntity(saveId: Long, position: Int): SavePlaceEntity {
    val d = details
    val cat = displayCategory
    return SavePlaceEntity(
        saveId = saveId, name = name.trim().take(120),
        address = address.ifBlank { d?.address.orEmpty() }.take(200),
        lat = lat ?: d?.lat, lon = if (lat != null) lon else d?.lon,
        category = cat.name, emoji = cat.emoji, kind = kind.name,
        context = context?.name.orEmpty(),
        osmId = d?.osmId, website = d?.website.orEmpty(), phone = d?.phone.orEmpty(),
        openingHours = d?.openingHours.orEmpty(), cuisine = d?.cuisine.orEmpty(), photoUrl = d?.photoUrl,
        position = position, confidence = confidence, source = source.name,
        enrichStatus = if (d != null) PlaceEnrich.DONE else PlaceEnrich.PENDING,
    )
}

/** Ligne en base → proposition (pour le géocodage différé), avec sa ville de contexte retrouvée dans le dictionnaire. */
fun SavePlaceEntity.toCandidate(gazetteer: Gazetteer? = Gazetteer.default): PlaceCandidate {
    val ctx = context.takeIf { it.isNotBlank() }?.let { c -> gazetteer?.lookup(c) ?: Place(c) }
    return PlaceCandidate(
        name = name, address = address, lat = lat, lon = lon,
        kind = PlaceKind.entries.firstOrNull { it.name == kind } ?: PlaceKind.VENUE,
        confidence = confidence, source = PlaceSource.fromName(source),
        context = ctx, contextIsCountry = context.isNotBlank() && gazetteer?.kindOf(context) == Gazetteer.KIND_COUNTRY,
        category = PlaceCategory.fromName(category), position = position,
    )
}
