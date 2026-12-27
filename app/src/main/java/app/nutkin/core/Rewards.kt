package app.nutkin.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * La « réserve » de l'écureuil : noisettes, série de jours, niveau, coffre du jour, défi du week-end, bilan.
 * Mêmes règles que Game.swift et Rewards.swift (iPhone). Les jours sont ceux du calendrier local.
 */
data class Game(
    val acorns: Int = 0,
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val lastActiveDay: Long? = null,
    /** Une « série gelée » par semaine : un jour raté ne casse pas la série. */
    val freezes: Int = 1,
    val lastFreezeWeek: Long? = null,
    val chestDay: Long? = null,
    val challengeWeek: Long? = null,
    val recapWeek: Long? = null,
    val seenLevel: Int? = null,
) {
    enum class Action(val points: Int) { SAVED(1), DONE(5), SORTED(1), CHEST(2), CHALLENGE(20) }

    data class Level(val emoji: String, private val fr: String, private val en: String, val threshold: Int) {
        val name: String get() = tr(fr, en)
    }

    fun earn(action: Action, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Game {
        val today = epochDay(now, zone)
        val week = week(now, zone)
        var f = if (lastFreezeWeek != week) 1 else freezes
        val g = copy(acorns = acorns + action.points, lastFreezeWeek = week)
        val last = lastActiveDay ?: return g.copy(freezes = f, streak = 1, lastActiveDay = today, bestStreak = max(bestStreak, 1))
        if (today == last) return g.copy(freezes = f)
        val s = when {
            today == last + 1 -> streak + 1
            today == last + 2 && f > 0 -> { f -= 1; streak + 1 }
            else -> 1
        }
        return g.copy(freezes = f, streak = s, lastActiveDay = today, bestStreak = max(bestStreak, s))
    }

    /** Série affichée : retombe à zéro quand plus de deux jours ont passé. */
    fun currentStreak(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Int {
        val last = lastActiveDay ?: return 0
        val gap = epochDay(now, zone) - last
        return when {
            gap <= 1 -> streak
            gap == 2L && freezes > 0 -> streak
            else -> 0
        }
    }

    fun challengeDone(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) = challengeWeek == week(now, zone)

    /** Une adresse testée du vendredi au dimanche : +20 noisettes, une fois par week-end. null sinon. */
    fun completeChallenge(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Game? =
        if (!isWeekend(now, zone) || challengeDone(now, zone)) null else copy(challengeWeek = week(now, zone)).earn(Action.CHALLENGE, now, zone)

    fun chestReady(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) = chestDay != epochDay(now, zone)

    fun openChest(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Game? =
        if (!chestReady(now, zone)) null else copy(chestDay = epochDay(now, zone)).earn(Action.CHEST, now, zone)

    fun recapReady(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Boolean =
        recapKey(now, zone)?.let { it != recapWeek } ?: false

    fun seeRecap(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Game =
        recapKey(now, zone)?.let { copy(recapWeek = it) } ?: this

    /** Quand prévenir que la série s'arrête : 19 h le jour où elle tomberait. Rien pour une série d'un seul jour. */
    fun streakReminder(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long? {
        val last = lastActiveDay ?: return null
        if (currentStreak(now, zone) < 2) return null
        val evening = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone).toLocalDate().atTime(19, 0)
        fun millis(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()
        if (last == epochDay(now, zone)) return millis(evening.plusDays(1))
        return millis(evening).takeIf { now < it }
    }

    val levelIndex: Int get() = levels.indexOfLast { acorns >= it.threshold }.coerceAtLeast(0)
    val level: Level get() = levels[levelIndex]
    val next: Level? get() = levels.getOrNull(levelIndex + 1)
    /** Avancement vers le niveau suivant, de 0 à 1. */
    val progress: Float get() = next?.let { (acorns - level.threshold).toFloat() / (it.threshold - level.threshold) } ?: 1f

    /** Niveau atteint mais pas encore fêté. */
    val pendingLevel: Int? get() = levelIndex.takeIf { it > (seenLevel ?: 0) }
    fun acknowledgeLevel() = copy(seenLevel = levelIndex)

    /** « clé=valeur » par ligne. */
    fun encode(): String = listOf(
        "acorns" to acorns, "streak" to streak, "best" to bestStreak, "last" to lastActiveDay, "freezes" to freezes,
        "freezeWeek" to lastFreezeWeek, "chest" to chestDay, "challenge" to challengeWeek, "recap" to recapWeek, "seen" to seenLevel,
    ).filter { it.second != null }.joinToString("\n") { "${it.first}=${it.second}" }

    companion object {
        val levels = listOf(
            Level("🌰", "Graine", "Seed", 0),
            Level("🌱", "Pousse", "Sprout", 25),
            Level("🪴", "Arbuste", "Shrub", 100),
            Level("🌳", "Chêne", "Oak", 300),
            Level("🐿️", "Grand écureuil", "Great squirrel", 750),
        )

        fun decode(s: String?): Game {
            val m = s.orEmpty().lineSequence().mapNotNull { l -> l.split('=').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            fun i(k: String) = m[k]?.toIntOrNull()
            fun l(k: String) = m[k]?.toLongOrNull()
            return Game(i("acorns") ?: 0, i("streak") ?: 0, i("best") ?: 0, l("last"), i("freezes") ?: 1, l("freezeWeek"), l("chest"), l("challenge"), l("recap"), i("seen"))
        }

        /** Jour du calendrier local, compté depuis le 1er janvier 1970 (un jeudi). */
        fun epochDay(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long =
            Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
        /** Semaine commençant le lundi. */
        fun week(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long = Math.floorDiv(epochDay(now, zone) + 3, 7L)
        /** 0 = lundi … 6 = dimanche. */
        fun weekday(now: Long, zone: ZoneId = ZoneId.systemDefault()): Int = Math.floorMod(epochDay(now, zone) + 3, 7L).toInt()
        fun isWeekend(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) = weekday(now, zone) >= 4

        /** La semaine à raconter : celle qui se termine (dimanche) ou vient de se terminer (lundi). */
        fun recapKey(now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Long? = when (weekday(now, zone)) {
            6 -> week(now, zone)
            0 -> week(now, zone) - 1
            else -> null
        }
    }
}

/** Les pays du monde, hors ligne (countries.tsv, tiré de Natural Earth) : même logique qu'Atlas.swift. */
class Atlas(tsv: String) {
    data class Point(val lat: Double, val lon: Double)

    private class Country(val code: String, val rings: List<List<Point>>) {
        val south = rings.minOf { r -> r.minOf { it.lat } }
        val north = rings.maxOf { r -> r.maxOf { it.lat } }
        val west = rings.minOf { r -> r.minOf { it.lon } }
        val east = rings.maxOf { r -> r.maxOf { it.lon } }
    }

    private val countries: List<Country> = tsv.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        if (f.size < 2) return@mapNotNull null
        val rings = f.drop(1).map { ring ->
            ring.split(' ').mapNotNull { pair ->
                val c = pair.indexOf(',')
                if (c < 0) null else {
                    val x = pair.substring(0, c).toIntOrNull()
                    val y = pair.substring(c + 1).toIntOrNull()
                    if (x == null || y == null) null else Point(y / 100.0, x / 100.0)
                }
            }
        }.filter { it.isNotEmpty() }
        if (rings.isEmpty()) null else Country(f[0], rings)
    }.toList()

    /** Code ISO du pays à ces coordonnées ; au bord de l'eau (moins de 50 km), le plus proche. */
    fun country(lat: Double, lon: Double): String? {
        val slack = 0.45
        val kx = max(cos(lat * Math.PI / 180), 0.2)
        var near: String? = null
        var nearD = Double.MAX_VALUE
        for (c in countries) {
            if (lat < c.south - slack || lat > c.north + slack || lon < c.west - slack / kx || lon > c.east + slack / kx) continue
            var inside = false
            var best = Double.MAX_VALUE
            for (ring in c.rings) {
                if (ring.size <= 2) continue
                var j = ring.size - 1
                for (i in ring.indices) {
                    val a = ring[i]
                    val b = ring[j]
                    if ((a.lat > lat) != (b.lat > lat) && lon < (b.lon - a.lon) * (lat - a.lat) / (b.lat - a.lat) + a.lon) inside = !inside
                    // distance au segment, longitudes resserrées selon la latitude
                    val ax = (a.lon - lon) * kx
                    val ay = a.lat - lat
                    val dx = (b.lon - a.lon) * kx
                    val dy = b.lat - a.lat
                    val len = dx * dx + dy * dy
                    val t = if (len > 0) min(max(-(ax * dx + ay * dy) / len, 0.0), 1.0) else 0.0
                    val px = ax + t * dx
                    val py = ay + t * dy
                    best = min(best, sqrt(px * px + py * py))
                    j = i
                }
            }
            if (inside) return c.code
            if (best <= slack && best < nearD) { near = c.code; nearD = best }
        }
        return near
    }

    fun unlocked(points: List<Pair<Double, Double>>): Set<String> = points.mapNotNull { country(it.first, it.second) }.toSet()

    /** Contours d'un pays, pour le colorier sur le globe. */
    fun rings(code: String): List<List<Point>> = countries.firstOrNull { it.code == code }?.rings.orEmpty()

    companion object {
        /** 193 États membres de l'ONU et 2 observateurs : le « sur 195 ». */
        const val WORLD_TOTAL = 195

        /** 🇫🇷 à partir de « FR ». */
        fun flag(code: String): String = code.uppercase().map { String(Character.toChars(127397 + it.code)) }.joinToString("")

        var loader: (() -> String)? = null
        val default: Atlas? by lazy { loader?.let { runCatching { Atlas(it()) }.getOrNull() } }
    }
}
