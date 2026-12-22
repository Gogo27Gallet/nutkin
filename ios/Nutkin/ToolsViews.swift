import MapKit
import NutkinCore
import SwiftUI

@MainActor private func pool(_ store: Store, _ playlist: String?) -> [Save] {
    playlist.map { store.library.saves(in: $0) } ?? store.library.active
}

/// « Décider » : une trouvaille tirée au sort, la roue ralentit puis s'arrête.
struct DecideView: View {
    @Environment(Store.self) private var store
    let playlist: String?
    @State private var onlyTodo = true
    @State private var shown: UUID?
    @State private var spinning = false
    @State private var rolls = 0

    var body: some View { screenBody.tracked("decide") }

    @ViewBuilder private var screenBody: some View {
        let all = pool(store, playlist)
        let list = all.filter { !onlyTodo || $0.doneAt == nil }
        let save = all.first { $0.id == shown }
        VStack(spacing: 16) {
            Text(tr("Au hasard parmi \(list.count) trouvailles", "Random pick from \(list.count) finds")).foregroundStyle(.secondary)
            Picker("", selection: $onlyTodo) {
                Text(tr("À faire seulement", "To do only")).tag(true)
                Text(tr("Tout", "All")).tag(false)
            }
            .pickerStyle(.segmented)
            Spacer()
            if let save {
                let p = store.playlist(save.category)
                NavigationLink { DetailView(id: save.id) } label: {
                    VStack(alignment: .leading, spacing: 0) {
                        Color.clear.aspectRatio(0.95, contentMode: .fit).overlay { Thumb(save: save, emoji: p.emoji, tint: p.hex) }.clipped()
                        VStack(alignment: .leading, spacing: 4) {
                            Text(save.displayTitle).font(.headline).lineLimit(2, reservesSpace: true).multilineTextAlignment(.leading)
                            Text("\(p.emoji) \(p.name)").font(.footnote).foregroundStyle(.secondary)
                        }
                        .padding(16).frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .card(radius: 28)
                    .clipShape(.rect(cornerRadius: 28))
                    .frame(maxWidth: 320)
                    .rotationEffect(.degrees(spinning ? (rolls % 2 == 0 ? -5 : 5) : 0))
                }
                .buttonStyle(PressStyle())
                .disabled(spinning)
            } else {
                ContentUnavailableView(all.isEmpty ? tr("Rien à tirer au sort", "Nothing to pick from") : tr("Tout est fait", "All done"), systemImage: "dice")
            }
            Spacer()
            HStack(spacing: 10) {
                Button { Task { await roll(list) } } label: { Label(tr("Autre", "Another"), systemImage: "shuffle").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    .buttonStyle(.glassProminent)
                    .disabled(spinning || list.count < 2)
                Button {
                    if let save { store.toggleDone(save.id); Task { await roll(list.filter { $0.id != save.id }) } }
                } label: { Label(tr("C'est fait", "Done it"), systemImage: "checkmark").frame(maxWidth: .infinity).padding(.vertical, 6) }
                    .buttonStyle(.glass)
                    .disabled(spinning || save == nil)
            }
        }
        .padding(20)
        .nutkinBackground()
        .navigationTitle(tr("Décider", "Decide"))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: onlyTodo) { await roll(list) }
        .sensoryFeedback(.selection, trigger: shown)
    }

    private func roll(_ list: [Save]) async {
        guard !list.isEmpty else { shown = nil; return }
        spinning = list.count > 1
        var wait = 45
        for _ in 0..<(list.count > 1 ? 12 : 1) {
            withAnimation(.spring(duration: 0.2, bounce: 0.5)) { shown = list.randomElement()?.id; rolls += 1 }
            try? await Task.sleep(for: .milliseconds(wait))
            wait = wait * 6 / 5
        }
        withAnimation(.bouncy) { spinning = false }
    }
}

/// « Itinéraires » : tes lieux rangés par ville, et tout ouvrir dans Plans.
struct TripsView: View {
    @Environment(Store.self) private var store
    let playlist: String?

    var body: some View { screenBody.tracked("trips") }

    @ViewBuilder private var screenBody: some View {
        let cities = Dictionary(grouping: pool(store, playlist).filter { $0.place != nil }, by: { $0.place!.name })
            .sorted { $0.value.count != $1.value.count ? $0.value.count > $1.value.count : $0.key < $1.key }
        List {
            ForEach(cities, id: \.key) { entry in
                let city = entry.key
                let saves = entry.value
                Section {
                    ForEach(saves.prefix(6)) { s in
                        NavigationLink { DetailView(id: s.id) } label: { SaveRow(save: s, actions: false) }
                    }
                    Button(tr("Ouvrir \(city) dans Plans", "Open \(city) in Maps"), systemImage: "map") { open(saves[0]) }
                } header: {
                    Text("📍 \(city) · \(saves.count)")
                }
            }
        }
        .scrollContentBackground(.hidden)
        .nutkinBackground()
        .navigationTitle(tr("Itinéraires", "Trips"))
        .overlay {
            if cities.isEmpty { ContentUnavailableView(tr("Aucun lieu pour l'instant", "No places yet"), systemImage: "map") }
        }
    }

