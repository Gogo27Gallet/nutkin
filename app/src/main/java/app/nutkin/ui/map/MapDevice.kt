package app.nutkin.ui.map

import android.app.ActivityManager
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display
import org.json.JSONObject

/**
 * Ce que le téléphone dit de lui-même au démarrage de la carte, pour que le moteur adaptatif de la page (map.js) choisisse
 * sa qualité et sa cadence sans deviner. Champs optionnels des options d'`init` (un champ inconnu ou absent est ignoré
 * par la page) :
 *
 * - `refreshHz` : taux de rafraîchissement de l'écran (`Display.refreshRate`, ex. 60, 90, 120) ;
 * - `cores` : nombre de cœurs (`availableProcessors`) ;
 * - `memMb` : mémoire vive totale du téléphone, en Mo ;
 * - `saver` : économie de batterie active (`PowerManager.isPowerSaveMode`).
 *
 * Les changements d'économie de batterie en cours de route arrivent par `NutkinMap.setSaver(on)` (voir `jsCall` dans MapBridge.kt).
 */
internal data class MapDeviceInfo(val refreshHz: Float, val cores: Int, val memMb: Int, val saver: Boolean) {
    /** Ajoute les champs connus (les valeurs absurdes ou inconnues sont omises, la page garde alors son défaut). */
    fun putInto(o: JSONObject): JSONObject = o.apply {
        if (refreshHz in 10f..500f) put("refreshHz", Math.round(refreshHz * 10) / 10.0)
        if (cores in 1..64) put("cores", cores)
        if (memMb in 128..1_048_576) put("memMb", memMb)
        put("saver", saver)
    }

    companion object {
        fun read(context: Context): MapDeviceInfo {
            val app = context.applicationContext
            val hz = runCatching { app.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate }.getOrNull() ?: 0f
            val mem = runCatching {
                val mi = ActivityManager.MemoryInfo()
                app.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mi)
                (mi.totalMem / (1024 * 1024)).toInt()
            }.getOrDefault(0)
            return MapDeviceInfo(hz, Runtime.getRuntime().availableProcessors(), mem, powerSave(app))
        }

        /** Économie de batterie active (faux si on ne peut pas le savoir). */
        fun powerSave(context: Context): Boolean =
            runCatching { context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)
    }
}

/**
 * Reprise après la mort du moteur de rendu de la WebView : au plus [max] reprises dans [windowMs], sinon on abandonne
 * (globe dessiné) plutôt que de boucler sur un téléphone qui n'a plus de mémoire.
 */
internal class CrashBudget(private val max: Int = 2, private val windowMs: Long = 60_000L) {
    private val times = ArrayDeque<Long>()

    /** Enregistre un plantage à l'instant [nowMs] ; vrai si on a le droit de relancer la carte. */
    fun allow(nowMs: Long): Boolean {
        while (times.isNotEmpty() && nowMs - times.first() > windowMs) times.removeFirst()
        if (times.size >= max) return false
        times.addLast(nowMs)
        return true
    }
}

/**
 * Que faire d'un `onTrimMemory(level)` (niveaux `ComponentCallbacks2` : 10 = RUNNING_LOW, 15 = RUNNING_CRITICAL, 20 = UI_HIDDEN,
 * 40 et plus = processus en cache). Logique pure, testée en JVM.
 */
internal object MapTrimPolicy {
    private const val RUNNING_LOW = 10
    private const val RUNNING_CRITICAL = 15
    private const val UI_HIDDEN = 20

    /**
     * La WebView de réserve (carte pas à l'écran) est libérée si le système manque de mémoire alors que l'appli est devant
     * (10, 15) ou si le processus passe en cache (40 et plus). Simple passage en arrière-plan (20) : on la garde, la
     * carte reste prête au retour.
     */
    fun destroyIdle(level: Int): Boolean = level >= RUNNING_LOW && level != UI_HIDDEN

    /** Le préchargement s'arrête dès que la mémoire se fait rare ou que l'appli quitte l'écran. */
    fun stopPrefetch(level: Int): Boolean = level >= RUNNING_LOW

    /** Carte à l'écran : on prévient la page seulement quand la situation est critique. */
    fun tellPage(level: Int): Boolean = level >= RUNNING_CRITICAL && level != UI_HIDDEN
}
