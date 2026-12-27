import Foundation

/// Une ligne du fichier de synchro (mêmes champs que docs/supabase/schema.sql). Dates en millisecondes.
public protocol SyncRow: Codable, Sendable, Equatable {
    static var table: String { get }
    var userID: String? { get set }
    var uid: String { get }
    var updatedAt: Int64 { get set }
    var syncedAt: Int64 { get set }
    var deletedAt: Int64? { get set }
}

extension SyncRow {
    /// La ligne sans ses dates d'écriture : ce qui compte pour savoir si quelque chose a changé.
    var content: Self {
        var r = self
        r.updatedAt = 0; r.syncedAt = 0; r.userID = nil
        return r
    }
}

public struct RemoteCollection: SyncRow {
    public static let table = "collections"
    public var userID: String?
    public var uid: String
    public var name: String
    public var emoji: String
    public var slug: String
    public var position: Int
    public var rules: String
    public var createdAt: Int64
    public var updatedAt: Int64
    public var syncedAt: Int64
    public var deletedAt: Int64?

    enum CodingKeys: String, CodingKey {
        case uid, name, emoji, slug, position, rules
        case userID = "user_id", createdAt = "created_at", updatedAt = "updated_at", syncedAt = "synced_at", deletedAt = "deleted_at"
    }

    public init(uid: String, name: String, emoji: String, slug: String = "", position: Int = 0, rules: String = "",
                createdAt: Int64 = 0, updatedAt: Int64 = 0, syncedAt: Int64 = 0, deletedAt: Int64? = nil) {
        self.uid = uid; self.name = name; self.emoji = emoji; self.slug = slug; self.position = position; self.rules = rules
        self.createdAt = createdAt; self.updatedAt = updatedAt; self.syncedAt = syncedAt; self.deletedAt = deletedAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        uid = try c.decode(String.self, forKey: .uid)
        userID = try c.decodeIfPresent(String.self, forKey: .userID)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        emoji = try c.decodeIfPresent(String.self, forKey: .emoji) ?? "📁"
        slug = try c.decodeIfPresent(String.self, forKey: .slug) ?? ""
        position = try c.decodeIfPresent(Int.self, forKey: .position) ?? 0
        rules = try c.decodeIfPresent(String.self, forKey: .rules) ?? ""
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        syncedAt = try c.decodeIfPresent(Int64.self, forKey: .syncedAt) ?? 0
        deletedAt = try c.decodeIfPresent(Int64.self, forKey: .deletedAt)
    }

    /// Toutes les lignes ont les mêmes champs, les vides compris.
    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(userID, forKey: .userID)
        try c.encode(uid, forKey: .uid); try c.encode(name, forKey: .name); try c.encode(emoji, forKey: .emoji)
        try c.encode(slug, forKey: .slug); try c.encode(position, forKey: .position); try c.encode(rules, forKey: .rules)
        try c.encode(createdAt, forKey: .createdAt); try c.encode(updatedAt, forKey: .updatedAt)
        try c.encode(syncedAt, forKey: .syncedAt); try c.encode(deletedAt, forKey: .deletedAt)
    }
}

/// Du JSON gardé tel quel : les lieux multiples d'Android traversent l'iPhone sans être abîmés.
public enum JSONValue: Codable, Sendable, Equatable {
    case null, bool(Bool), int(Int64), double(Double), string(String), array([JSONValue]), object([String: JSONValue])

    public init(from decoder: Decoder) throws {
        let c = try decoder.singleValueContainer()
        if c.decodeNil() { self = .null }
        else if let v = try? c.decode(Bool.self) { self = .bool(v) }
        else if let v = try? c.decode(Int64.self) { self = .int(v) }
        else if let v = try? c.decode(Double.self) { self = .double(v) }
        else if let v = try? c.decode(String.self) { self = .string(v) }
        else if let v = try? c.decode([JSONValue].self) { self = .array(v) }
        else { self = .object(try c.decode([String: JSONValue].self)) }
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.singleValueContainer()
        switch self {
        case .null: try c.encodeNil()
        case .bool(let v): try c.encode(v)
        case .int(let v): try c.encode(v)
        case .double(let v): try c.encode(v)
        case .string(let v): try c.encode(v)
        case .array(let v): try c.encode(v)
        case .object(let v): try c.encode(v)
        }
    }
}

