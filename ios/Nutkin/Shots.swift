import Foundation
import MapKit
import NutkinCore

/// Captures automatiques (intégration continue) : « -shot globe » au lancement ouvre directement un écran,
/// avec la bibliothèque d'exemple. Sans effet dans l'app installée.
enum Shot {
    #if DEBUG
    static let name = UserDefaults.standard.string(forKey: "shot")
    #else
    static let name: String? = nil
    #endif

    /// Ce qu'il y a réellement sur la carte (lu par l'intégration continue).
    static func dump(_ map: MKMapView) {
        print("distance", Int(map.camera.centerCoordinateDistance), "annotations", map.annotations.count)
        for a in map.annotations {
            let v = map.view(for: a)
            print(Int(a.coordinate.latitude), Int(a.coordinate.longitude),
                  v.map { "frame \($0.frame.integral) hidden \($0.isHidden) alpha \($0.alpha) image \($0.image?.size ?? .zero)" } ?? "sans vue")
        }
        fflush(stdout)
    }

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
