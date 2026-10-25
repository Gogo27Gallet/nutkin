package app.nutkin.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.nutkin.NutkinApp
import app.nutkin.core.FetchResult
import app.nutkin.core.Place
import app.nutkin.core.Platform

/**
 * File d'attente hors ligne : récupère l'aperçu (et la vignette) d'une sauvegarde déjà rangée, repère les lieux de
 * la légende arrivée entre-temps, puis géocode tous les lieux en attente (Nominatim, 1 requête/s).
 * Réessaie avec un délai croissant tant que le réseau manque.
 */
class EnrichWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        val container = (applicationContext as NutkinApp).container
        val repo = container.repository
        val save = container.db.saves().get(id) ?: return Result.success()

        var fetchedNow = false
        var poi: Place? = null
        if (save.metaStatus != MetaStatus.DONE) {
            when (val r = container.fetcher.fetch(save.url, Platform.fromName(save.platform))) {
                is FetchResult.Success -> { repo.applyMetadata(id, r.metadata); fetchedNow = true; poi = r.metadata.place }
                is FetchResult.Failure -> {
                    if (r.offline && runAttemptCount < MAX_ATTEMPTS) return Result.retry()
                    repo.markMetaFailed(id)
                }
            }
        }
        // Légende arrivée après coup (hors ligne → en ligne) : on y cherche des lieux. Si l'aperçu était déjà là quand
        // la feuille était ouverte, les lieux décochés par l'utilisateur ne reviennent pas.
        if (fetchedNow) repo.extractPlaces(id, poi)
        if (!repo.locateAll(id) && runAttemptCount < MAX_ATTEMPTS) return Result.retry()
        if (!repo.cacheThumbnail(id) && runAttemptCount < MAX_ATTEMPTS) return Result.retry()
        return Result.success()
    }

    companion object {
        const val KEY_ID = "id"
        private const val MAX_ATTEMPTS = 5
    }
}
