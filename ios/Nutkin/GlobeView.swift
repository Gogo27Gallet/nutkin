import MapKit
import NutkinCore
import SwiftUI

/// La carte repensée : un seul écran, un seul mode. Le vrai globe d'Apple Plans, et en bas des cartes
/// qu'on fait glisser : le globe vole vers chacune. Toucher une épingle amène sa carte.
struct GlobeView: View {
    @Environment(Store.self) private var store
    @State private var flight = Flight()
    @State private var distance: Double = 30_000_000
    @State private var filter: String?
    @State private var focused: UUID?
    /// L'épingle touchée : une vidéo à plusieurs lieux en a plusieurs.
    @State private var touched: MapCluster.Group?
    @Namespace private var zoom
    /// Pays débloqués par les lieux gardés.
    @State private var countries: [String] = []
    @State private var world = false

    private var placed: [Save] {
        store.library.active.filter { s in !s.placed.isEmpty && (filter.map(s.isIn) ?? true) }
    }

    private var usedCategories: [String] {
        let used = Set(store.library.active.filter { !$0.placed.isEmpty }.flatMap { [$0.category] + $0.also })
        return store.playlists.map(\.id).filter(used.contains)
    }

    var body: some View { screenBody.tracked("map") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            GlobeMap(groups: MapCluster.groups(placed, distance: distance), selected: focused, flight: flight,
                     emojis: Dictionary(store.playlists.map { ($0.id, $0.emoji) }, uniquingKeysWith: { a, _ in a }),
                     countries: countries, onDistance: { distance = $0 }, onTap: tap)
            .ignoresSafeArea()
            // comme sur Android : un voile en haut, pour que l'heure reste lisible au-dessus du ciel noir
            .overlay(alignment: .top) {
                LinearGradient(colors: [Theme.canvas.opacity(0.85), Theme.canvas.opacity(0)], startPoint: .top, endPoint: .bottom)
                    .frame(height: 100).ignoresSafeArea().allowsHitTesting(false)
            }
            .safeAreaInset(edge: .top) {
                VStack(alignment: .leading, spacing: 2) {
                    chips
                    if !countries.isEmpty {
                        Button("🌍 " + tr("\(countries.count) pays sur \(Atlas.worldTotal)", "\(countries.count) of \(Atlas.worldTotal) countries")) { world = true }
                            .font(.subheadline.weight(.semibold))
                            .padding(.horizontal, 14).padding(.vertical, 9)
                            .glassEffect(.regular.interactive(), in: .capsule)
                            .buttonStyle(.plain)
                            .padding(.leading, 16)
                    }
                }
            }
            .safeAreaInset(edge: .bottom) { cards }
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: UUID.self) { id in
                DetailView(id: id).navigationTransition(.zoom(sourceID: id, in: zoom))
            }
            .overlay {
                if store.library.active.allSatisfy({ $0.placed.isEmpty }) {
                    VStack(spacing: 10) {
                        Text(tr("Aucun lieu pour l'instant", "No places yet")).font(.headline)
                        Button(tr("Voir avec des exemples", "Try with examples")) { store.addDemoLibrary() }.buttonStyle(.glassProminent)
                    }
                    .padding(22).glassEffect(.regular, in: .rect(cornerRadius: 26))
                }
            }
        }
        .sensoryFeedback(.selection, trigger: focused)
        .task(id: store.library.counted.flatMap(\.placed).count) {
            countries = Atlas.bundled.map { store.library.countries($0).sorted() } ?? []
        }
        .sheet(isPresented: $world) {
            VStack(alignment: .leading, spacing: 14) {
                WorldCard(countries: countries)
                Text(countries.compactMap { Locale(identifier: L10n.french ? "fr" : "en").localizedString(forRegionCode: $0) }.joined(separator: "  ·  ")).foregroundStyle(.secondary)
                Spacer(minLength: 0)
            }
            .padding(24)
            .presentationDetents([.medium])
        }
        .onChange(of: store.mapFocus, initial: true) { _, id in
            guard let id else { return }
            filter = nil
            store.mapFocus = nil
            // le temps que le globe ait sa taille avant de voler
            Task { try? await Task.sleep(for: .seconds(0.4)); withAnimation(.smooth) { focused = id } }
        }
        .task {
            guard Shot.name == "zoom" else { return }
            try? await Task.sleep(for: .seconds(3))
            focused = placed.first?.id
        }
    }

    private var chips: some View {
        ScrollView(.horizontal) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    chip(tr("Tout", "All"), nil)
                    ForEach(usedCategories, id: \.self) { id in chip("\(store.playlist(id).emoji) \(store.playlist(id).name)", id) }
                }
            }
            .padding(.horizontal, 16).padding(.vertical, 6)
        }
        .scrollIndicators(.hidden)
    }

    private func chip(_ label: String, _ id: String?) -> some View {
        Button(label) {
            filter = id
            focused = nil
            showAll()
        }
        .font(.subheadline.weight(.semibold))
        .padding(.horizontal, 14).padding(.vertical, 9)
        .glassEffect(filter == id ? .regular.tint(Theme.accent).interactive() : .regular.interactive(), in: .capsule)
        .foregroundStyle(filter == id ? Color.white : Color.primary)
        .buttonStyle(.plain)
    }

    private var cards: some View {
        VStack(alignment: .trailing, spacing: 10) {
            GlassEffectContainer(spacing: 10) {
                VStack(spacing: 10) {
                    round("dice.fill", tr("Surprends-moi", "Surprise me")) { if let s = placed.randomElement() { withAnimation { focused = s.id } } }
                    round("arrow.up.left.and.arrow.down.right", tr("Tout voir", "See all")) { focused = nil; showAll() }
                }
            }
            .padding(.trailing, 16)
            ScrollView(.horizontal) {
                LazyHStack(spacing: 12) {
                    ForEach(placed) { save in
                        NavigationLink(value: save.id) { PlaceCard(save: save) }
                            .buttonStyle(.plain)
                            .matchedTransitionSource(id: save.id, in: zoom)
                            .containerRelativeFrame(.horizontal, count: 1, span: 1, spacing: 12)
                            .id(save.id)
                    }
                }
                .scrollTargetLayout()
            }
            .contentMargins(.horizontal, 24, for: .scrollContent)
            .scrollTargetBehavior(.viewAligned)
            .scrollPosition(id: $focused)
            .scrollIndicators(.hidden)
            .frame(height: placed.isEmpty ? 0 : 108)
        }
        .padding(.bottom, 8)
        .onChange(of: focused) { _, id in
            defer { touched = nil }
            guard let id, let save = placed.first(where: { $0.id == id }) else { return }
            if let t = touched, t.saves.first?.id == id { fly(t.lat, t.lon, distance: 6_000, pitch: 45) }
            else if let place = save.place ?? save.placed.first { fly(place.lat, place.lon, distance: 6_000, pitch: 45) }
        }
    }

    private func round(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.headline).frame(width: 46, height: 46) }
            .buttonStyle(.plain)
            .glassEffect(.regular.interactive(), in: .circle)
            .accessibilityLabel(label)
    }

    private func tap(_ group: MapCluster.Group) {
        Analytics.shared.log("map_pin")
        if group.saves.count == 1 {
            if focused == group.saves[0].id { fly(group.lat, group.lon, distance: 6_000, pitch: 45) }
            else { touched = group; withAnimation(.smooth) { focused = group.saves[0].id } }
        } else {
            fly(group.lat, group.lon, distance: max(distance / 5, 3_000))
        }
    }

    private func fly(_ lat: Double, _ lon: Double, distance: Double, pitch: Double = 0) {
        flight = Flight(id: flight.id + 1, lat: lat, lon: lon, distance: distance, pitch: pitch)
    }

    /// Cadre tous les lieux : de près s'ils sont voisins, sinon le globe entier tourné vers eux.
    private func showAll() {
        let points = placed.flatMap(\.placed)
        guard !points.isEmpty else { return fly(30, 8, distance: 30_000_000) }
        let lats = points.map(\.lat), lons = points.map(\.lon)
        let span = max(lats.max()! - lats.min()!, lons.max()! - lons.min()!)
        fly((lats.max()! + lats.min()!) / 2, (lons.max()! + lons.min()!) / 2,
            distance: min(30_000_000, max(20_000, span * 160_000)))
    }
}

struct PlaceCard: View {
    @Environment(Store.self) private var store
    let save: Save

    var body: some View {
        let p = store.playlist(save.category)
        return HStack(spacing: 12) {
            Thumb(save: save, emoji: p.emoji, tint: p.hex).frame(width: 72, height: 84).clipShape(.rect(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 4) {
                Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
                Label((save.place?.name ?? save.placed.first?.name ?? "") + (save.spots.count > 1 ? " +\(save.spots.count - 1)" : ""), systemImage: "mappin").font(.caption).foregroundStyle(Theme.accent)
                Text("\(p.emoji) \(p.name)").font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .glassEffect(.regular.interactive(), in: .rect(cornerRadius: 26))
    }
}
