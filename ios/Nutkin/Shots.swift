import Foundation
import NutkinCore

/// Captures automatiques (intégration continue) : « -shot globe » au lancement ouvre directement un écran,
/// avec la bibliothèque d'exemple. Sans effet dans l'app installée.
enum Shot {
    #if DEBUG
    static let name = UserDefaults.standard.string(forKey: "shot")
    #else
    static let name: String? = nil
    #endif

    static var library: Library {
        var lib = Library(categories: ["cuisine", "escapades", "tables", "mouvement", "style", "inspirations"])
        for save in Demo.saves() { lib.add(save, pro: true) }
        for (i, s) in lib.saves.enumerated() where i % 4 == 0 { lib.toggleDone(s.id) }
        lib.game.acorns = 142
        lib.game.streak = 6
        lib.game.bestStreak = 9
        lib.game.lastActiveDay = Calendar.current.ordinality(of: .day, in: .era, for: Date())
        return lib
    }
}
