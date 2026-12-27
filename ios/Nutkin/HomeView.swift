import NutkinCore
import SwiftUI

/// « 12 trouvailles · 5 lieux »
func countsLine(_ saves: Int, _ places: Int) -> String {
    if saves == 0 { return tr("Vide pour l'instant", "Empty for now") }
    let a = saves > 1 ? tr("\(saves) trouvailles", "\(saves) finds") : tr("1 trouvaille", "1 find")
    if places == 0 { return a }
    return a + " · " + (places > 1 ? tr("\(places) lieux", "\(places) places") : tr("1 lieu", "1 place"))
}

func ageLabel(_ date: Date, now: Date = Date()) -> String {
    let days = Int(now.timeIntervalSince(date) / 86_400)
    switch days {
    case ..<1: return tr("aujourd'hui", "today")
    case 1: return tr("hier", "yesterday")
    case ..<14: return tr("il y a \(days) jours", "\(days) days ago")
    case ..<60: return tr("il y a \(days / 7) semaines", "\(days / 7) weeks ago")
    case ..<365: return tr("il y a \(days / 30) mois", "\(days / 30) months ago")
    default: return tr("il y a plus d'un an", "over a year ago")
    }
}

/// Une liste de trouvailles à ouvrir depuis l'accueil.
enum HomeRoute: Hashable {
    case playlist(String?), todo, decide(String?), trips(String?)
}

private enum LibTab: CaseIterable {
    case lists, places, favorites, recent
    var label: String {
        switch self {
        case .lists: return tr("Listes", "Lists")
        case .places: return tr("Lieux", "Places")
        case .favorites: return tr("Favoris", "Favorites")
        case .recent: return tr("Récents", "Recent")
        }
    }
}

private enum ListOrder: String, CaseIterable {
    case recent, library, fullest, az
    var label: String {
        switch self {
        case .recent: return tr("Derniers ajouts en premier", "Latest additions first")
        case .library: return tr("Ordre de la bibliothèque", "Library order")
        case .fullest: return tr("Les plus remplies", "Fullest first")
        case .az: return tr("De A à Z", "A to Z")
        }
    }
}

/// L'accueil d'Android : bonjour, cartes du moment, outils, les dernières en polaroïds, la bibliothèque en listes.
struct HomeView: View {
    @Environment(Store.self) private var store
    @State private var path = NavigationPath()
    @State private var tab = LibTab.lists
    @AppStorage("listOrder") private var order = ListOrder.recent
    @AppStorage("checklistDismissed") private var checklistDismissed = false
    @AppStorage("mapVisited") private var mapVisited = false
    @AppStorage("importHidden") private var importHidden = false
    @AppStorage("rediscovered") private var rediscovered = ""
    @State private var creating = false
    @State private var editing: Playlist?
    @State private var deleting: Playlist?
    @State private var importing = false
    @State private var howTo = false
    @State private var tidying = Shot.name == "swipe"
    var openMap: () -> Void = {}
    @Namespace private var zoom

    var body: some View { screenBody.tracked("home") }

