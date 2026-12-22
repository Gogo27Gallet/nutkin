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
        var lib = Library()
        lib.ensurePlaylists(chosen: ["cuisine", "escapades", "tables", "mouvement"])
        lib.prioritize(["cuisine", "escapades", "tables", "mouvement"])
        lib.addExamples(DemoData.saves())
        for (i, s) in lib.saves.enumerated() where i % 7 == 0 { lib.toggleDone(s.id); lib.update(s.id) { $0.favorite = true } }
        lib.game.acorns = 142
        lib.game.streak = 6
        lib.game.bestStreak = 9
        lib.game.lastActiveDay = Calendar.current.ordinality(of: .day, in: .era, for: Date())
        return lib
    }
}
