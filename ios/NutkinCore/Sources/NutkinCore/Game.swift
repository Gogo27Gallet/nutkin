import Foundation

/// La « réserve » de l'écureuil : des noisettes à chaque action utile, une série de jours, un niveau.
/// On récompense surtout le fait d'utiliser ce qu'on a gardé (« fait »), pas seulement d'entasser.
public struct Game: Codable, Sendable, Equatable {
    public enum Action: Sendable {
        case saved, done, sorted, chest, challenge
        var points: Int {
            switch self {
            case .saved: return 1
            case .sorted: return 1
            case .done: return 5
            case .chest: return 2
            case .challenge: return 20
            }
        }
    }

    public var acorns = 0
    public var streak = 0
    public var bestStreak = 0
    public var lastActiveDay: Int?
    /// Une « série gelée » par semaine : un jour raté ne casse pas la série.
    public var freezes = 1
    public var lastFreezeWeek: Int?
    /// Jour du dernier coffre ouvert, semaines du dernier défi réussi et du dernier bilan vu, niveau déjà fêté.
    /// Facultatifs : les sauvegardes d'avant s'ouvrent toujours.
    public var chestDay: Int?
    public var challengeWeek: Int?
    public var recapWeek: Int?
    public var seenLevel: Int?

    public init() {}

    static func day(_ date: Date, calendar: Calendar) -> Int {
        calendar.ordinality(of: .day, in: .era, for: date) ?? 0
    }

    public mutating func earn(_ action: Action, now: Date = Date(), calendar: Calendar = .current) {
        acorns += action.points
        let today = Self.day(now, calendar: calendar)
        let week = today / 7
        if lastFreezeWeek != week { freezes = 1; lastFreezeWeek = week }
        if let last = lastActiveDay {
            if today == last { return }
            if today == last + 1 {
                streak += 1
            } else if today == last + 2 && freezes > 0 {
                freezes -= 1
                streak += 1
            } else {
                streak = 1
            }
        } else {
            streak = 1
        }
        lastActiveDay = today
        bestStreak = max(bestStreak, streak)
    }

    /// Série affichée : retombe à zéro quand plus de deux jours ont passé.
    public func currentStreak(now: Date = Date(), calendar: Calendar = .current) -> Int {
        guard let last = lastActiveDay else { return 0 }
        let gap = Self.day(now, calendar: calendar) - last
        if gap <= 1 { return streak }
        if gap == 2 && freezes > 0 { return streak }
        return 0
    }

    public struct Level: Sendable {
        public let emoji: String
        let fr: String
        let en: String
        public let threshold: Int
        public var name: String { tr(fr, en) }
    }

    public static let levels: [Level] = [
        Level(emoji: "🌰", fr: "Graine", en: "Seed", threshold: 0),
        Level(emoji: "🌱", fr: "Pousse", en: "Sprout", threshold: 25),
        Level(emoji: "🪴", fr: "Arbuste", en: "Shrub", threshold: 100),
        Level(emoji: "🌳", fr: "Chêne", en: "Oak", threshold: 300),
        Level(emoji: "🐿️", fr: "Grand écureuil", en: "Great squirrel", threshold: 750),
    ]

    public var levelIndex: Int { Self.levels.lastIndex { acorns >= $0.threshold } ?? 0 }
    public var level: Level { Self.levels[levelIndex] }
    public var next: Level? { levelIndex + 1 < Self.levels.count ? Self.levels[levelIndex + 1] : nil }
    /// Avancement vers le niveau suivant, de 0 à 1.
    public var progress: Double {
        guard let n = next else { return 1 }
        return Double(acorns - level.threshold) / Double(n.threshold - level.threshold)
    }
}

/// La « pioche du jour » : une trouvaille oubliée, la même toute la journée.
public enum Rediscover {
    public static func daily(_ saves: [Save], now: Date = Date(), calendar: Calendar = .current) -> Save? {
        let open = saves.filter { !$0.archived && $0.doneAt == nil }
        let pictured = open.filter { $0.thumbnail != nil }      // la pioche du jour se montre en image
        let pool = pictured.isEmpty ? open : pictured
        guard !pool.isEmpty else { return nil }
        // d'abord ce qui n'a pas été montré depuis longtemps, puis le plus ancien
        let sorted = pool.sorted {
            let a = $0.lastShownAt ?? .distantPast, b = $1.lastShownAt ?? .distantPast
            return a != b ? a < b : $0.createdAt < $1.createdAt
        }
        let day = Game.day(now, calendar: calendar)
        if let already = pool.first(where: { $0.lastShownAt.map { Game.day($0, calendar: calendar) == day } ?? false }) { return already }
        return sorted.first
    }

    /// Le paquet du « tri éclair » : les plus anciennes pas encore faites.
    public static func deck(_ saves: [Save], size: Int = 7) -> [Save] {
        Array(saves.filter { !$0.archived && $0.doneAt == nil }.sorted { $0.createdAt < $1.createdAt }.prefix(size))
    }
}
