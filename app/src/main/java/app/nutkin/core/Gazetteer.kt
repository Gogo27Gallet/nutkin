package app.nutkin.core

import java.text.Normalizer
import java.util.Locale

/**
 * Petit dictionnaire de lieux embarqué (villes, pays, destinations), sans réseau ni IA.
 * Il reconnaît « Lisbonne », « #newyork », « à Bali », « 📍 Oia » et rend des coordonnées tout de suite.
 */
class Gazetteer(tsv: String) {

    private data class Entry(val display: String, val lat: Double, val lon: Double, val pop: Long, val kind: String)

    /** Un lieu du dictionnaire trouvé dans un texte, avec sa position ([start] inclus, [end] exclu). */
    data class Hit(
        val place: Place,
        /** "ville", "pays" ou "lieu" (région, île, monument connu). */
        val kind: String,
        val start: Int,
        val end: Int,
        val hashtag: Boolean,
        /** Précédé de « à », « in », « en »… */
        val cued: Boolean,
        val population: Long,
    ) {
        val isCountry get() = kind == KIND_COUNTRY
        val isCity get() = kind == KIND_CITY
    }

    private val byKey = HashMap<String, Entry>(4096)
    private val byCompact = HashMap<String, Entry>(4096)

    init {
        for (line in (tsv + "\n" + EXTRA).lineSequence()) {
            val p = line.split('\t')
            if (p.size < 6) continue
            val e = Entry(p[1], p[2].toDoubleOrNull() ?: continue, p[3].toDoubleOrNull() ?: continue, p[4].toLongOrNull() ?: 0, p[5])
            byKey.putIfAbsent(p[0], e)
            byCompact.putIfAbsent(p[0].replace(" ", ""), e)
        }
        // Noms locaux (« Roma », « Lisboa », « Napoli ») : mêmes coordonnées que l'entrée française.
        for ((alias, target) in ALIASES) {
            val e = byKey[target] ?: continue
            byKey.putIfAbsent(alias, e)
            byCompact.putIfAbsent(alias.replace(" ", ""), e)
        }
    }

    val size get() = byKey.size

    private fun Entry.toPlace() = Place(display, lat = lat, lon = lon)

    private fun entry(name: String): Entry? {
        val k = normalize(name)
        return byKey[k] ?: byCompact[k.replace(" ", "")]
    }

    /** Cherche un nom précis (« Lisbonne », « new york »). */
    fun lookup(name: String): Place? = entry(name)?.toPlace()

    /** "ville", "pays", "lieu", ou null si le nom est inconnu. */
    fun kindOf(name: String): String? = entry(name)?.kind

    /**
     * Cherche le lieu le plus précis cité dans un texte : un lieu connu avant une ville avant un pays.
     * Un nom écrit en minuscules ne compte que s'il est un hashtag ou précédé de « à », « en », « in »…
     */
    fun find(text: String?): Place? {
        val hits = findAll(text)
        if (hits.isEmpty()) return null
        return hits.minWith(compareBy<Hit> { rank(it.kind) }.thenBy { it.start }).place
    }

