package app.nutkin.core

/**
 * Recherche « pas au mot près » : fautes de frappe, mots dans le désordre, début de mot, pluriels, synonymes
 * français / anglais. Même logique que sur iPhone (NutkinCore/Search.swift).
 */
object FuzzySearch {

    /** Un bout de texte d'une trouvaille et son importance (le titre compte plus que les paroles). */
    class Field(val text: String, val weight: Float)

    private val groups: List<Set<String>> = listOf(
        "resto restaurant restau ristorante trattoria osteria bistro bistrot brasserie manger eat food foodie",
        "recette recipe receta ricetta cuisine cuisiner cooking cook plat",
        "cafe coffee caffe coffeeshop",
        "bar cocktail apero aperitivo drink pub rooftop",
        "voyage travel trip vacances vacation holiday tourisme",
        "plage beach playa praia spiaggia",
        "film movie cinema serie series netflix",
        "musique music song chanson",
        "dessert gateau cake patisserie bakery boulangerie sweet",
        "glace gelato gelateria",
        "pates pasta spaghetti",
        "pizza pizzeria",
        "burger hamburger",
        "sport fitness muscu musculation workout gym",
        "mode fashion outfit vetement look style",
        "deco decoration interieur maison home",
        "cheap budget abordable",
        "hotel hostel airbnb logement",
        "rando randonnee hike hiking",
        "italie italy italia", "espagne spain espana", "japon japan", "londres london", "rome roma",
        "lisbonne lisbon lisboa", "venise venice venezia", "florence firenze", "naples napoli",
    ).map { it.split(' ').toSet() }

    private val stopWords = "le la les l de des du d un une a au aux en et ou the of in on at to an and or for sur dans pour avec mon ma mes ce cette il di da"
        .split(' ').toSet()

    private val notWord = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    fun words(s: String): List<String> = TextFold.fold(s).split(notWord).filter { it.isNotEmpty() }

    /** Les mots qui comptent dans ce qui est tapé. */
    fun terms(query: String): List<String> {
        val all = words(query)
        return all.filter { it !in stopWords }.ifEmpty { all }
    }

    private fun stem(w: String): String = if (w.length > 3 && (w.endsWith("s") || w.endsWith("x"))) w.dropLast(1) else w

    /** Tous les mots qui veulent dire la même chose que celui tapé. */
    private fun synonymsOf(term: String): Set<String> {
        val x = stem(term)
        return groups.filter { term in it || x in it }.flatten().toSet()
    }

    /** Fautes tolérées selon la longueur du mot. */
    private fun allowed(w: String) = if (w.length >= 8) 2 else if (w.length >= 4) 1 else 0

    /** Distance d'édition (lettres inversées comprises) ; renvoie plus que [max] dès que c'est trop loin. */
    fun distance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        var before = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            var best = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var d = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d = minOf(d, before[j - 2] + 1)
                cur[j] = d
                if (d < best) best = d
            }
            if (best > max) return max + 1
            val t = before; before = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    private fun match(term: String, word: String, synonyms: Set<String>): Float {
        if (word == term) return 1f
        if (stem(word) == stem(term)) return 0.95f
        if (term.length >= 2 && word.startsWith(term)) return 0.85f
        if (word in synonyms || (synonyms.isNotEmpty() && stem(word) in synonyms)) return 0.7f
        // les écritures sans espaces (japonais, chinois…) : le mot est à l'intérieur
        val latin = term[0].code < 0x250
        if (term.length >= (if (latin) 4 else 1) && word.contains(term)) return 0.6f
        val slack = allowed(term)
        if (slack > 0 && term[0].isLetter()) {
            if (distance(term, word, slack) <= slack) return 0.55f
            // faute de frappe dans un mot pas encore fini
            if (term.length >= 5 && word.length > term.length && distance(term, word.substring(0, term.length), 1) <= 1) return 0.45f
        }
        return 0f
    }

    private class Words(val distinct: Array<String>, val joined: String)
    private class Indexed(val text: Words, val weight: Float)

    /** Les mêmes textes sont relus à chaque lettre tapée : leurs mots ne sont calculés qu'une fois. */
    private val cache = HashMap<String, Words>()

    @Synchronized
    private fun indexed(text: String): Words {
        if (cache.size > 100_000) cache.clear()
        return cache.getOrPut(text) { words(text).let { Words(it.toSet().toTypedArray(), it.joinToString("")) } }
    }

    /** Note de chaque mot tapé pour une trouvaille (0 : absent). */
    private fun scores(terms: List<String>, synonyms: List<Set<String>>, fields: List<Indexed>): FloatArray = FloatArray(terms.size) { i ->
        val term = terms[i]
        var best = 0f
        for (f in fields) {
            if (best >= f.weight) continue
            for (w in f.text.distinct) {
                val s = match(term, w, synonyms[i]) * f.weight
                if (s > best) best = s
            }
            // « casamanco » retrouve « Casa Manco »
            if (term.length >= 5 && f.text.joined.contains(term)) best = maxOf(best, 0.6f * f.weight)
        }
        best
    }

    /**
     * Les trouvailles qui répondent à [query], les plus proches d'abord (à égalité, l'ordre reçu). Si aucune ne contient
     * tous les mots, celles qui en contiennent au moins la moitié.
     */
    fun <T> rank(query: String, items: List<T>, fields: (T) -> List<Field>): List<T> {
        val terms = terms(query)
        if (terms.isEmpty()) return items
        val synonyms = terms.map { synonymsOf(it) }
        val scored = items.map { item ->
            item to scores(terms, synonyms, fields(item).filter { it.text.isNotBlank() }.map { Indexed(indexed(it.text), it.weight) })
        }
        var kept = scored.filter { (_, s) -> s.all { it > 0f } }
        if (kept.isEmpty() && terms.size > 1) kept = scored.filter { (_, s) -> s.count { it > 0f } * 2 >= terms.size }
        return kept.sortedByDescending { (_, s) -> s.sum() }.map { it.first }
    }
}
