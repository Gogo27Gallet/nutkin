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
    @AppStorage("chestPick") private var chestPick = ""
    @AppStorage("revealed") private var revealed = ""
    @State private var streakOpen = false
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
                    hero(real)
                    // départ déjà lancé : une fine barre, pas un bloc de plus
                    if !checklistDismissed { startProgress(real) }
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
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { streakOpen = true } label: { FlameLabel(streak: lib.game.currentStreak()) }
                }
            }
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
        // « 5 adresses trouvées ! » : une vidéo récente à plusieurs lieux, fêtée une seule fois
        .task(id: revealKey(real)) { reveal(real) }
        .sheet(isPresented: $streakOpen) { StreakSheet() }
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
            StartStep(title: tr("Créer ta réserve", "Set up your stash"), hint: tr("Fait.", "Done."), done: true, action: nil),
            StartStep(title: tr("Découvrir Nutkin", "Discover Nutkin"), hint: tr("Fait : tu connais le geste.", "Done: you know the move."), done: true, action: nil),
            StartStep(title: tr("Partage ta première vidéo", "Share your first video"), hint: tr("Partager, puis Nutkin, depuis TikTok, Insta ou YouTube", "Share, then Nutkin, from TikTok, Insta or YouTube"), done: !real.isEmpty) { howTo = true },
            StartStep(title: tr("Essaie la carte", "Try the map"), hint: tr("Tes lieux sur le globe", "Your places on the globe"), done: mapVisited) { openMap() },
            StartStep(title: tr("Crée une playlist", "Create a playlist"), hint: tr("Un voyage, un menu, un projet", "A trip, a menu, a project"), done: store.playlists.contains { $0.slug.isEmpty && !$0.isInbox }) { creating = true },
        ]
    }

    /// Un seul gros bloc à la fois : le bilan, puis le coffre du jour, le défi du week-end, sinon l'import.
    @ViewBuilder private func hero(_ real: [Save]) -> some View {
        let lib = store.library
        let game = lib.game
        let chest = chestSave(Shot.name == nil ? real : lib.saves)
        let story: WeekStory? = real.isEmpty || !game.recapReady() ? nil : Game.recapKey().map { lib.weekStory($0, atlas: Atlas.bundled) }.flatMap { $0.saves.count >= 2 ? $0 : nil }
        let weekend = Game.isWeekend()
        let challenge = weekend && (game.challengeDone() || real.contains { $0.doneAt == nil && !$0.placed.isEmpty })
        if let story {
            StoryCard { store.moment = .recap(story) }
        } else if let chest, game.chestReady() {
            chestCard(chest, opened: false)
        } else if challenge {
            ChallengeCard(done: game.challengeDone()) { path.append(HomeRoute.todo) }
        } else if let chest {
            chestCard(chest, opened: true)
        } else if real.isEmpty && !importHidden {
            importCard
        }
    }

    private func chestCard(_ s: Save, opened: Bool) -> some View {
        ChestCard(save: s, playlist: store.playlist(s.category), opened: opened, open: {
            chestPick = "\(Game.epochDay(Date())):\(s.id.uuidString)"
            rediscovered = (rediscovered.split(separator: ",").map(String.init).filter { $0 != s.id.uuidString }.suffix(199) + [s.id.uuidString]).joined(separator: ",")
            store.openChest()
        }, see: { path.append(s.id) })
        .id(s.id)
        .matchedTransitionSource(id: s.id, in: zoom)
    }

    /// Une trouvaille d'au moins un jour, la même toute la journée : d'abord celles jamais ressorties.
    private func chestSave(_ real: [Save]) -> Save? {
        let pick = chestPick.split(separator: ":").map(String.init)
        if pick.count == 2, pick[0] == String(Game.epochDay(Date())) { return real.first { $0.id.uuidString == pick[1] } }
        let old = real.filter { Date().timeIntervalSince($0.createdAt) >= 86_400 }
        let seen = rediscovered.split(separator: ",").map(String.init)
        return old.filter { !seen.contains($0.id.uuidString) }.min { $0.createdAt < $1.createdAt }
            ?? old.min { (seen.firstIndex(of: $0.id.uuidString) ?? -1) < (seen.firstIndex(of: $1.id.uuidString) ?? -1) }
    }

    @ViewBuilder private func startProgress(_ real: [Save]) -> some View {
        let all = steps(real)
        let done = all.filter(\.done).count
        if let next = all.first(where: { !$0.done }) {
            StartProgress(done: done, total: all.count, next: next.title, open: { next.action?() }) { withAnimation { checklistDismissed = true } }
        }
    }

    private func revealKey(_ real: [Save]) -> String {
        "\(real.count).\(real.prefix(10).reduce(0) { $0 + $1.placed.count }).\(store.locating.count)"
    }

    private func reveal(_ real: [Save]) {
        guard Shot.name == nil, store.moment == nil else { return }
        let seen = revealed.split(separator: ",").map(String.init)
        for s in real where Date().timeIntervalSince(s.createdAt) < 2 * 86_400 && !seen.contains(s.id.uuidString) {
            let places = s.spots.compactMap(\.place)
            if places.count < 2 || store.locating.contains(s.id) { continue }
            revealed = (seen.suffix(99) + [s.id.uuidString]).joined(separator: ",")
            store.moment = .reveal(places.map { RevealPin(name: $0.name, lat: $0.lat, lon: $0.lon) }, emoji: store.playlist(s.category).emoji, save: s.id)
            break
        }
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
                        PlaylistRow(emoji: p.emoji, pics: coverSaves(list), name: p.name, detail: countsLine(list.count, list.filter { $0.place != nil }.count), tint: Theme.color(p.hex),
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
    /// Les images de la playlist (4 au plus) : sa couverture.
    var pics: [Save] = []
    let name: String
    let detail: String
    var tint: Color?
    /// Une des envies choisies au départ.
    var starred = false

    var body: some View {
        HStack(spacing: 16) {
            if pics.isEmpty { EmojiTile(emoji: emoji, tint: tint) } else { PlaylistCover(pics: pics, emoji: emoji) }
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