    private func open(_ save: Save) {
        guard let p = save.place else { return }
        let item = MKMapItem(location: CLLocation(latitude: p.lat, longitude: p.lon), address: nil)
        item.name = p.name
        item.openInMaps()
    }
}

/// « Nettoyer » : une carte à la fois. Droite = je garde, gauche = je supprime (annulable).
struct TidyView: View {
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    let playlist: String?
    @State private var deck: [Save] = []
    @State private var drag: CGSize = .zero
    @State private var sorted = 0
    @State private var removed: Save?
    @AppStorage("tidyKept") private var kept = ""

    var body: some View { screenBody.tracked("clean") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            VStack(spacing: 20) {
                if let top = deck.first {
                    Text(reason(top)).font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
                    ZStack {
                        ForEach(Array(deck.prefix(3).enumerated().reversed()), id: \.element.id) { i, save in
                            card(save)
                                .scaleEffect(1 - Double(i) * 0.05)
                                .offset(y: Double(i) * 14)
                                .offset(i == 0 ? drag : .zero)
                                .rotationEffect(.degrees(i == 0 ? drag.width / 18 : 0))
                        }
                    }
                    .gesture(
                        DragGesture()
                            .onChanged { drag = $0.translation }
                            .onEnded { v in
                                if v.translation.width > 110 { decide(top, keep: true) }
                                else if v.translation.width < -110 { decide(top, keep: false) }
                                else { withAnimation(.bouncy) { drag = .zero } }
                            }
                    )
                    GlassEffectContainer(spacing: 24) {
                        HStack(spacing: 24) {
                            action("trash", tr("Supprimer", "Delete"), .red) { decide(top, keep: false) }
                            action("checkmark", tr("Fait", "Done"), .green) { store.toggleDone(top.id); decide(top, keep: true) }
                            action("heart.fill", tr("Garder", "Keep"), Theme.accent) { decide(top, keep: true) }
                        }
                    }
                } else {
                    VStack(spacing: 12) {
                        Text("🧹").font(.system(size: 80))
                        Text(tr("Tout est propre", "All tidy")).serifTitle()
                        Text(tr("\(sorted) trouvailles passées en revue.", "\(sorted) finds reviewed.")).foregroundStyle(.secondary)
                        Button(tr("Terminer", "Done")) { dismiss() }.buttonStyle(.glassProminent)
                    }
                }
                if let removed {
                    Button(tr("Annuler la suppression", "Undo delete"), systemImage: "arrow.uturn.backward") {
                        store.restore(removed)
                        deck.insert(removed, at: 0)
                        self.removed = nil
                    }
                    .buttonStyle(.glass)
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .nutkinBackground()
            .navigationTitle(tr("Nettoyer", "Tidy up"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
        }
        .onAppear {
            let done = Set(kept.split(separator: " ").map(String.init))
            // d'abord les exemples, puis les plus anciennes
            deck = pool(store, playlist).filter { !done.contains($0.id.uuidString) }
                .sorted { $0.isExample != $1.isExample ? $0.isExample : $0.createdAt < $1.createdAt }
        }
        .sensoryFeedback(.impact, trigger: sorted)
    }

    private func reason(_ s: Save) -> String {
        if s.isExample { return tr("👀 Un exemple", "👀 An example") }
        return tr("🕰️ Rangé \(ageLabel(s.createdAt))", "🕰️ Saved \(ageLabel(s.createdAt))")
    }

    private func card(_ save: Save) -> some View {
        let p = store.playlist(save.category)
        return Color.clear
            .frame(maxWidth: .infinity)
            .frame(height: 400)
            .overlay { Thumb(save: save, emoji: p.emoji, tint: p.hex) }
            .overlay(alignment: .bottom) {
                VStack(alignment: .leading) {
                    Text("\(p.emoji) \(p.name)").font(.caption.weight(.bold))
                    Text(save.displayTitle).font(.system(.title3, design: .serif).bold()).lineLimit(3)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(18)
                .glassEffect(.regular, in: .rect(cornerRadius: 22))
                .padding(10)
            }
            .clipShape(.rect(cornerRadius: 30))
            .shadow(color: .black.opacity(0.15), radius: 16, y: 8)
    }

    private func action(_ symbol: String, _ label: String, _ color: Color, _ run: @escaping () -> Void) -> some View {
        VStack(spacing: 6) {
            Button(action: run) { Image(systemName: symbol).font(.title2.bold()).foregroundStyle(color).frame(width: 66, height: 66) }
                .buttonStyle(.plain)
                .glassEffect(.regular.interactive(), in: .circle)
            Text(label).font(.caption)
        }
        .accessibilityElement(children: .combine)
    }

    private func decide(_ save: Save, keep: Bool) {
        withAnimation(.easeIn(duration: 0.22)) { drag = CGSize(width: keep ? 600 : -600, height: 0) }
        Task {
            try? await Task.sleep(for: .milliseconds(220))
            guard deck.first?.id == save.id else { return }
            if keep { kept = (kept.split(separator: " ").map(String.init).suffix(800) + [save.id.uuidString]).joined(separator: " "); removed = nil }
            else { removed = store.library.saves.first { $0.id == save.id }; store.delete(save.id) }
            store.earnSorted()
            drag = .zero
            deck.removeFirst()
            sorted += 1
        }
    }
}
