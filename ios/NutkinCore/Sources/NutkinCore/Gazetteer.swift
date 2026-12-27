import Foundation

/// Repère une ville ou un monument cité dans une légende (même fichier places.tsv qu'Android), sans réseau.
public struct Gazetteer: Sendable {
    private var entries: [String: (place: Place, weight: Int)] = [:]

    /// Pour la recherche de plusieurs lieux (comme Gazetteer.kt) : noms normalisés, avec leur genre.
    struct Entry: Sendable { let display: String; let lat: Double; let lon: Double; let population: Int; let kind: String
        var place: Place { Place(name: display, lat: lat, lon: lon) } }
    private var byKey: [String: Entry] = [:]
    private var byCompact: [String: Entry] = [:]

    public init(tsv: String) {
        for line in (tsv + "\n" + Self.extra).split(whereSeparator: \.isNewline) {
            let f = line.split(separator: "\t", omittingEmptySubsequences: false)
            if f.count >= 6, let lat = Double(f[2]), let lon = Double(f[3]) {
                let e = Entry(display: String(f[1]), lat: lat, lon: lon, population: Int(f[4]) ?? 0, kind: String(f[5]).trimmingCharacters(in: .whitespaces))
                add(String(f[0]), e)
            }
            guard f.count >= 4, let lat = Double(f[2]), let lon = Double(f[3]) else { continue }
            let key = TextFold.fold(String(f[0]))
            let weight = f.count > 4 ? Int(f[4]) ?? 0 : 0
            if key.count >= 3, (entries[key]?.weight ?? -1) < weight {
                entries[key] = (Place(name: String(f[1]), lat: lat, lon: lon), weight)
            }
        }
        // Noms locaux (« Roma », « Lisboa ») : mêmes coordonnées que l'entrée française.
        for (alias, target) in Self.aliases { if let e = byKey[target] { add(alias, e) } }
    }

    private mutating func add(_ key: String, _ e: Entry) {
        if byKey[key] == nil { byKey[key] = e }
        let compact = key.replacingOccurrences(of: " ", with: "")
        if byCompact[compact] == nil { byCompact[compact] = e }
    }

    public var isEmpty: Bool { entries.isEmpty }

    /// Le lieu cité : d'abord après un 📍, sinon le nom le plus long (3 mots au plus) commençant par une majuscule ou en hashtag.
    public func find(_ text: String) -> Place? {
        if let pin = text.range(of: "📍"), let p = scan(String(text[pin.upperBound...].prefix(60)), requireCapital: false) { return p }
        return scan(text, requireCapital: true)
    }

    private func scan(_ text: String, requireCapital: Bool) -> Place? {
        let raw = text.split(whereSeparator: { !$0.isLetter && !$0.isNumber && $0 != "#" })
        let folded = raw.map { TextFold.fold(String($0)) }
        var best: (place: Place, size: Int, weight: Int)?
        for i in raw.indices {
            for size in 1...3 where i + size <= raw.count {
                let key = folded[i..<(i + size)].joined(separator: " ")
                guard let hit = entries[key] else { continue }
                let first = raw[i]
                if requireCapital, !first.hasPrefix("#"), first.first?.isUppercase != true { continue }
                if best == nil || size > best!.size || (size == best!.size && hit.weight > best!.weight) {
                    best = (hit.place, size, hit.weight)
                }
            }
        }
        return best?.place
    }

    // MARK: - tous les lieux cités (porté de Gazetteer.kt)

    static let city = "ville", country = "pays", spot = "lieu"

    struct Hit: Sendable {
        var place: Place
        var kind: String
        var start: Int
        var end: Int
        var hashtag: Bool
        var cued: Bool
        var isCountry: Bool { kind == Gazetteer.country }
    }

