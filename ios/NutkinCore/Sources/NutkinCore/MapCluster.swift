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
        for s in saves {
            guard let p = s.place else { continue }
            let key = cell > 0.0005 ? "\(Int((p.lat / cell).rounded(.down)))_\(Int((p.lon / cell).rounded(.down)))" : s.id.uuidString
            if buckets[key] == nil { order.append(key) }
            buckets[key, default: []].append(s)
        }
        return order.map { key in
            let list = buckets[key]!
            let lat = list.map { $0.place!.lat }.reduce(0, +) / Double(list.count)
            let lon = list.map { $0.place!.lon }.reduce(0, +) / Double(list.count)
            return Group(id: list.count == 1 ? list[0].id.uuidString : "c" + key, lat: lat, lon: lon, saves: list)
        }
    }
}
