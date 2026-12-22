import Foundation

/// Repère une ville ou un monument cité dans une légende (même fichier places.tsv qu'Android), sans réseau.
public struct Gazetteer: Sendable {
    private var entries: [String: (place: Place, weight: Int)] = [:]

    public init(tsv: String) {
        for line in tsv.split(whereSeparator: \.isNewline) {
            let f = line.split(separator: "\t", omittingEmptySubsequences: false)
            guard f.count >= 4, let lat = Double(f[2]), let lon = Double(f[3]) else { continue }
            let key = TextFold.fold(String(f[0]))
            let weight = f.count > 4 ? Int(f[4]) ?? 0 : 0
            if key.count >= 3, (entries[key]?.weight ?? -1) < weight {
                entries[key] = (Place(name: String(f[1]), lat: lat, lon: lon), weight)
            }
        }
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
}