    /**
     * Tous les lieux connus cités dans un texte, dans l'ordre (doublons compris : à l'appelant de les fusionner).
     * [affixes] : accepte aussi les hashtags composés (« #parisfood », « #visitportugal », « #romeeats »), et
     * [strict] écarte les noms de villes qui sont aussi des mots courants (« Man », « Sale », « Nada ») hors hashtag
     * ou repère (« à », « in »).
     */
    fun findAll(text: String?, affixes: Boolean = false, strict: Boolean = false): List<Hit> {
        if (text.isNullOrBlank()) return emptyList()
        val hits = ArrayList<Hit>()

        // hashtags : #lisbonne, #newyork, #cote_d_azur
        for (m in hashtag.findAll(text)) {
            val raw = m.groupValues[1]
            val k = normalize(raw.replace('_', ' '))
            var e = byKey[k] ?: byCompact[k.replace(" ", "")]
            if (e == null && affixes) e = affixed(k.replace(" ", ""))
            if (e != null) hits += Hit(e.toPlace(), e.kind, m.range.first, m.range.last + 1, hashtag = true, cued = false, population = e.pop)
        }

        // mots du texte, par groupes de 3, 2 puis 1 (les hashtags sont masqués en gardant les positions)
        val masked = hashtag.replace(text) { " ".repeat(it.value.length) }
        val words = word.findAll(masked).map { it.value to it.range.first }.toList()
        var i = 0
        while (i < words.size) {
            var matched = false
            for (n in 3 downTo 1) {
                if (i + n > words.size) continue
                val chunk = words.subList(i, i + n)
                // un groupe ne traverse pas une ponctuation forte (« Porto. Faro » reste deux mots)
                if (n > 1 && (1 until n).any { j -> masked.substring(chunk[j - 1].second + chunk[j - 1].first.length, chunk[j].second).any { c -> c in ".,;:!?|/()\n" } }) continue
                val k = normalize(chunk.joinToString(" ") { it.first })
                val e = byKey[k] ?: continue
                val capital = chunk.first().first.first().isUpperCase()
                val cued = i > 0 && normalize(words[i - 1].first) in cues
                val amb = k in ambiguous || (strict && k in commonWords)
                if ((capital && !amb) || cued) {
                    val last = chunk.last()
                    hits += Hit(e.toPlace(), e.kind, chunk.first().second, last.second + last.first.length, hashtag = false, cued = cued, population = e.pop)
                    i += n; matched = true
                    break
                }
            }
            if (!matched) i++
        }
        return hits.sortedBy { it.start }
    }

    /** « parisfood » → Paris, « visitportugal » → Portugal, « foodieroma » → Rome. Villes ambiguës exclues. */
    private fun affixed(compact: String): Entry? {
        for (s in tagSuffixes) {
            if (compact.length > s.length + 3 && compact.endsWith(s)) {
                val base = compact.dropLast(s.length)
                if (base !in ambiguous && base !in commonWords) byCompact[base]?.let { return it }
            }
        }
        for (p in tagPrefixes) {
            if (compact.length > p.length + 3 && compact.startsWith(p)) {
                val base = compact.drop(p.length)
                if (base !in ambiguous && base !in commonWords) byCompact[base]?.let { return it }
            }
        }
        return null
    }

    private fun rank(kind: String) = when (kind) { KIND_PLACE -> 0; KIND_CITY -> 1; else -> 2 }