public struct RemoteSave: SyncRow {
    public static let table = "saves"
    public var userID: String?
    public var uid: String
    public var url: String
    public var platform: String
    public var title: String
    public var caption: String
    public var author: String
    public var thumbnailURL: String?
    public var note: String
    public var collectionUID: String?
    public var placeName: String
    public var placeAddress: String
    public var lat: Double?
    public var lon: Double?
    public var metaStatus: String
    public var favorite: Bool
    public var done: Bool
    public var places: JSONValue
    public var music = ""
    public var transcript = ""
    /// Les playlists en plus : leurs identifiants, séparés par des virgules.
    public var also = ""
    public var createdAt: Int64
    public var updatedAt: Int64
    public var syncedAt: Int64
    public var deletedAt: Int64?

    enum CodingKeys: String, CodingKey {
        case uid, url, platform, title, caption, author, note, lat, lon, favorite, done, places, music, transcript, also
        case userID = "user_id", thumbnailURL = "thumbnail_url", collectionUID = "collection_uid", placeName = "place_name"
        case placeAddress = "place_address", metaStatus = "meta_status", createdAt = "created_at", updatedAt = "updated_at"
        case syncedAt = "synced_at", deletedAt = "deleted_at"
    }

    public init(uid: String, url: String, platform: String = "Web", title: String = "", caption: String = "", author: String = "",
                thumbnailURL: String? = nil, note: String = "", collectionUID: String? = nil, placeName: String = "",
                placeAddress: String = "", lat: Double? = nil, lon: Double? = nil, metaStatus: String = "DONE",
                favorite: Bool = false, done: Bool = false, places: JSONValue = .array([]), createdAt: Int64 = 0,
                updatedAt: Int64 = 0, syncedAt: Int64 = 0, deletedAt: Int64? = nil) {
        self.uid = uid; self.url = url; self.platform = platform; self.title = title; self.caption = caption; self.author = author
        self.thumbnailURL = thumbnailURL; self.note = note; self.collectionUID = collectionUID; self.placeName = placeName
        self.placeAddress = placeAddress; self.lat = lat; self.lon = lon; self.metaStatus = metaStatus; self.favorite = favorite
        self.done = done; self.places = places; self.createdAt = createdAt; self.updatedAt = updatedAt; self.syncedAt = syncedAt
        self.deletedAt = deletedAt
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        uid = try c.decode(String.self, forKey: .uid)
        url = try c.decode(String.self, forKey: .url)
        userID = try c.decodeIfPresent(String.self, forKey: .userID)
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? "Web"
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        caption = try c.decodeIfPresent(String.self, forKey: .caption) ?? ""
        author = try c.decodeIfPresent(String.self, forKey: .author) ?? ""
        thumbnailURL = try c.decodeIfPresent(String.self, forKey: .thumbnailURL)
        note = try c.decodeIfPresent(String.self, forKey: .note) ?? ""
        collectionUID = try c.decodeIfPresent(String.self, forKey: .collectionUID)
        placeName = try c.decodeIfPresent(String.self, forKey: .placeName) ?? ""
        placeAddress = try c.decodeIfPresent(String.self, forKey: .placeAddress) ?? ""
        lat = try c.decodeIfPresent(Double.self, forKey: .lat)
        lon = try c.decodeIfPresent(Double.self, forKey: .lon)
        metaStatus = try c.decodeIfPresent(String.self, forKey: .metaStatus) ?? "DONE"
        favorite = try c.decodeIfPresent(Bool.self, forKey: .favorite) ?? false
        done = try c.decodeIfPresent(Bool.self, forKey: .done) ?? false
        places = try c.decodeIfPresent(JSONValue.self, forKey: .places) ?? .array([])
        music = try c.decodeIfPresent(String.self, forKey: .music) ?? ""
        transcript = try c.decodeIfPresent(String.self, forKey: .transcript) ?? ""
        also = try c.decodeIfPresent(String.self, forKey: .also) ?? ""
        createdAt = try c.decodeIfPresent(Int64.self, forKey: .createdAt) ?? 0
        updatedAt = try c.decodeIfPresent(Int64.self, forKey: .updatedAt) ?? 0
        syncedAt = try c.decodeIfPresent(Int64.self, forKey: .syncedAt) ?? 0
        deletedAt = try c.decodeIfPresent(Int64.self, forKey: .deletedAt)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encodeIfPresent(userID, forKey: .userID)
        try c.encode(uid, forKey: .uid); try c.encode(url, forKey: .url); try c.encode(platform, forKey: .platform)
        try c.encode(title, forKey: .title); try c.encode(caption, forKey: .caption); try c.encode(author, forKey: .author)
        try c.encode(thumbnailURL, forKey: .thumbnailURL); try c.encode(note, forKey: .note)
        try c.encode(collectionUID, forKey: .collectionUID); try c.encode(placeName, forKey: .placeName)
        try c.encode(placeAddress, forKey: .placeAddress); try c.encode(lat, forKey: .lat); try c.encode(lon, forKey: .lon)
        try c.encode(metaStatus, forKey: .metaStatus); try c.encode(favorite, forKey: .favorite); try c.encode(done, forKey: .done)
        try c.encode(places, forKey: .places); try c.encode(createdAt, forKey: .createdAt)
        try c.encode(music, forKey: .music); try c.encode(transcript, forKey: .transcript); try c.encode(also, forKey: .also)
        try c.encode(updatedAt, forKey: .updatedAt); try c.encode(syncedAt, forKey: .syncedAt)
        try c.encode(deletedAt, forKey: .deletedAt)
    }
}