    @ViewBuilder private var screenBody: some View {
        let lib = store.library
        let saves = lib.active.sorted { $0.createdAt > $1.createdAt }
        let real = saves.filter { !$0.isExample }
        let todo = saves.filter { $0.doneAt == nil }.count
        NavigationStack(path: $path) {
            ScrollViewReader { proxy in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    if lib.hasExamples { examplesBanner }
                    if !importHidden && real.isEmpty { importCard }
                    if !checklistDismissed { StartChecklist(steps: steps(real)) { withAnimation { checklistDismissed = true } } }
                    if let pick = rediscovery(real) { RediscoverCard(save: pick, namespace: zoom) { dismissRediscovery(pick) } }
                    if checklistDismissed, let recap = weekRecap(real) { recap }
                    if !saves.isEmpty { tools(todo) }

                    sectionTitle(tr("Les dernières", "Latest"), action: saves.isEmpty ? nil : tr("Tout voir", "See all")) { path.append(HomeRoute.playlist(nil)) }
                    if saves.isEmpty { emptyRecent } else { polaroids(Array(saves.prefix(10))) }

                    sectionTitle(tr("Bibliothèque", "Library"), action: nil) {}
                        .id("library")
                    libraryChips(saves)
                    libraryContent(saves)
                }
                .padding(.horizontal, 20)
                .padding(.bottom, 24)
            }
            .task {
                guard Shot.name == "library" else { return }
                try? await Task.sleep(for: .seconds(1))
                proxy.scrollTo("library", anchor: .top)
            }
            }
            .nutkinBackground()
            .navigationTitle(store.firstName.isEmpty ? tr("Tes trouvailles", "Your finds") : tr("Salut \(store.firstName)", "Hi \(store.firstName)"))
            .navigationSubtitle(real.isEmpty ? tr("Ta réserve t'attend", "Your stash is waiting") : countsLine(real.count, real.filter { $0.place != nil }.count))
            .navigationDestination(for: HomeRoute.self) { route in
                switch route {
                case .playlist(let id): PlaylistView(id: id)
                case .todo: PlaylistView(id: nil, start: .todo)
                case .decide(let id): DecideView(playlist: id)
                case .trips(let id): TripsView(playlist: id)
                }
            }
            .navigationDestination(for: UUID.self) { id in
                DetailView(id: id).navigationTransition(.zoom(sourceID: id, in: zoom))
            }
        }
        .fullScreenCover(isPresented: $tidying) { TidyView(playlist: nil) }
        .sheet(isPresented: $importing) { ImportView() }
        .sheet(isPresented: $howTo) { HowToView() }
        .sheet(isPresented: $creating) {
            PlaylistEditor(title: tr("Nouvelle playlist", "New playlist"), confirm: tr("Créer", "Create")) { name, emoji, rules in
                store.createPlaylist(name: name, emoji: emoji, rules: rules)
            }
        }
        .sheet(item: $editing) { p in
            PlaylistEditor(title: tr("Modifier", "Edit"), confirm: tr("Enregistrer", "Save"), playlist: p) { name, emoji, rules in
                store.editPlaylist(p.id, name: name, emoji: emoji, rules: rules)
            }
        }
        .confirmationDialog(
            tr("Supprimer « \(deleting?.name ?? "") » ?", "Delete “\(deleting?.name ?? "")”?"),
            isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), titleVisibility: .visible
        ) {
            Button(tr("Supprimer", "Delete"), role: .destructive) { if let d = deleting { withAnimation { store.deletePlaylist(d.id) } } }
        } message: {
            Text(tr("Tes trouvailles ne sont pas supprimées : elles passent dans « En vrac ».", "Your finds aren't deleted: they move to “Unsorted”."))
        }
        .onAppear { if Shot.name == "collection" && path.isEmpty { path.append(HomeRoute.playlist("escapades")) } }
        .onAppear { if Shot.name == "newplaylist" { creating = true } }
        .onAppear { if (Shot.name == "detail" || Shot.name == "cook") && path.isEmpty { path.append(Shot.videoID) } }
    }

    // MARK: - cartes du moment

    private var examplesBanner: some View {
        HStack(spacing: 12) {
            Text("👀").font(.title2)
            VStack(alignment: .leading, spacing: 2) {
                Text(tr("Tu regardes des exemples", "You're looking at examples")).font(.subheadline.weight(.semibold))
                Text(tr("Tu peux les retirer quand tu veux.", "You can remove them any time.")).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer()
            Button(tr("Retirer", "Remove")) { withAnimation(.smooth) { store.removeExamples() } }.buttonStyle(.glassProminent)
        }
        .padding(14)
        .background(Theme.accent.opacity(0.12), in: .rect(cornerRadius: 22))
    }

    private var importCard: some View {
        HStack(spacing: 14) {
            EmojiTile(emoji: "📦", size: 52)
            VStack(alignment: .leading, spacing: 2) {
                Text(tr("Importer mes enregistrés", "Import my saved posts")).font(.subheadline.weight(.semibold))
                Text(tr("TikTok, Instagram, YouTube : tout rangé d'un coup", "TikTok, Instagram, YouTube: all sorted in one go")).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer()
            Button { withAnimation { importHidden = true } } label: { Image(systemName: "xmark").foregroundStyle(.secondary) }
                .buttonStyle(.plain).accessibilityLabel(tr("Masquer", "Hide"))
        }
        .padding(14).card()
        .contentShape(.rect)
        .onTapGesture { importing = true }
    }

    private func steps(_ real: [Save]) -> [StartStep] {
        [
            StartStep(title: tr("Découvrir Nutkin", "Discover Nutkin"), hint: tr("Fait : tu connais le geste.", "Done: you know the move."), done: true, action: nil),
            StartStep(title: tr("Partage ta première vidéo", "Share your first video"), hint: tr("Partager, puis Nutkin, depuis TikTok, Insta ou YouTube", "Share, then Nutkin, from TikTok, Insta or YouTube"), done: !real.isEmpty) { howTo = true },
            StartStep(title: tr("Essaie la carte", "Try the map"), hint: tr("Tes lieux sur le globe", "Your places on the globe"), done: mapVisited) { openMap() },
            StartStep(title: tr("Crée une playlist", "Create a playlist"), hint: tr("Un voyage, un menu, un projet", "A trip, a menu, a project"), done: store.playlists.contains { $0.slug.isEmpty && !$0.isInbox }) { creating = true },
        ]
    }

    /// La plus ancienne jamais revue (au moins 3 jours) ; « pas maintenant » la met de côté jusqu'à demain.
    private func rediscovery(_ real: [Save]) -> Save? {
        let parts = rediscovered.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        let today = String(Int(Date().timeIntervalSince1970 / 86_400))
        if parts.first == today { return nil }
        let seen = Set(parts.dropFirst())
        let old = real.filter { Date().timeIntervalSince($0.createdAt) >= 3 * 86_400 }
        if old.count < 2 { return nil }
        return old.filter { !seen.contains($0.id.uuidString) }.min { $0.createdAt < $1.createdAt }
    }

    private func dismissRediscovery(_ s: Save) {
        let seen = rediscovered.split(separator: "|").dropFirst().map(String.init).suffix(200)
        withAnimation { rediscovered = ([String(Int(Date().timeIntervalSince1970 / 86_400))] + seen + [s.id.uuidString]).joined(separator: "|") }
    }

    private func weekRecap(_ real: [Save]) -> WeekRecapCard? {
        let week = real.filter { Date().timeIntervalSince($0.createdAt) < 7 * 86_400 }
        if week.count < 2 { return nil }
        let top = Dictionary(grouping: week, by: \.category).max { $0.value.count < $1.value.count }?.key
        return WeekRecapCard(saves: week.count, places: week.filter { $0.place != nil }.count, top: top.map { store.playlist($0) }) { path.append(HomeRoute.playlist(nil)) }
    }

    // MARK: - outils

    private func tools(_ todo: Int) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                pill("🎲", tr("Décider", "Decide")) { path.append(HomeRoute.decide(nil)) }
                pill("🧹", tr("Nettoyer", "Tidy up")) { tidying = true }
                pill("🗺️", tr("Itinéraires", "Trips")) { path.append(HomeRoute.trips(nil)) }
                pill("✅", tr("À faire", "To do"), badge: todo > 0 ? "\(min(todo, 999))" : nil) { path.append(HomeRoute.todo) }
                pill("🔀", tr("Au hasard", "Surprise me")) { if let s = store.library.active.randomElement() { path.append(s.id) } }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    private func pill(_ emoji: String, _ label: String, badge: String? = nil, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 7) {
                Text(emoji)
                Text(label).font(.subheadline.weight(.semibold))
                if let badge {
                    Text(badge).font(.caption2.weight(.bold)).foregroundStyle(.white)
                        .padding(.horizontal, 7).padding(.vertical, 2).background(Theme.accent, in: .capsule)
                }
            }
            .padding(.horizontal, 14).frame(minHeight: 44)
            .background(Theme.accent.opacity(0.13), in: .capsule)
        }
        .buttonStyle(PressStyle())
    }

    // MARK: - les dernières

    private func sectionTitle(_ title: String, action: String?, _ run: @escaping () -> Void) -> some View {
        HStack {
            Text(title).serifTitle()
            Spacer()
            if let action { Button(action, action: run).font(.subheadline.weight(.semibold)) }
        }
        .padding(.top, 6)
    }

    private func polaroids(_ saves: [Save]) -> some View {
        ScrollView(.horizontal) {
            LazyHStack(alignment: .top, spacing: 14) {
                ForEach(Array(saves.enumerated()), id: \.element.id) { i, s in
                    let p = store.playlist(s.category)
                    NavigationLink(value: s.id) {
                        VStack(alignment: .leading, spacing: 6) {
                            Thumb(save: s, emoji: p.emoji, tint: p.hex)
                                .frame(width: 136, height: 170)
                                .clipShape(.rect(cornerRadius: 12))
                            Text(s.displayTitle).font(.footnote.weight(.semibold)).lineLimit(2, reservesSpace: true).multilineTextAlignment(.leading)
                        }
                        .frame(width: 136)
                        .padding(7)
                        .card(radius: 16)
                        .rotationEffect(.degrees(i % 2 == 0 ? -1.6 : 1.4))
                    }
                    .buttonStyle(PressStyle())
                    .matchedTransitionSource(id: s.id, in: zoom)
                    .appear(i)
                }
            }
            .padding(.vertical, 8)
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    private var emptyRecent: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Rien de rangé pour l'instant", "Nothing saved yet")).font(.headline)
            Text(tr("Ce que tu partages vers Nutkin apparaît ici.", "What you share to Nutkin shows up here.")).foregroundStyle(.secondary)
            HStack {
                Button(tr("Montre-moi comment", "Show me how")) { howTo = true }.buttonStyle(.glass)
                Button(tr("Voir avec des exemples", "Try with examples")) { withAnimation(.smooth) { store.addBasicExamples() } }.buttonStyle(.glassProminent)
            }
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading).card()
    }

    // MARK: - bibliothèque

    private func libraryChips(_ saves: [Save]) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                Menu {
                    Picker(tr("Ordre des listes", "List order"), selection: $order) {
                        ForEach(ListOrder.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                } label: {
                    Image(systemName: "arrow.up.arrow.down").font(.subheadline.weight(.semibold))
                        .frame(width: 44, height: 40).background(Theme.card, in: .capsule).overlay(Capsule().stroke(Theme.line))
                }
                .accessibilityLabel(tr("Ordre des listes", "List order"))
                ForEach(LibTab.allCases, id: \.self) { t in
                    Chip(label: t.label, selected: tab == t) { withAnimation(.smooth) { tab = t } }
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    /// Les envies choisies au départ restent devant, sauf dans les ordres demandés exprès (remplissage, A à Z).
    private func ordered(_ saves: [Save]) -> [Playlist] {
        let all = store.playlists
        switch order {
        case .library: return all
        case .fullest:
            let counts = Dictionary(grouping: saves, by: \.category).mapValues(\.count)
            return all.sorted { (counts[$0.id] ?? 0) > (counts[$1.id] ?? 0) }
        case .az: return all.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
        case .recent:
            var last: [String: Date] = [:]
            for s in saves { last[s.category] = max(last[s.category] ?? .distantPast, s.createdAt) }
            let focus = Set(store.library.focus)
            return all.enumerated().sorted {
                let f = focus.contains($0.element.id), g = focus.contains($1.element.id)
                if f != g { return f }
                let a = last[$0.element.id] ?? .distantPast, b = last[$1.element.id] ?? .distantPast
                return a != b ? a > b : $0.offset < $1.offset
            }.map(\.element)
        }
    }

    @ViewBuilder
    private func libraryContent(_ saves: [Save]) -> some View {
        // comme sur Android : une trouvaille compte aussi dans les playlists où elle a été ajoutée
        let byList = saves.reduce(into: [String: [Save]]()) { d, s in for id in [s.category] + s.also { d[id, default: []].append(s) } }
        switch tab {
        case .lists:
            NavigationLink(value: HomeRoute.playlist(nil)) {
                PlaylistRow(emoji: "🔖", name: tr("Toutes mes trouvailles", "All my finds"),
                            detail: saves.isEmpty ? tr("Tes trouvailles arriveront ici", "Your finds will land here") : countsLine(saves.count, saves.filter { $0.place != nil }.count))
            }
            .buttonStyle(PressStyle())
            .appear(0)
            ForEach(Array(ordered(saves).enumerated()), id: \.element.id) { i, p in
                let list = byList[p.id] ?? []
                HStack(spacing: 0) {
                    NavigationLink(value: HomeRoute.playlist(p.id)) {
                        PlaylistRow(emoji: p.emoji, name: p.name, detail: countsLine(list.count, list.filter { $0.place != nil }.count), tint: Theme.color(p.hex),
                                    starred: store.library.focus.contains(p.id))
                    }
                    .buttonStyle(PressStyle())
                    if !p.isInbox {
                        Menu { menu(p) } label: { Image(systemName: "ellipsis").frame(width: 40, height: 48).contentShape(.rect) }
                            .accessibilityLabel(tr("Options de \(p.name)", "Options for \(p.name)"))
                    }
                }
                .contextMenu { if !p.isInbox { menu(p) } }
                .appear(i + 1)
            }
            Button { creating = true } label: {
                HStack(spacing: 16) {
                    Image(systemName: "plus").font(.title2.weight(.semibold)).foregroundStyle(Theme.accent)
                        .frame(width: 60, height: 60)
                        .overlay(RoundedRectangle(cornerRadius: 18).stroke(Theme.accent.opacity(0.6), style: StrokeStyle(lineWidth: 2, dash: [6, 5])))
                    VStack(alignment: .leading, spacing: 3) {
                        Text(tr("Nouvelle playlist", "New playlist")).font(.headline)
                        Text(tr("Un voyage, un menu, un projet", "A trip, a menu, a project")).font(.subheadline).foregroundStyle(.secondary)
                    }
                    Spacer()
                }
                .contentShape(.rect)
            }
            .buttonStyle(PressStyle())
            .appear(3)
        case .places:
            let placed = saves.filter { $0.place != nil }
            if placed.isEmpty {
                emptyNote("📍", tr("Aucun lieu pour l'instant", "No places yet"), tr("Quand une vidéo cite un lieu, il apparaît ici et sur le globe.", "When a video mentions a place, it shows up here and on the globe."))
            }
            ForEach(placed.prefix(100)) { s in
                NavigationLink(value: s.id) {
                    PlaylistRow(emoji: store.playlist(s.category).emoji, name: s.place?.name ?? "", detail: s.displayTitle)
                }
                .buttonStyle(PressStyle()).appear()
            }
        case .favorites, .recent:
            let list = tab == .favorites ? saves.filter(\.favorite) : Array(saves.prefix(20))
            if list.isEmpty {
                if tab == .favorites { emptyNote("⭐", tr("Pas encore de favoris", "No favorites yet"), tr("Touche l'étoile d'une trouvaille pour la garder sous la main ici.", "Tap the star on a find to keep it handy here.")) }
                else { emptyNote("🕘", tr("Rien de récent", "Nothing recent"), tr("Ce que tu ranges arrive ici, le plus récent en haut.", "What you save lands here, newest on top.")) }
            }
            ForEach(list) { s in
                NavigationLink(value: s.id) { SaveRow(save: s) }.buttonStyle(PressStyle()).appear()
            }
        }
    }

    @ViewBuilder
    private func menu(_ p: Playlist) -> some View {
        Button(tr("Renommer ou changer l'emoji", "Rename or change emoji"), systemImage: "pencil") { editing = p }
        Button(tr("Ajout automatique et conditions", "Auto-add and conditions"), systemImage: "bolt") { editing = p }
        ShareLink(item: playlistText(p, store.library.saves(in: p.id))) { Label(tr("Partager", "Share"), systemImage: "square.and.arrow.up") }
        Button(tr("Supprimer", "Delete"), systemImage: "trash", role: .destructive) { deleting = p }
    }

    private func emptyNote(_ emoji: String, _ title: String, _ text: String) -> some View {
        VStack(spacing: 8) {
            Text(emoji).font(.system(size: 44))
            Text(title).font(.headline)
            Text(text).font(.subheadline).foregroundStyle(.secondary).multilineTextAlignment(.center)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 20)
    }
}

/// La liste partagée telle quelle : un titre, puis un lien par ligne.
func playlistText(_ p: Playlist?, _ saves: [Save]) -> String {
    let head = p.map { "\($0.emoji) \($0.name)" } ?? tr("🔖 Mes trouvailles", "🔖 My finds")
    return ([head] + saves.prefix(200).map { "• \($0.displayTitle)\($0.isExample ? "" : "\n  " + $0.url)" }).joined(separator: "\n")
}

/// Une playlist en ligne : son emoji en tuile, son nom, ses comptes.
struct PlaylistRow: View {
    let emoji: String
    let name: String
    let detail: String
    var tint: Color?
    /// Une des envies choisies au départ.
    var starred = false

    var body: some View {
        HStack(spacing: 16) {
            EmojiTile(emoji: emoji, tint: tint)
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(name).font(.headline).lineLimit(1)
                    if starred {
                        Text(tr("Pour toi", "For you")).font(.caption2.weight(.bold)).foregroundStyle(Theme.accent)
                            .padding(.horizontal, 7).padding(.vertical, 2).background(Theme.accent.opacity(0.13), in: .capsule)
                    }
                }
                Text(detail).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .contentShape(.rect)
    }
}

struct StartStep {
    let title: String
    let hint: String
    let done: Bool
    let action: (() -> Void)?
}

/// « Pour bien démarrer » : quatre petits pas, l'anneau avance.
struct StartChecklist: View {
    let steps: [StartStep]
    let dismiss: () -> Void

    var body: some View {
        let done = steps.filter(\.done).count
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 14) {
                Gauge(value: Double(done), in: 0...Double(steps.count)) { EmptyView() } currentValueLabel: { Text("\(done)/\(steps.count)").font(.caption) }
                    .gaugeStyle(.accessoryCircularCapacity).tint(Theme.accent)
                VStack(alignment: .leading, spacing: 2) {
                    Text(done == steps.count ? tr("Tout est prêt", "All set") : tr("Pour bien démarrer", "Getting started")).font(.headline)
                    Text(done == steps.count ? tr("Bonnes trouvailles !", "Happy finding!") : tr("Encore \(steps.count - done) petits pas.", "\(steps.count - done) small steps to go."))
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Spacer()
                Button(action: dismiss) { Image(systemName: "xmark").foregroundStyle(.secondary).frame(width: 32, height: 32) }
                    .buttonStyle(.plain).accessibilityLabel(tr("Masquer", "Hide"))
            }
            if done < steps.count {
                ForEach(steps.indices, id: \.self) { i in
                    let st = steps[i]
                    Button { st.action?() } label: {
                        HStack(spacing: 14) {
                            Image(systemName: st.done ? "checkmark.circle.fill" : "\(i + 1).circle")
                                .font(.title2).foregroundStyle(st.done ? .green : .secondary)
                                .frame(width: 44)
                            VStack(alignment: .leading, spacing: 1) {
                                Text(st.title).font(.subheadline.weight(.semibold)).strikethrough(st.done)
                                Text(st.hint).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.leading)
                            }
                            Spacer()
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .disabled(st.done)
                }
            }
        }
        .padding(16).card()
    }
}

/// « Tu avais gardé ça » : une trouvaille oubliée remise sous les yeux.
struct RediscoverCard: View {
    @Environment(Store.self) private var store
    let save: Save
    let namespace: Namespace.ID
    let dismiss: () -> Void

    var body: some View {
        let p = store.playlist(save.category)
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 14) {
                Thumb(save: save, emoji: p.emoji, tint: p.hex).frame(width: 76, height: 96).clipShape(.rect(cornerRadius: 14))
                VStack(alignment: .leading, spacing: 3) {
                    Text(tr("Tu avais gardé ça", "You saved this")).font(.footnote.weight(.bold)).foregroundStyle(Theme.accent)
                    Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2)
                    Text(tr("Rangé \(ageLabel(save.createdAt))", "Saved \(ageLabel(save.createdAt))") + " · \(p.emoji) \(p.name)")
                        .font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                }
                Spacer(minLength: 0)
                Button(action: dismiss) { Image(systemName: "xmark").foregroundStyle(.secondary).frame(width: 32, height: 32) }
                    .buttonStyle(.plain).accessibilityLabel(tr("Pas maintenant", "Not now"))
            }
            HStack(spacing: 8) {
                NavigationLink(value: save.id) { Label(tr("Revoir", "Look again"), systemImage: "arrow.counterclockwise") }
                    .buttonStyle(.glassProminent)
                Menu {
                    ForEach(store.playlists) { other in
                        Button("\(other.emoji) \(other.name)") { store.move([save.id], to: other.id); dismiss() }
                    }
                } label: { Label(tr("Ranger ailleurs", "Move it"), systemImage: "folder") }
                    .buttonStyle(.glass)
            }
        }
        .padding(14).card()
        .matchedTransitionSource(id: save.id, in: namespace)
    }
}

struct WeekRecapCard: View {
    let saves: Int
    let places: Int
    let top: Playlist?
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack {
                VStack(alignment: .leading, spacing: 6) {
                    Text(tr("Cette semaine", "This week")).font(.footnote.weight(.semibold)).foregroundStyle(.secondary)
                    Text(countsLine(saves, places)).font(.title3.bold())
                    if let top { Text(tr("Surtout dans \(top.emoji) \(top.name)", "Mostly in \(top.emoji) \(top.name)")).font(.footnote).foregroundStyle(.secondary) }
                }
                Spacer()
                Image(systemName: "chevron.right").foregroundStyle(.tertiary)
            }
            .padding(16).card()
        }
        .buttonStyle(PressStyle())
    }
}
