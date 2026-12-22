import Foundation

/// Le tri automatique d'Android (Playlists.kt), mot pour mot : hashtag exact 3, hashtag qui commence par un mot
/// connu 2, expression 2, mot seul 1. Une playlist « à la demande » pas encore créée demande au moins 2 points.
/// Le vocabulaire est celui qu'Android embarque (Keywords.kt, lu tel quel) : aucune copie à tenir à jour.
public struct Playlists: Sendable {
    public struct Candidate: Sendable, Equatable {
        public let id: String
        public let key: String
        public let name: String
        public let virtual: Bool
        public init(id: String, key: String, name: String, virtual: Bool = false) {
            self.id = id; self.key = key; self.name = name; self.virtual = virtual
        }
    }

    public struct Match: Sendable, Equatable {
        public let id: String
        /// Le mot qui a décidé, avec son « # » s'il vient d'un hashtag.
        public let reason: String
        public let key: String
        public let virtual: Bool
        public init(id: String, reason: String, key: String = "", virtual: Bool = false) {
            self.id = id; self.reason = reason; self.key = key; self.virtual = virtual
        }
    }

    private struct Phrase: Sendable { let words: [String]; let label: String; let cat: Int }
    private struct Cjk: Sendable { let word: String; let cat: Int }

    private var cats: [String] = []
    private var words: [String: [Int]] = [:]
    private var tags: [String: [Int]] = [:]
    private var phrases: [String: [Phrase]] = [:]
    private var cjk: [String: [Cjk]] = [:]

    /// Découpe Keywords.kt : « "cle" to listOf( """ mots """, … ) ».
    public static func parse(_ source: String) -> [(String, [String])] {
        var out: [(String, [String])] = []
        var inside = false
        for raw in source.split(whereSeparator: \.isNewline) {
            var line = raw.trimmingCharacters(in: .whitespaces)
            if !inside {
                if line.hasPrefix("\""), line.hasSuffix("to listOf("), !line.hasPrefix("\"\"\"") {
                    out.append((String(line.dropFirst().prefix { $0 != "\"" }), []))
                } else if line == "\"\"\"" { inside = true }
                continue
            }
            if let end = line.range(of: "\"\"\"") { line = String(line[..<end.lowerBound]); inside = false }
            if !line.isEmpty, !out.isEmpty { out[out.count - 1].1.append(line) }
        }
        return out
    }

    public init(keywords source: String) { self.init(chunks: Self.parse(source)) }

    public init(chunks: [(String, [String])]) {
        var w: [String: Set<Int>] = [:], t: [String: Set<Int>] = [:]
        var cjkSeen = Set<String>()
        cats = chunks.map(\.0)
        for (ci, chunk) in chunks.enumerated() {
            for raw in chunk.1 {
                let tagOnly = raw.hasPrefix("#")
                let f = TextFold.fold(tagOnly ? String(raw.dropFirst()) : raw)
                if f.isEmpty { continue }
                let compact = f.replacingOccurrences(of: " ", with: "")
                if TextFold.hasSpaceless(compact) {
                    t[compact, default: []].insert(ci)
                    if !tagOnly, TextFold.len(compact) >= 2, cjkSeen.insert("\(ci):\(compact)").inserted {
                        cjk[String(String.UnicodeScalarView(compact.unicodeScalars.prefix(2))), default: []].append(Cjk(word: compact, cat: ci))
                    }
                    continue
                }
                t[compact, default: []].insert(ci)
                if tagOnly { continue }
                if f.contains(" ") {
                    let parts = f.split(separator: " ").map(String.init)
                    phrases[parts[0], default: []].append(Phrase(words: parts, label: f, cat: ci))
                } else {
                    w[f, default: []].insert(ci)
                }
            }
        }
        words = w.mapValues { $0.sorted() }
        tags = t.mapValues { $0.sorted() }
    }

    public var isEmpty: Bool { cats.isEmpty }

    /// Candidats « virtuels » pour les playlists à la demande qui n'existent pas encore.
    public static func virtualCandidates(_ existingKeys: Set<String>) -> [Candidate] {
        DefaultCollections.onDemand.filter { !existingKeys.contains($0.key) }
            .map { Candidate(id: "v:" + $0.key, key: $0.key, name: $0.name, virtual: true) }
    }

