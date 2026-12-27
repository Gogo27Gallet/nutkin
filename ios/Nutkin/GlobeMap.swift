import MapKit
import NutkinCore
import SwiftUI

/// Un déplacement demandé à la caméra.
struct Flight: Equatable {
    var id = 0
    var lat = 30.0
    var lon = 8.0
    var distance = 30_000_000.0
    var pitch = 0.0
}

/// Le globe d'Apple Plans via MKMapView : la carte SwiftUI masquait des épingles vue de l'espace,
/// ici chacune est marquée « toujours affichée ».
struct GlobeMap: UIViewRepresentable {
    let groups: [MapCluster.Group]
    let selected: UUID?
    let flight: Flight
    let emojis: [String: String]
    /// Pays débloqués, coloriés sur le globe.
    var countries: [String] = []
    var onDistance: (Double) -> Void
    var onTap: (MapCluster.Group) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    func makeUIView(context: Context) -> MKMapView {
        let map = SizedMapView()
        let style = MKHybridMapConfiguration(elevationStyle: .realistic)
        style.pointOfInterestFilter = .excludingAll
        map.preferredConfiguration = style
        map.delegate = context.coordinator
        context.coordinator.flown = flight.id
        // La caméra ne se règle qu'une fois la carte à sa taille : avant, MKMapView place les épingles
        // comme s'il regardait encore sa région par défaut.
        let start = camera(flight)
        map.onFirstSize = { [weak map] in map?.camera = start }
        return map
    }

