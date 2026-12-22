import Foundation

/// Tri automatique : les mêmes listes de mots qu'Android (tools/keywords/lang/*.txt), lues telles quelles.
public struct Sorter: Sendable {
    private var words: [String: [String]] = [:]     // mot → catégories
    private var phrases: [(String, String)] = []    // (« deux mots », catégorie)
    private var tags: [String: [String]] = [:]      // hashtag sans espace → catégories

    public struct Match: Equatable, Sendable {
        public let category: String
        /// Le mot qui a décidé, à montrer à la personne (« rangé d'après #recette »).
        public let reason: String
    }

    public static func fold(_ s: String) -> String {
        let folded = s.replacingOccurrences(of: "œ", with: "oe").replacingOccurrences(of: "Œ", with: "oe")
            .folding(options: [.diacriticInsensitive, .caseInsensitive, .widthInsensitive], locale: Locale(identifier: "en_US"))
        var out = ""
        var space = true
        for ch in folded.lowercased() {
            if ch.isLetter || ch.isNumber { out.append(ch); space = false }
            else if !space { out.append(" "); space = true }
        }
        if out.hasSuffix(" ") { out.removeLast() }
        return out
    }

    public init(languageFiles: [String], blocklist: String = "") {
        var blocked = Set<String>()
        for line in blocklist.split(separator: "\n") where !line.hasPrefix("# ") {
            for w in line.split(whereSeparator: { $0 == "," || $0 == " " }) { blocked.insert(Self.fold(String(w))) }
        }
        var seenWord = Set<String>(), seenPhrase = Set<String>(), seenTag = Set<String>()
        for file in languageFiles {
            var category: String?
            for raw in file.split(whereSeparator: \.isNewline) {
                let line = raw.trimmingCharacters(in: .whitespaces)
                if line.isEmpty || line == "#" || line.hasPrefix("# ") { continue }
                if line.hasPrefix("["), line.hasSuffix("]") { category = String(line.dropFirst().dropLast()); continue }
                guard let cat = category else { continue }
                for piece in line.split(separator: ",") {
                    var w = piece.trimmingCharacters(in: .whitespaces)
                    let forced = w.hasPrefix("!")
                    if forced { w.removeFirst() }
                    let tagOnly = w.hasPrefix("#")
                    if tagOnly { w.removeFirst() }
                    let f = Self.fold(w.replacingOccurrences(of: "_", with: " "))
                    if f.count < 2 { continue }
                    let compact = f.replacingOccurrences(of: " ", with: "")
                    if seenTag.insert(cat + "|" + compact).inserted { tags[compact, default: []].append(cat) }
                    if tagOnly { continue }
                    if f.contains(" ") {
                        if seenPhrase.insert(cat + "|" + f).inserted { phrases.append((f, cat)) }
                    } else if forced || (!blocked.contains(f) && f.count >= 3) {
                        if seenWord.insert(cat + "|" + f).inserted { words[f, default: []].append(cat) }
                    }
                }
            }
        }
    }

    /// La meilleure niche pour ce texte parmi celles proposées, ou nil (→ « En vrac »).
    public func suggest(_ text: String, among enabled: [String]) -> Match? {
        let allowed = Set(enabled.isEmpty ? Categories.all.map(\.id) : enabled)
        var score: [String: Int] = [:]
        var reason: [String: (Int, String)] = [:]
        func add(_ cats: [String], _ points: Int, _ why: String) {
            // un mot partagé par beaucoup de niches est trop vague
            if cats.count > 2 { return }
            for c in cats where allowed.contains(c) {
                score[c, default: 0] += points
                if points > (reason[c]?.0 ?? 0) { reason[c] = (points, why) }
            }
        }
        var tagged = Set<String>()
        for piece in text.split(whereSeparator: { $0.isWhitespace }) where piece.hasPrefix("#") {
            for t in piece.split(separator: "#") {
                let compact = Self.fold(String(t).replacingOccurrences(of: "_", with: " ")).replacingOccurrences(of: " ", with: "")
                if compact.count >= 3, tagged.insert(compact).inserted, let cats = tags[compact] { add(cats, 4, "#" + String(t)) }
            }
        }
        let plain = " " + Self.fold(text.replacingOccurrences(of: "#", with: " ")) + " "
        var used = Set<String>()
        for token in plain.split(separator: " ") {
            let t = String(token)
            if used.insert(t).inserted, !tagged.contains(t), let cats = words[t] { add(cats, 1, t) }
        }
        for (phrase, cat) in phrases where plain.contains(" " + phrase + " ") { add([cat], 3, phrase) }
        let best = score.max { a, b in
            a.value != b.value ? a.value < b.value : order(a.key) > order(b.key)
        }
        guard let best else { return nil }
        return Match(category: best.key, reason: reason[best.key]?.1 ?? "")
    }

    private func order(_ id: String) -> Int { Categories.all.firstIndex { $0.id == id } ?? Int.max }
}