    static func hashtags(_ text: String) -> [String] {
        var out: [String] = [], cur = "", on = false
        for u in text.unicodeScalars {
            if on {
                let c = u.properties.generalCategory
                if u.properties.isAlphabetic || c == .decimalNumber || c == .otherNumber || c == .letterNumber
                    || c == .nonspacingMark || c == .spacingMark || c == .enclosingMark || u == "_" {
                    cur.unicodeScalars.append(u)
                    continue
                }
                if !cur.isEmpty { out.append(cur) }
                cur = ""; on = false
            }
            if u == "#" { on = true }
        }
        if on, !cur.isEmpty { out.append(cur) }
        return out
    }

    private static let arabicPrefixes = ["وال", "بال", "فال", "كال", "لل", "ال", "و"]

    private func variants(_ t: String) -> [String] {
        guard let first = t.unicodeScalars.first, TextFold.isArabic(first.value) else { return [t] }
        var out = [t]
        for p in Self.arabicPrefixes where t.unicodeScalars.starts(with: p.unicodeScalars) && TextFold.len(t) - TextFold.len(p) >= 3 {
            out.append(String(String.UnicodeScalarView(t.unicodeScalars.dropFirst(TextFold.len(p)))))
        }
        return out
    }

    private func scanCjk(_ s: String, _ onHit: (Int, String) -> Void) {
        let u = Array(s.unicodeScalars)
        var hits: [(Int, Int, Cjk)] = []
        var i = 0
        while i + 1 < u.count {
            if TextFold.isSpaceless(u[i].value) {
                let key = String(String.UnicodeScalarView([u[i], u[i + 1]]))
                for w in cjk[key] ?? [] {
                    let ws = Array(w.word.unicodeScalars)
                    if i + ws.count <= u.count && Array(u[i..<(i + ws.count)]) == ws { hits.append((i, i + ws.count, w)) }
                }
            }
            i += 1
        }
        for (n, h) in hits.enumerated() {
            let covered = hits.enumerated().contains { m, o in
                m != n && o.0 <= h.0 && o.1 >= h.1 && (o.1 - o.0) > (h.1 - h.0)
            }
            if !covered { onHit(h.2.cat, h.2.word) }
        }
    }

    /// Points et mot décisif par playlist (clé), pour un texte.
    func scores(_ text: String) -> [String: (Int, String)] {
        var score = [Int](repeating: 0, count: cats.count)
        var bestPts = [Int](repeating: 0, count: cats.count)
        var why = [String](repeating: "", count: cats.count)
        var seen = Set<String>()
        func hit(_ c: Int, _ pts: Int, _ label: String) {
            if !seen.insert("\(c):\(label)").inserted { return }
            score[c] += pts
            if pts > bestPts[c] { bestPts[c] = pts; why[c] = label }
        }

        var tagList: [String] = []
        var tagSeen = Set<String>()
        for h in Self.hashtags(text) {
            let t = TextFold.fold(h.replacingOccurrences(of: "_", with: " ")).replacingOccurrences(of: " ", with: "")
            if TextFold.len(t) >= 2 || (!t.isEmpty && TextFold.hasSpaceless(t)), tagSeen.insert(t).inserted { tagList.append(t) }
        }
        let plain = TextFold.fold(text.replacingOccurrences(of: "#", with: " ").replacingOccurrences(of: "_", with: " "))
        let tokens = plain.split(separator: " ").map(String.init)

        for t in tokens {
            var found = false
            for v in variants(t) {
                guard let c = words[v] else { continue }
                c.forEach { hit($0, 1, v) }; found = true; break
            }
            if !found && TextFold.isAscii(t) && t.count > 3 && (t.hasSuffix("s") || t.hasSuffix("x")) {
                let s = String(t.dropLast())
                words[s]?.forEach { hit($0, 1, s) }
            }
        }
        for i in tokens.indices {
            for p in phrases[tokens[i]] ?? [] where i + p.words.count <= tokens.count {
                if Array(tokens[i..<(i + p.words.count)]) == p.words { hit(p.cat, 2, p.label) }
            }
        }
        scanCjk(plain) { c, w in hit(c, 1, w) }
        for tag in tagList {
            var exact = false
            for v in variants(tag) {
                guard let c = tags[v] else { continue }
                c.forEach { hit($0, 3, "#" + v) }; exact = true; break
            }
            if exact { continue }
            if TextFold.hasSpaceless(tag) { scanCjk(tag) { c, _ in hit(c, 2, "#" + tag) }; continue }
            let minLen = TextFold.isAscii(tag) ? 5 : 4
            for v in variants(tag) {
                let u = Array(v.unicodeScalars)
                var hitAny = false
                var end = u.count - 1
                while end >= minLen {
                    let prefix = String(String.UnicodeScalarView(u[0..<end]))
                    if let c = tags[prefix] { c.forEach { hit($0, 2, "#" + tag) }; hitAny = true; break }
                    end -= 1
                }
                if hitAny { break }
            }
        }
        var out: [String: (Int, String)] = [:]
        for c in cats.indices where score[c] > 0 { out[cats[c]] = (score[c], why[c]) }
        return out
    }

