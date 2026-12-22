import Foundation

/// Ce que la feuille de partage dépose pour l'app (un fichier par partage, dans le dossier commun).
public struct PendingShare: Codable, Sendable, Equatable {
    public var url: String
    public var text: String
    public var category: String?
    public var date: Date
    public init(url: String, text: String = "", category: String? = nil, date: Date = Date()) {
        self.url = url; self.text = text; self.category = category; self.date = date
    }
}

public enum Inbox {
    public static func write(_ share: PendingShare, to folder: URL) throws {
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try JSONEncoder().encode(share).write(to: folder.appendingPathComponent(UUID().uuidString + ".json"), options: .atomic)
    }

    public static func drain(_ folder: URL) -> [PendingShare] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        var out: [PendingShare] = []
        for f in files where f.pathExtension == "json" {
            if let d = try? Data(contentsOf: f), let s = try? JSONDecoder().decode(PendingShare.self, from: d) { out.append(s) }
            try? FileManager.default.removeItem(at: f)
        }
        return out.sorted { $0.date < $1.date }
    }
}

/// Le rangement d'une trouvaille : niche d'après les mots, lieu d'après le texte. Ne touche pas à ce qui est déjà choisi.
public enum Filing {
    public static func file(_ save: Save, text: String, sorter: Sorter?, places: Gazetteer?, among categories: [String]) -> Save {
        var s = save
        let full = [s.title, text].filter { !$0.isEmpty }.joined(separator: " ")
        if s.place == nil { s.place = places?.find(full) }
        if s.category == Categories.inbox.id {
            if let m = sorter?.suggest(full, among: categories) { s.category = m.category }
            else if s.place != nil, categories.isEmpty || categories.contains("escapades") { s.category = "escapades" }
        }
        return s
    }
}
