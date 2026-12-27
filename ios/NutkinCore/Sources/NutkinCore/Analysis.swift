import Foundation

/// Ce que l'analyse d'une vidéo change dans la bibliothèque, et la recherche dans tout ce qu'on en sait.
extension Library {
    /// Ajoute les lieux repérés (après ceux déjà là ; un même nom n'entre pas deux fois). Rend le nombre ajouté.
    @discardableResult
    public mutating func addFound(_ id: UUID, _ found: [FoundPlace]) -> Int {
        guard let s = saves.first(where: { $0.id == id }) else { return 0 }
        func key(_ n: String) -> String { Gazetteer.normalize(n).replacingOccurrences(of: " ", with: "") }
        var keys = Set(s.spots.map { key($0.name) })
        // une trouvaille qui a déjà des lieux précis ne reçoit pas de ville en plus (rien de plus sur la carte)
        let hasVenue = s.spots.contains { !$0.isArea }
        let fresh = PlaceFinder.selected(found).filter { !(hasVenue && $0.isArea) && keys.insert(key($0.name)).inserted }
        if fresh.isEmpty { return 0 }
        update(id) { s in
            for f in fresh {
                s.spots.append(Spot(name: f.name, address: f.address, lat: f.lat, lon: f.lon, emoji: f.emoji, isArea: f.isArea,
                                    near: f.context?.name ?? "", nearLat: f.context?.lat, nearLon: f.context?.lon, wide: f.contextIsCountry))
            }
            s.pinMainPlace()
        }
        return fresh.count
    }

    /// Un lieu trouvé sur la carte.
    public mutating func locate(_ id: UUID, spot: String, lat: Double, lon: Double, address: String) {
        update(id) { s in
            guard let i = s.spots.firstIndex(where: { $0.id == spot }) else { return }
            s.spots[i].lat = lat
            s.spots[i].lon = lon
            if s.spots[i].address.isEmpty { s.spots[i].address = address }
            s.pinMainPlace()
        }
    }
}

extension Save {
    /// Le lieu principal est le premier lieu précis situé ; il remplace la ville devinée d'après les mots.
    mutating func pinMainPlace() {
        let venue = spots.first { !$0.isArea && $0.place != nil }
        if let p = venue?.place {
            let precise = spots.contains { !$0.isArea && $0.place == place }
            if !precise { place = p }
        } else if place == nil {
            place = spots.compactMap(\.place).first
        }
    }
}

public enum Search {
    /// Recherche tolérante dans tout ce qu'on sait d'une trouvaille, du titre aux paroles de la vidéo.
    public static func saves(_ query: String, in library: Library, from list: [Save]) -> [Save] {
        if query.trimmingCharacters(in: .whitespaces).isEmpty { return list }
        let names = Dictionary(library.playlists.map { ($0.id, $0.name) }, uniquingKeysWith: { a, _ in a })
        return FuzzySearch.rank(query, list) { s in
            let playlists = ([s.category] + s.also).compactMap { names[$0] }.joined(separator: " ")
            let places = ([s.place?.name ?? ""] + s.spots.map { "\($0.name) \($0.near)" }).joined(separator: " ")
            return [
                FuzzySearch.Field(s.title, 1), FuzzySearch.Field(places, 0.95), FuzzySearch.Field(playlists, 0.8),
                FuzzySearch.Field(s.note, 0.8), FuzzySearch.Field(s.author, 0.8), FuzzySearch.Field(s.music, 0.75),
                FuzzySearch.Field(s.caption, 0.7),
                FuzzySearch.Field("\(s.platform.label) \(s.spots.map(\.address).joined(separator: " "))", 0.5),
                FuzzySearch.Field(Transcript.plain(s.transcript), 0.45),
            ]
        }
    }
}

public enum PlaceMatch {
    private static let kinds: Set<String> = ["restaurant", "ristorante", "trattoria", "osteria", "pizzeria", "gelateria", "cafe", "caffe", "bar", "bistro", "bistrot", "brasserie", "hotel", "the", "le", "la", "il", "da", "de", "di", "del", "chez"]

    /// Le résultat de la carte est-il bien le lieu cherché ? (un mot propre en commun, ou le nom contenu dans l'autre)
    public static func matches(_ wanted: String, _ found: String) -> Bool {
        let a = Gazetteer.normalize(wanted), b = Gazetteer.normalize(found)
        let x = a.replacingOccurrences(of: " ", with: ""), y = b.replacingOccurrences(of: " ", with: "")
        if x.isEmpty || y.isEmpty { return false }
        if min(x.u16, y.u16) >= 4 && (x.contains(y) || y.contains(x)) { return true }
        func words(_ s: String) -> [String] { s.split(separator: " ").map(String.init).filter { $0.u16 >= 3 && !kinds.contains($0) } }
        let other = words(b)
        let own = words(a)
        let shared = own.filter { w in other.contains { FuzzySearch.distance(w, $0, max: 1) <= (w.u16 >= 5 ? 1 : 0) } }
        return !own.isEmpty && shared.count * 2 >= own.count
    }
}
