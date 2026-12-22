import NutkinCore
import SwiftUI

enum PlaylistTab: CaseIterable {
    case all, favorites, todo, done
    var label: String {
        switch self {
        case .all: return tr("Tout", "All")
        case .favorites: return tr("Favoris", "Favorites")
        case .todo: return tr("À faire", "To do")
        case .done: return tr("Fait", "Done")
        }
    }
    func keeps(_ s: Save) -> Bool {
        switch self {
        case .all: return true
        case .favorites: return s.favorite
        case .todo: return s.doneAt == nil
        case .done: return s.doneAt != nil
        }
    }
}

/// Une playlist, comme sur Android : titre et chiffres, ajout automatique, actions, onglets, recherche, filtres,
/// grille ou liste, sélection. `id` nil : toutes les trouvailles.
struct PlaylistView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
    let id: String?
    var start: PlaylistTab = .all
    @State private var tab: PlaylistTab?
    @State private var query = ""
    @State private var platform: Platform?
    @State private var city: String?
    @State private var days: Int?
    @AppStorage("playlistGrid") private var grid = true
    @State private var selecting = false
    @State private var selection: Set<UUID> = []
    @State private var editing = false
    @State private var deleting = false
    @State private var adding = false
    @State private var tidying = false
    @State private var confirmRemove = false
    @Namespace private var zoom

    private var playlist: Playlist? { id.map { store.playlist($0) } }

    var body: some View { screenBody.tracked("collection") }

    @ViewBuilder private var screenBody: some View {
        let full = (id.map { store.library.saves(in: $0) } ?? store.library.active.sorted { $0.createdAt > $1.createdAt })
        let current = tab ?? start
        let list = filtered(full, current)
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                header(full)
                actions(full)
                Picker("", selection: Binding(get: { current }, set: { tab = $0 })) {
                    ForEach(PlaylistTab.allCases, id: \.self) { Text($0.label).tag($0) }
                }
                .pickerStyle(.segmented)
                searchField
                filters(full)
                if full.isEmpty {
                    empty(emojiText, tr("Rien ici pour l'instant", "Nothing here yet"),
                          id == nil ? tr("Partage une vidéo vers Nutkin : elle arrive ici.", "Share a video to Nutkin: it lands here.")
                          : tr("Depuis TikTok, Insta ou YouTube : Partager, Nutkin, puis « \(title) ».", "From TikTok, Insta or YouTube: Share, Nutkin, then “\(title)”."))
                } else if list.isEmpty {
                    switch current {
                    case .favorites: empty("⭐", tr("Pas encore de favoris", "No favorites yet"), tr("Touche l'étoile d'une carte pour la retrouver ici.", "Tap the star on a card to find it here."))
                    case .done: empty("🏁", tr("Rien de fait pour l'instant", "Nothing done yet"), tr("Quand tu as testé une recette ou visité un lieu, marque-le « Fait ».", "Once you've tried a recipe or visited a place, mark it “Done”."))
                    case .todo: empty("🎉", tr("Tout est fait", "All done"), tr("Il ne reste rien à faire ici.", "Nothing left to do here."))
                    case .all: empty("🔎", tr("Rien avec ces filtres", "Nothing with these filters"), tr("Essaie un mot plus court ou enlève un filtre.", "Try a shorter word or remove a filter."))
                    }
                }
                if grid { SaveGrid(saves: list, namespace: zoom, selecting: selecting, selection: $selection) }
                else {
                    ForEach(list) { s in
                        row(s).appear()
                    }
                }
            }
            .padding(.horizontal, 20)
            .padding(.bottom, 24)
        }
        .nutkinBackground()
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                if selecting { Button("OK") { withAnimation { selecting = false; selection = [] } } }
                else {
                    Menu {
                        ShareLink(item: playlistText(playlist, full)) { Label(tr("Partager la playlist", "Share the playlist"), systemImage: "square.and.arrow.up") }
                        Button(tr("Sélectionner des trouvailles", "Select finds"), systemImage: "checkmark.circle") { selecting = true }
                        if let p = playlist, !p.isInbox {
                            Button(tr("Renommer ou changer l'emoji", "Rename or change emoji"), systemImage: "pencil") { editing = true }
                            Button(tr("Supprimer la playlist", "Delete the playlist"), systemImage: "trash", role: .destructive) { deleting = true }
                        }
                    } label: { Image(systemName: "ellipsis") }
                    .accessibilityLabel(tr("Options de la playlist", "Playlist options"))
                }
            }
        }
        .safeAreaInset(edge: .bottom) { if selecting { selectionBar(list) } }
        .ownsBottom(selecting)
        .sheet(isPresented: $editing) {
            if let p = playlist {
                PlaylistEditor(title: tr("Modifier", "Edit"), confirm: tr("Enregistrer", "Save"), playlist: p) { n, e, r in store.editPlaylist(p.id, name: n, emoji: e, rules: r) }
            }
        }
        .sheet(isPresented: $adding) { AddLinkView(playlist: id, onLimit: { adding = false }).presentationDetents([.medium]) }
        .fullScreenCover(isPresented: $tidying) { TidyView(playlist: id) }
        .confirmationDialog(tr("Supprimer cette playlist ?", "Delete this playlist?"), isPresented: $deleting, titleVisibility: .visible) {
            Button(tr("Supprimer", "Delete"), role: .destructive) { if let id { dismiss(); store.deletePlaylist(id) } }
        } message: {
            Text(tr("Tes trouvailles ne sont pas supprimées : elles passent dans « En vrac ».", "Your finds aren't deleted: they move to “Unsorted”."))
        }
        .confirmationDialog(tr("Supprimer \(selection.count) trouvaille(s) ?", "Delete \(selection.count) find(s)?"), isPresented: $confirmRemove, titleVisibility: .visible) {
            Button(tr("Supprimer", "Delete"), role: .destructive) { withAnimation { store.delete(selection); selection = []; selecting = false } }
        }
    }

    private func filtered(_ full: [Save], _ current: PlaylistTab) -> [Save] {
        let q = TextFold.fold(query)
        let oldest: Date = days.map { Date().addingTimeInterval(-Double($0) * 86_400) } ?? .distantPast
        return full.filter { s -> Bool in
            if !current.keeps(s) { return false }
            if let platform, s.platform != platform { return false }
            if let city, s.place?.name != city { return false }
            if s.createdAt < oldest { return false }
            return matches(s, q)
        }
    }

    private var dateLabel: String {
        switch days {
        case 7: return tr("Cette semaine", "This week")
        case 31: return tr("Ce mois-ci", "This month")
        case 366: return tr("Cette année", "This year")
        default: return "Date"
        }
    }

    private var title: String { playlist?.name ?? tr("Toutes mes trouvailles", "All my finds") }
    private var emojiText: String { playlist?.emoji ?? "🔖" }

    private func matches(_ s: Save, _ q: String) -> Bool {
        q.isEmpty || TextFold.fold([s.title, s.caption, s.note, s.author, s.place?.name ?? ""].joined(separator: " ")).contains(q)
    }

    private func header(_ full: [Save]) -> some View {
        let places = Set(full.compactMap { $0.place?.name })
        let done = full.filter { $0.doneAt != nil }.count
        var line = countsLine(full.count, full.filter { $0.place != nil }.count)
        if places.count > 1 { line += tr(" · \(places.count) villes", " · \(places.count) cities") }
        if done > 0 { line += done > 1 ? tr(" · \(done) faites", " · \(done) done") : tr(" · 1 faite", " · 1 done") }
        return HStack(alignment: .center) {
            VStack(alignment: .leading, spacing: 6) {
                Text(title).font(.system(.largeTitle, design: .serif).bold())
                Text(line).foregroundStyle(.secondary)
                // ajout automatique : état et nombre de conditions ; toucher pour les régler
                if let p = playlist, !p.isInbox {
                    let n = p.rules.include.count + p.rules.exclude.count
                    Button { editing = true } label: {
                        Text(autoLabel(p.rules.autoAdd, n))
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(p.rules.autoAdd ? Theme.accent : .secondary)
                            .padding(.horizontal, 10).padding(.vertical, 6)
                            .background(p.rules.autoAdd ? Theme.accent.opacity(0.13) : Theme.soft, in: .capsule)
                    }
                    .buttonStyle(.plain)
                }
            }
            Spacer()
            Text(emojiText).font(.system(size: 62)).rotationEffect(.degrees(8))
                .phaseAnimator([0.0, -5.0]) { v, y in v.offset(y: y) } animation: { _ in .easeInOut(duration: 2) }
                .accessibilityHidden(true)
        }
    }

    private func autoLabel(_ on: Bool, _ conditions: Int) -> String {
        if !on { return tr("Ajout automatique coupé", "Auto-add off") }
        let base = tr("⚡ Ajout automatique", "⚡ Auto-add")
        return conditions > 0 ? base + " · \(conditions) condition(s)" : base
    }

    private func actions(_ full: [Save]) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                Chip(label: tr("Ajouter", "Add"), symbol: "plus") { adding = true }
                NavigationLink { DecideView(playlist: id) } label: { chipLabel(tr("Décider", "Decide"), "dice") }.buttonStyle(PressStyle())
                Chip(label: tr("Nettoyer", "Tidy up"), symbol: "sparkles") { tidying = true }
                Chip(label: tr("Sélectionner", "Select"), symbol: "checkmark.circle", selected: selecting) { withAnimation { selecting.toggle(); selection = [] } }
                ShareLink(item: playlistText(playlist, full)) { chipLabel(tr("Partager", "Share"), "square.and.arrow.up") }.buttonStyle(PressStyle())
                if full.contains(where: { $0.place != nil }) {
                    NavigationLink { TripsView(playlist: id) } label: { chipLabel(tr("Voyage", "Trip"), "suitcase") }.buttonStyle(PressStyle())
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    private func chipLabel(_ text: String, _ symbol: String) -> some View {
        HStack(spacing: 6) { Image(systemName: symbol); Text(text) }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(Color.primary)
            .padding(.horizontal, 14).frame(minHeight: 40)
            .background(Theme.card, in: .capsule)
            .overlay(Capsule().stroke(Theme.line))
    }

    private var searchField: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
            TextField(id == nil ? tr("Rechercher partout…", "Search everything…") : tr("Rechercher dans \(title)…", "Search in \(title)…"), text: $query)
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.tertiary) }.buttonStyle(.plain)
                    .accessibilityLabel(tr("Effacer", "Clear"))
            }
        }
        .padding(.horizontal, 14).frame(height: 46)
        .background(Theme.card, in: .capsule)
    }

    private func filters(_ full: [Save]) -> some View {
        let platforms = Set(full.map(\.platform)).sorted { $0.label < $1.label }
        let cities = Dictionary(grouping: full.compactMap { $0.place?.name }, by: { $0 }).sorted { $0.value.count > $1.value.count }.prefix(30).map(\.key)
        return ScrollView(.horizontal) {
            HStack(spacing: 8) {
                Menu {
                    Button(tr("Toutes", "All")) { platform = nil }
                    ForEach(platforms, id: \.self) { p in Button(p.label) { platform = p } }
                } label: { menuLabel(platform?.label ?? tr("Plateforme", "Platform"), on: platform != nil) }
                if !cities.isEmpty {
                    Menu {
                        Button(tr("Partout", "Everywhere")) { city = nil }
                        ForEach(cities, id: \.self) { c in Button(c) { city = c } }
                    } label: { menuLabel(city ?? tr("Lieu", "Place"), on: city != nil) }
                }
                Menu {
                    Button(tr("N'importe quand", "Anytime")) { days = nil }
                    Button(tr("Cette semaine", "This week")) { days = 7 }
                    Button(tr("Ce mois-ci", "This month")) { days = 31 }
                    Button(tr("Cette année", "This year")) { days = 366 }
                } label: {
                    menuLabel(dateLabel, on: days != nil)
                }
                Chip(label: "", symbol: grid ? "list.bullet" : "square.grid.2x2") { withAnimation(.smooth) { grid.toggle() } }
                    .accessibilityLabel(grid ? tr("Afficher en liste", "Show as list") : tr("Afficher en grille", "Show as grid"))
                if platform != nil || city != nil || days != nil || !query.isEmpty {
                    Button(tr("Tout effacer", "Clear all")) { platform = nil; city = nil; days = nil; query = "" }.font(.subheadline.weight(.semibold))
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    private func menuLabel(_ text: String, on: Bool) -> some View {
        HStack(spacing: 5) { Text(text); Image(systemName: "chevron.down").font(.caption2.weight(.bold)) }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(on ? Color.white : Color.primary)
            .padding(.horizontal, 14).frame(minHeight: 40)
            .background(on ? Theme.accent : Theme.card, in: .capsule)
            .overlay(Capsule().stroke(on ? .clear : Theme.line))
    }

    @ViewBuilder
    private func row(_ s: Save) -> some View {
        if selecting {
            Button { toggle(s.id) } label: {
                HStack {
                    Image(systemName: selection.contains(s.id) ? "checkmark.circle.fill" : "circle").font(.title3).foregroundStyle(Theme.accent)
                    SaveRow(save: s, actions: false)
                }
            }
            .buttonStyle(.plain)
        } else {
            NavigationLink(value: s.id) { SaveRow(save: s) }.buttonStyle(PressStyle())
        }
    }

    private func toggle(_ id: UUID) { if selection.remove(id) == nil { selection.insert(id) } }

    private func selectionBar(_ list: [Save]) -> some View {
        HStack(spacing: 10) {
            Button(tr("Tout", "All")) { selection = Set(list.map(\.id)) }.buttonStyle(.glass)
            Spacer()
            Menu {
                ForEach(store.playlists) { p in
                    Button("\(p.emoji) \(p.name)") { withAnimation { store.move(selection, to: p.id); selection = []; selecting = false } }
                }
            } label: { Label(tr("Déplacer", "Move"), systemImage: "folder") }
            .buttonStyle(.glassProminent)
            .disabled(selection.isEmpty)
            Button(role: .destructive) { confirmRemove = true } label: { Label(tr("Supprimer", "Delete"), systemImage: "trash") }
                .buttonStyle(.glass)
                .disabled(selection.isEmpty)
        }
        .padding(.horizontal, 20).padding(.bottom, 6)
    }

    private func empty(_ emoji: String, _ title: String, _ text: String) -> some View {
        VStack(spacing: 8) {
            Text(emoji).font(.system(size: 48))
            Text(title).font(.headline)
            Text(text).font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 24)
    }
}

struct SaveGrid: View {
    @Environment(Store.self) private var store
    let saves: [Save]
    let namespace: Namespace.ID
    var selecting = false
    var selection: Binding<Set<UUID>> = .constant([])

    var body: some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 14, alignment: .top), GridItem(.flexible(), alignment: .top)], spacing: 20) {
            ForEach(Array(saves.enumerated()), id: \.element.id) { i, save in
                if selecting {
                    Button { if selection.wrappedValue.remove(save.id) == nil { selection.wrappedValue.insert(save.id) } } label: {
                        card(save)
                            .overlay(alignment: .topLeading) {
                                Image(systemName: selection.wrappedValue.contains(save.id) ? "checkmark.circle.fill" : "circle")
                                    .font(.title2).foregroundStyle(.white, Theme.accent).padding(8).shadow(radius: 3)
                            }
                    }
                    .buttonStyle(.plain)
                } else {
                    NavigationLink(value: save.id) { card(save) }
                        .buttonStyle(PressStyle())
                        .matchedTransitionSource(id: save.id, in: namespace)
                        .contextMenu {
                            Button(store.playlist(save.category).doneLabel, systemImage: "checkmark") { store.toggleDone(save.id) }
                            Button(save.favorite ? tr("Retirer des favoris", "Remove from favorites") : tr("Ajouter aux favoris", "Add to favorites"), systemImage: "star") { store.toggleFavorite(save.id) }
                            Button(tr("Supprimer", "Delete"), systemImage: "trash", role: .destructive) { store.delete(save.id) }
                        }
                        .appear(i % 2)
                }
            }
        }
    }

    private func card(_ save: Save) -> some View {
        let p = store.playlist(save.category)
        return VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(0.8, contentMode: .fit)
                .overlay { Thumb(save: save, emoji: p.emoji, tint: p.hex).opacity(save.doneAt == nil ? 1 : 0.55) }
                .clipShape(.rect(cornerRadius: 18))
                .overlay(alignment: .topLeading) {
                    if !selecting {
                        Text(save.isExample ? tr("Exemple", "Example") : save.platform.label)
                            .font(.caption2.weight(.bold)).foregroundStyle(.white)
                            .padding(.horizontal, 9).padding(.vertical, 4)
                            .background(save.isExample ? Theme.accent : .black.opacity(0.6), in: .capsule)
                            .padding(9)
                    }
                }
                .overlay(alignment: .topTrailing) { if !selecting { star(save) } }
                .overlay {
                    if save.doneAt != nil {
                        Label(tr("Fait", "Done"), systemImage: "checkmark").font(.caption.weight(.bold)).foregroundStyle(.white)
                            .padding(.horizontal, 12).padding(.vertical, 6).background(.green, in: .capsule)
                    }
                }
                .overlay(alignment: .bottomLeading) {
                    if let place = save.place {
                        Label(place.name, systemImage: "mappin").font(.caption2.weight(.semibold)).foregroundStyle(.white).lineLimit(1)
                            .padding(.horizontal, 9).padding(.vertical, 5).background(.black.opacity(0.55), in: .capsule).padding(8)
                    }
                }
            Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
            Text([save.author, "\(p.emoji) \(p.name)"].filter { !$0.isEmpty }.joined(separator: " · "))
                .font(.caption).foregroundStyle(.secondary).lineLimit(1)
        }
    }

    private func star(_ save: Save) -> some View {
        Button { withAnimation(.bouncy) { store.toggleFavorite(save.id) } } label: {
            Image(systemName: save.favorite ? "star.fill" : "star")
                .font(.footnote.weight(.bold))
                .foregroundStyle(save.favorite ? Color.yellow : .white)
                .frame(width: 32, height: 32)
                .background(.black.opacity(0.45), in: .circle)
                .frame(width: 46, height: 46)
                .symbolEffect(.bounce, value: save.favorite)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(save.favorite ? tr("Retirer des favoris", "Remove from favorites") : tr("Ajouter aux favoris", "Add to favorites"))
    }
}

