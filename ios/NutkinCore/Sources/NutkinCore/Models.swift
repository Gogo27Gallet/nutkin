import Foundation

public struct Place: Codable, Hashable, Sendable {
    public var name: String
    public var lat: Double
    public var lon: Double
    public init(name: String, lat: Double, lon: Double) { self.name = name; self.lat = lat; self.lon = lon }
}

/// Un des lieux d'une vidéo. Sans coordonnées tant qu'il n'est pas situé.
public struct Spot: Codable, Hashable, Identifiable, Sendable {
    public var id: String
    public var name: String
    public var address: String
    public var lat: Double?
    public var lon: Double?
    public var emoji: String
    /// Ville, région ou pays (et non un lieu précis).
    public var isArea: Bool
    /// La ville (ou le pays, si `wide`) citée avec lui : pour le chercher au bon endroit.
    public var near: String
    public var nearLat: Double?
    public var nearLon: Double?
    public var wide: Bool
    public init(id: String = UUID().uuidString.lowercased(), name: String, address: String = "", lat: Double? = nil, lon: Double? = nil, emoji: String = "📍",
                isArea: Bool = false, near: String = "", nearLat: Double? = nil, nearLon: Double? = nil, wide: Bool = false) {
        self.id = id; self.name = name; self.address = address; self.lat = lat; self.lon = lon; self.emoji = emoji
        self.isArea = isArea; self.near = near; self.nearLat = nearLat; self.nearLon = nearLon; self.wide = wide
    }
    public var place: Place? {
        guard let lat, let lon else { return nil }
        return Place(name: name, lat: lat, lon: lon)
    }
}

public struct Save: Codable, Identifiable, Hashable, Sendable {
    public var id: UUID
    public var url: String
    public var platform: Platform
    public var title: String
    /// La légende d'origine : relue par le tri et par la recherche.
    public var caption: String
    public var author: String
    /// Adresse d'image distante, « demo:49 » ou « photo:pasta » pour une photo embarquée.
    public var thumbnail: String?
    /// Identifiant de la playlist.
    public var category: String
    public var place: Place?
    public var note: String
    public var createdAt: Date
    public var doneAt: Date?
    public var favorite: Bool
    public var archived: Bool
    public var lastShownAt: Date?
    public var isExample: Bool
    /// Tous les lieux de la vidéo (le principal est aussi dans `place`).
    public var spots: [Spot] = []
    public var music = ""
    /// Voir `Transcript`.
    public var transcript = ""
    /// Les playlists en plus de la principale, ajoutées à la main.
    public var also: [String] = []

    public init(id: UUID = UUID(), url: String, platform: Platform, title: String = "", caption: String = "", author: String = "",
                thumbnail: String? = nil, category: String = DefaultCollections.inboxID, place: Place? = nil, note: String = "",
                createdAt: Date = Date(), doneAt: Date? = nil, favorite: Bool = false, archived: Bool = false,
                lastShownAt: Date? = nil, isExample: Bool = false) {
        self.id = id; self.url = url; self.platform = platform; self.title = title; self.caption = caption; self.author = author
        self.thumbnail = thumbnail; self.category = category; self.place = place; self.note = note; self.createdAt = createdAt
        self.doneAt = doneAt; self.favorite = favorite; self.archived = archived; self.lastShownAt = lastShownAt; self.isExample = isExample
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(UUID.self, forKey: .id)
        url = try c.decode(String.self, forKey: .url)
        platform = (try? c.decode(Platform.self, forKey: .platform)) ?? .web
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        caption = try c.decodeIfPresent(String.self, forKey: .caption) ?? ""
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        thumbnail = try c.decodeIfPresent(String.self, forKey: .thumbnail)
        category = try c.decodeIfPresent(String.self, forKey: .category) ?? DefaultCollections.inboxID
        place = try c.decodeIfPresent(Place.self, forKey: .place)
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
        createdAt = try c.decodeIfPresent(Date.self, forKey: .createdAt) ?? Date()
        doneAt = try c.decodeIfPresent(Date.self, forKey: .doneAt)
        favorite = try c.decodeIfPresent(Bool.self, forKey: .favorite) ?? false
        archived = try c.decodeIfPresent(Bool.self, forKey: .archived) ?? false
        lastShownAt = try c.decodeIfPresent(Date.self, forKey: .lastShownAt)
        isExample = try c.decodeIfPresent(Bool.self, forKey: .isExample) ?? false
        spots = try c.decodeIfPresent([Spot].self, forKey: .spots) ?? []
        music = try c.decodeIfPresent(String.self, forKey: .music) ?? ""
        transcript = try c.decodeIfPresent(String.self, forKey: .transcript) ?? ""
        also = try c.decodeIfPresent([String].self, forKey: .also) ?? []
    }

    /// Sa playlist principale, ou une de celles ajoutées à la main.
    public func isIn(_ playlist: String) -> Bool { category == playlist || also.contains(playlist) }

    /// Les lieux situés, à mettre sur le globe : ceux de la vidéo, sinon le principal.
    public var placed: [Place] {
        let found = spots.compactMap(\.place)
        return found.isEmpty ? place.map { [$0] } ?? [] : found
    }

