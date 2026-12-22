import Foundation

/// « Ajout automatique » d'une playlist : description, conditions à inclure et à exclure (PlaylistRules.kt).
public struct PlaylistRules: Codable, Hashable, Sendable {
    public var autoAdd: Bool
    public var description: String
    public var include: [String]
    public var exclude: [String]

    public init(autoAdd: Bool = true, description: String = "", include: [String] = [], exclude: [String] = []) {
        self.autoAdd = autoAdd; self.description = description; self.include = include; self.exclude = exclude
    }

    public var isDefault: Bool { self == PlaylistRules() }

    /// Ce que l'IA lit à propos de la playlist.
    public func aiHint(_ base: String) -> String {
        let d = description.trimmingCharacters(in: .whitespacesAndNewlines)
        var parts: [String] = []
        let main = d.isEmpty ? base.trimmingCharacters(in: .whitespacesAndNewlines) : d
        if !main.isEmpty { parts.append(main) }
        if !include.isEmpty { parts.append("Y vont : " + include.joined(separator: " ; ")) }
        if !exclude.isEmpty { parts.append("N'y vont jamais : " + exclude.joined(separator: " ; ")) }
        return parts.joined(separator: ". ")
    }

    private static func folded(_ text: String) -> String { " " + TextFold.fold(text.replacingOccurrences(of: "#", with: " ")) + " " }

    public func excludes(_ text: String) -> Bool {
        let f = Self.folded(text)
        return exclude.contains { Self.matches($0, f) }
    }

    public func includeHit(_ text: String) -> String? {
        guard autoAdd else { return nil }
        let f = Self.folded(text)
        return include.first { Self.matches($0, f) }?.trimmingCharacters(in: .whitespaces)
    }

    private static let filler: Set<String> = [
        "de", "des", "du", "la", "le", "les", "un", "une", "et", "ou", "a", "au", "aux", "en", "sur", "avec", "pour", "par",
        "qui", "que", "dans", "idee", "idees", "concerne", "parle", "parlent", "video", "videos", "contenu", "contenus",
        "truc", "trucs", "chose", "choses", "tout", "tous", "ce", "ca", "cela", "of", "the", "and", "or", "about", "with",
        "ideas", "idea", "content", "anything", "stuff", "pas", "ne", "sans", "non", "no", "not",
    ]

    static func matches(_ condition: String, _ foldedText: String) -> Bool {
        let words = TextFold.fold(condition).split(separator: " ").map(String.init).filter { $0.count >= 3 && !filler.contains($0) }
        if words.isEmpty { return false }
        return words.allSatisfy { w in
            var stem = w
            if w.count > 6 { stem = String(w.prefix(6)) } else { while stem.hasSuffix("s") || stem.hasSuffix("x") { stem.removeLast() } }
            return foldedText.range(of: "(?<![\\p{L}\\p{N}])" + NSRegularExpression.escapedPattern(for: stem), options: .regularExpression) != nil
        }
    }
}
