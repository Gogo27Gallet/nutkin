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
import app.nutkin.MainActivity
import app.nutkin.R
import app.nutkin.core.Game
import app.nutkin.core.tr
import java.util.concurrent.TimeUnit

/** « Ta série s'arrête ce soir » : une seule notification, seulement si la personne l'a demandée. Refaite à chaque action. */
object StreakReminder {
    private const val PREFS = "nutkin_streak"
    private const val CHANNEL = "streak"
    private const val WORK = "streak-reminder"

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

    fun set(context: Context, on: Boolean, game: Game? = null) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (on) { Analytics.feature("streak_reminder"); game?.let { schedule(context, it) } }
        else runCatching { WorkManager.getInstance(context).cancelUniqueWork(WORK) }
    }

    fun schedule(context: Context, game: Game, now: Long = System.currentTimeMillis()) {
        if (!enabled(context)) return
        val manager = runCatching { WorkManager.getInstance(context) }.getOrNull() ?: return
        val at = game.streakReminder(now) ?: run { manager.cancelUniqueWork(WORK); return }
        val request = OneTimeWorkRequestBuilder<StreakWorker>().setInitialDelay(at - now, TimeUnit.MILLISECONDS).build()
        manager.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
    }

    internal fun notify(context: Context, game: Game) {
        val streak = game.currentStreak()
        if (streak < 2) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Ta série", "Your streak"), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val tap = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = androidx.core.app.NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(tr("Ta série s'arrête ce soir 🔥", "Your streak ends tonight 🔥"))
            .setContentText(tr("$streak jours d'affilée. Ouvre ton coffre ou garde une trouvaille pour continuer.", "$streak days in a row. Open your chest or save one find to keep it."))
            .setContentIntent(tap).setAutoCancel(true)
        runCatching { manager.notify(73, builder.build()) } // sans autorisation : rien
    }
}

class StreakWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val store = GameStore(applicationContext)
        if (StreakReminder.enabled(applicationContext)) StreakReminder.notify(applicationContext, store.value)
        return Result.success()
    }
}