    private static let order: [String] = DefaultCollections.seededKeys + DefaultCollections.onDemand.map(\.key)
    private func priority(_ key: String) -> Int { Self.order.firstIndex(of: key) ?? Int.max }

    /// `place` : lieu repéré ; sans autre indice, une destination range dans « Escapades ».
    public func suggest(_ text: String?, among candidates: [Candidate], place: String? = nil) -> Match? {
        if candidates.isEmpty { return nil }
        guard let text, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return placeFallback(place, candidates) }
        let scores = scores(text)
        let tagSet = Set(Self.hashtags(text).map {
            TextFold.fold($0.replacingOccurrences(of: "_", with: " ")).replacingOccurrences(of: " ", with: "")
        }.filter { TextFold.len($0) >= 3 })
        let plain = TextFold.fold(text.replacingOccurrences(of: "#", with: " "))

        let present = Set(candidates.map(\.key))
        let orphans = DefaultCollections.onDemand.filter { !$0.parent.isEmpty && !present.contains($0.key) }

        var best: Candidate?
        var bestScore = 0
        var bestReason = ""
        for c in candidates {
            var s = 0
            var reason = ""
            if cats.contains(c.key) {
                let got = scores[c.key]
                s = got?.0 ?? 0
                reason = got?.1 ?? ""
                if !c.virtual {
                    for o in orphans where o.parent == c.key {
                        guard let child = scores[o.key] else { continue }
                        if reason.isEmpty || (child.1.hasPrefix("#") && !reason.hasPrefix("#")) { reason = child.1 }
                        s += child.0
                    }
                }
                if c.virtual && s < 2 { continue }
            } else if let own = ownMatch(c.name, tagSet, plain) {
                s = 6; reason = own       // playlist créée par la personne : son nom fait foi
            }
            if s <= 0 { continue }
            let better: Bool
            if let b = best {
                better = s > bestScore || (s == bestScore && (b.virtual && !c.virtual || (b.virtual == c.virtual && priority(c.key) < priority(b.key))))
            } else { better = true }
            if better { best = c; bestScore = s; bestReason = reason }
        }
        guard let b = best else { return placeFallback(place, candidates) }
        return Match(id: b.id, reason: bestReason, key: b.key, virtual: b.virtual)
    }

    private func placeFallback(_ place: String?, _ candidates: [Candidate]) -> Match? {
        guard let place, !place.trimmingCharacters(in: .whitespaces).isEmpty,
              let c = candidates.first(where: { $0.key == "escapades" && !$0.virtual }) else { return nil }
        return Match(id: c.id, reason: place.trimmingCharacters(in: .whitespaces), key: c.key)
    }

    private func ownMatch(_ name: String, _ tagSet: Set<String>, _ plain: String) -> String? {
        for w in ownWords(name) {
            let kw = w.replacingOccurrences(of: " ", with: "")
            if kw.isEmpty { continue }
            if tagSet.contains(where: { $0 == kw || (kw.count >= 5 && $0.hasPrefix(kw)) }) { return "#" + kw }
            if TextFold.hasSpaceless(kw) { if plain.contains(kw) { return kw }; continue }
            if Self.matchesWord(plain, w) { return kw }
        }
        return nil
    }

    private func ownWords(_ name: String) -> [String] {
        let f = TextFold.fold(name)
        let keep = { (s: String) in TextFold.len(s) >= (TextFold.isAscii(s) ? 4 : 2) }
        return f.split(separator: " ").map(String.init).filter(keep) + [f.replacingOccurrences(of: " ", with: "")].filter(keep)
    }

    /// Début de mot, et mot entier pour les mots courts.
    static func matchesWord(_ haystack: String, _ kw: String) -> Bool {
        if kw.isEmpty { return false }
        let body = NSRegularExpression.escapedPattern(for: kw)
        let pattern = kw.count <= 4 ? "(?<![\\p{L}\\p{N}])\(body)s?(?![\\p{L}\\p{N}])" : "(?<![\\p{L}\\p{N}])\(body)"
        return haystack.range(of: pattern, options: .regularExpression) != nil
    }
}