    private static let marks = Rx(#"\p{M}+"#)
    private static let other = Rx("[^a-z0-9 ]")
    private static let spaces = Rx(#"\s+"#)

    static func normalize(_ s: String) -> String {
        var t = marks.replacing(s.lowercased().decomposedStringWithCanonicalMapping, with: "")
        for c in ["’", "'", "-"] { t = t.replacingOccurrences(of: c, with: " ") }
        return spaces.replacing(other.replacing(t, with: " "), with: " ").trimmingCharacters(in: .whitespaces)
    }

    private func entry(_ name: String) -> Entry? {
        let k = Self.normalize(name)
        return byKey[k] ?? byCompact[k.replacingOccurrences(of: " ", with: "")]
    }

    func lookup(_ name: String) -> Place? { entry(name)?.place }
    func kind(of name: String) -> String? { entry(name)?.kind }

    private static let hashtag = Rx(#"#([\p{L}\p{N}_]+)"#)
    private static let word = Rx(#"[\p{L}][\p{L}'’\-]*"#)
    private static let cues: Set<String> = ["a", "au", "aux", "en", "in", "at", "dans", "vers", "near", "de", "du", "from", "to", "em", "no", "na", "nel", "nella", "di", "da", "desde", "por"]
    private static let ambiguous: Set<String> = ["nice", "reading", "split", "orange", "bath", "mobile", "florence", "nancy", "victoria", "alexandria", "sydney", "jordan", "georgia", "turkey", "chile", "china", "india", "lima"]
    private static let common = Set("man van sale mesa nada bello mali aurora natal serra santos golfe buda pest kita gaya oral perm ica mau ota salem latina franca bimbo kira tula tonga derby durham laval queens brent surrey jersey palma merida toledo viana mage loni ondo yao jos osh iwo ibb yei uige esna chad niger guinea panama moca patan teni mardan bago boma cali coro lome loja maua minna tete sari seeb soka mito naha oita otsu gifu tsu hue vinh kota korba durg fuji dumai safi rasht qom homs paju gumi masan osan suwon ulsan"
        .split(separator: " ").map(String.init))
    private static let suffixes = "foodguide foodies foodie food eats eat restaurants restaurant restos resto travel trip guide tips life city love vibes spots spot cafes cafe bars brunch bynight secrets secret gems adresses bonsplans insolite photography tiktok tok lovers lover comida cibo comer viaje viaggio viagem turismo tourisme voyage weekend aesthetic".split(separator: " ").map(String.init)
    private static let prefixes = "visit explore travel foodie food discover voyage voyager visiter decouvrir eat weekenda weekend roadtrip vivre viaje viaggio viagem best love ilove jaime".split(separator: " ").map(String.init)

    private func affixed(_ compact: String) -> Entry? {
        for s in Self.suffixes where compact.u16 > s.u16 + 3 && compact.hasSuffix(s) {
            let base = String(compact.dropLast(s.count))
            if !Self.ambiguous.contains(base), !Self.common.contains(base), let e = byCompact[base] { return e }
        }
        for p in Self.prefixes where compact.u16 > p.u16 + 3 && compact.hasPrefix(p) {
            let base = String(compact.dropFirst(p.count))
            if !Self.ambiguous.contains(base), !Self.common.contains(base), let e = byCompact[base] { return e }
        }
        return nil
    }

    /// Villes, pays et destinations cités, dans l'ordre du texte.
    func findAll(_ text: String, affixes: Bool = false, strict: Bool = false) -> [Hit] {
        if text.isEmpty { return [] }
        var hits: [Hit] = []
        for m in Self.hashtag.all(text) {
            let k = Self.normalize(m.group(1).replacingOccurrences(of: "_", with: " "))
            let compact = k.replacingOccurrences(of: " ", with: "")
            var e = byKey[k] ?? byCompact[compact]
            if e == nil, affixes { e = affixed(compact) }
            if let e { hits.append(Hit(place: e.place, kind: e.kind, start: m.start, end: m.end, hashtag: true, cued: false)) }
        }
        // mots du texte, par groupes de 3, 2 puis 1 (les hashtags sont masqués en gardant les positions)
        let masked = NSMutableString(string: text)
        for m in Self.hashtag.all(text) { masked.replaceCharacters(in: m.range, with: String(repeating: " ", count: m.range.length)) }
        let plain = masked as String
        let words = Self.word.all(plain)
        var i = 0
        while i < words.count {
            var matched = false
            for n in [3, 2, 1] where i + n <= words.count {
                let chunk = words[i..<(i + n)]
                // un groupe ne traverse pas une ponctuation forte
                if n > 1, (1..<n).contains(where: { j in
                    plain.sub(words[i + j - 1].end, words[i + j].start).contains { ".,;:!?|/()\n".contains($0) }
                }) { continue }
                let k = Self.normalize(chunk.map(\.value).joined(separator: " "))
                guard let e = byKey[k] else { continue }
                let capital = chunk.first!.value.first?.isUppercase == true
                let cued = i > 0 && Self.cues.contains(Self.normalize(words[i - 1].value))
                let amb = Self.ambiguous.contains(k) || (strict && Self.common.contains(k))
                if (capital && !amb) || cued {
                    hits.append(Hit(place: e.place, kind: e.kind, start: chunk.first!.start, end: chunk.last!.end, hashtag: false, cued: cued))
                    i += n; matched = true
                    break
                }
            }
            if !matched { i += 1 }
        }
        return hits.enumerated().sorted { ($0.element.start, $0.offset) < ($1.element.start, $1.offset) }.map(\.element)
    }

    private static let aliases: [(String, String)] = [
        ("roma", "rome"), ("napoli", "naples"), ("firenze", "florence"), ("milano", "milan"), ("venezia", "venise"), ("venice", "venise"),
        ("torino", "turin"), ("genova", "genes"), ("lisboa", "lisbonne"), ("sevilla", "seville"),
        ("london", "londres"), ("munchen", "munich"), ("wien", "vienne"), ("praha", "prague"), ("warszawa", "varsovie"),
        ("athina", "athenes"), ("brussel", "bruxelles"), ("brussels", "bruxelles"),
        ("kobenhavn", "copenhague"), ("copenhagen", "copenhague"), ("marrakesh", "marrakech"), ("nyc", "new york"),
        ("ciudad de mexico", "mexico"), ("cdmx", "mexico"), ("rio", "rio de janeiro"),
        ("italia", "italie"), ("espana", "espagne"), ("spain", "espagne"), ("deutschland", "allemagne"),
        ("germany", "allemagne"), ("nederland", "pays bas"), ("netherlands", "pays bas"), ("greece", "grece"),
        ("japan", "japon"), ("morocco", "maroc"), ("brasil", "bresil"), ("brazil", "bresil"), ("england", "angleterre"),
        ("uk", "royaume uni"), ("mexique", "mexico"), ("lisbon", "lisbonne"),
    ]

    private static let extra = [
        "venise\tVenise\t45.4408\t12.3155\t260000\tville", "faro\tFaro\t37.0194\t-7.9322\t64560\tville",
        "trastevere\tTrastevere\t41.8897\t12.4695\t100000\tlieu", "sintra\tSintra\t38.8029\t-9.3817\t30000\tville",
        "cascais\tCascais\t38.6979\t-9.4215\t35000\tville", "positano\tPositano\t40.6281\t14.4850\t4000\tville",
        "amalfi\tAmalfi\t40.6340\t14.6027\t5000\tville", "capri\tCapri\t40.5532\t14.2222\t7000\tlieu",
        "comporta\tComporta\t38.3806\t-8.7864\t1500\tville", "ericeira\tEriceira\t38.9632\t-9.4155\t10000\tville",
        "saint tropez\tSaint-Tropez\t43.2727\t6.6406\t4000\tville", "giverny\tGiverny\t49.0752\t1.5338\t500\tville",
        "colosseum\tColisée\t41.8902\t12.4922\t100000\tlieu", "colosseo\tColisée\t41.8902\t12.4922\t100000\tlieu",
        "eiffel tower\tTour Eiffel\t48.8584\t2.2945\t100000\tlieu",
    ].joined(separator: "\n")
}