/// Ce que le téléphone se rappelle entre deux synchros.
public struct SyncState: Codable, Sendable, Equatable {
    public struct Known<Row: SyncRow>: Codable, Sendable, Equatable {
        /// Identifiant local (playlist, ou trouvaille).
        public var local: String
        /// La ligne telle que le serveur l'a.
        public var row: Row
        /// Ce que le téléphone en a fait : toute différence plus tard est une modification faite ici.
        public var seen: Row
    }

    public var userID = ""
    public var cursor: Int64 = 0
    public var collections: [String: Known<RemoteCollection>] = [:]
    public var saves: [String: Known<RemoteSave>] = [:]

    public init(userID: String = "") { self.userID = userID }
}

public enum CloudSync {
    public struct Outbox: Sendable, Equatable {
        public var collections: [RemoteCollection] = []
        public var saves: [RemoteSave] = []
        public var isEmpty: Bool { collections.isEmpty && saves.isEmpty }
    }

    public struct Result: Sendable {
        public var library: Library
        public var state: SyncState
        public var outbox: Outbox
        /// Trouvailles reçues sans titre ni image (venant de l'ordinateur) : à compléter.
        public var toEnrich: [UUID]
    }

    static let seed: Int64 = 1
    static let inboxPosition = 1000

    public static func milliseconds(_ d: Date) -> Int64 { Int64((d.timeIntervalSince1970 * 1000).rounded()) }
    static func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }

    /// Ce qui vient du serveur est fusionné, puis ce qui a changé ici est listé pour l'envoi.
    public static func merge(_ library: Library, _ state: SyncState, collections: [RemoteCollection], saves: [RemoteSave],
                             now: Date = Date()) -> Result {
        var lib = library
        var st = state
        let stamp = milliseconds(now)
        if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }

        for r in collections.sorted(by: { $0.updatedAt < $1.updatedAt }) { apply(r, &lib, &st) }
        var enrich: [UUID] = []
        var duplicates: [RemoteSave] = []
        for r in saves.sorted(by: { $0.updatedAt < $1.updatedAt }) { apply(r, &lib, &st, &enrich, &duplicates) }
        st.cursor = max(st.cursor, collections.map(\.syncedAt).max() ?? 0, saves.map(\.syncedAt).max() ?? 0)

        var out = Outbox()

        // playlists modifiées ou nouvelles ici
        for (index, p) in lib.playlists.enumerated() {
            let uid = known(st.collections, p.id) ?? defaultUID(p)
            let base = st.collections[uid]
            var row = remote(p, base: base?.row, index: index, now: stamp)
            if let base {
                guard row.content != base.seen.content else { continue }
                row.updatedAt = max(stamp, base.row.updatedAt + 1)
            } else {
                row.updatedAt = isPristine(p) ? seed : stamp
            }
            out.collections.append(row)
        }
        // playlists supprimées ici
        for (uid, k) in st.collections.sorted(by: { $0.key < $1.key }) where !lib.playlists.contains(where: { $0.id == k.local }) {
            var row = k.row
            row.deletedAt = stamp; row.updatedAt = max(stamp, k.row.updatedAt + 1)
            out.collections.append(row)
            st.collections[uid] = nil
        }

        // trouvailles modifiées ou nouvelles ici (les exemples restent sur le téléphone)
        let uidByLocal = Dictionary(st.saves.map { ($0.value.local, $0.key) }, uniquingKeysWith: { a, _ in a })
        var present = Set<String>()
        for s in lib.saves where !s.isExample {
            let local = s.id.uuidString
            present.insert(local)
            let uid = uidByLocal[local] ?? local.lowercased()
            let base = st.saves[uid]
            var row = remote(s, uid: uid, base: base?.row, state: st, lib: lib)
            if let base {
                guard row.content != base.seen.content else { continue }
                row.updatedAt = max(stamp, base.row.updatedAt + 1)
            } else {
                row.updatedAt = stamp
            }
            out.saves.append(row)
        }
        for (uid, k) in st.saves.sorted(by: { $0.key < $1.key }) where !present.contains(k.local) {
            var row = k.row
            row.deletedAt = stamp; row.updatedAt = max(stamp, k.row.updatedAt + 1)
            out.saves.append(row)
            st.saves[uid] = nil
        }
        // le même lien gardé deux fois : la copie arrivée en second est retirée du serveur
        for d in duplicates {
            var row = d
            row.deletedAt = stamp; row.updatedAt = max(stamp, d.updatedAt + 1)
            out.saves.append(row)
        }
        return Result(library: lib, state: st, outbox: out, toEnrich: enrich)
    }

    /// À appeler une fois l'envoi réussi.
    public static func acknowledge(_ state: SyncState, _ outbox: Outbox) -> SyncState {
        var st = state
        for row in outbox.collections where row.deletedAt == nil {
            st.collections[row.uid] = .init(local: st.collections[row.uid]?.local ?? localID(row.uid), row: row, seen: row)
        }
        for row in outbox.saves where row.deletedAt == nil {
            st.saves[row.uid] = .init(local: st.saves[row.uid]?.local ?? UUID(uuidString: row.uid)?.uuidString ?? row.uid, row: row, seen: row)
        }
        return st
    }

    // MARK: - playlists

    static func defaultUID(_ p: Playlist) -> String {
        if p.isInbox { return "default-inbox" }
        return p.slug.isEmpty ? p.id : "default-" + p.slug
    }

    /// « default-cuisine » est la playlist « cuisine » ; une playlist créée à la main garde son identifiant.
    static func localID(_ uid: String) -> String {
        if uid == "default-inbox" { return DefaultCollections.inboxID }
        return uid.hasPrefix("default-") ? String(uid.dropFirst(8)) : uid
    }

    private static func known(_ map: [String: SyncState.Known<RemoteCollection>], _ local: String) -> String? {
        map.first { $0.value.local == local }?.key
    }

    private static func isPristine(_ p: Playlist) -> Bool {
        (p.isInbox || !p.slug.isEmpty) && p.customName == nil && p.customEmoji == nil && p.rules.isDefault
    }

    private static func remote(_ p: Playlist, base: RemoteCollection?, index: Int, now: Int64) -> RemoteCollection {
        let def = DefaultCollections.def(p.slug)
        var name = p.name
        // un nom de départ suit la langue de chaque appareil : changer de langue n'est pas une modification
        if p.customName == nil, let base, let def, base.name == def.fr || base.name == def.en { name = base.name }
        if p.isInbox, let base { name = base.name }
        var rules = encodeRules(p.rules)
        if let base, decodeRules(base.rules) == p.rules { rules = base.rules }
        return RemoteCollection(uid: base?.uid ?? defaultUID(p), name: name, emoji: p.isInbox ? base?.emoji ?? p.emoji : p.emoji,
                                slug: p.isInbox ? base?.slug ?? "" : p.slug,
                                position: base?.position ?? (p.isInbox ? inboxPosition : index), rules: rules,
                                createdAt: base?.createdAt ?? now)
    }

    private static func apply(_ r: RemoteCollection, _ lib: inout Library, _ st: inout SyncState) {
        let base = st.collections[r.uid]
        let id = base?.local ?? localID(r.uid)
        let local = lib.playlists.first { $0.id == id }
        // supprimée des deux côtés : plus rien à faire
        if r.deletedAt != nil, local == nil { st.collections[r.uid] = nil; return }
        let changedHere: Bool
        if let base {
            changedHere = local.map { remote($0, base: base.row, index: 0, now: 0).content != base.seen.content } ?? true
        } else if let local {
            changedHere = !isPristine(local)
        } else {
            // supprimée ici avant la première synchro
            changedHere = lib.deletedKeys.contains(id)
        }
        if changedHere {
            // la version d'ici gagne ; on repart de celle du serveur pour l'envoi
            let seen = base?.seen ?? RemoteCollection(uid: r.uid, name: "", emoji: "")
            st.collections[r.uid] = .init(local: id, row: r, seen: seen)
            return
        }
        if r.deletedAt != nil {
            if let local, !local.isInbox { lib.deletePlaylist(local.id) }
            st.collections[r.uid] = nil
            return
        }
        var p = local ?? (r.uid == "default-inbox" ? .inbox : Playlist(id: id, slug: r.slug))
        if !p.isInbox {
            let def = DefaultCollections.def(p.slug)
            p.customName = r.name.isEmpty || r.name == def?.fr || r.name == def?.en ? nil : r.name
            p.customEmoji = r.emoji.isEmpty || r.emoji == def?.emoji ? nil : r.emoji
            p.rules = decodeRules(r.rules)
        }
        lib.upsertSynced(p)
        st.collections[r.uid] = .init(local: p.id, row: r, seen: remote(p, base: r, index: 0, now: 0))
    }

    /// Le format d'Android : {"auto":true,"desc":"…","in":[…],"out":[…]}, vide = réglages par défaut.
    static func encodeRules(_ r: PlaylistRules) -> String {
        if r.isDefault { return "" }
        let o: [String: Any] = ["auto": r.autoAdd, "desc": r.description, "in": r.include, "out": r.exclude]
        guard let d = try? JSONSerialization.data(withJSONObject: o, options: [.sortedKeys]) else { return "" }
        return String(decoding: d, as: UTF8.self)
    }

    static func decodeRules(_ raw: String) -> PlaylistRules {
        guard !raw.isEmpty, let o = (try? JSONSerialization.jsonObject(with: Data(raw.utf8))) as? [String: Any] else { return PlaylistRules() }
        return PlaylistRules(autoAdd: o["auto"] as? Bool ?? true, description: o["desc"] as? String ?? "",
                             include: o["in"] as? [String] ?? [], exclude: o["out"] as? [String] ?? [])
    }

    // MARK: - trouvailles

    private static func uids(_ list: String?) -> [String] { (list ?? "").split(separator: ",").map(String.init) }

    // MARK: - les lieux, au format d'Android (RemotePlace)

    private static func number(_ v: Double?) -> JSONValue {
        guard let v else { return .null }
        // comme relu après écriture : 41.0 redevient 41
        return v == v.rounded() ? .int(Int64(v)) : .double(v)
    }

    private static func spots(from places: JSONValue) -> [Spot] {
        guard case .array(let list) = places else { return [] }
        return list.compactMap { entry in
            guard case .object(let o) = entry else { return nil }
            func text(_ k: String) -> String { if case .string(let v)? = o[k] { v } else { "" } }
            func real(_ k: String) -> Double? {
                switch o[k] { case .double(let v)?: v; case .int(let v)?: Double(v); default: nil }
            }
            if text("name").isEmpty { return nil }
            return Spot(id: text("uid").isEmpty ? UUID().uuidString.lowercased() : text("uid"), name: text("name"), address: text("address"),
                        lat: real("lat"), lon: real("lon"), emoji: text("emoji").isEmpty ? "📍" : text("emoji"),
                        isArea: text("kind") == "AREA", near: text("context"))
        }
    }

    private static func json(of spots: [Spot], over base: JSONValue?) -> JSONValue {
        var old: [String: [String: JSONValue]] = [:]
        if case .array(let list)? = base {
            for case .object(let o) in list { if case .string(let uid)? = o["uid"] { old[uid] = o } }
        }
        return .array(spots.enumerated().map { i, s in
            // inchangé ici : on renvoie la ligne telle quelle
            if let o = old[s.id], let before = self.spots(from: .array([.object(o)])).first,
               (before.name, before.address, before.lat, before.lon, before.emoji) == (s.name, s.address, s.lat, s.lon, s.emoji) { return .object(o) }
            var o = old[s.id] ?? ["category": .string("OTHER"), "kind": .string(s.isArea ? "AREA" : "VENUE"), "context": .string(s.near), "source": .string("LIST"),
                                  "confidence": .int(1), "position": .int(Int64(i))]
            o["uid"] = .string(s.id); o["name"] = .string(s.name); o["address"] = .string(s.address)
            o["lat"] = number(s.lat); o["lon"] = number(s.lon); o["emoji"] = .string(s.emoji)
            if old[s.id] == nil { o["enrich_status"] = .string(s.lat == nil ? "PENDING" : "DONE") }
            return .object(o)
        })
    }

    private static func remote(_ s: Save, uid: String, base: RemoteSave?, state: SyncState, lib: Library) -> RemoteSave {
        let category = lib.playlist(s.category)
        var collection = known(state.collections, category.id) ?? defaultUID(category)
        // reçue dans une playlist pas encore arrivée ici : on ne la déplace pas
        if category.isInbox, let b = base?.collectionUID, state.collections[b] == nil, localID(b) != DefaultCollections.inboxID { collection = b }
        var row = RemoteSave(uid: uid, url: s.url, platform: s.platform.label, title: s.title, caption: s.caption, author: s.author,
                             note: s.note, collectionUID: collection, favorite: s.favorite, done: s.doneAt != nil,
                             createdAt: base?.createdAt ?? milliseconds(s.createdAt))
        if let base, base.platform.caseInsensitiveCompare(row.platform) == .orderedSame { row.platform = base.platform }
        // une photo embarquée (« photo:… ») n'a de sens que sur ce téléphone
        row.thumbnailURL = (s.thumbnail?.hasPrefix("http") == true ? s.thumbnail : nil) ?? base?.thumbnailURL
        if let place = s.place {
            row.placeName = place.name; row.lat = place.lat; row.lon = place.lon
            if let base, base.placeName == place.name { row.placeAddress = base.placeAddress; row.places = base.places }
        } else if let base, base.lat == nil || base.lon == nil {
            row.placeName = base.placeName; row.placeAddress = base.placeAddress; row.places = base.places
        }
        if !s.spots.isEmpty { row.places = json(of: s.spots, over: base?.places) }
        row.music = s.music.isEmpty ? base?.music ?? "" : s.music
        row.transcript = s.transcript.isEmpty ? base?.transcript ?? "" : s.transcript
        // les playlists « en plus », et celles pas encore arrivées ici (on ne les perd pas)
        let unknown = uids(base?.also).filter { state.collections[$0] == nil && !lib.playlists.map(\.id).contains(localID($0)) }
        let mine = s.also.map { id in known(state.collections, id) ?? defaultUID(lib.playlist(id)) }
        row.also = (unknown + mine).joined(separator: ",")
        row.metaStatus = base?.metaStatus == "DONE" || !s.title.isEmpty || row.thumbnailURL != nil ? "DONE" : "PENDING"
        return row
    }

    private static func save(from r: RemoteSave, id: UUID, over old: Save?, _ lib: inout Library, _ st: SyncState) -> Save {
        var category = DefaultCollections.inboxID
        if let c = r.collectionUID {
            let local = st.collections[c]?.local ?? localID(c)
            if lib.playlists.contains(where: { $0.id == local }) { category = local }
            else if DefaultCollections.def(local) != nil, !lib.deletedKeys.contains(local) { category = lib.materialize(local) }
        }
        var s = old ?? Save(id: id, url: r.url, platform: .web)
        s.url = r.url
        s.platform = Platform(rawValue: r.platform.lowercased()) ?? Links.platform(r.url)
        s.title = r.title; s.caption = r.caption; s.author = r.author; s.note = r.note
        s.thumbnail = r.thumbnailURL ?? s.thumbnail
        s.category = category
        if let lat = r.lat, let lon = r.lon, !r.placeName.isEmpty { s.place = Place(name: r.placeName, lat: lat, lon: lon) }
        else { s.place = nil }
        s.spots = spots(from: r.places)
        if !r.music.isEmpty { s.music = r.music }
        if !r.transcript.isEmpty { s.transcript = r.transcript }
        s.also = uids(r.also).compactMap { uid in
            let local = st.collections[uid]?.local ?? localID(uid)
            if local == category { return nil }
            if lib.playlists.contains(where: { $0.id == local }) { return local }
            return DefaultCollections.def(local) != nil && !lib.deletedKeys.contains(local) ? lib.materialize(local) : nil
        }
        if r.createdAt > 0 { s.createdAt = date(r.createdAt) }
        s.favorite = r.favorite
        if !r.done { s.doneAt = nil } else if s.doneAt == nil { s.doneAt = date(r.updatedAt) }
        return s
    }

    private static func apply(_ r: RemoteSave, _ lib: inout Library, _ st: inout SyncState, _ enrich: inout [UUID], _ duplicates: inout [RemoteSave]) {
        let base = st.saves[r.uid]
        var id = base?.local ?? UUID(uuidString: r.uid)?.uuidString ?? UUID().uuidString
        var old = lib.saves.first { $0.id.uuidString == id }
        if r.deletedAt != nil, old == nil { st.saves[r.uid] = nil; return }

        if let base {
            let changedHere = old.map { remote($0, uid: r.uid, base: base.row, state: st, lib: lib).content != base.seen.content } ?? true
            if changedHere {
                // supprimée ou modifiée ici : la version d'ici gagne
                st.saves[r.uid] = .init(local: id, row: r, seen: base.seen)
                return
            }
        }
        if r.deletedAt != nil {
            if let old, base != nil { lib.delete(old.id) }
            st.saves[r.uid] = nil
            return
        }

        var mergedHere: Save?
        if base == nil, old == nil, let same = lib.saves.first(where: { !$0.isExample && Links.normalize($0.url) == Links.normalize(r.url) }) {
            if st.saves.values.contains(where: { $0.local == same.id.uuidString }) {
                duplicates.append(r)
                return
            }
            // le même lien gardé ici avant la connexion : une seule trouvaille, qui réunit les deux
            id = same.id.uuidString
            old = same
            mergedHere = same
        }
        guard let uuid = UUID(uuidString: id) else { return }
        var s = save(from: r, id: uuid, over: old, &lib, st)
        if let mine = mergedHere {
            if s.note.isEmpty { s.note = mine.note }
            s.favorite = s.favorite || mine.favorite
            s.doneAt = s.doneAt ?? mine.doneAt
            if s.place == nil { s.place = mine.place }
            if s.spots.isEmpty { s.spots = mine.spots }
            if s.music.isEmpty { s.music = mine.music }
            if s.transcript.isEmpty { s.transcript = mine.transcript }
            if s.also.isEmpty { s.also = mine.also }
            if s.title.isEmpty { s.title = mine.title; s.caption = mine.caption; s.author = mine.author }
        }
        if let i = lib.saves.firstIndex(where: { $0.id == uuid }) { lib.saves[i] = s }
        else {
            lib.saves.insert(s, at: lib.saves.firstIndex { $0.createdAt < s.createdAt } ?? lib.saves.endIndex)
            if r.metaStatus == "PENDING" || (s.title.isEmpty && s.thumbnail == nil) { enrich.append(s.id) }
        }
        // après une réunion, la différence avec le serveur doit repartir
        var seen = remote(s, uid: r.uid, base: r, state: st, lib: lib)
        if mergedHere != nil, seen.content != r.content { seen = r }
        st.saves[r.uid] = .init(local: id, row: r, seen: seen)
    }
}