    func updateUIView(_ map: MKMapView, context: Context) {
        let c = context.coordinator
        c.parent = self
        // le monde à débloquer : un voile orange sur les pays où l'on a gardé une adresse
        if c.painted != countries, let atlas = Atlas.bundled {
            c.painted = countries
            map.removeOverlays(map.overlays)
            for code in countries {
                let polygons = atlas.rings(code).filter { $0.count >= 4 }.map { ring in
                    let points = ring.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lon) }
                    return MKPolygon(coordinates: points, count: points.count)
                }
                if !polygons.isEmpty { map.addOverlay(MKMultiPolygon(polygons), level: .aboveRoads) }
            }
        }
        let wanted = Dictionary(groups.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let current = map.annotations.compactMap { $0 as? PinAnnotation }
        let stale = current.filter { wanted[$0.group.id] != $0.group }
        map.removeAnnotations(stale)
        let kept = Set(current.map { $0.group.id }).subtracting(stale.map { $0.group.id })
        map.addAnnotations(groups.filter { !kept.contains($0.id) }.map(PinAnnotation.init))
        for case let pin as PinAnnotation in map.annotations {
            if let view = map.view(for: pin) { c.style(view, pin) }
        }
        if c.flown != flight.id {
            c.flown = flight.id
            let target = camera(flight)
            UIView.animate(withDuration: 1.3, delay: 0, options: .curveEaseInOut) { map.camera = target }
        }
    }

    private func camera(_ f: Flight) -> MKMapCamera {
        MKMapCamera(lookingAtCenter: CLLocationCoordinate2D(latitude: f.lat, longitude: f.lon), fromDistance: f.distance, pitch: f.pitch, heading: 0)
    }

    /// Prévient la première fois que la carte a une taille.
    final class SizedMapView: MKMapView {
        var onFirstSize: (() -> Void)?

        override func layoutSubviews() {
            super.layoutSubviews()
            guard bounds.width > 0, let ready = onFirstSize else { return }
            onFirstSize = nil
            DispatchQueue.main.async(execute: ready)
        }
    }

    final class PinAnnotation: NSObject, MKAnnotation {
        let group: MapCluster.Group
        let coordinate: CLLocationCoordinate2D
        init(_ group: MapCluster.Group) {
            self.group = group
            coordinate = CLLocationCoordinate2D(latitude: group.lat, longitude: group.lon)
        }
    }

    final class Coordinator: NSObject, MKMapViewDelegate {
        var parent: GlobeMap
        var flown = 0
        var painted: [String] = []
        private var photos: [String: UIImage] = [:]
        private var loading: Set<String> = []

        init(_ parent: GlobeMap) { self.parent = parent }

        func mapView(_ mapView: MKMapView, rendererFor overlay: MKOverlay) -> MKOverlayRenderer {
            guard let shape = overlay as? MKMultiPolygon else { return MKOverlayRenderer(overlay: overlay) }
            let r = MKMultiPolygonRenderer(multiPolygon: shape)
            r.fillColor = UIColor(red: 1, green: 0.54, blue: 0.24, alpha: 0.26)
            r.strokeColor = UIColor(red: 1, green: 0.69, blue: 0.43, alpha: 0.95)
            r.lineWidth = 1.4
            return r
        }

        func mapView(_ mapView: MKMapView, viewFor annotation: MKAnnotation) -> MKAnnotationView? {
            guard let pin = annotation as? PinAnnotation else { return nil }
            let view = mapView.dequeueReusableAnnotationView(withIdentifier: "pin") ?? MKAnnotationView(annotation: pin, reuseIdentifier: "pin")
            view.annotation = pin
            view.displayPriority = .required
            view.collisionMode = .none
            view.canShowCallout = false
            view.isAccessibilityElement = true
            view.accessibilityLabel = pin.group.saves[0].place?.name
            style(view, pin)
            loadPhoto(pin, on: mapView)
            return view
        }

        func style(_ view: MKAnnotationView, _ pin: PinAnnotation) {
            let on = pin.group.saves.contains { $0.id == parent.selected }
            view.image = draw(pin.group, selected: on)
            view.zPriority = on ? .max : .defaultUnselected
        }

        func mapView(_ mapView: MKMapView, didSelect view: MKAnnotationView) {
            guard let pin = view.annotation as? PinAnnotation else { return }
            mapView.deselectAnnotation(pin, animated: false)
            parent.onTap(pin.group)
        }

        func mapView(_ mapView: MKMapView, regionDidChangeAnimated animated: Bool) {
            let distance = mapView.camera.centerCoordinateDistance
            let report = parent.onDistance
            DispatchQueue.main.async { report(distance) }
        }

        private func loadPhoto(_ pin: PinAnnotation, on map: MKMapView) {
            guard let t = pin.group.saves[0].thumbnail, t.hasPrefix("http"), photos[t] == nil, !loading.contains(t), let url = URL(string: t) else { return }
            loading.insert(t)
            URLSession.shared.dataTask(with: url) { [weak self, weak map] data, _, _ in
                guard let data, let image = UIImage(data: data) else { return }
                DispatchQueue.main.async {
                    guard let self, let map else { return }
                    self.photos[t] = image
                    for case let p as PinAnnotation in map.annotations where p.group.saves[0].thumbnail == t {
                        if let view = map.view(for: p) { self.style(view, p) }
                    }
                }
            }.resume()
        }

        private func photo(_ save: Save) -> UIImage? {
            guard let t = save.thumbnail else { return nil }
            return DemoImages.image(named: t) ?? photos[t]
        }

        private func draw(_ group: MapCluster.Group, selected: Bool) -> UIImage {
            let side: CGFloat = selected ? 64 : 48
            let size = CGSize(width: side + 16, height: side + 16)
            return UIGraphicsImageRenderer(size: size).image { ctx in
                let circle = CGRect(x: 8, y: 8, width: side, height: side)
                ctx.cgContext.saveGState()
                UIBezierPath(ovalIn: circle).addClip()
                if let img = photo(group.saves[0]) {
                    let s = max(side / img.size.width, side / img.size.height)
                    let w = img.size.width * s, h = img.size.height * s
                    img.draw(in: CGRect(x: circle.midX - w / 2, y: circle.midY - h / 2, width: w, height: h))
                } else {
                    UIColor.white.setFill()
                    ctx.fill(circle)
                    let emoji = (parent.emojis[group.saves[0].category] ?? "📍") as NSString
                    let font = UIFont.systemFont(ofSize: side * 0.5)
                    let e = emoji.size(withAttributes: [.font: font])
                    emoji.draw(at: CGPoint(x: circle.midX - e.width / 2, y: circle.midY - e.height / 2), withAttributes: [.font: font])
                }
                ctx.cgContext.restoreGState()
                let ring = UIBezierPath(ovalIn: circle)
                ring.lineWidth = 3
                (selected ? UIColor(Theme.accent) : UIColor.white).setStroke()
                ring.stroke()
                if group.saves.count > 1 {
                    let text = "\(group.saves.count)" as NSString
                    let attributes: [NSAttributedString.Key: Any] = [.font: UIFont.boldSystemFont(ofSize: 12), .foregroundColor: UIColor.black]
                    let t = text.size(withAttributes: attributes)
                    let badge = CGRect(x: size.width - max(t.width + 10, 20), y: 0, width: max(t.width + 10, 20), height: 20)
                    UIColor.white.setFill()
                    UIBezierPath(roundedRect: badge, cornerRadius: 10).fill()
                    text.draw(at: CGPoint(x: badge.midX - t.width / 2, y: badge.midY - t.height / 2), withAttributes: attributes)
                }
            }
        }
    }
}
