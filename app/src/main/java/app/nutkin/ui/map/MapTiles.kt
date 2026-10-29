package app.nutkin.ui.map

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/** Mathématiques des tuiles « Web Mercator » (schéma XYZ, tuiles de 256 px côté serveur), sans Android. */
internal object TileMath {
    const val MAX_LAT = 85.05112878

    private fun n(z: Int): Int = 1 shl z

    fun x(lon: Double, z: Int): Int {
        val n = n(z)
        val v = floor((lon.coerceIn(-180.0, 180.0) + 180.0) / 360.0 * n).toInt()
        return v.coerceIn(0, n - 1)
    }

    fun y(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-MAX_LAT, MAX_LAT))
        val n = n(z)
        val v = floor((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0 * n).toInt()
        return v.coerceIn(0, n - 1)
    }

    /**
     * Les tuiles du rectangle de (2·[rx]+1) × (2·[ry]+1) tuiles autour du point, la tuile du centre d'abord puis vers
     * l'extérieur (si le budget s'arrête en route, ce sont les plus proches qui sont là). Longitude bouclée, latitude
     * coupée aux pôles, sans doublon aux petits zooms.
     */
    fun around(lat: Double, lon: Double, z: Int, rx: Int, ry: Int): List<Pair<Int, Int>> {
        val n = n(z)
        val cx = x(lon, z); val cy = y(lat, z)
        val out = LinkedHashSet<Pair<Int, Int>>()
        val cells = ArrayList<Triple<Int, Int, Int>>()
        for (dy in -ry..ry) for (dx in -rx..rx) cells += Triple(dx, dy, dx * dx + dy * dy)
        cells.sortBy { it.third }
        for ((dx, dy, _) in cells) {
            val y = cy + dy
            if (y !in 0 until n) continue
            out += (((cx + dx) % n + n) % n) to y
        }
        return out.toList()
    }

    /** Remplit un modèle d'adresse `{z}` `{x}` `{y}`. */
    fun fill(template: String, z: Int, x: Int, y: Int): String =
        template.replace("{z}", z.toString()).replace("{x}", x.toString()).replace("{y}", y.toString())

    /** Taille approximative d'un côté de tuile, en km, à cette latitude (pour les tests et la doc). */
    fun tileKm(lat: Double, z: Int): Double = 40_075.0 * cos(Math.toRadians(lat)) / 2.0.pow(z)
}

/** Un lieu à précharger : le centre d'un groupe d'épingles proches, et le nombre d'épingles du groupe. */
internal data class PrefetchSite(val lat: Double, val lon: Double, val weight: Int)

/** Un niveau de zoom (de tuile) et le demi-côté (en tuiles) de la fenêtre préchargée autour du lieu. */
internal data class Ring(val z: Int, val rx: Int, val ry: Int)

/**
 * Plan de préchargement : QUELLES tuiles, autour de QUELS lieux. Tout est borné d'avance, pour rester un usage modeste
 * des serveurs d'imagerie (Esri) : pas de moissonnage, seulement les environs des lieux de l'utilisateur.
 *
 * Par lieu (zooms de tuile Esri ; avec les tuiles de 128 px que la carte demande en qualité complète, le zoom de carte
 * vaut le zoom de tuile moins 2, moins 1 en qualité légère) :
 *  - z15 : 5 × 7 = 35 tuiles (la vue de rue autour de l'épingle, zoom de carte ≈ 13,5 en qualité complète),
 *  - z14 : 3 × 5 = 15, z12 / z10 / z8 : 3 × 3 = 9 chacune (le survol d'approche) ;
 *  soit 77 tuiles satellite (≈ 2,5 Mo) par lieu, plus 27 tuiles vectorielles (routes et noms, ≈ 0,5 Mo) pour les 3 premiers lieux.
 * Au plus [PrefetchBudget.maxSites] lieux (les plus chargés d'abord), et [PrefetchBudget.maxTiles] / [PrefetchBudget.maxBytes]
 * par passage (voir [PrefetchMode]).
 */
internal object PrefetchPlanner {
    /** Du plus utile (la vue finale) au plus lointain : si le budget s'arrête, ce sont les gros plans qui restent. */
    val SATELLITE_RINGS = listOf(Ring(15, 2, 3), Ring(14, 1, 2), Ring(12, 1, 1), Ring(10, 1, 1), Ring(8, 1, 1))
    val VECTOR_RINGS = listOf(Ring(14, 1, 1), Ring(11, 1, 1), Ring(8, 1, 1))

