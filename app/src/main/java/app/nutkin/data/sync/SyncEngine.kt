package app.nutkin.data.sync

import androidx.room.withTransaction
import app.nutkin.data.CollectionEntity
import app.nutkin.data.NutkinDb
import app.nutkin.data.Prefs
import app.nutkin.data.PlaceEnrich
import app.nutkin.data.SaveEntity
import app.nutkin.data.SavePlaceEntity
import app.nutkin.data.TombstoneEntity

data class SyncReport(val pulled: Int, val pushed: Int, val newSaveIds: List<Long>)

/**
 * Synchro en deux temps : on tire ce qui a changé sur le serveur, on le fusionne (la modification la plus
 * récente gagne, une suppression gagne sur une modification plus ancienne), puis on envoie ce qui a changé ici.
 * Les identifiants sont des uid ; les id Room restent locaux.
 */
class SyncEngine(private val db: NutkinDb, private val prefs: Prefs, private val backend: SyncBackend) {
    private val saves get() = db.saves()
    private val collections get() = db.collections()
    private val tombstones get() = db.tombstones()
    private val places get() = db.places()

    suspend fun run(): SyncReport {
        val echoes = HashSet<String>()
        val newIds = ArrayList<Long>()
        var pulled = 0

        // ---- tirer ----
        val cursor = prefs.syncPullCursor
        val remoteCols = backend.pullCollections(cursor)
        val remoteSaves = backend.pullSaves(cursor)
        db.withTransaction {
            remoteCols.sortedBy { it.updatedAt }.forEach { if (applyCollection(it, echoes)) pulled++ }
            remoteSaves.sortedBy { it.updatedAt }.forEach { r -> applySave(r, echoes)?.let { pulled++; if (it > 0) newIds += it } }
        }
        val newCursor = maxOf(cursor, remoteCols.maxOfOrNull { it.syncedAt } ?: 0, remoteSaves.maxOfOrNull { it.syncedAt } ?: 0)
        prefs.syncPullCursor = newCursor

        // ---- envoyer ----
        val since = prefs.syncPushCursor
        val uidById = collections.getAll().associate { it.id to it.uid }
        val allCols = collections.changedSince(since)
        val allSaves = saves.changedSince(since)
        val cols = allCols.filter { "c:${it.uid}@${it.updatedAt}" !in echoes }
        val sv = allSaves.filter { "s:${it.uid}@${it.updatedAt}" !in echoes }
        val dead = tombstones.getAll()

        if (cols.isNotEmpty()) backend.pushCollections(cols.map { it.toRemote() })
        if (sv.isNotEmpty()) backend.pushSaves(sv.map { it.toRemote(it.collectionId?.let(uidById::get), places.getOf(it.id).map { p -> p.toRemote() }) })
        dead.groupBy { it.kind }.forEach { (kind, list) ->
            backend.markDeleted(kind, list.map { it.uid }, list.maxOf { it.deletedAt })
        }
        if (dead.isNotEmpty()) tombstones.delete(dead.map { it.uid })
        // Curseur calculé sur les listes lues avant l'envoi : une modification faite pendant la synchro sera reprise à la suivante.
        // Les « échos » (lignes tout juste reçues) sont déjà à jour côté serveur, on avance donc au-delà.
        val localMax = maxOf(allCols.maxOfOrNull { it.updatedAt } ?: 0, allSaves.maxOfOrNull { it.updatedAt } ?: 0)
        if (localMax > since) prefs.syncPushCursor = localMax
        prefs.lastSyncAt = System.currentTimeMillis()
        return SyncReport(pulled, cols.size + sv.size + dead.size, newIds)
    }

    /** true si la base locale a changé. */
    private suspend fun applyCollection(r: RemoteCollection, echoes: MutableSet<String>): Boolean {
        val tomb = tombstones.find(r.uid)
        if (tomb != null) {
            if (r.deletedAt != null || tomb.deletedAt >= r.updatedAt) return false
            tombstones.delete(listOf(r.uid)) // modifiée ailleurs après notre suppression : elle revient
        }
        val local = collections.findByUid(r.uid)
        if (r.deletedAt != null) {
            if (local == null || local.updatedAt > r.deletedAt) return false
            collections.releaseByUid(r.uid)
            collections.deleteByUid(r.uid)
            return true
        }
        echoes += "c:${r.uid}@${r.updatedAt}"
        return when {
            local == null -> {
                collections.insert(CollectionEntity(name = r.name, emoji = r.emoji, slug = r.slug, position = r.position, createdAt = r.createdAt, uid = r.uid, updatedAt = r.updatedAt, rules = r.rules))
                true
            }
            local.updatedAt < r.updatedAt -> {
                collections.replace(local.copy(name = r.name, emoji = r.emoji, slug = r.slug, position = r.position, updatedAt = r.updatedAt, rules = r.rules))
                true
            }
            else -> false
        }
    }

