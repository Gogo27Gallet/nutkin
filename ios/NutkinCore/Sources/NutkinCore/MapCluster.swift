import Foundation

/// Regroupe les épingles proches selon l'altitude de la caméra (SwiftUI Map ne le fait pas).
public enum MapCluster {
    public struct Group: Identifiable, Equatable, Sendable {
        public let id: String
        public let lat: Double
        public let lon: Double
        public let saves: [Save]
    }

    /// `distance` : distance de la caméra en mètres.
    public static func groups(_ saves: [Save], distance: Double) -> [Group] {
        // taille de case en degrés : grande vu de l'espace, nulle au niveau de la rue
        let cell = distance > 1_500 ? min(30, distance / 450_000) : 0
        var buckets: [String: [Save]] = [:]
        var order: [String] = []
        // une trouvaille à plusieurs lieux a une épingle par lieu
        var points: [String: [Place]] = [:]
        var spot: [String: Int] = [:]
        for s in saves {
            for (i, p) in s.placed.enumerated() {
                let key = cell > 0.0005 ? "\(Int((p.lat / cell).rounded(.down)))_\(Int((p.lon / cell).rounded(.down)))" : "\(s.id.uuidString)#\(i)"
                if buckets[key] == nil { order.append(key) }
                if buckets[key]?.contains(where: { $0.id == s.id }) != true { buckets[key, default: []].append(s) }
                points[key, default: []].append(p)
                if spot[key] == nil { spot[key] = i }
            }
        }
        return order.map { key in
            let list = buckets[key]!, at = points[key]!
            let lat = at.map(\.lat).reduce(0, +) / Double(at.count)
            let lon = at.map(\.lon).reduce(0, +) / Double(at.count)
            let one = list[0].id.uuidString
            let id = list.count > 1 ? "c" + key : spot[key] == 0 ? one : "\(one)#\(spot[key] ?? 0)"
            return Group(id: id, lat: lat, lon: lon, saves: list)
        }
    }
}
