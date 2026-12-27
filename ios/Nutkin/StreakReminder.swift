import NutkinCore
import UserNotifications

/// « Ta série s'arrête ce soir » : une seule notification, seulement si la personne l'a demandée. Refaite à chaque action.
enum StreakReminder {
    private static let id = "streak"

    static var on: Bool { UserDefaults.standard.bool(forKey: "streakReminder") }

    /// Demande l'autorisation au moment où la personne active, pas avant.
    static func set(_ on: Bool, game: Game) async -> Bool {
        let granted = on ? ((try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])) == true) : false
        UserDefaults.standard.set(granted, forKey: "streakReminder")
        if granted { await Analytics.shared.feature("streak_reminder") }
        await schedule(game)
        return granted
    }

    static func schedule(_ game: Game) async {
        let center = UNUserNotificationCenter.current()
        // « daily » : l'ancienne pioche du jour, que ce rappel remplace
        center.removePendingNotificationRequests(withIdentifiers: [id, "daily"])
        guard on, let at = game.streakReminder() else { return }
        let streak = game.currentStreak()
        let content = UNMutableNotificationContent()
        content.title = tr("Ta série s'arrête ce soir 🔥", "Your streak ends tonight 🔥")
        content.body = tr("\(streak) jours d'affilée. Ouvre ton coffre ou garde une trouvaille pour continuer.", "\(streak) days in a row. Open your chest or save one find to keep it.")
        let when = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: at)
        try? await center.add(UNNotificationRequest(identifier: id, content: content, trigger: UNCalendarNotificationTrigger(dateMatching: when, repeats: false)))
    }
}