    public var displayTitle: String { title.isEmpty ? Links.host(url) ?? url : title }
}

/// Tout ce que Nutkin garde sur le téléphone.
public struct Library: Codable, Sendable {
    public static let freeLimit = 30

    public var saves: [Save]
    /// Dans l'ordre d'affichage ; « En vrac » est toujours la dernière.
    public private(set) var playlists: [Playlist]
    /// Playlists à la demande supprimées : on ne les recrée pas.
    public private(set) var deletedKeys: [String]
    public var game: Game
    /// Les playlists des envies choisies au départ : mises en avant partout.
    public private(set) var focus: [String] = []

    public init(saves: [Save] = [], playlists: [Playlist] = [], deletedKeys: [String] = [], game: Game = Game()) {
        self.saves = saves; self.playlists = playlists; self.deletedKeys = deletedKeys; self.game = game
    }

    private enum CodingKeys: String, CodingKey { case saves, playlists, deletedKeys, game, focus, categories }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        saves = try c.decodeIfPresent([Save].self, forKey: .saves) ?? []
        playlists = try c.decodeIfPresent([Playlist].self, forKey: .playlists) ?? []
        deletedKeys = try c.decodeIfPresent([String].self, forKey: .deletedKeys) ?? []
        game = try c.decodeIfPresent(Game.self, forKey: .game) ?? Game()
        focus = try c.decodeIfPresent([String].self, forKey: .focus) ?? []
        // bibliothèque de la première version iPhone : des « niches » (mêmes clés) au lieu de playlists
        if playlists.isEmpty {
            let old = try c.decodeIfPresent([String].self, forKey: .categories) ?? []
            if !old.isEmpty || !saves.isEmpty {
                ensurePlaylists(chosen: old)
                for s in saves { ensurePlaylist(s.category) }
            }
        }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(saves, forKey: .saves)
        try c.encode(playlists, forKey: .playlists)
        try c.encode(deletedKeys, forKey: .deletedKeys)
        try c.encode(game, forKey: .game)
        try c.encode(focus, forKey: .focus)
    }

    /// Met les playlists choisies en tête, dans l'ordre du choix.
    public mutating func prioritize(_ ids: [String]) {
        let found = ids.compactMap { id in playlists.first { $0.id == id } }.filter { !$0.isInbox }
        focus = found.map(\.id)
        playlists = found + playlists.filter { !focus.contains($0.id) }
    }

    public var active: [Save] { saves.filter { !$0.archived } }
    /// Les exemples ne comptent pas dans la limite gratuite.
    public var realCount: Int { saves.filter { !$0.isExample }.count }
    public var hasExamples: Bool { saves.contains { $0.isExample } }

    public func saves(in playlist: String) -> [Save] {
        active.filter { $0.isIn(playlist) }.sorted { $0.createdAt > $1.createdAt }
    }

    // MARK: - playlists

    public func playlist(_ id: String) -> Playlist { playlists.first { $0.id == id } ?? .inbox }

    /// Crée les playlists de départ (celles choisies d'abord) et « En vrac », sans toucher à ce qui existe.
    public mutating func ensurePlaylists(chosen: [String]) {
        for def in DefaultCollections.ordered(chosen) where !playlists.contains(where: { $0.slug == def.key }) && !deletedKeys.contains(def.key) {
            insert(Playlist(def))
        }
        if !playlists.contains(where: \.isInbox) { playlists.append(.inbox) }
    }

    private mutating func insert(_ p: Playlist) {
        if let i = playlists.firstIndex(where: \.isInbox) { playlists.insert(p, at: i) } else { playlists.append(p) }
    }

    private mutating func ensurePlaylist(_ id: String) {
        if id == DefaultCollections.inboxID || playlists.contains(where: { $0.id == id }) { return }
        if let def = DefaultCollections.def(id) { insert(Playlist(def)) }
    }

    @discardableResult
    public mutating func createPlaylist(name: String, emoji: String, rules: PlaylistRules = PlaylistRules()) -> String {
        if !playlists.contains(where: \.isInbox) { playlists.append(.inbox) }
        let p = Playlist(customName: name.trimmingCharacters(in: .whitespacesAndNewlines), customEmoji: emoji.isEmpty ? "✨" : emoji, rules: rules)
        insert(p)
        return p.id
    }

    public mutating func insertPlaylist(_ p: Playlist) {
        if !playlists.contains(where: { $0.id == p.id }) { insert(p) }
    }

    /// Une playlist reçue du compte : ajoutée ou remplacée.
    public mutating func upsertSynced(_ p: Playlist) {
        if let i = playlists.firstIndex(where: { $0.id == p.id }) { playlists[i] = p }
        else if p.isInbox { playlists.append(p) }
        else { insert(p) }
        if !p.slug.isEmpty { deletedKeys.removeAll { $0 == p.slug } }
    }

    public mutating func editPlaylist(_ id: String, name: String, emoji: String, rules: PlaylistRules) {
        guard let i = playlists.firstIndex(where: { $0.id == id }), !playlists[i].isInbox else { return }
        let def = DefaultCollections.def(playlists[i].slug)
        let n = name.trimmingCharacters(in: .whitespacesAndNewlines)
        // le nom de départ n'est pas figé : il continue de suivre la langue du téléphone
        playlists[i].customName = n.isEmpty || n == def?.fr || n == def?.en ? nil : n
        playlists[i].customEmoji = emoji.isEmpty || emoji == def?.emoji ? nil : emoji
        playlists[i].rules = rules
    }

    /// Les trouvailles ne sont pas supprimées : elles passent dans « En vrac ».
    public mutating func deletePlaylist(_ id: String) {
        guard let p = playlists.first(where: { $0.id == id }), !p.isInbox else { return }
        for i in saves.indices {
            if saves[i].category == id { saves[i].category = DefaultCollections.inboxID }
            saves[i].also.removeAll { $0 == id }
        }
        playlists.removeAll { $0.id == id }
        if !p.slug.isEmpty { deletedKeys.append(p.slug) }
    }

    // MARK: - tri automatique (comme SaveRepository.suggestPlaylist)

    /// La playlist proposée pour un texte ; `virtual` si elle reste à créer (voir `materialize`).
    public func suggest(_ text: String, place: String? = nil, sorter: Playlists) -> Playlists.Match? {
        let body = [text, place ?? ""].joined(separator: "\n")
        let base = playlists.isEmpty ? DefaultCollections.ordered([]).map { Playlist($0) } : playlists
        let open = base.filter { !$0.isInbox && $0.rules.autoAdd && !$0.rules.excludes(body) }
        // une condition « à inclure » remplie l'emporte sur les mots-clés
        for p in open {
            if let hit = p.rules.includeHit(body) { return Playlists.Match(id: p.id, reason: hit, key: p.slug) }
        }
        let real = open.map { Playlists.Candidate(id: $0.id, key: $0.slug, name: $0.name) }
        let have = Set(base.map(\.slug).filter { !$0.isEmpty }).union(deletedKeys)
        return sorter.suggest(text, among: real + Playlists.virtualCandidates(have), place: place)
    }

    /// Crée la playlist à la demande si c'est elle qui a gagné ; rend son identifiant.
    public mutating func materialize(_ id: String) -> String {
        if id.hasPrefix("v:") {
            let key = String(id.dropFirst(2))
            if let p = playlists.first(where: { $0.slug == key }) { return p.id }
            guard let def = DefaultCollections.def(key) else { return DefaultCollections.inboxID }
            insert(Playlist(def))
            return def.key
        }
        ensurePlaylist(id)
        return playlists.contains { $0.id == id } ? id : DefaultCollections.inboxID
    }

    /// Lieu d'après le texte, puis playlist d'après les mots. Ne touche pas à ce qui est déjà choisi.
    public mutating func file(_ save: Save, sorter: Playlists?, places: Gazetteer?) -> Save {
        var s = save
        let full = [s.title, s.caption == s.title ? "" : s.caption].filter { !$0.isEmpty }.joined(separator: " ")
        if s.place == nil { s.place = places?.find(full) }
        if s.category == DefaultCollections.inboxID, let sorter, let m = suggest(full, place: s.place?.name, sorter: sorter) {
            s.category = materialize(m.id)
        }
        return s
    }

    // MARK: - trouvailles

    public enum AddResult: Equatable { case added(UUID), duplicate(UUID), limit }

    @discardableResult
    public mutating func add(_ save: Save, pro: Bool, now: Date = Date()) -> AddResult {
        if let old = saves.first(where: { $0.url == save.url }) { return .duplicate(old.id) }
        if !pro && !save.isExample && realCount >= Self.freeLimit { return .limit }
        if playlists.isEmpty { ensurePlaylists(chosen: []) }
        var s = save
        s.category = materialize(s.category)
        saves.insert(s, at: 0)
        if !s.isExample { game.earn(.saved, now: now) }
        return .added(s.id)
    }

    /// Ajout en une fois d'un lot (exemples) : bien plus rapide qu'un par un.
    public mutating func addExamples(_ list: [Save]) {
        removeExamples()
        if playlists.isEmpty { ensurePlaylists(chosen: []) }
        for key in Set(list.map(\.category)) { _ = materialize(key) }
        saves.append(contentsOf: list)
        saves.sort { $0.createdAt > $1.createdAt }
    }

    /// Ranger aussi dans cette playlist (ou l'en retirer), sans la déplacer.
    public mutating func setAlso(_ id: UUID, _ playlist: String, _ inIt: Bool) {
        update(id) { s in
            guard s.category != playlist else { return }
            s.also.removeAll { $0 == playlist }
            if inIt { s.also.append(playlist) }
        }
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
            if !saves[i].isExample {
                game.earn(.done, now: now)
                // une adresse testée le week-end : le défi est réussi
                if !saves[i].placed.isEmpty { game.completeChallenge(now) }
            }
        } else {
            saves[i].doneAt = nil
        }
    }

    public mutating func delete(_ id: UUID) { saves.removeAll { $0.id == id } }
    public mutating func removeExamples() { saves.removeAll { $0.isExample } }
}
