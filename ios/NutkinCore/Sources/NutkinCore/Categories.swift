import Foundation

/// Une niche de Nutkin. La clé est celle des fichiers de mots (tools/keywords), partagée avec Android.
/// `verb` dit ce que « fait » veut dire ici : cuisiné, visité, regardé, acheté… C'est ce qui rend l'app
/// utile au-delà du voyage.
public struct Niche: Identifiable, Hashable, Sendable {
    public let id: String
    public let emoji: String
    public let symbol: String
    public let hex: UInt32
    let fr: String
    let en: String
    let doneFr: String
    let doneEn: String

    public var name: String { tr(fr, en) }
    public var doneLabel: String { tr(doneFr, doneEn) }
}

public enum Categories {
    private static func c(_ id: String, _ emoji: String, _ symbol: String, _ hex: UInt32, _ fr: String, _ en: String, _ doneFr: String, _ doneEn: String) -> Niche {
        Niche(id: id, emoji: emoji, symbol: symbol, hex: hex, fr: fr, en: en, doneFr: doneFr, doneEn: doneEn)
    }

    public static let all: [Niche] = [
        c("cuisine", "🍝", "fork.knife", 0xE8590C, "À cuisiner", "To cook", "Cuisiné", "Cooked"),
        c("escapades", "🧳", "airplane", 0x0A84FF, "Escapades", "Getaways", "Visité", "Visited"),
        c("tables", "🍷", "wineglass", 0xC2255C, "Bonnes tables", "Good eats", "Testé", "Tried"),
        c("mouvement", "🏃", "figure.run", 0x2F9E44, "Sport", "Fitness", "Séance faite", "Done"),
        c("style", "👗", "tshirt", 0xAE3EC9, "Style", "Style", "Porté", "Worn"),
        c("inspirations", "💡", "lightbulb", 0xF59F00, "Déco & idées", "Home & ideas", "Réalisé", "Made"),
        c("cinema", "🎞️", "film", 0x5F3DC4, "Films & séries", "Movies & shows", "Vu", "Watched"),
        c("culture", "📚", "book", 0x7048E8, "Livres & culture", "Books & culture", "Lu / vu", "Seen"),
        c("shopping", "🛍️", "bag", 0xD6336C, "Envies d'achat", "Wishlist", "Acheté", "Bought"),
        c("apprendre", "🧠", "graduationcap", 0x1C7ED6, "À apprendre", "To learn", "Appris", "Learned"),
        c("musique", "🎵", "music.note", 0x12B886, "Musique", "Music", "Écouté", "Played"),
        c("gaming", "🎮", "gamecontroller", 0x4263EB, "Gaming", "Gaming", "Joué", "Played"),
        c("tech", "💻", "laptopcomputer", 0x495057, "Tech", "Tech", "Essayé", "Tried"),
        c("art", "🎨", "paintpalette", 0xE64980, "Art & créa", "Art & crafts", "Créé", "Made"),
        c("animaux", "🐶", "pawprint", 0x8B5E34, "Animaux", "Pets", "Fait", "Done"),
        c("auto", "🚗", "car", 0xC92A2A, "Auto-moto", "Cars & bikes", "Fait", "Done"),
        c("nature", "🌿", "leaf", 0x37B24D, "Jardin & nature", "Garden & nature", "Planté", "Planted"),
        c("famille", "👶", "figure.2.and.child.holdinghands", 0xF76707, "Famille", "Family", "Fait", "Done"),
        c("sante", "🩺", "heart.text.square", 0xF03E3E, "Santé", "Health", "Fait", "Done"),
        c("argent", "💰", "eurosign.circle", 0x2B8A3E, "Argent", "Money", "Fait", "Done"),
        c("evenements", "🎉", "party.popper", 0xE8590C, "Fêtes", "Parties", "Fêté", "Done"),
        c("danse", "💃", "figure.dance", 0xE03131, "Danse", "Dance", "Dansé", "Danced"),
        c("humour", "😂", "face.smiling", 0xF08C00, "Pour rire", "For laughs", "Revu", "Rewatched"),
        c("actu", "📰", "newspaper", 0x343A40, "Actu & histoire", "News & history", "Lu", "Read"),
        c("spiritualite", "✨", "sparkles", 0x6741D9, "Spiritualité", "Spirituality", "Fait", "Done"),
    ]

    public static let inbox = c("inbox", "📥", "tray", 0x868E96, "En vrac", "Unsorted", "Fait", "Done")

    /// Proposées en premier à l'accueil.
    public static let featured = ["cuisine", "escapades", "tables", "mouvement", "style", "inspirations", "cinema", "shopping", "culture", "apprendre", "musique", "gaming"]

    public static func by(_ id: String) -> Niche { all.first { $0.id == id } ?? inbox }
}