    /** Groupes d'épingles : une case de 0,2° (≈ 20 km) = un lieu. */
    const val CELL_DEG = 0.2

    /** Épingles → lieux à précharger, les plus chargés d'abord ([max] au plus ; à égalité, l'ordre d'arrivée). */
    fun sites(points: List<Pair<Double, Double>>, max: Int): List<PrefetchSite> {
        class Acc(var lat: Double, var lon: Double, var n: Int)
        val cells = LinkedHashMap<Pair<Long, Long>, Acc>()
        for ((lat, lon) in points) {
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) continue
            val key = floor(lat / CELL_DEG).toLong() to floor(lon / CELL_DEG).toLong()
            val a = cells.getOrPut(key) { Acc(0.0, 0.0, 0) }
            a.lat += lat; a.lon += lon; a.n++
        }
        return cells.values.withIndex()
            .sortedWith(compareByDescending<IndexedValue<Acc>> { it.value.n }.thenBy { it.index })
            .take(max.coerceAtLeast(0))
            .map { PrefetchSite(it.value.lat / it.value.n, it.value.lon / it.value.n, it.value.n) }
    }

    /**
     * Adresses à précharger, dans l'ordre : lieu par lieu (le plus chargé complet avant le suivant), satellite puis
     * vectoriel. [vectorTemplate] null (style pas encore lu) : satellite seul. Sans doublon.
     */
    fun plan(sites: List<PrefetchSite>, satelliteTemplate: String, vectorTemplate: String?, vectorSites: Int): List<String> {
        val out = LinkedHashSet<String>()
        sites.forEachIndexed { i, s ->
            for (r in SATELLITE_RINGS) for ((x, y) in TileMath.around(s.lat, s.lon, r.z, r.rx, r.ry)) out += TileMath.fill(satelliteTemplate, r.z, x, y)
            if (vectorTemplate != null && i < vectorSites) {
                for (r in VECTOR_RINGS) for ((x, y) in TileMath.around(s.lat, s.lon, r.z, r.rx, r.ry)) out += TileMath.fill(vectorTemplate, r.z, x, y)
            }
        }
        return out.toList()
    }
}

/** Ce qu'un passage de préchargement a le droit de faire. */
internal data class PrefetchBudget(val maxTiles: Int, val maxBytes: Long, val maxSites: Int, val vectorSites: Int)

/**
 * Mode de préchargement selon l'état du téléphone. Wi-Fi (réseau non facturé) : budget complet. Données mobiles : budget
 * réduit (2 lieux, 120 tuiles, 4 Mo, pas de vectoriel). Jamais : hors ligne, itinérance, économiseur de données,
 * économie de batterie, batterie sous 20 % hors charge, moins de 400 Mo libres.
 */
internal enum class PrefetchMode(val budget: PrefetchBudget?) {
    OFF(null),
    METERED(PrefetchBudget(maxTiles = 120, maxBytes = 4L * 1024 * 1024, maxSites = 2, vectorSites = 0)),
    FULL(PrefetchBudget(maxTiles = 480, maxBytes = 20L * 1024 * 1024, maxSites = 5, vectorSites = 3)),
}

internal data class PrefetchConditions(
    val online: Boolean,
    val metered: Boolean,
    val roaming: Boolean,
    val dataSaver: Boolean,
    val powerSave: Boolean,
    /** 0..100, -1 si inconnu. */
    val batteryPct: Int,
    val charging: Boolean,
    val freeBytes: Long,
)

internal object PrefetchGate {
    const val MIN_FREE_BYTES = 400L * 1024 * 1024
    const val MIN_BATTERY_PCT = 20

    fun mode(c: PrefetchConditions): PrefetchMode = when {
        !c.online || c.roaming || c.dataSaver || c.powerSave -> PrefetchMode.OFF
        c.batteryPct in 0 until MIN_BATTERY_PCT && !c.charging -> PrefetchMode.OFF
        c.freeBytes in 0 until MIN_FREE_BYTES -> PrefetchMode.OFF
        c.metered -> PrefetchMode.METERED
        else -> PrefetchMode.FULL
    }
}

