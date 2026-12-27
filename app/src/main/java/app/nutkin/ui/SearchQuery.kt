package app.nutkin.ui

import app.nutkin.core.tr
import app.nutkin.core.Platform
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class DateRange(private val fr: String, private val en: String, val token: String) {
    Today("Aujourd'hui", "Today", "aujourdhui"), Week("7 jours", "7 days", "7j"), Month("30 jours", "30 days", "30j"), Year("Cette année", "This year", "annee");

    val label: String get() = tr(fr, en)
    /** Mots compris après « date: » : le jeton français et son équivalent anglais. */
    val tokens: Set<String> get() = setOf(token) + when (this) { Today -> setOf("today"); Week -> setOf("7d"); Month -> setOf("30d"); Year -> setOf("year") }

    /** Début de la période (ms), dans le fuseau du téléphone. */
    fun since(now: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start: LocalDate = when (this) {
            Today -> today
            Week -> today.minusDays(6)
            Month -> today.minusDays(29)
            Year -> today.withDayOfYear(1)
        }
        return start.atStartOfDay(zone).toInstant().toEpochMilli()
    }
}

enum class SortOrder(private val fr: String, private val en: String, val token: String) {
    Recent("Récent", "Newest", "recent"), Oldest("Ancien", "Oldest", "ancien"), Alpha("A → Z", "A → Z", "az"), Place("Par lieu", "By place", "lieu");

    val label: String get() = tr(fr, en)
    /** Mots compris après « tri: » / « sort: ». */
    val tokens: Set<String> get() = setOf(token) + when (this) { Recent -> setOf("newest"); Oldest -> setOf("oldest"); Alpha -> setOf("alpha"); Place -> setOf("place") }
}

/** Filtres choisis avec les puces. Tout est combiné en ET avec ce qui est tapé dans le champ. */
data class SearchFilters(
    val platforms: Set<Platform> = emptySet(),
    /** « Autres » : toute plateforme qui n'a pas sa propre puce. */
    val others: Set<Platform> = emptySet(),
    val collectionId: Long? = null,
    val withPlace: Boolean = false,
    val withNote: Boolean = false,
    val date: DateRange? = null,
    val sort: SortOrder = SortOrder.Recent,
) {
    val active: Boolean get() = platforms.isNotEmpty() || others.isNotEmpty() || collectionId != null || withPlace || withNote || date != null
    val changed: Boolean get() = active || sort != SortOrder.Recent
}

/**
 * Ce que comprend le champ de recherche. Le texte libre passe par la recherche tolérante ([app.nutkin.core.FuzzySearch]) ;
 * les opérateurs filtrent ensuite :
 * `#tag`, `@auteur`, `lieu:Lisbonne`, `playlist:cuisine`, `plateforme:tiktok`, `avec:lieu`, `avec:note`,
 * `date:7j|30j|aujourdhui|annee`, `tri:recent|ancien|az|lieu`. Valeurs avec espaces entre guillemets : `lieu:"New York"`.
 */
data class ParsedQuery(
    val text: String = "",
    val tags: List<String> = emptyList(),
    val authors: List<String> = emptyList(),
    val places: List<String> = emptyList(),
    val playlists: List<String> = emptyList(),
    val platforms: List<String> = emptyList(),
    val withPlace: Boolean = false,
    val withNote: Boolean = false,
    val date: DateRange? = null,
    val sort: SortOrder? = null,
) {
    val hasOperators: Boolean
        get() = tags.isNotEmpty() || authors.isNotEmpty() || places.isNotEmpty() || playlists.isNotEmpty() || platforms.isNotEmpty() || withPlace || withNote || date != null || sort != null

    /** Ce qui a été compris, en clair (« 📍 Lisbonne », « #brunch »), pour l'afficher sous le champ. */
    fun understood(): List<String> = buildList {
        tags.forEach { add("#$it") }
        authors.forEach { add("@$it") }
        places.forEach { add("📍 $it") }
        playlists.forEach { add("🗂️ $it") }
        platforms.forEach { add("▶️ $it") }
        if (withPlace) add(tr("avec un lieu", "with a place"))
        if (withNote) add(tr("avec une note", "with a note"))
        date?.let { add("🗓️ ${it.label}") }
        sort?.let { add(tr("Tri : ${it.label}", "Sort: ${it.label}")) }
    }
}

