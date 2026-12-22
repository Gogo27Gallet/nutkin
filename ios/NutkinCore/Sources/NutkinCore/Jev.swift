import Foundation

/// Le tri par l'IA d'Android (JevDecisions.kt + AiChooser) : on donne à Jev le texte de la trouvaille et les
/// playlists de la personne, il répond par une probabilité pour chacune.
public enum Jev {
    public static let endpoint = URL(string: "https://openrouter.ai/api/alpha/decisions")!
    public static let model = "typesafe/jev-1.14"
    private static let none = "none"
    /// En dessous, on garde les règles locales.
    public static let minP = 0.55
    /// Exigé pour contredire un tri déjà trouvé par les mots.
    public static let overrideP = 0.65

    /// `id` : playlist existante, ou « v:musique » pour une playlist créée si elle gagne.
    public struct Candidate: Sendable, Equatable {
        public let id: String
        public let name: String
        public let hint: String
        public init(id: String, name: String, hint: String = "") { self.id = id; self.name = name; self.hint = hint }
    }

    public static func body(text: String, url: String?, candidates: [Candidate]) -> Data {
        var criteria: [String: String] = [:]
        for (i, c) in candidates.prefix(60).enumerated() {
            let hint = c.hint.isEmpty ? "" : " : " + String(c.hint.prefix(400))
            criteria["p\(i)"] = String(c.name.prefix(60)) + hint
        }
        criteria[none] = "Aucune des playlists ci-dessus ne convient vraiment."
        let instructions = "Cette sauvegarde (vidéo, publication ou page web : légende, hashtags, titre, description) doit être rangée dans quelle playlist ? "
            + "Comprends toutes les langues et appuie-toi sur le sens et le contexte, pas sur des mots isolés. "
            + "Les playlists créées par la personne (ex. « Films d'action ») comptent autant que les autres : un film d'action connu va dans la playlist qui lui correspond."
        let root: [String: Any] = [
            "model": model,
            "state": "URL : \(url ?? "(aucune)")\n\n\(text.prefix(4000))",
            "questions": ["playlist": ["type": "choice", "instructions": instructions, "criteria": criteria] as [String: Any]],
        ]
        return (try? JSONSerialization.data(withJSONObject: root)) ?? Data()
    }

    /// Identifiant de playlist → probabilité. Vide si la réponse est illisible.
    public static func scores(_ data: Data, candidates: [Candidate]) -> [String: Double] {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let answers = root["answers"] as? [String: Any],
              let playlist = answers["playlist"] as? [String: Any],
              let probabilities = playlist["probabilities"] as? [String: Any]
        else { return [:] }
        var out: [String: Double] = [:]
        for (i, c) in candidates.prefix(60).enumerated() {
            if let p = (probabilities["p\(i)"] as? NSNumber)?.doubleValue { out[c.id] = min(max(p, 0), 1) }
        }
        return out
    }

    /// La playlist retenue, ou nil si l'IA n'est pas sûre. `local` : le choix des règles locales.
    public static func choose(_ scores: [String: Double], local: String?) -> (id: String, p: Double)? {
        let ranked = scores.sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }
        guard let top = ranked.first, top.value >= minP else { return nil }
        if let local, top.key != local, top.value < overrideP { return nil }
        // deux playlists quasi à égalité : pas sûr, on garde les règles
        let second = ranked.count > 1 ? ranked[1].value : 0
        if top.value - second < 0.1 && top.key != local { return nil }
        return (top.key, top.value)
    }
}

extension Library {
    /// Les playlists proposées à l'IA : les siennes (avec description et conditions) et celles à la demande.
    public func aiCandidates(for text: String) -> [Jev.Candidate] {
        let base = playlists.isEmpty ? DefaultCollections.ordered([]).map { Playlist($0) } : playlists
        let real = base.filter { !$0.isInbox && $0.rules.autoAdd && !$0.rules.excludes(text) }.map { p in
            Jev.Candidate(id: p.id, name: p.name, hint: p.rules.aiHint(DefaultCollections.def(p.slug)?.hint ?? ""))
        }
        let have = Set(base.map(\.slug).filter { !$0.isEmpty }).union(deletedKeys)
        let virtual = DefaultCollections.onDemand.filter { !have.contains($0.key) }.map { Jev.Candidate(id: "v:" + $0.key, name: $0.name, hint: $0.hint) }
        return real + virtual
    }
}