    companion object {
        const val KIND_CITY = "ville"
        const val KIND_COUNTRY = "pays"
        const val KIND_PLACE = "lieu"

        private val hashtag = Regex("#([\\p{L}\\p{N}_]+)")
        private val word = Regex("[\\p{L}][\\p{L}'’\\-]*")
        private val cues = setOf("a", "au", "aux", "en", "in", "at", "dans", "vers", "near", "de", "du", "from", "to", "em", "no", "na", "nel", "nella", "di", "da", "desde", "por")
        private val ambiguous = setOf("nice", "reading", "split", "orange", "bath", "mobile", "florence", "nancy", "victoria", "alexandria", "sydney", "jordan", "georgia", "turkey", "chile", "china", "india", "lima")

        /** Villes homonymes d'un mot courant (FR/EN/ES/IT/PT) : écartées en mode strict sans repère. */
        private val commonWords = setOf(
            "man", "van", "sale", "mesa", "nada", "bello", "mali", "aurora", "natal", "serra", "santos", "golfe", "buda", "pest",
            "kita", "gaya", "oral", "perm", "ica", "mau", "ota", "salem", "latina", "franca", "bimbo", "kira", "tula", "tonga",
            "derby", "durham", "laval", "queens", "brent", "surrey", "jersey", "palma", "merida", "toledo", "viana", "mage",
            "loni", "ondo", "yao", "jos", "osh", "iwo", "ibb", "yei", "uige", "esna", "chad", "niger", "guinea", "panama",
            "moca", "patan", "teni", "mardan", "bago", "boma", "cali", "coro", "lome", "loja", "maua", "minna", "nada",
            "tete", "sari", "seeb", "soka", "mito", "naha", "oita", "otsu", "gifu", "tsu", "hue", "vinh", "kota", "korba", "durg",
            "fuji", "dumai", "safi", "rasht", "qom", "homs", "paju", "gumi", "masan", "osan", "suwon", "ulsan",
        )

        private val tagSuffixes = listOf(
            "foodguide", "foodies", "foodie", "food", "eats", "eat", "restaurants", "restaurant", "restos", "resto", "travel", "trip",
            "guide", "tips", "life", "city", "love", "vibes", "spots", "spot", "cafes", "cafe", "bars", "brunch", "bynight",
            "secrets", "secret", "gems", "adresses", "bonsplans", "insolite", "photography", "tiktok", "tok", "lovers", "lover",
            "comida", "cibo", "comer", "viaje", "viaggio", "viagem", "turismo", "tourisme", "voyage", "weekend", "aesthetic",
        )
        private val tagPrefixes = listOf(
            "visit", "explore", "travel", "foodie", "food", "discover", "voyage", "voyager", "visiter", "decouvrir", "eat",
            "weekenda", "weekend", "roadtrip", "vivre", "viaje", "viaggio", "viagem", "best", "love", "ilove", "jaime",
        )

        /** Formes locales ou anglaises absentes du dictionnaire principal → clé existante. */
        private val ALIASES = mapOf(
            "roma" to "rome", "napoli" to "naples", "firenze" to "florence", "milano" to "milan", "venezia" to "venise", "venice" to "venise",
            "torino" to "turin", "genova" to "genes", "lisboa" to "lisbonne", "sevilla" to "seville", "seville" to "seville",
            "london" to "londres", "munchen" to "munich", "wien" to "vienne", "praha" to "prague", "warszawa" to "varsovie",
            "athina" to "athenes", "bruxelles" to "bruxelles", "brussel" to "bruxelles", "brussels" to "bruxelles",
            "kobenhavn" to "copenhague", "copenhagen" to "copenhague", "marrakesh" to "marrakech", "nyc" to "new york",
            "ciudad de mexico" to "mexico", "cdmx" to "mexico", "rio" to "rio de janeiro", "sao paulo" to "sao paulo",
            "italia" to "italie", "espana" to "espagne", "spain" to "espagne", "deutschland" to "allemagne",
            "germany" to "allemagne", "nederland" to "pays bas", "netherlands" to "pays bas", "greece" to "grece",
            "japan" to "japon", "morocco" to "maroc", "brasil" to "bresil", "brazil" to "bresil", "england" to "angleterre",
            "uk" to "royaume uni", "mexique" to "mexico", "portugal" to "portugal", "lisbon" to "lisbonne",
        )

        /** Lieux utiles absents du fichier (mêmes colonnes que places.tsv). */
        private val EXTRA = listOf(
            "venise\tVenise\t45.4408\t12.3155\t260000\tville",
            "faro\tFaro\t37.0194\t-7.9322\t64560\tville",
            "trastevere\tTrastevere\t41.8897\t12.4695\t100000\tlieu",
            "sintra\tSintra\t38.8029\t-9.3817\t30000\tville",
            "cascais\tCascais\t38.6979\t-9.4215\t35000\tville",
            "positano\tPositano\t40.6281\t14.4850\t4000\tville",
            "amalfi\tAmalfi\t40.6340\t14.6027\t5000\tville",
            "capri\tCapri\t40.5532\t14.2222\t7000\tlieu",
            "comporta\tComporta\t38.3806\t-8.7864\t1500\tville",
            "ericeira\tEriceira\t38.9632\t-9.4155\t10000\tville",
            "saint tropez\tSaint-Tropez\t43.2727\t6.6406\t4000\tville",
            "giverny\tGiverny\t49.0752\t1.5338\t500\tville",
            "colosseum\tColisée\t41.8902\t12.4922\t100000\tlieu",
            "colosseo\tColisée\t41.8902\t12.4922\t100000\tlieu",
            "eiffel tower\tTour Eiffel\t48.8584\t2.2945\t100000\tlieu",
        ).joinToString("\n")

        fun normalize(s: String): String =
            Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
                .replace('’', ' ').replace('\'', ' ').replace('-', ' ')
                .replace(Regex("[^a-z0-9 ]"), " ")
                .replace(Regex("\\s+"), " ").trim()

        /** Fourni par l'application au démarrage (lecture de assets/places.tsv). */
        @Volatile var loader: (() -> String)? = null
        val default: Gazetteer? by lazy { loader?.let { runCatching { Gazetteer(it()) }.getOrNull() } }
    }
}