object SearchQuery {
    private val tokenRegex = Regex("""([\p{L}]+):"([^"]*)"?|"([^"]*)"?|(\S+)""")

    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim()

    fun parse(raw: String): ParsedQuery {
        val free = mutableListOf<String>()
        val tags = mutableListOf<String>(); val authors = mutableListOf<String>(); val places = mutableListOf<String>()
        val playlists = mutableListOf<String>(); val platforms = mutableListOf<String>()
        var withPlace = false; var withNote = false; var date: DateRange? = null; var sort: SortOrder? = null
        for (m in tokenRegex.findAll(raw)) {
            val (key, value) = when {
                m.groupValues[1].isNotEmpty() -> m.groupValues[1] to m.groupValues[2]
                m.groupValues[3].isNotEmpty() || m.value.startsWith("\"") -> { free += m.groupValues[3]; continue }
                else -> {
                    val t = m.groupValues[4]
                    val i = t.indexOf(':')
                    if (i > 0 && i < t.length - 1) t.substring(0, i) to t.substring(i + 1) else {
                        when {
                            t.length > 1 && t.startsWith("#") -> tags += t.drop(1).trimEnd(',', '.', ';')
                            t.length > 1 && t.startsWith("@") -> authors += t.drop(1).trimEnd(',', '.', ';')
                            else -> free += t
                        }
                        continue
                    }
                }
            }
            val v = value.trim()
            if (v.isEmpty()) continue
            when (fold(key)) {
                "lieu", "place", "ou" -> places += v
                "playlist", "liste", "collection" -> playlists += v
                "plateforme", "platform", "source", "app" -> platforms += v
                "avec", "with" -> when (fold(v)) { "lieu", "lieux", "place", "places" -> withPlace = true; "note", "notes" -> withNote = true; else -> free += "$key:$value" }
                "date", "depuis", "since" -> DateRange.entries.firstOrNull { fold(v).replace("'", "") in it.tokens || fold(it.label) == fold(v) }?.let { date = it } ?: run { free += "$key:$value" }
                "tri", "trier", "sort" -> SortOrder.entries.firstOrNull { fold(v) in it.tokens }?.let { sort = it } ?: run { free += "$key:$value" }
                "auteur", "compte", "author", "account" -> authors += v.removePrefix("@")
                "tag" -> tags += v.removePrefix("#")
                else -> free += "$key:$value"
            }
        }
        return ParsedQuery(free.joinToString(" ").trim(), tags, authors, places, playlists, platforms, withPlace, withNote, date, sort)
    }

    /** Plateforme désignée par un mot : « tiktok », « insta », « yt », « web »… */
    fun platformFor(word: String): Platform? {
        val w = fold(word)
        val alias = mapOf("insta" to Platform.Instagram, "ig" to Platform.Instagram, "yt" to Platform.YouTube, "twitter" to Platform.X, "site" to Platform.Web, "lien" to Platform.Web)
        return alias[w] ?: Platform.entries.firstOrNull { fold(it.name) == w || fold(it.label) == w } ?: Platform.entries.firstOrNull { fold(it.label).startsWith(w) && w.length >= 3 }
    }

    /** Les puces écrites en opérateurs, pour épingler une recherche complète dans une seule ligne de texte. */
    fun serialize(text: String, f: SearchFilters, collections: List<CollectionWithCount>): String = buildList {
        if (text.isNotBlank()) add(text.trim())
        // jetons écrits dans la langue de l'interface (les deux sont toujours compris par [parse])
        (f.platforms + f.others).forEach { add(tr("plateforme:", "platform:") + it.name.lowercase()) }
        f.collectionId?.let { id -> collections.firstOrNull { it.id == id }?.let { add("playlist:" + quote(it.name)) } }
        if (f.withPlace) add(tr("avec:lieu", "with:place"))
        if (f.withNote) add(tr("avec:note", "with:note"))
        f.date?.let { add("date:" + if (app.nutkin.core.Lang.fr) it.token else it.tokens.last()) }
        if (f.sort != SortOrder.Recent) add(tr("tri:", "sort:") + if (app.nutkin.core.Lang.fr) f.sort.token else f.sort.tokens.last())
    }.joinToString(" ")

