import Foundation

/// Ce que la feuille de partage dépose pour l'app (un fichier par partage, dans le dossier commun).
public struct PendingShare: Codable, Sendable, Equatable {
    public var url: String
    public var text: String
    /// Playlist choisie dans la feuille (« v:musique » si elle reste à créer). Nil : l'app trie.
    public var category: String?
    public var title: String?
    public var author: String?
    public var thumbnail: String?
    /// Playlist créée depuis la feuille.
    public var newPlaylist: Playlist?
    public var place: Place?
    public var date: Date
    public var music: String?
    public var transcript: String?
    /// La légende entière, quand elle est plus longue que le titre.
    public var caption: String?

    public init(url: String, text: String = "", category: String? = nil, title: String? = nil, author: String? = nil,
                thumbnail: String? = nil, newPlaylist: Playlist? = nil, place: Place? = nil, date: Date = Date()) {
        self.url = url; self.text = text; self.category = category; self.title = title; self.author = author
        self.thumbnail = thumbnail; self.newPlaylist = newPlaylist; self.place = place; self.date = date
    }
}

/// Ce que la feuille de partage a besoin de savoir de la bibliothèque (écrit par l'app).
public struct ShareSnapshot: Codable, Sendable {
    public var playlists: [Playlist]
    public var deletedKeys: [String]
    public var urls: [String]
    public var realCount: Int
    public var pro: Bool

    public init(_ library: Library, pro: Bool) {
        playlists = library.playlists
        deletedKeys = library.deletedKeys
        urls = library.saves.filter { !$0.isExample }.map(\.url)
        realCount = library.realCount
        self.pro = pro
    }

    public var library: Library { Library(playlists: playlists, deletedKeys: deletedKeys) }
}

extension PendingShare {
    /// Quand la feuille de partage ne peut pas écrire chez l'app (installation gratuite sans groupe d'apps),
    /// elle ouvre l'app avec le partage dans l'adresse.
    public var appURL: URL? { link("share") }

    /// La playlist a déjà été choisie dans la feuille : l'app range sans rien redemander.
    public var saveURL: URL? { link("save") }

    private func link(_ host: String) -> URL? {
        guard let data = try? JSONEncoder().encode(self) else { return nil }
        var c = URLComponents()
        c.scheme = "nutkin"
        c.host = host
        let packed = data.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_")
        c.queryItems = [URLQueryItem(name: "d", value: packed)]
        return c.url
    }

    public init?(appURL url: URL) {
        guard url.scheme == "nutkin", url.host == "share" || url.host == "save",
              let packed = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "d" })?.value,
              let data = Data(base64Encoded: packed.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")),
              let share = try? JSONDecoder().decode(PendingShare.self, from: data)
        else { return nil }
        self = share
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
