package app.nutkin.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.nutkin.MainActivity
import app.nutkin.R
import app.nutkin.core.Nudges
import app.nutkin.core.tr
import app.nutkin.ui.container
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * Notifications du week-end, fabriquées sur le téléphone (aucun serveur) : vendredi 18 h les adresses à tester,
 * samedi 18 h 30 un film ou une série gardé. Rien à proposer : rien n'est envoyé.
 */
object WeekendIdeas {
    private const val PREFS = "nutkin_weekend"
    private const val CHANNEL = "weekend"
    internal const val FOOD = "food"
    internal const val SCREEN = "screen"

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

    fun set(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (on) { schedule(context, FOOD); schedule(context, SCREEN); Analytics.feature("weekend_ideas") }
        else listOf(FOOD, SCREEN).forEach { WorkManager.getInstance(context).cancelUniqueWork("weekend-$it") }
    }

    internal fun schedule(context: Context, kind: String, now: LocalDateTime = LocalDateTime.now()) {
        val at = if (kind == FOOD) Nudges.next(now, DayOfWeek.FRIDAY, 18) else Nudges.next(now, DayOfWeek.SATURDAY, 18, 30)
        val request = OneTimeWorkRequestBuilder<WeekendWorker>()
            .setInitialDelay(Duration.between(now, at).toMillis(), TimeUnit.MILLISECONDS)
            .setInputData(workDataOf("kind" to kind))
            .build()
        // APPEND_OR_REPLACE : depuis le travail en cours, programme le suivant sans s'annuler lui-même
        WorkManager.getInstance(context).enqueueUniqueWork("weekend-$kind", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    internal suspend fun notify(context: Context, kind: String) {
        val repo = context.container.repository
        val wanted = if (kind == FOOD) setOf("tables") else setOf("cinema", "culture")
        val ids = repo.collectionList().filter { it.slug in wanted }.map { it.id }.toSet()
        val open = repo.observeAll().first().filter { it.collectionId in ids && !it.done }
        if (open.isEmpty()) return
        val (title, body) = if (kind == FOOD) Nudges.tables(open.size) else Nudges.screen(open.random().title)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Idées du week-end", "Weekend ideas"), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val tap = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher).setContentTitle(title).setContentText(body).setContentIntent(tap).setAutoCancel(true)
        runCatching { manager.notify(if (kind == FOOD) 71 else 72, builder.build()) } // sans autorisation : rien
    }
}

class WeekendWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val kind = inputData.getString("kind") ?: return Result.success()
        if (!WeekendIdeas.enabled(applicationContext)) return Result.success()
        runCatching { WeekendIdeas.notify(applicationContext, kind) }
        // une minute plus tard que « maintenant » : le créneau d'aujourd'hui est passé
        WeekendIdeas.schedule(applicationContext, kind, LocalDateTime.now().plusMinutes(1))
        return Result.success()
    }
}
