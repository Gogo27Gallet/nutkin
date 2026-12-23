import Foundation

/// Le fichier de synchro posé dans le Drive de la personne. Android et l'extension écrivent le même format.
public struct SyncDocument: Codable, Sendable, Equatable {
    public var app = "nutkin"
    public var version = 1
    public var collections: [RemoteCollection] = []
    public var saves: [RemoteSave] = []

    public init(collections: [RemoteCollection] = [], saves: [RemoteSave] = []) {
        self.collections = collections.sorted { $0.uid < $1.uid }
        self.saves = saves.sorted { $0.uid < $1.uid }
    }

    public struct NotNutkin: Error {}

    /// Un fichier vide (tout juste créé) vaut une bibliothèque vide. Tout autre contenu illisible arrête la
    /// synchro : on n'écrase jamais un fichier qu'on ne comprend pas.
    public static func read(_ data: Data) throws -> SyncDocument {
        if String(decoding: data, as: UTF8.self).trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return SyncDocument() }
        guard let doc = try? JSONDecoder().decode(SyncDocument.self, from: data), doc.app == "nutkin" else { throw NotNutkin() }
        return SyncDocument(collections: doc.collections, saves: doc.saves)
    }

    public func data() throws -> Data {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys]
        return try e.encode(self)
    }

    /// Plusieurs fichiers réunis : pour chaque ligne, la plus récente gagne ; à égalité, la suppression.
    public static func union(_ documents: [SyncDocument]) -> SyncDocument {
        SyncDocument(collections: newest(documents.flatMap(\.collections)), saves: newest(documents.flatMap(\.saves)))
    }

    private static func newest<Row: SyncRow>(_ rows: [Row]) -> [Row] {
        var byUID: [String: Row] = [:]
        for r in rows {
            guard let old = byUID[r.uid] else { byUID[r.uid] = r; continue }
            if r.updatedAt > old.updatedAt || (r.updatedAt == old.updatedAt && r.deletedAt != nil && old.deletedAt == nil) { byUID[r.uid] = r }
        }
        return Array(byUID.values)
    }
}

public enum DocSync {
    public struct Result: Sendable {
        public var library: Library
        public var state: SyncState
        /// Tout ce que le Drive doit contenir après cette synchro.
        public var document: SyncDocument
        public var toEnrich: [UUID]
    }

    /// La même fusion qu'avec un serveur, le fichier jouant le serveur.
    public static func run(_ library: Library, _ state: SyncState, _ documents: [SyncDocument], now: Date = Date()) -> Result {
        let remote = SyncDocument.union(documents)
        var state = state
        // une ligne que le fichier a perdue (effacé, remplacé, deux écritures en même temps) repart d'ici
        let collections = Set(remote.collections.map(\.uid)), saves = Set(remote.saves.map(\.uid))
        state.collections = state.collections.filter { collections.contains($0.key) }
        state.saves = state.saves.filter { saves.contains($0.key) }
        let merged = CloudSync.merge(library, state, collections: remote.collections, saves: remote.saves, now: now)
        var out = merged.outbox
        // ce qui part d'ici doit l'emporter dans le fichier, même si l'horloge d'un autre appareil avance
        out.collections = above(out.collections, remote.collections)
        out.saves = above(out.saves, remote.saves)
        let document = SyncDocument.union([remote, SyncDocument(collections: out.collections, saves: out.saves)])
        return Result(library: merged.library, state: CloudSync.acknowledge(merged.state, out), document: document, toEnrich: merged.toEnrich)
    }

    private static func above<Row: SyncRow>(_ rows: [Row], _ remote: [Row]) -> [Row] {
        let stamps = Dictionary(remote.map { ($0.uid, $0.updatedAt) }, uniquingKeysWith: max)
        return rows.map { row in
            var r = row
            if let t = stamps[r.uid], t >= r.updatedAt { r.updatedAt = t + 1 }
            return r
        }
    }
}
