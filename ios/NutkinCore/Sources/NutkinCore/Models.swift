import Foundation

public struct Place: Codable, Hashable, Sendable {
    public var name: String
    public var lat: Double
    public var lon: Double
    public init(name: String, lat: Double, lon: Double) { self.name = name; self.lat = lat; self.lon = lon }
}

public struct Save: Codable, Identifiable, Hashable, Sendable {
    public var id: UUID
    public var url: String
    public var platform: Platform
    public var title: String
    public var author: String
    /// Adresse d'image distante, ou « demo:49 » pour une photo embarquée.
    public var thumbnail: String?
    public var category: String
    public var place: Place?
    public var note: String
    public var createdAt: Date
    public var doneAt: Date?
    public var archived: Bool
    public var lastShownAt: Date?
    public var isExample: Bool

    public init(id: UUID = UUID(), url: String, platform: Platform, title: String = "", author: String = "", thumbnail: String? = nil,
                category: String = Categories.inbox.id, place: Place? = nil, note: String = "", createdAt: Date = Date(),
                doneAt: Date? = nil, archived: Bool = false, lastShownAt: Date? = nil, isExample: Bool = false) {
        self.id = id; self.url = url; self.platform = platform; self.title = title; self.author = author; self.thumbnail = thumbnail
        self.category = category; self.place = place; self.note = note; self.createdAt = createdAt; self.doneAt = doneAt
        self.archived = archived; self.lastShownAt = lastShownAt; self.isExample = isExample
    }

    public var displayTitle: String { title.isEmpty ? Links.host(url) ?? url : title }
}

/// Tout ce que Nutkin garde sur le téléphone.
public struct Library: Codable, Sendable {
    public static let freeLimit = 30

    public var saves: [Save]
    /// Les niches choisies, dans l'ordre ; le tri automatique ne range que là (ou « En vrac »).
    public var categories: [String]
    public var game: Game

    public init(saves: [Save] = [], categories: [String] = [], game: Game = Game()) {
        self.saves = saves; self.categories = categories; self.game = game
    }

    public var active: [Save] { saves.filter { !$0.archived } }
    /// Les exemples ne comptent pas dans la limite gratuite.
    public var realCount: Int { saves.filter { !$0.isExample }.count }

    public func saves(in category: String) -> [Save] {
        active.filter { $0.category == category }.sorted { $0.createdAt > $1.createdAt }
    }

    public enum AddResult: Equatable { case added(UUID), duplicate(UUID), limit }

    @discardableResult
    public mutating func add(_ save: Save, pro: Bool, now: Date = Date()) -> AddResult {
        if let old = saves.first(where: { $0.url == save.url }) { return .duplicate(old.id) }
        if !pro && !save.isExample && realCount >= Self.freeLimit { return .limit }
        saves.insert(save, at: 0)
        if save.category != Categories.inbox.id && !categories.contains(save.category) { categories.append(save.category) }
        if !save.isExample { game.earn(.saved, now: now) }
        return .added(save.id)
    }

    public mutating func update(_ id: UUID, _ change: (inout Save) -> Void) {
        guard let i = saves.firstIndex(where: { $0.id == id }) else { return }
        change(&saves[i])
    }

    /// « Fait » (cuisiné, visité, vu…) : rapporte des noisettes une seule fois.
    public mutating func toggleDone(_ id: UUID, now: Date = Date()) {
        guard let i = saves.firstIndex(where: { $0.id == id }) else { return }
        if saves[i].doneAt == nil {
            saves[i].doneAt = now
            if !saves[i].isExample { game.earn(.done, now: now) }
        } else {
            saves[i].doneAt = nil
        }
    }

    public mutating func delete(_ id: UUID) { saves.removeAll { $0.id == id } }
    public mutating func removeExamples() { saves.removeAll { $0.isExample } }
}
