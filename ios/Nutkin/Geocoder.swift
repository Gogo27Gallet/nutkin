import MapKit
import NutkinCore

/// Situe un lieu repéré dans une vidéo avec la recherche d'Apple Plans.
enum Geocoder {
    static func find(_ spot: Spot) async -> (lat: Double, lon: Double, address: String)? {
        let request = MKLocalSearch.Request()
        request.naturalLanguageQuery = [spot.name, spot.address, spot.near].filter { !$0.isEmpty }.joined(separator: ", ")
        if let lat = spot.nearLat, let lon = spot.nearLon {
            let size = spot.wide ? 900_000.0 : 40_000.0
            request.region = MKCoordinateRegion(center: CLLocationCoordinate2D(latitude: lat, longitude: lon), latitudinalMeters: size, longitudinalMeters: size)
            // « Da Enzo » à Rome, pas à côté de chez toi
            request.regionPriority = .required
        }
        guard let items = try? await MKLocalSearch(request: request).start().mapItems else { return nil }
        // une adresse écrite dans la vidéo suffit ; un nom seul doit ressembler à ce que la carte trouve
        guard let item = items.first(where: { PlaceMatch.matches(spot.name, $0.name ?? "") }) ?? (spot.address.isEmpty ? nil : items.first) else { return nil }
        let c = item.location.coordinate
        return (c.latitude, c.longitude, item.address?.shortAddress ?? "")
    }
}
