import Foundation

/// Les playlists d'Android (DefaultCollections.kt) : mêmes clés, mêmes noms, mêmes emojis, mêmes aides.
public enum DefaultCollections {
    public struct Def: Sendable, Hashable {
        public let key: String
        public let emoji: String
        public let fr: String
        public let en: String
        let goalFr: String
        let goalEn: String
        let hintFr: String
        let hintEn: String
        /// Pour une playlist à la demande : celle de départ qui reçoit ses vidéos tant qu'elle n'existe pas.
        public let parent: String
        public var name: String { tr(fr, en) }
        public var goal: String { tr(goalFr, goalEn) }
        public var hint: String { tr(hintFr, hintEn) }
    }

    private static func d(_ key: String, _ fr: String, _ en: String, _ emoji: String, _ goalFr: String = "", _ goalEn: String = "",
                          _ hintFr: String = "", _ hintEn: String = "", parent: String = "") -> Def {
        Def(key: key, emoji: emoji, fr: fr, en: en, goalFr: goalFr, goalEn: goalEn, hintFr: hintFr, hintEn: hintEn, parent: parent)
    }

    public static let goals: [Def] = [
        d("cuisine", "À cuisiner", "To cook", "🍝", "Des recettes", "Recipes", "Plats, desserts, batch cooking", "Mains, desserts, meal prep"),
        d("escapades", "Escapades", "Getaways", "🧳", "Des idées de voyage", "Travel ideas", "Villes, spots, itinéraires", "Cities, spots, itineraries"),
        d("tables", "Bonnes tables", "Good eats", "🍷", "Restos, bars, cafés", "Restaurants, bars, cafés", "Les adresses à tester", "Places to try"),
        d("mouvement", "En mouvement", "On the move", "🏃", "Sport et bien-être", "Fitness & wellness", "Séances, routines, conseils", "Workouts, routines, tips"),
        d("inspirations", "Inspirations", "Inspiration", "💡", "Idées, déco, DIY", "Ideas, decor, DIY", "Pour la maison et au-delà", "For the home and beyond"),
        d("style", "Style", "Style", "👗", "Mode et beauté", "Fashion & beauty", "Looks, soins, tendances", "Looks, skincare, trends"),
    ]

    public static let extras: [Def] = [
        d("culture", "À voir et à écouter", "To watch & listen", "🎬", "", "", "Livres, expos, spectacles, podcasts", "Books, shows, exhibitions, podcasts"),
        d("apprendre", "À apprendre", "To learn", "🧠", "", "", "Tutos, idées, savoir-faire", "Tutorials, ideas, know-how"),
        d("shopping", "Bons plans", "Good deals", "🛍️", "", "", "Trouvailles à acheter", "Finds to buy"),
    ]

    public static let onDemand: [Def] = [
        d("musique", "Musique", "Music", "🎵", "", "", "Clips, concerts, instruments, DJ", "Music videos, concerts, instruments, DJ", parent: "culture"),
        d("cinema", "Films et séries", "Movies & shows", "🎞️", "", "", "Films, séries, anime", "Movies, series, anime", parent: "culture"),
        d("gaming", "Gaming", "Gaming", "🎮", "", "", "Jeux vidéo, consoles, jeux de société", "Video games, consoles, board games", parent: "culture"),
        d("humour", "Pour rire", "For laughs", "😂", "", "", "Sketchs, memes, stand-up", "Sketches, memes, stand-up", parent: "culture"),
        d("animaux", "Animaux", "Pets", "🐶", "", "", "Chiens, chats et compagnie", "Dogs, cats and friends"),
        d("famille", "Famille", "Family", "👶", "", "", "Bébé, enfants, grossesse, parentalité", "Baby, kids, pregnancy, parenting"),
        d("auto", "Auto-moto", "Cars & bikes", "🚗", "", "", "Voitures, motos, mécanique", "Cars, motorbikes, mechanics"),
        d("tech", "Tech", "Tech", "💻", "", "", "Gadgets, smartphones, IA, code", "Gadgets, smartphones, AI, code", parent: "apprendre"),
        d("argent", "Argent", "Money", "💰", "", "", "Finances, investissement, business", "Finance, investing, business", parent: "apprendre"),
        d("sante", "Santé", "Health", "🩺", "", "", "Santé, médecine, psycho, sommeil", "Health, medicine, psychology, sleep", parent: "mouvement"),
        d("nature", "Nature et jardin", "Nature & garden", "🌿", "", "", "Plantes, jardin, écologie", "Plants, gardening, ecology", parent: "inspirations"),
        d("danse", "Danse", "Dance", "💃", "", "", "Chorés, cours, tendances", "Choreos, classes, trends", parent: "mouvement"),
        d("art", "Art et créa", "Art & crafts", "🎨", "", "", "Dessin, photo, artisanat", "Drawing, photography, crafts", parent: "inspirations"),
        d("actu", "Actu et histoire", "News & history", "📰", "", "", "Actualité, société, histoire", "News, society, history", parent: "apprendre"),
        d("spiritualite", "Spiritualité", "Spirituality", "✨", "", "", "Religion, astrologie, méditation", "Religion, astrology, meditation", parent: "apprendre"),
        d("evenements", "Fêtes et mariage", "Parties & weddings", "🎉", "", "", "Mariage, anniversaires, fêtes", "Weddings, birthdays, parties", parent: "inspirations"),
    ]

    public static var seededKeys: [String] { (goals + extras).map(\.key) }
    public static let fallbackKeys = ["cuisine", "escapades", "tables", "inspirations"]
    public static let inboxID = "inbox"

    /// Toutes les playlists de départ, celles choisies d'abord.
    public static func ordered(_ chosen: [String]) -> [Def] {
        var picked = goals.filter { chosen.contains($0.key) }
        if picked.isEmpty { picked = goals.filter { fallbackKeys.contains($0.key) } }
        return picked + goals.filter { !picked.contains($0) } + extras
    }

    public static func def(_ key: String) -> Def? {
        (goals + extras + onDemand).first { $0.key == key }
    }

    public static let emojiChoices = ["🍝", "🧳", "🍷", "🏃", "💡", "👗", "🎬", "🎵", "📚", "🌿", "🎁", "🏠", "☕", "🍰", "🏖️", "🎨", "💪", "🐶", "🛍️", "✨"]
}