/// Ligne riche : vignette, titre, lieu, étoile et « fait » à portée de pouce.
struct SaveRow: View {
    @Environment(Store.self) private var store
    let save: Save
    var actions = true

    var body: some View {
        let p = store.playlist(save.category)
        HStack(spacing: 12) {
            Thumb(save: save, emoji: p.emoji, tint: p.hex).frame(width: 66, height: 82).clipShape(.rect(cornerRadius: 12))
                .opacity(save.doneAt == nil ? 1 : 0.55)
            VStack(alignment: .leading, spacing: 4) {
                Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
                Text([save.platform.label, save.author].filter { !$0.isEmpty }.joined(separator: " · ")).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                if let place = save.place { Label(place.name, systemImage: "mappin").font(.caption).foregroundStyle(Theme.accent) }
            }
            Spacer(minLength: 0)
            if actions {
                VStack(spacing: 4) {
                    Button { withAnimation(.bouncy) { store.toggleFavorite(save.id) } } label: {
                        Image(systemName: save.favorite ? "star.fill" : "star").foregroundStyle(save.favorite ? .yellow : .secondary).frame(width: 40, height: 36)
                    }
                    .accessibilityLabel(save.favorite ? tr("Retirer des favoris", "Remove from favorites") : tr("Ajouter aux favoris", "Add to favorites"))
                    Button { withAnimation(.bouncy) { store.toggleDone(save.id) } } label: {
                        Image(systemName: save.doneAt == nil ? "circle" : "checkmark.circle.fill").font(.title3).foregroundStyle(save.doneAt == nil ? Color.secondary : .green).frame(width: 40, height: 36)
                    }
                    .accessibilityLabel(save.doneAt == nil ? tr("Marquer comme fait", "Mark as done") : tr("Marquer à faire", "Mark as to do"))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(8)
        .card(radius: 18)
    }
}
