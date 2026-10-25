package app.nutkin.core

/**
 * Tri automatique par mots-clés et hashtags : « #recette », « #recetas », « #レシピ » rangent dans « À cuisiner ».
 * Règles locales, lisibles, sans IA, en une vingtaine de langues. Le choix reste modifiable à la main.
 *
 * Points par indice (un même mot ne compte qu'une fois par catégorie) :
 * - hashtag exact (#recette, #食谱, #الوصفات) : 3 ;
 * - hashtag qui commence par un mot connu (#recettefacile) ou qui contient un mot CJK (#東京グルメ) : 2 ;
 * - expression de plusieurs mots (« road trip ») : 2 ;
 * - mot seul (ou mot CJK/hangul/thaï trouvé dans le texte) : 1.
 * Une catégorie qui n'existe pas encore (créée à la demande, voir [DefaultCollections.onDemand]) n'est proposée
 * qu'avec au moins 2 points : un mot isolé ne crée jamais de playlist.
 */
object Playlists {

    /** Ordre de priorité à égalité de score : les playlists de départ, puis celles créées à la demande. */
    val order: List<String> = DefaultCollections.seededKeys + DefaultCollections.onDemand.map { it.key }

    private class Entry(val text: String, val tagOnly: Boolean)

    private val entries: Map<String, List<Entry>> by lazy {
        Keywords.chunks.mapValues { (_, chunks) ->
            chunks.asSequence().flatMap { it.lineSequence() }.map { it.trim() }.filter { it.isNotEmpty() }
                .map { if (it.startsWith("#")) Entry(it.substring(1), true) else Entry(it, false) }.toList()
        }
    }

    /** Vocabulaire par catégorie (clé = [DefaultCollections.Def.key]), tel qu'écrit : français d'abord, puis anglais et les autres langues. */
    val keywords: Map<String, List<String>> by lazy { entries.mapValues { (_, v) -> v.map { it.text } } }

    private class Phrase(val words: List<String>, val label: String, val cat: Int)
    private class Cjk(val word: String, val cat: Int)

    private class Index(
        val cats: List<String>,
        /** mot seul, hors hashtag */
        val words: HashMap<String, IntArray>,
        /** tout ce qu'un hashtag peut valoir : mots, mots réservés aux hashtags, expressions collées (roadtrip) */
        val tags: HashMap<String, IntArray>,
        val phrases: HashMap<String, MutableList<Phrase>>,
        /** mots CJK/hangul/thaï rangés par leurs deux premiers caractères */
        val cjk: HashMap<String, MutableList<Cjk>>,
    )

    private val index: Index by lazy { build() }

    private fun build(): Index {
        val cats = Keywords.chunks.keys.toList()
        val words = HashMap<String, MutableSet<Int>>(1 shl 16)
        val tags = HashMap<String, MutableSet<Int>>(1 shl 16)
        val phrases = HashMap<String, MutableList<Phrase>>(1 shl 14)
        val cjk = HashMap<String, MutableList<Cjk>>(1 shl 12)
        val cjkSeen = HashSet<String>()
        for ((ci, cat) in cats.withIndex()) for (e in entries[cat].orEmpty()) {
            val f = TextFold.fold(e.text)
            if (f.isEmpty()) continue
            val compact = f.replace(" ", "")
            if (TextFold.hasSpaceless(compact)) {
                tags.getOrPut(compact) { HashSet() } += ci
                if (!e.tagOnly && TextFold.len(compact) >= 2 && cjkSeen.add("$ci:$compact")) {
                    cjk.getOrPut(compact.substring(0, compact.offsetByCodePoints(0, 2))) { ArrayList() } += Cjk(compact, ci)
                }
                continue
            }
            tags.getOrPut(compact) { HashSet() } += ci
            if (e.tagOnly) continue
            if (' ' in f) {
                val parts = f.split(' ')
                phrases.getOrPut(parts[0]) { ArrayList() } += Phrase(parts, f, ci)
            } else {
                words.getOrPut(f) { HashSet() } += ci
            }
        }
        fun HashMap<String, MutableSet<Int>>.freeze() = HashMap<String, IntArray>(size * 2).also { m -> forEach { (k, v) -> m[k] = v.toIntArray() } }
        return Index(cats, words.freeze(), tags.freeze(), phrases, cjk)
    }

    /** [virtual] : catégorie encore absente, à créer si elle gagne (voir [DefaultCollections.onDemand]). */
    data class Candidate(val id: Long, val key: String, val name: String, val virtual: Boolean = false)

    /** [reason] : le mot qui a décidé, avec son « # » s'il vient d'un hashtag. [key]/[virtual] : la catégorie retenue. */
    data class Match(val id: Long, val reason: String, val key: String = "", val virtual: Boolean = false)