    private fun quote(v: String) = if (v.any { it.isWhitespace() }) "\"$v\"" else v

    fun matches(s: SaveEntity, q: ParsedQuery, f: SearchFilters, collections: Map<Long, CollectionWithCount>, now: Long): Boolean {
        val p = Platform.fromName(s.platform)
        if (f.platforms.isNotEmpty() || f.others.isNotEmpty()) { if (p !in f.platforms && p !in f.others) return false }
        if (f.collectionId != null && !inCollection(s, f.collectionId, collections)) return false
        if ((f.withPlace || q.withPlace) && !s.hasPlace) return false
        if ((f.withNote || q.withNote) && s.note.isBlank()) return false
        f.date?.let { if (s.createdAt < it.since(now)) return false }
        q.date?.let { if (s.createdAt < it.since(now)) return false }
        if (q.tags.isNotEmpty()) {
            val hay = fold("${s.title} ${s.caption} ${s.note}")
            if (!q.tags.all { t -> "#" + fold(t) in hay }) return false
        }
        if (q.authors.isNotEmpty()) { val a = fold(s.author); if (!q.authors.all { fold(it.removePrefix("@")) in a }) return false }
        if (q.places.isNotEmpty()) { val pl = fold("${s.placeName} ${s.placeAddress}"); if (!q.places.all { fold(it) in pl }) return false }
        if (q.playlists.isNotEmpty()) {
            val mine = collections.values.filter { inCollection(s, it.id, collections) }
            if (!q.playlists.all { w -> val x = fold(w); mine.any { x in fold(it.name) || fold(it.slug) == x } }) return false
        }
        if (q.platforms.isNotEmpty()) { if (q.platforms.none { platformFor(it) == p }) return false }
        return true
    }

    /** Sa playlist principale, ou une de celles ajoutées à la main. */
    fun inCollection(s: SaveEntity, id: Long, collections: Map<Long, CollectionWithCount>): Boolean =
        s.collectionId == id || collections[id]?.uid?.let { it.isNotEmpty() && it in s.alsoUids } == true

    fun sort(list: List<SaveEntity>, order: SortOrder): List<SaveEntity> = when (order) {
        SortOrder.Recent -> list.sortedByDescending { it.createdAt }
        SortOrder.Oldest -> list.sortedBy { it.createdAt }
        SortOrder.Alpha -> list.sortedBy { fold(it.displayTitle()) }
        SortOrder.Place -> list.sortedWith(compareBy<SaveEntity> { !it.hasPlace }.thenBy { fold(it.placeName) }.thenByDescending { it.createdAt })
    }

    /** Tout le chemin : opérateurs + puces + tri, appliqué aux résultats de la recherche plein texte. */
    fun apply(list: List<SaveEntity>, q: ParsedQuery, f: SearchFilters, collections: Map<Long, CollectionWithCount>, now: Long = System.currentTimeMillis()): List<SaveEntity> =
        list.filter { matches(it, q, f, collections, now) }.let { kept ->
            // une recherche tapée garde l'ordre du plus ressemblant, sauf tri demandé
            if (q.text.isNotBlank() && q.sort == null && f.sort == SortOrder.Recent) kept else sort(kept, q.sort ?: f.sort)
        }

    /** Hashtags les plus fréquents de la bibliothèque (suggestions). */
    fun topTags(saves: List<SaveEntity>, n: Int = 4): List<String> =
        saves.flatMap { s -> Regex("#([\\p{L}\\p{N}_]{2,30})").findAll("${s.title} ${s.caption}").map { it.groupValues[1].lowercase() }.toList() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(n).map { "#" + it.key }
}