    /** null = rien changé ; sinon l'id local (positif si la sauvegarde est nouvelle, 0 sinon). */
    private suspend fun applySave(r: RemoteSave, echoes: MutableSet<String>): Long? {
        val tomb = tombstones.find(r.uid)
        if (tomb != null) {
            if (r.deletedAt != null || tomb.deletedAt >= r.updatedAt) return null
            tombstones.delete(listOf(r.uid))
        }
        val local = saves.findByUid(r.uid)
        if (r.deletedAt != null) {
            if (local == null || local.updatedAt > r.deletedAt) return null
            local.thumbnailPath?.let { java.io.File(it).delete() }
            saves.deleteByUid(r.uid)
            return 0L
        }
        val colId = r.collectionUid?.let { collections.findByUid(it)?.id }
        echoes += "s:${r.uid}@${r.updatedAt}"
        if (local != null) {
            if (local.updatedAt >= r.updatedAt) return null
            saves.update(local.merge(r, colId))
            replacePlaces(local.id, r)
            return 0L
        }
        // même lien enregistré séparément sur deux appareils : on garde une seule ligne, avec l'uid du serveur
        val sameUrl = saves.findByUrl(r.url)
        if (sameUrl != null) {
            tombstones.insert(TombstoneEntity(sameUrl.uid, Kind.SAVE))
            val merged = if (sameUrl.updatedAt >= r.updatedAt) sameUrl.copy(uid = r.uid) else sameUrl.merge(r, colId)
            saves.update(merged.copy(uid = r.uid, updatedAt = maxOf(sameUrl.updatedAt, r.updatedAt)))
            if (sameUrl.updatedAt < r.updatedAt) replacePlaces(sameUrl.id, r)
            return 0L
        }
        val id = saves.insert(
            SaveEntity(
                url = r.url, platform = r.platform, title = r.title, caption = r.caption, author = r.author,
                thumbnailUrl = r.thumbnailUrl, note = r.note, collectionId = colId, placeName = r.placeName,
                placeAddress = r.placeAddress, lat = r.lat, lon = r.lon, metaStatus = r.metaStatus,
                createdAt = r.createdAt, uid = r.uid, updatedAt = r.updatedAt, favorite = r.favorite, done = r.done,
                music = r.music, transcript = r.transcript, also = r.also,
            ),
        )
        if (id > 0) replacePlaces(id, r)
        return if (id > 0) id else null
    }

    /**
     * Les lieux voyagent avec leur sauvegarde (le plus récent gagne pour l'ensemble) : la liste distante remplace la
     * liste locale, par uid. Un client ancien n'envoie que le lieu principal (placeName…) : il devient un lieu.
     */
    private suspend fun replacePlaces(saveId: Long, r: RemoteSave) {
        val list = r.places.ifEmpty {
            if (r.placeName.isBlank()) emptyList()
            else listOf(
                RemotePlace(
                    uid = "${r.uid}-p0", name = r.placeName, address = r.placeAddress, lat = r.lat, lon = r.lon,
                    enrichStatus = if (r.lat != null && r.lon != null) PlaceEnrich.DONE else PlaceEnrich.PENDING,
                    createdAt = r.updatedAt, updatedAt = r.updatedAt,
                ),
            )
        }
        val keep = list.map { it.uid }.toSet()
        places.getOf(saveId).filter { it.uid !in keep }.forEach { places.delete(it.id) }
        list.sortedBy { it.position }.forEachIndexed { i, rp ->
            val e = rp.toEntity(saveId, i)
            val existing = places.findByUid(rp.uid)
            if (existing == null) places.insert(e) else places.update(e.copy(id = existing.id))
        }
    }

    private fun SaveEntity.merge(r: RemoteSave, colId: Long?) = copy(
        url = r.url, platform = r.platform, title = r.title, caption = r.caption, author = r.author,
        thumbnailUrl = r.thumbnailUrl ?: thumbnailUrl, note = r.note, collectionId = colId ?: collectionId,
        placeName = r.placeName, placeAddress = r.placeAddress, lat = r.lat, lon = r.lon,
        metaStatus = r.metaStatus, updatedAt = r.updatedAt, favorite = r.favorite, done = r.done,
        // un appareil pas encore à jour ne connaît ni la musique ni les paroles : on ne les perd pas
        music = r.music.ifEmpty { music }, transcript = r.transcript.ifEmpty { transcript }, also = r.also,
    )

    private fun CollectionEntity.toRemote() = RemoteCollection(uid, name, emoji, slug, position, createdAt, updatedAt, rules = rules)

    private fun SaveEntity.toRemote(collectionUid: String?, places: List<RemotePlace>) = RemoteSave(
        uid = uid, url = url, platform = platform, title = title, caption = caption, author = author, thumbnailUrl = thumbnailUrl,
        note = note, collectionUid = collectionUid, placeName = placeName, placeAddress = placeAddress, lat = lat, lon = lon,
        metaStatus = metaStatus, createdAt = createdAt, updatedAt = updatedAt, favorite = favorite, done = done, places = places,
        music = music, transcript = transcript, also = also,
    )

    private fun SavePlaceEntity.toRemote() = RemotePlace(
        uid = uid, name = name, address = address, lat = lat, lon = lon, category = category, emoji = emoji, kind = kind,
        context = context, osmId = osmId, website = website, phone = phone, openingHours = openingHours, cuisine = cuisine,
        photoUrl = photoUrl, note = note, position = position, confidence = confidence, source = source,
        enrichStatus = enrichStatus, createdAt = createdAt, updatedAt = updatedAt,
    )

    private fun RemotePlace.toEntity(saveId: Long, position: Int) = SavePlaceEntity(
        saveId = saveId, uid = uid, name = name, address = address, lat = lat, lon = lon, category = category, emoji = emoji,
        kind = kind, context = context, osmId = osmId, website = website, phone = phone, openingHours = openingHours,
        cuisine = cuisine, photoUrl = photoUrl, note = note, position = position, confidence = confidence, source = source,
        enrichStatus = enrichStatus, createdAt = createdAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
        updatedAt = updatedAt.takeIf { it > 0 } ?: System.currentTimeMillis(),
    )
}