    /** Candidats « virtuels » pour les catégories à la demande qui n'existent pas encore (ids négatifs). */
    fun virtualCandidates(existingKeys: Collection<String>): List<Candidate> =
        DefaultCollections.onDemand.filter { it.key !in existingKeys }
            .mapIndexed { i, d -> Candidate(-(i + 1).toLong(), d.key, d.name, virtual = true) }

    private val hashtag = Regex("#([\\p{L}\\p{N}\\p{M}_]+)")

    /** Préfixes arabes collés au mot : و (et), ال (le), بال, لل, وال. */
    private val arabicPrefixes = listOf("وال", "بال", "فال", "كال", "لل", "ال", "و")

    private fun variants(t: String): List<String> {
        val first = t.codePointAt(0)
        if (Character.UnicodeScript.of(first) != Character.UnicodeScript.ARABIC) return listOf(t)
        val out = ArrayList<String>(3)
        out += t
        for (p in arabicPrefixes) if (t.startsWith(p) && TextFold.len(t) - p.length >= 3) out += t.substring(p.length)
        return out
    }

    /** Points et mot décisif par catégorie (clé), pour un texte. */
    internal fun scores(text: String): Map<String, Pair<Int, String>> {
        val ix = index
        val score = IntArray(ix.cats.size)
        val bestPts = IntArray(ix.cats.size)
        val why = arrayOfNulls<String>(ix.cats.size)
        val seen = HashSet<String>()
        fun hit(c: Int, pts: Int, label: String) {
            if (!seen.add("$c:$label")) return
            score[c] += pts
            if (pts > bestPts[c]) { bestPts[c] = pts; why[c] = label } // le hashtag l'emporte sur un simple mot
        }

        val tags = hashtag.findAll(text).map { TextFold.fold(it.groupValues[1].replace('_', ' ')).replace(" ", "") }
            .filter { TextFold.len(it) >= 2 || (it.isNotEmpty() && TextFold.hasSpaceless(it)) }.toSet() // #猫 : un caractère suffit
        val plain = TextFold.fold(text.replace('#', ' ').replace('_', ' '))
        val tokens = plain.split(' ').filter { it.isNotEmpty() }

        // mots seuls (et leur singulier en -s/-x pour l'alphabet latin)
        for (t in tokens) {
            var found = false
            for (v in variants(t)) {
                val cats = ix.words[v] ?: continue
                cats.forEach { hit(it, 1, v) }; found = true; break
            }
            if (!found && TextFold.isAscii(t) && t.length > 3 && (t.endsWith('s') || t.endsWith('x'))) {
                val s = t.dropLast(1)
                ix.words[s]?.forEach { hit(it, 1, s) }
            }
        }
        // expressions
        for (i in tokens.indices) {
            val list = ix.phrases[tokens[i]] ?: continue
            for (p in list) {
                if (i + p.words.size > tokens.size) continue
                var ok = true
                for (k in 1 until p.words.size) if (tokens[i + k] != p.words[k]) { ok = false; break }
                if (ok) hit(p.cat, 2, p.label)
            }
        }
        // écritures sans espaces : sous-chaînes
        scanCjk(plain) { c, w -> hit(c, 1, w) }
        // hashtags
        for (tag in tags) {
            var exact = false
            for (v in variants(tag)) {
                val cats = ix.tags[v] ?: continue
                cats.forEach { hit(it, 3, "#$v") }; exact = true; break
            }
            if (exact) continue
            if (TextFold.hasSpaceless(tag)) { scanCjk(tag) { c, _ -> hit(c, 2, "#$tag") }; continue }
            // #recettefacile : le plus long mot connu au début du hashtag
            val minLen = if (TextFold.isAscii(tag)) 5 else 4
            for (v in variants(tag)) {
                var hitAny = false
                var end = v.length - 1
                while (end >= minLen) {
                    val cats = ix.tags[v.substring(0, end)]
                    if (cats != null && TextFold.len(v.substring(0, end)) >= minLen) { cats.forEach { hit(it, 2, "#$tag") }; hitAny = true; break }
                    end--
                }
                if (hitAny) break
            }
        }
        val out = HashMap<String, Pair<Int, String>>()
        for (c in ix.cats.indices) if (score[c] > 0) out[ix.cats[c]] = score[c] to why[c].orEmpty()
        return out
    }