/**
 * Plafond journalier, tous passages confondus (gardé sur le téléphone) : 1 000 tuiles / 40 Mo par jour au plus, même si
 * l'utilisateur ajoute des épingles toute la journée. Un nouveau jour repart de zéro.
 */
internal data class PrefetchLedger(val day: Long, val tiles: Int, val bytes: Long) {
    /** Budget restant aujourd'hui ([today] = jours depuis 1970), null s'il ne reste presque rien. */
    fun remaining(budget: PrefetchBudget, today: Long): PrefetchBudget? {
        val usedTiles = if (day == today) tiles else 0
        val usedBytes = if (day == today) bytes else 0L
        val tilesLeft = DAILY_MAX_TILES - usedTiles
        val bytesLeft = DAILY_MAX_BYTES - usedBytes
        if (tilesLeft < MIN_WORTH_TILES || bytesLeft < MIN_WORTH_BYTES) return null
        return budget.copy(maxTiles = minOf(budget.maxTiles, tilesLeft), maxBytes = minOf(budget.maxBytes, bytesLeft))
    }

    fun plus(today: Long, tiles: Int, bytes: Long): PrefetchLedger =
        if (day == today) PrefetchLedger(day, this.tiles + tiles, this.bytes + bytes) else PrefetchLedger(today, tiles, bytes)

    companion object {
        const val DAILY_MAX_TILES = 1_000
        const val DAILY_MAX_BYTES = 40L * 1024 * 1024
        private const val MIN_WORTH_TILES = 20
        private const val MIN_WORTH_BYTES = 512L * 1024
        val EMPTY = PrefetchLedger(-1, 0, 0)
    }
}

/** Résultat du chargement d'une tuile par le préchargement. */
internal sealed interface PrefetchFetch {
    /** Déjà dans le cache : rien téléchargé, ne compte pas dans le budget. */
    data object Cached : PrefetchFetch
    data class Downloaded(val bytes: Long) : PrefetchFetch
    /** [fatal] : le serveur dit stop (429, 403, 503…) — on arrête tout le passage. */
    data class Failed(val fatal: Boolean) : PrefetchFetch
}

internal class PrefetchResult(val tiles: Int, val bytes: Long, val cached: Int, val aborted: Boolean)

/**
 * Exécute un plan avec [workers] fils (faible priorité côté appelant). S'arrête dès que le budget de tuiles ou d'octets est
 * atteint (dépassement possible d'au plus [workers] tuiles), sur [stop], sur une erreur fatale du serveur, ou après
 * [MAX_CONSECUTIVE_FAILURES] échecs d'affilée (réseau perdu). [throttle] est appelé avant chaque tuile (pause si l'écran
 * a besoin du réseau, petit délai de politesse).
 */
internal object PrefetchRunner {
    const val MAX_CONSECUTIVE_FAILURES = 5

    fun run(
        urls: List<String>,
        maxTiles: Int,
        maxBytes: Long,
        workers: Int,
        fetch: (String) -> PrefetchFetch,
        stop: () -> Boolean = { false },
        throttle: () -> Unit = {},
    ): PrefetchResult {
        val next = AtomicInteger()
        val tiles = AtomicInteger(); val bytes = AtomicLong(); val cached = AtomicInteger()
        val failures = AtomicInteger(); val aborted = AtomicBoolean()
        fun worker() {
            while (!aborted.get()) {
                if (stop()) { aborted.set(true); return }
                if (tiles.get() >= maxTiles || bytes.get() >= maxBytes) return
                val i = next.getAndIncrement()
                if (i >= urls.size) return
                throttle()
                when (val r = fetch(urls[i])) {
                    PrefetchFetch.Cached -> cached.incrementAndGet()
                    is PrefetchFetch.Downloaded -> { tiles.incrementAndGet(); bytes.addAndGet(r.bytes); failures.set(0) }
                    is PrefetchFetch.Failed -> if (r.fatal || failures.incrementAndGet() >= MAX_CONSECUTIVE_FAILURES) aborted.set(true)
                }
            }
        }
        if (workers <= 1) worker()
        else {
            val ts = List(workers) { Thread(::worker, "map-prefetch-$it").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
            ts.forEach { it.start() }
            ts.forEach { runCatching { it.join() } }
        }
        return PrefetchResult(tiles.get(), bytes.get(), cached.get(), aborted.get())
    }
}
