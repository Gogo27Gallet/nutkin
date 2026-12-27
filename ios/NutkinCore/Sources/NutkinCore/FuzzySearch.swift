import Foundation

/// Recherche « pas au mot près » : fautes de frappe, mots dans le désordre, début de mot, pluriels, synonymes
/// français / anglais. Même logique que FuzzySearch.kt (Android).
public enum FuzzySearch {
    /// Un bout de texte d'une trouvaille et son importance (le titre compte plus que les paroles).
    public struct Field: Sendable {
        let text: String
        let weight: Float
        public init(_ text: String, _ weight: Float) { self.text = text; self.weight = weight }
    }

    private static let groups: [Set<String>] = [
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
    ].map { Set($0.split(separator: " ").map(String.init)) }

    private static let stopWords = Set("le la les l de des du d un une a au aux en et ou the of in on at to an and or for sur dans pour avec mon ma mes ce cette il di da"
        .split(separator: " ").map(String.init))

    private static let notWord = Rx(#"[^\p{L}\p{M}\p{N}]+"#)

    public static func words(_ s: String) -> [String] { notWord.split(TextFold.fold(s)).filter { !$0.isEmpty } }

    /// Les mots qui comptent dans ce qui est tapé.
    public static func terms(_ query: String) -> [String] {
        let all = words(query)
        let useful = all.filter { !stopWords.contains($0) }
        return useful.isEmpty ? all : useful
    }

    private static func stem(_ w: String) -> String { w.u16 > 3 && (w.hasSuffix("s") || w.hasSuffix("x")) ? String(w.dropLast()) : w }

    /// Tous les mots qui veulent dire la même chose que celui tapé.
    private static func synonyms(of term: String) -> Set<String> {
        let x = stem(term)
        return groups.filter { $0.contains(term) || $0.contains(x) }.reduce(into: Set<String>()) { $0.formUnion($1) }
    }

    /// Distance d'édition (lettres inversées comprises) ; renvoie plus que `max` dès que c'est trop loin.
    static func distance(_ a: String, _ b: String, max limit: Int) -> Int {
        if a == b { return 0 }
        return distance(Array(a.utf16), Array(b.utf16), limit)
    }

    private static func distance(_ a: [UInt16], _ b: [UInt16], _ limit: Int) -> Int {
        if abs(a.count - b.count) > limit { return limit + 1 }
        if a.isEmpty { return b.count }
        if b.isEmpty { return a.count }
        var before = [Int](repeating: 0, count: b.count + 1)
        var prev = Array(0...b.count)
        var cur = before
        for i in 1...a.count {
            cur[0] = i
            var best = i
            for j in 1...b.count {
                var d = Swift.min(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1))
                if i > 1, j > 1, a[i - 1] == b[j - 2], a[i - 2] == b[j - 1] { d = Swift.min(d, before[j - 2] + 1) }
                cur[j] = d
                if d < best { best = d }
            }
            if best > limit { return limit + 1 }
            (before, prev, cur) = (prev, cur, before)
        }
        return prev[b.count]
    }

    private struct Term {
        let text: String
        let units: [UInt16]
        let stem: String
        let synonyms: Set<String>
    }

    private static func match(_ t: Term, _ word: String) -> Float {
        if word == t.text { return 1 }
        let w = stem(word)
        if w == t.stem { return 0.95 }
        if t.units.count >= 2, word.hasPrefix(t.text) { return 0.85 }
        if t.synonyms.contains(word) || t.synonyms.contains(w) { return 0.7 }
        // les écritures sans espaces (japonais, chinois…) : le mot est à l'intérieur
        let latin = (t.units.first ?? 0) < 0x250
        if t.units.count >= (latin ? 4 : 1), word.contains(t.text) { return 0.6 }
        let slack = t.units.count >= 8 ? 2 : t.units.count >= 4 ? 1 : 0
        if slack > 0, t.text.first?.isLetter == true {
            let units = Array(word.utf16)
            if distance(t.units, units, slack) <= slack { return 0.55 }
            // faute de frappe dans un mot pas encore fini
            if t.units.count >= 5, units.count > t.units.count, distance(t.units, Array(units.prefix(t.units.count)), 1) <= 1 { return 0.45 }
        }
        return 0
    }

    /// Les trouvailles qui répondent à `query`, les plus proches d'abord. Si aucune ne contient tous les mots,
    /// celles qui en contiennent au moins la moitié.
    public static func rank<T>(_ query: String, _ items: [T], fields: (T) -> [Field]) -> [T] {
        let terms = terms(query).map { Term(text: $0, units: Array($0.utf16), stem: stem($0), synonyms: synonyms(of: $0)) }
        if terms.isEmpty { return items }
        let scored: [(item: T, scores: [Float], order: Int)] = items.enumerated().map { order, item in
            let indexed = fields(item).filter { !$0.text.isEmpty }.map { f -> (Set<String>, String, Float) in
                let w = words(f.text)
                return (Set(w), w.joined(), f.weight)
            }
            let scores = terms.map { t -> Float in
                var best: Float = 0
                for (distinct, joined, weight) in indexed where best < weight {
                    for w in distinct { best = Swift.max(best, match(t, w) * weight) }
                    // « casamanco » retrouve « Casa Manco »
                    if t.units.count >= 5, joined.contains(t.text) { best = Swift.max(best, 0.6 * weight) }
                }
                return best
            }
            return (item, scores, order)
        }
        var kept = scored.filter { $0.scores.allSatisfy { $0 > 0 } }
        if kept.isEmpty, terms.count > 1 { kept = scored.filter { $0.scores.filter { $0 > 0 }.count * 2 >= terms.count } }
        return kept.sorted {
            let a = $0.scores.reduce(0, +), b = $1.scores.reduce(0, +)
            return a != b ? a > b : $0.order < $1.order
        }.map(\.item)
    }
}