    /**
     * Mots CJK/hangul/thaï trouvés dans [s]. Un mot contenu dans un mot plus long trouvé au même endroit ne compte pas :
     * « ラーメン屋 » (restaurant) l'emporte sur « ラーメン » (recette), « 双子座 » sur « 双子 ».
     */
    private inline fun scanCjk(s: String, onHit: (Int, String) -> Unit) {
        val ix = index
        var hits: ArrayList<Triple<Int, Int, Cjk>>? = null
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val n1 = Character.charCount(cp)
            if (TextFold.isSpaceless(cp) && i + n1 < s.length) {
                val cp2 = s.codePointAt(i + n1)
                val key = s.substring(i, i + n1 + Character.charCount(cp2))
                ix.cjk[key]?.forEach { w ->
                    if (s.startsWith(w.word, i)) (hits ?: ArrayList<Triple<Int, Int, Cjk>>().also { hits = it }) += Triple(i, i + w.word.length, w)
                }
            }
            i += n1
        }
        val all = hits ?: return
        for (h in all) {
            val covered = all.any { o -> o !== h && o.first <= h.first && o.second >= h.second && (o.second - o.first) > (h.second - h.first) }
            if (!covered) onHit(h.third.cat, h.third.word)
        }
    }

    /**
     * @param place lieu repéré dans la légende : sans autre indice, une destination range dans « Escapades ».
     */
    fun suggest(text: String?, candidates: List<Candidate>, place: String? = null): Match? {
        if (candidates.isEmpty()) return null
        if (text.isNullOrBlank()) return placeFallback(place, candidates)
        val scores = scores(text)
        val tags = hashtag.findAll(text).map { TextFold.fold(it.groupValues[1].replace('_', ' ')).replace(" ", "") }.filter { TextFold.len(it) >= 3 }.toSet()
        val plain = TextFold.fold(text.replace('#', ' '))

        // une catégorie à la demande absente des candidats (supprimée, ou appel sans candidats virtuels) revient à sa playlist parente
        val present = candidates.mapTo(HashSet()) { it.key }
        val orphans = DefaultCollections.onDemand.filter { it.parent.isNotEmpty() && it.key !in present }

        var best: Candidate? = null
        var bestScore = 0
        var bestReason = ""
        for (c in candidates) {
            val s: Int
            val reason: String
            if (c.key in Keywords.chunks) {
                val got = scores[c.key]
                var sum = got?.first ?: 0
                var why = got?.second.orEmpty()
                if (!c.virtual) for (o in orphans) if (o.parent == c.key) {
                    val child = scores[o.key] ?: continue
                    if (why.isEmpty() || child.second.startsWith("#") && !why.startsWith("#")) why = child.second
                    sum += child.first
                }
                s = sum
                reason = why
                if (c.virtual && s < 2) continue
            } else { // playlist créée par l'utilisateur : son nom fait foi
                val own = ownMatch(c.name, tags, plain)
                s = if (own != null) 6 else 0
                reason = own.orEmpty()
            }
            if (s <= 0) continue
            val b = best
            val better = b == null || s > bestScore ||
                (s == bestScore && (b.virtual && !c.virtual || (b.virtual == c.virtual && priority(c.key) < priority(b.key))))
            if (better) { best = c; bestScore = s; bestReason = reason }
        }
        val b = best ?: return placeFallback(place, candidates)
        return Match(b.id, bestReason, b.key, b.virtual)
    }

    private fun priority(key: String) = order.indexOf(key).let { if (it < 0) Int.MAX_VALUE else it }

    private fun placeFallback(place: String?, candidates: List<Candidate>): Match? {
        if (place.isNullOrBlank()) return null
        val c = candidates.firstOrNull { it.key == "escapades" && !it.virtual } ?: return null
        return Match(c.id, place.trim(), c.key)
    }

    /** Nom de la playlist retrouvé dans un hashtag ou dans le texte (« Bali » : #bali, « Москва » : #москва). */
    private fun ownMatch(name: String, tags: Set<String>, plain: String): String? {
        for (w in ownWords(name)) {
            val kw = w.replace(" ", "")
            if (kw.isEmpty()) continue
            if (tags.any { it == kw || (kw.length >= 5 && it.startsWith(kw)) }) return "#$kw"
            if (TextFold.hasSpaceless(kw)) { if (plain.contains(kw)) return kw; continue }
            if (matchesWord(plain, w)) return kw
        }
        return null
    }

    /** Une playlist créée par l'utilisateur se reconnaît à son propre nom (« Bali » : #bali). */
    private fun ownWords(name: String): List<String> {
        val f = TextFold.fold(name)
        val min = { s: String -> if (TextFold.isAscii(s)) 4 else 2 }
        return f.split(" ").filter { TextFold.len(it) >= min(it) } + listOf(f.replace(" ", "")).filter { TextFold.len(it) >= min(it) }
    }

    /** Début de mot, et mot entier pour les mots courts (« bar » ne doit pas matcher « barbecue »). */
    private fun matchesWord(haystack: String, kw: String): Boolean {
        if (kw.isBlank()) return false
        val body = Regex.escape(kw)
        val pattern = if (kw.length <= 4) "(?<![\\p{L}\\p{N}])${body}s?(?![\\p{L}\\p{N}])" else "(?<![\\p{L}\\p{N}])$body"
        return Regex(pattern).containsMatchIn(haystack)
    }
}
