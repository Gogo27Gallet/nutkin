package app.nutkin.ui.map

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Préchargement discret des tuiles autour des lieux de l'utilisateur : zoomer sur une de ses villes est alors instantané et
 * net, même sans réseau. Tout est borné (voir [PrefetchPlanner], [PrefetchMode], [PrefetchLedger]) :
 *
 * - quoi : 77 tuiles satellite par lieu (z8 à z15, ≈ 2,5 Mo) + 27 tuiles vectorielles pour les 3 premiers lieux ;
 * - combien : 5 lieux, 480 tuiles et 20 Mo par passage en Wi-Fi ; 2 lieux, 120 tuiles et 4 Mo en données mobiles ;
 *   1 000 tuiles et 40 Mo par jour au plus ; les tuiles déjà en cache ne coûtent rien ;
 * - quand : après la première image de la carte, 2 s après le dernier changement d'épingles, jamais hors ligne, en itinérance,
 *   en économiseur de données, en économie de batterie, batterie sous 20 % (hors charge) ni avec moins de 400 Mo libres ;
 * - comment : 3 fils à la plus basse priorité, qui s'effacent dès que l'écran télécharge, une tuile après l'autre, arrêt net sur
 *   un refus du serveur (429, 403, 503) ou 5 échecs d'affilée.
 *
 * Les lieux sont gardés sur le téléphone : au prochain lancement, le préchauffage de la carte précharge déjà leurs environs.
 */
internal class MapPrefetcher(private val app: Context, private val http: MapHttpCache) {
    private val gen = AtomicInteger()
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "map-prefetch-plan").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    /** Dernier plan mené à bout dans ce processus (évite de refaire le même à chaque changement d'épingles). */
    private var lastKey = ""

    /**
     * Demande un passage pour ces épingles (vide : les lieux du dernier lancement). Remplace la demande précédente ;
     * [camera] (si elle est assez zoomée) compte comme un lieu de plus.
     */
    fun request(points: List<Pair<Double, Double>>, camera: MapCamera?, delayMs: Long = DEBOUNCE_MS) {
        val g = gen.incrementAndGet()
        runCatching { exec.execute { runCatching { run(g, points, camera, delayMs) } } }
    }

    /** Arrête le passage en cours (mémoire basse, carte détruite). */
    fun cancel() { gen.incrementAndGet() }

    private fun run(g: Int, points: List<Pair<Double, Double>>, camera: MapCamera?, delayMs: Long) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        Thread.sleep(delayMs)
        if (gen.get() != g) return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pts = ArrayList<Pair<Double, Double>>(points)
        if (pts.isEmpty()) pts += decodeSites(prefs.getString(KEY_SITES, null))
        else {
            val top = PrefetchPlanner.sites(pts, SAVED_SITES)
            prefs.edit().putString(KEY_SITES, encodeSites(top)).apply()
        }
        if (camera != null && camera.zoom >= 5.0) pts += camera.lat to camera.lon
        if (pts.isEmpty()) return

        val mode = PrefetchGate.mode(conditions(app))
        val today = TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis())
        val ledger = PrefetchLedger(prefs.getLong(KEY_DAY, -1), prefs.getInt(KEY_TILES, 0), prefs.getLong(KEY_BYTES, 0))
        val budget = mode.budget?.let { ledger.remaining(it, today) } ?: return
        val sites = PrefetchPlanner.sites(pts, budget.maxSites)
        val vector = http.vectorTemplate
        val key = "${mode.name}|${vector != null}|" + sites.joinToString(";") { "%.2f,%.2f".format(java.util.Locale.ROOT, it.lat, it.lon) }
        if (key == lastKey) return
        val urls = PrefetchPlanner.plan(sites, MapStyles.SATELLITE_TILES, vector, budget.vectorSites)

        // les conditions sont relues toutes les 10 s : la batterie ou le réseau peuvent changer en route
        val checkedAt = AtomicLong(System.nanoTime())
        val result = PrefetchRunner.run(
            urls, budget.maxTiles, budget.maxBytes, WORKERS,
            fetch = http::prefetchOne,
            stop = {
                if (gen.get() != g) true
                else if (System.nanoTime() - checkedAt.get() > 10_000_000_000L) {
                    checkedAt.set(System.nanoTime())
                    PrefetchGate.mode(conditions(app)) == PrefetchMode.OFF
                } else false
            },
            throttle = {
                var waited = 0
                while (http.foregroundBusy() && gen.get() == g && waited < 40) { Thread.sleep(150); waited++ }
                Thread.sleep(POLITE_MS)
            },
        )
        val next = ledger.plus(today, result.tiles, result.bytes)
        prefs.edit().putLong(KEY_DAY, next.day).putInt(KEY_TILES, next.tiles).putLong(KEY_BYTES, next.bytes).apply()
        if (!result.aborted) lastKey = key
    }

    companion object {
        private const val PREFS = "map_prefetch"
        private const val KEY_SITES = "sites"
        private const val KEY_DAY = "day"
        private const val KEY_TILES = "tiles"
        private const val KEY_BYTES = "bytes"
        private const val SAVED_SITES = 8
        const val DEBOUNCE_MS = 2_000L
        private const val WORKERS = 3
        /** Politesse envers le serveur : une courte pause entre deux tuiles d'un même fil (≈ 100 tuiles/s au plus, en pratique 10 à 30). */
        private const val POLITE_MS = 20L

        fun encodeSites(sites: List<PrefetchSite>): String = sites.joinToString(";") { "${it.lat},${it.lon}" }

        fun decodeSites(s: String?): List<Pair<Double, Double>> = s.orEmpty().split(';').mapNotNull { p ->
            val (a, b) = p.split(',').takeIf { it.size == 2 } ?: return@mapNotNull null
            val lat = a.toDoubleOrNull() ?: return@mapNotNull null
            val lon = b.toDoubleOrNull() ?: return@mapNotNull null
            if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
        }

        /**
         * L'état du téléphone. Si le réseau ne peut pas être lu (permission absente), on se comporte comme hors ligne :
         * mieux vaut ne rien précharger que précharger sans garde-fou.
         */
        fun conditions(ctx: Context): PrefetchConditions {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            var online = false; var metered = true; var roaming = false; var saver = false
            try {
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                metered = cm?.isActiveNetworkMetered != false
                // l'indicateur « hors itinérance » n'existe qu'à partir d'Android 9 ; avant, l'ancienne API de réseau le dit
                roaming = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING) == false
                else @Suppress("DEPRECATION") (cm?.activeNetworkInfo?.isRoaming == true)
                saver = cm?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            } catch (e: Exception) {
                online = false
            }
            val b: Intent? = runCatching { ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
            val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
            val status = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL ||
                (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            return PrefetchConditions(
                online = online, metered = metered, roaming = roaming, dataSaver = saver,
                powerSave = MapDeviceInfo.powerSave(ctx), batteryPct = pct, charging = charging, freeBytes = MapHttpCache.freeBytes(ctx),
            )
        }
    }
}
