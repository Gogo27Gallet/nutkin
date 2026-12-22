import NutkinCore
import UserNotifications

/// Notifications du week-end, préparées sur le téléphone (aucun serveur) : vendredi 18 h les adresses à tester,
/// samedi 18 h 30 un film ou une série gardé. Refaites à chaque ouverture, pour les quatre semaines qui viennent.
enum WeekendIdeas {
    static var on: Bool { UserDefaults.standard.bool(forKey: "weekendIdeas") }

    private static var ids: [String] { (0..<4).flatMap { ["food\($0)", "screen\($0)"] } }

    /// Demande l'autorisation au moment où la personne active, pas avant.
    static func set(_ on: Bool, library: Library) async -> Bool {
        let center = UNUserNotificationCenter.current()
        let granted = on ? ((try? await center.requestAuthorization(options: [.alert, .sound])) == true) : false
        UserDefaults.standard.set(granted, forKey: "weekendIdeas")
        await schedule(library)
        return granted
    }

    static func schedule(_ library: Library) async {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: ids)
        guard on else { return }
        let open = library.saves.filter { $0.doneAt == nil && !$0.archived && !$0.isExample }
        let tables = open.filter { $0.category == "tables" }
        let screens = open.filter { $0.category == "cinema" || $0.category == "culture" }.shuffled()
        var food = Date(), film = Date()
        for week in 0..<4 {
            if let at = Nudges.next(after: food, weekday: 6, hour: 18) {
                food = at
                if !tables.isEmpty { await add("food\(week)", Nudges.tables(tables.count), at) }
            }
            if let at = Nudges.next(after: film, weekday: 7, hour: 18, minute: 30) {
                film = at
                if !screens.isEmpty { await add("screen\(week)", Nudges.screen(screens[week % screens.count].displayTitle), at) }
            }
        }
    }

    private static func add(_ id: String, _ text: (title: String, body: String), _ date: Date) async {
        let content = UNMutableNotificationContent()
        content.title = text.title
        content.body = text.body
        let when = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: date)
        try? await UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: content, trigger: UNCalendarNotificationTrigger(dateMatching: when, repeats: false)))
    }
}
