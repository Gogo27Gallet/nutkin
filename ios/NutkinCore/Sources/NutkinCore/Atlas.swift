import Foundation

/// Les pays du monde, hors ligne (countries.tsv, tiré de Natural Earth) : même logique qu'Atlas.kt.
public struct Atlas: Sendable {
    /// 193 États membres de l'ONU et 2 observateurs : le « sur 195 ».
    public static let worldTotal = 195

    public struct Point: Sendable { public let lat: Double; public let lon: Double }
    struct Country: Sendable { let code: String; let rings: [[Point]]; let south, north, west, east: Double }
    let countries: [Country]

    public init(tsv: String) {
        countries = tsv.split(whereSeparator: \.isNewline).compactMap { line in
            let f = line.split(separator: "\t")
            guard f.count >= 2 else { return nil }
            var s = 90.0, n = -90.0, w = 180.0, e = -180.0
            let rings: [[Point]] = f.dropFirst().map { ring in
                ring.split(separator: " ").compactMap { pair in
                    let c = pair.split(separator: ",")
                    guard c.count == 2, let x = Int(c[0]), let y = Int(c[1]) else { return nil }
                    let p = Point(lat: Double(y) / 100, lon: Double(x) / 100)
                    s = min(s, p.lat); n = max(n, p.lat); w = min(w, p.lon); e = max(e, p.lon)
                    return p
                }
            }
            return Country(code: String(f[0]), rings: rings, south: s, north: n, west: w, east: e)
        }
    }

    /// Code ISO du pays à ces coordonnées ; au bord de l'eau (moins de 50 km), le plus proche.
    public func country(lat: Double, lon: Double) -> String? {
        let slack = 0.45
        let kx = max(cos(lat * .pi / 180), 0.2)
        var near: (code: String, d: Double)?
        for c in countries where lat >= c.south - slack && lat <= c.north + slack && lon >= c.west - slack / kx && lon <= c.east + slack / kx {
            var inside = false
            var best = Double.infinity
            for ring in c.rings where ring.count > 2 {
                var j = ring.count - 1
                for i in ring.indices {
                    let a = ring[i], b = ring[j]
                    if (a.lat > lat) != (b.lat > lat), lon < (b.lon - a.lon) * (lat - a.lat) / (b.lat - a.lat) + a.lon { inside.toggle() }
                    // distance au segment, longitudes resserrées selon la latitude
                    let ax = (a.lon - lon) * kx, ay = a.lat - lat, dx = (b.lon - a.lon) * kx, dy = b.lat - a.lat
                    let len = dx * dx + dy * dy
                    let t = len > 0 ? min(max(-(ax * dx + ay * dy) / len, 0), 1) : 0
                    let px = ax + t * dx, py = ay + t * dy
                    best = min(best, (px * px + py * py).squareRoot())
                    j = i
                }
            }
            if inside { return c.code }
            if best <= slack, best < near?.d ?? .infinity { near = (c.code, best) }
        }
        return near?.code
    }

    public func unlocked(_ points: [(Double, Double)]) -> Set<String> { Set(points.compactMap { country(lat: $0.0, lon: $0.1) }) }

    /// Contours d'un pays, pour le colorier sur le globe.
    public func rings(_ code: String) -> [[Point]] { countries.first { $0.code == code }?.rings ?? [] }

    /// 🇫🇷 à partir de « FR ».
    public static func flag(_ code: String) -> String {
        String(String.UnicodeScalarView(code.uppercased().unicodeScalars.compactMap { Unicode.Scalar(127_397 + $0.value) }))
    }
}
