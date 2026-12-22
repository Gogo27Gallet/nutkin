import Foundation

/// Une playlist, comme sur Android : de départ (nom et emoji suivent la langue), à la demande, ou créée à la main.
public struct Playlist: Codable, Identifiable, Hashable, Sendable {
    public var id: String
    /// Clé de DefaultCollections ; vide pour une playlist créée à la main.
    public var slug: String
    public var customName: String?
    public var customEmoji: String?
    public var rules: PlaylistRules

    public init(id: String = UUID().uuidString, slug: String = "", customName: String? = nil, customEmoji: String? = nil, rules: PlaylistRules = PlaylistRules()) {
        self.id = id; self.slug = slug; self.customName = customName; self.customEmoji = customEmoji; self.rules = rules
    }

    public init(_ def: DefaultCollections.Def) { self.init(id: def.key, slug: def.key) }

    public static var inbox: Playlist { Playlist(id: DefaultCollections.inboxID, slug: "vrac") }

    public var isInbox: Bool { id == DefaultCollections.inboxID }

    public var name: String {
        customName ?? DefaultCollections.def(slug)?.name ?? (isInbox ? tr("En vrac", "Unsorted") : tr("Playlist", "Playlist"))
    }

    public var emoji: String { customEmoji ?? DefaultCollections.def(slug)?.emoji ?? (isInbox ? "📥" : "📁") }

    private static let colors: [String: UInt32] = [
        "cuisine": 0xE8590C, "escapades": 0x0A84FF, "tables": 0xC2255C, "mouvement": 0x2F9E44, "style": 0xAE3EC9,
        "inspirations": 0xF59F00, "cinema": 0x5F3DC4, "culture": 0x7048E8, "shopping": 0xD6336C, "apprendre": 0x1C7ED6,
        "musique": 0x12B886, "gaming": 0x4263EB, "tech": 0x495057, "art": 0xE64980, "animaux": 0x8B5E34, "auto": 0xC92A2A,
        "nature": 0x37B24D, "famille": 0xF76707, "sante": 0xF03E3E, "argent": 0x2B8A3E, "evenements": 0xE8590C,
        "danse": 0xE03131, "humour": 0xF08C00, "actu": 0x343A40, "spiritualite": 0x6741D9, "vrac": 0x868E96,
    ]

    public var hex: UInt32 {
        if let c = Self.colors[slug] { return c }
        let palette: [UInt32] = [0xE8590C, 0x0A84FF, 0x2F9E44, 0xAE3EC9, 0xF59F00, 0xC2255C, 0x1C7ED6, 0x12B886]
        return palette[id.unicodeScalars.reduce(0) { $0 + Int($1.value) } % palette.count]
    }

    /// Ce que « fait » veut dire ici : cuisiné, visité, regardé…
    public var doneLabel: String {
        switch slug {
        case "cuisine": return tr("Cuisiné", "Cooked")
        case "escapades": return tr("Visité", "Visited")
        case "tables": return tr("Testé", "Tried")
        case "mouvement": return tr("Séance faite", "Done")
        case "style": return tr("Porté", "Worn")
        case "cinema": return tr("Vu", "Watched")
        case "culture": return tr("Lu / vu", "Seen")
        case "shopping": return tr("Acheté", "Bought")
        case "apprendre": return tr("Appris", "Learned")
        case "musique": return tr("Écouté", "Played")
        default: return tr("Fait", "Done")
        }
    }
}
