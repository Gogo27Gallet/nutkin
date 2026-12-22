import MapKit
import NutkinCore
import SwiftUI

/// La carte repensée : un seul écran, un seul mode. Le vrai globe d'Apple Plans, et en bas des cartes
/// qu'on fait glisser : le globe vole vers chacune. Toucher une épingle amène sa carte.
struct GlobeView: View {
    @Environment(Store.self) private var store
    @State private var position: MapCameraPosition = .camera(MapCamera(centerCoordinate: .init(latitude: 30, longitude: 8), distance: 30_000_000))
    @State private var distance: Double = 30_000_000
    @State private var filter: String?
    @State private var focused: UUID?
    @Namespace private var zoom

    private var placed: [Save] {
        store.library.active.filter { $0.place != nil && (filter == nil || $0.category == filter) }
    }

    private var usedCategories: [String] {
        let used = Set(store.library.active.filter { $0.place != nil }.map(\.category))
        return (Categories.all + [Categories.inbox]).map(\.id).filter(used.contains)
    }

    var body: some View {
        NavigationStack {
            Map(position: $position) {
                ForEach(MapCluster.groups(placed, distance: distance)) { group in
                    Annotation(group.saves[0].place?.name ?? "", coordinate: .init(latitude: group.lat, longitude: group.lon), anchor: .bottom) {
                        PinView(group: group, selected: group.saves.contains { $0.id == focused })
                            .onTapGesture { tap(group) }
                    }
                    .annotationTitles(.hidden)
                }
            }
            .mapStyle(.hybrid(elevation: .realistic, pointsOfInterest: .excludingAll))
            .mapControls { MapCompass() }
            .onMapCameraChange(frequency: .onEnd) { distance = $0.camera.distance }
            .safeAreaInset(edge: .top) { chips }
            .safeAreaInset(edge: .bottom) { cards }
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: UUID.self) { id in
                DetailView(id: id).navigationTransition(.zoom(sourceID: id, in: zoom))
            }
            .overlay {
                if store.library.active.allSatisfy({ $0.place == nil }) {
                    VStack(spacing: 10) {
                        Text(tr("Aucun lieu pour l'instant", "No places yet")).font(.headline)
                        Button(tr("Voir avec des exemples", "Try with examples")) { store.addExamples() }.buttonStyle(.glassProminent)
                    }
                    .padding(22).glassEffect(.regular, in: .rect(cornerRadius: 26))
                }
            }
        }
        .sensoryFeedback(.selection, trigger: focused)
    }

    private var chips: some View {
        ScrollView(.horizontal) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    chip(tr("Tout", "All"), nil)
                    ForEach(usedCategories, id: \.self) { id in chip("\(Categories.by(id).emoji) \(Categories.by(id).name)", id) }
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
            guard let id, let place = placed.first(where: { $0.id == id })?.place else { return }
            withAnimation(.easeInOut(duration: 1.3)) {
                position = .camera(MapCamera(centerCoordinate: .init(latitude: place.lat, longitude: place.lon), distance: 6_000, pitch: 45))
            }
        }
    }

    private func round(_ symbol: String, _ label: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.headline).frame(width: 46, height: 46) }
            .buttonStyle(.plain)
            .glassEffect(.regular.interactive(), in: .circle)
            .accessibilityLabel(label)
    }

    private func tap(_ group: MapCluster.Group) {
        if group.saves.count == 1 {
            withAnimation(.smooth) { focused = group.saves[0].id }
        } else {
            withAnimation(.easeInOut(duration: 0.9)) {
                position = .camera(MapCamera(centerCoordinate: .init(latitude: group.lat, longitude: group.lon), distance: max(distance / 5, 3_000)))
            }
        }
    }

    private func showAll() {
        withAnimation(.easeInOut(duration: 1.2)) {
            position = placed.isEmpty
                ? .camera(MapCamera(centerCoordinate: .init(latitude: 30, longitude: 8), distance: 30_000_000))
                : .automatic
        }
    }
}

struct PinView: View {
    let group: MapCluster.Group
    let selected: Bool

    var body: some View {
        Thumb(save: group.saves[0])
            .frame(width: 46, height: 46)
            .clipShape(.circle)
            .overlay(Circle().stroke(selected ? Theme.accent : .white, lineWidth: 3))
            .shadow(radius: 4, y: 2)
            .overlay(alignment: .topTrailing) {
                if group.saves.count > 1 {
                    Text("\(group.saves.count)").font(.caption2.bold()).foregroundStyle(.black)
                        .padding(.horizontal, 6).padding(.vertical, 3)
                        .background(.white, in: .capsule)
                        .offset(x: 8, y: -6)
                }
            }
            .scaleEffect(selected ? 1.35 : 1, anchor: .bottom)
            .animation(.bouncy, value: selected)
    }
}

struct PlaceCard: View {
    let save: Save

    var body: some View {
        HStack(spacing: 12) {
            Thumb(save: save).frame(width: 72, height: 84).clipShape(.rect(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 4) {
                Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
                Label(save.place?.name ?? "", systemImage: "mappin").font(.caption).foregroundStyle(Theme.accent)
                Text("\(Categories.by(save.category).emoji) \(Categories.by(save.category).name)").font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .glassEffect(.regular.interactive(), in: .rect(cornerRadius: 26))
    }
}
