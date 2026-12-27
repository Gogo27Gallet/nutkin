import Foundation

/// Coffre du jour, défi du week-end, bilan du dimanche, rappel de série : mêmes règles que Rewards.kt.
extension Game {
    /// Jour du calendrier local, compté depuis le 1er janvier 1970 (un jeudi).
    public static func epochDay(_ date: Date, calendar: Calendar = .current) -> Int {
        Int(floor((date.timeIntervalSince1970 + Double(calendar.timeZone.secondsFromGMT(for: date))) / 86_400))
    }
    /// Semaine commençant le lundi.
    public static func week(_ date: Date, calendar: Calendar = .current) -> Int { (epochDay(date, calendar: calendar) + 3) / 7 }
    /// 0 = lundi … 6 = dimanche.
    public static func weekday(_ date: Date, calendar: Calendar = .current) -> Int { (epochDay(date, calendar: calendar) + 3) % 7 }

    // MARK: défi du week-end

    public static func isWeekend(_ now: Date = Date(), calendar: Calendar = .current) -> Bool { weekday(now, calendar: calendar) >= 4 }
    public func challengeDone(_ now: Date = Date(), calendar: Calendar = .current) -> Bool { challengeWeek == Self.week(now, calendar: calendar) }

    /// Une adresse testée du vendredi au dimanche : +20 noisettes, une fois par week-end.
    @discardableResult
    public mutating func completeChallenge(_ now: Date = Date(), calendar: Calendar = .current) -> Bool {
        guard Self.isWeekend(now, calendar: calendar), !challengeDone(now, calendar: calendar) else { return false }
        challengeWeek = Self.week(now, calendar: calendar)
        earn(.challenge, now: now, calendar: calendar)
        return true
    }

    // MARK: coffre du jour

    public func chestReady(_ now: Date = Date(), calendar: Calendar = .current) -> Bool { chestDay != Self.epochDay(now, calendar: calendar) }

    @discardableResult
    public mutating func openChest(_ now: Date = Date(), calendar: Calendar = .current) -> Bool {
        guard chestReady(now, calendar: calendar) else { return false }
        chestDay = Self.epochDay(now, calendar: calendar)
        earn(.chest, now: now, calendar: calendar)
        return true
    }

    // MARK: bilan du dimanche

    /// La semaine à raconter : celle qui se termine (dimanche) ou vient de se terminer (lundi).
    public static func recapKey(_ now: Date = Date(), calendar: Calendar = .current) -> Int? {
        switch weekday(now, calendar: calendar) {
        case 6: return week(now, calendar: calendar)
        case 0: return week(now, calendar: calendar) - 1
        default: return nil
        }
    }
    public func recapReady(_ now: Date = Date(), calendar: Calendar = .current) -> Bool {
        guard let key = Self.recapKey(now, calendar: calendar) else { return false }
        return recapWeek != key
    }
    public mutating func seeRecap(_ now: Date = Date(), calendar: Calendar = .current) {
        if let key = Self.recapKey(now, calendar: calendar) { recapWeek = key }
    }

    // MARK: rappel de série

    /// Quand prévenir que la série s'arrête : 19 h le jour où elle tomberait. Rien pour une série d'un seul jour.
    public func streakReminder(_ now: Date = Date(), calendar: Calendar = .current) -> Date? {
        guard currentStreak(now: now, calendar: calendar) >= 2, let last = lastActiveDay else { return nil }
        let evening = calendar.startOfDay(for: now).addingTimeInterval(19 * 3600)
        if last == Self.day(now, calendar: calendar) { return calendar.date(byAdding: .day, value: 1, to: evening) }
        return now < evening ? evening : nil
    }

    // MARK: niveau

    /// Niveau atteint mais pas encore fêté.
    public var pendingLevel: Int? { levelIndex > (seenLevel ?? 0) ? levelIndex : nil }
    public mutating func acknowledgeLevel() { seenLevel = levelIndex }
}

/// Ce que raconte le bilan d'une semaine.
public struct WeekStory: Equatable, Sendable {
    public var saves: [Save] = []
    public var places = 0
    public var done = 0
    public var countries: [String] = []
    public var topCategory: String?
}

extension Library {
    /// Les vraies trouvailles, ou les exemples tant qu'il n'y a rien d'autre.
    public var counted: [Save] {
        let real = saves.filter { !$0.isExample }
        return real.isEmpty ? saves : real
    }

    public func weekStory(_ key: Int, atlas: Atlas?, calendar: Calendar = .current) -> WeekStory {
        let all = counted
        let week = all.filter { Game.week($0.createdAt, calendar: calendar) == key }.sorted { $0.createdAt > $1.createdAt }
        let places = week.flatMap(\.placed)
        var tally: [String: Int] = [:]
        for s in week { tally[s.category, default: 0] += 1 }
        return WeekStory(
            saves: week, places: places.count,
            done: all.filter { $0.doneAt.map { Game.week($0, calendar: calendar) == key } ?? false }.count,
            countries: atlas.map { a in a.unlocked(places.map { ($0.lat, $0.lon) }).sorted() } ?? [],
            // à égalité, la première de l'alphabet : même réponse sur Android et iPhone
            topCategory: tally.sorted { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }.first?.key)
    }

    /// Pays débloqués par les lieux gardés.
    public func countries(_ atlas: Atlas) -> Set<String> { atlas.unlocked(counted.flatMap(\.placed).map { ($0.lat, $0.lon) }) }
}
