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

    static let videoID = UUID()

    /// Une vidéo à plusieurs lieux, avec paroles, musique et recette : de quoi voir toute la fiche.
    private static var video: Save {
        var s = Save(id: videoID, url: "\(Demo.prefix)video", platform: .tiktok, title: "Mes 3 adresses à Rome + la carbonara",
                     caption: "Ingrédients :\n- 200 g de spaghetti\n- 2 œufs\n- 50 g de pecorino\nPréparation :\n1. Cuire les pâtes\n2. Fouetter les œufs avec le fromage\n3. Mélanger hors du feu",
                     author: "lea.mange", category: "cuisine", place: Place(name: "Da Enzo al 29", lat: 41.8883, lon: 12.4776), createdAt: Date())
        s.music = "Espresso — Sabrina Carpenter"
        s.transcript = Transcript.encode([TimedLine(4, "on commence chez Da Enzo al 29"), TimedLine(19, "ensuite direction Roscioli"),
                                          TimedLine(41, "et on finit chez Forno Campo de' Fiori")])
        s.spots = [Spot(name: "Da Enzo al 29", address: "Via dei Vascellari 29", lat: 41.8883, lon: 12.4776, emoji: "🍽️"),
                   Spot(name: "Roscioli", address: "Via dei Giubbonari 21", lat: 41.8943, lon: 12.4746, emoji: "🍝"),
                   Spot(name: "Forno Campo de' Fiori", lat: 41.8956, lon: 12.4722, emoji: "🥐")]
        s.isExample = true
        return s
    }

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
        _ = lib.add(video, pro: true)
        lib.setAlso(videoID, "tables", true)
        return lib
    }
}
