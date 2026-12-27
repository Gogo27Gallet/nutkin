import NutkinCore
import SwiftUI

struct DetailView: View {
    @Environment(Store.self) private var store
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    let id: UUID
    @State private var cooking = Shot.name == "cook"
    @State private var picking = false
    @State private var reading = false
    @State private var message = ""

    var body: some View { screenBody.tracked("detail") }

    @ViewBuilder private var screenBody: some View {
        if let save = store.library.saves.first(where: { $0.id == id }) {
            content(save)
        } else {
            ContentUnavailableView(tr("Trouvaille supprimée", "Find deleted"), systemImage: "trash")
        }
    }

    private func content(_ save: Save) -> some View {
        let p = store.playlist(save.category)
        let lines = Transcript.parse(save.transcript)
        let recipe = RecipeParser.parse(title: save.title, caption: save.caption, transcript: save.transcript)
        return ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Color.clear.frame(height: 360)
                    .overlay { Thumb(save: save, emoji: p.emoji, tint: p.hex) }
                    .clipped()
                    .backgroundExtensionEffect()
                VStack(alignment: .leading, spacing: 14) {
                    Text(save.displayTitle).font(.system(.title, design: .serif).bold())
                    Text([save.platform.label, save.author].filter { !$0.isEmpty }.joined(separator: " · "))
                        .foregroundStyle(.secondary)
                    Menu {
                        ForEach(store.playlists) { other in
                            Button("\(other.emoji) \(other.name)") { store.move([save.id], to: other.id) }
                        }
                    } label: { Label("\(p.emoji) \(p.name)", systemImage: "chevron.up.chevron.down") }
                    .buttonStyle(.glass)
                    extraPlaylists(save)
                    if let recipe {
                        Button { cooking = true; Analytics.shared.log("cook") } label: {
                            Label(tr("Cuisiner · \(recipe.ingredients.count) ingrédients, \(recipe.steps.count) étapes",
                                     "Cook · \(recipe.ingredients.count) ingredients, \(recipe.steps.count) steps"), systemImage: "frying.pan")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.glassProminent)
                    }
                    if !save.music.isEmpty { music(save.music) }
                    places(save, lines)
                    TextField(tr("Une note pour toi…", "A note to self…"), text: binding(save, \.note), axis: .vertical)
                        .padding(14).card(radius: 16)
                    if !save.isExample && save.url.hasPrefix("http") {
                        Button { reread(save.id) } label: {
                            Label(reading ? tr("Lecture de la vidéo…", "Reading the video…") : tr("Analyser à nouveau la vidéo", "Read the video again"), systemImage: "arrow.clockwise")
                        }
                        .buttonStyle(.glass).disabled(reading)
                        if !message.isEmpty { Text(message).font(.footnote).foregroundStyle(.secondary) }
                    }
                }
                .padding(.horizontal, 20)
            }
            .padding(.bottom, 24)
        }
        .nutkinBackground()
        .ignoresSafeArea(edges: .top)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button(tr("Favori", "Favorite"), systemImage: save.favorite ? "star.fill" : "star") { store.toggleFavorite(save.id) }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if let u = URL(string: save.url), !save.isExample { ShareLink(item: u) }
            }
            ToolbarItem(placement: .topBarTrailing) {
                Button(tr("Supprimer", "Delete"), systemImage: "trash") { store.delete(save.id); dismiss() }
            }
        }
        .safeAreaInset(edge: .bottom) {
            GlassEffectContainer(spacing: 10) {
                HStack(spacing: 10) {
                    Button { withAnimation(.bouncy) { store.toggleDone(save.id) } } label: {
                        Label(save.doneAt == nil ? tr("Marquer « \(p.doneLabel) »", "Mark “\(p.doneLabel)”") : p.doneLabel,
                              systemImage: save.doneAt == nil ? "circle" : "checkmark.circle.fill")
                            .lineLimit(1).minimumScaleFactor(0.7)
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.glass)
                    if !save.isExample, let u = URL(string: save.url) {
                        Button { openURL(u); Analytics.shared.log("open_external", ["site": .text(save.platform.rawValue.lowercased())]) } label: { Label(tr("Ouvrir", "Open"), systemImage: "play.fill") }
                            .buttonStyle(.glassProminent)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .ownsBottom()
        .sensoryFeedback(.success, trigger: save.doneAt != nil)
        .task {
            Analytics.shared.log("save_opened", ["platform": .text(save.platform.rawValue)])
            await store.locate(save.id)
        }
        .fullScreenCover(isPresented: $cooking) {
            if let recipe { CookView(title: save.displayTitle, recipe: recipe, video: save.isExample ? nil : URL(string: save.url)) }
        }
        .sheet(isPresented: $picking) { AlsoPicker(id: save.id).presentationDetents([.medium, .large]) }
    }

    /// La même vidéo peut être à plusieurs endroits : sa playlist principale, et celles cochées ici.
    private func extraPlaylists(_ save: Save) -> some View {
        let extras = store.playlists.filter { save.also.contains($0.id) && $0.id != save.category }
        return Flow(spacing: 8) {
            ForEach(extras) { p in Chip(label: p.name, emoji: p.emoji, selected: true) { picking = true } }
            Chip(label: extras.isEmpty ? tr("Ajouter à une autre playlist", "Add to another playlist") : tr("Modifier", "Edit"), symbol: "plus") { picking = true }
        }
    }

    /// La musique de la vidéo, à retrouver sur Spotify.
    private func music(_ title: String) -> some View {
        Button {
            let q = title.replacingOccurrences(of: "—", with: " ").addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
            if let u = URL(string: "https://open.spotify.com/search/\(q)") { openURL(u); Analytics.shared.log("open_external", ["site": .text("spotify")]) }
        } label: {
            HStack(spacing: 12) {
                Text("🎵").font(.title)
                VStack(alignment: .leading, spacing: 2) {
                    Text(tr("Musique", "Music")).font(.caption).foregroundStyle(.secondary)
                    Text(title).font(.subheadline.weight(.semibold)).lineLimit(2).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                Text(tr("Écouter", "Listen")).font(.subheadline.weight(.semibold)).foregroundStyle(Theme.accent)
            }
            .padding(14).card(radius: 16)
        }
        .buttonStyle(.plain)
    }

    /// Tous les lieux de la vidéo, avec le moment où chacun est cité.
    @ViewBuilder private func places(_ save: Save, _ lines: [TimedLine]) -> some View {
        if save.spots.isEmpty {
            if let place = save.place {
                Button { maps(place.name, place.lat, place.lon) } label: {
                    Label(tr("\(place.name) dans Plans", "\(place.name) in Maps"), systemImage: "mappin.and.ellipse")
                }
                .buttonStyle(.glass)
            }
        } else {
            Text(save.spots.count == 1 ? tr("Le lieu", "The place") : tr("\(save.spots.count) lieux dans la vidéo", "\(save.spots.count) places in the video"))
                .font(.headline)
            ForEach(save.spots) { spot in
                Button { maps(spot.name, spot.lat, spot.lon) } label: {
                    HStack(spacing: 12) {
                        Text(spot.emoji).font(.title2)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(spot.name).font(.subheadline.weight(.semibold)).multilineTextAlignment(.leading)
                            if !spot.address.isEmpty { Text(spot.address).font(.caption).foregroundStyle(.secondary).lineLimit(2).multilineTextAlignment(.leading) }
                            if let at = Transcript.timeOf(spot.name, in: lines) {
                                Text("🕒 " + tr("à \(Transcript.clock(at)) dans la vidéo", "at \(Transcript.clock(at)) in the video"))
                                    .font(.caption).foregroundStyle(Theme.accent)
                            }
                        }
                        Spacer(minLength: 0)
                        Image(systemName: spot.lat == nil ? "magnifyingglass" : "arrow.up.right").font(.footnote).foregroundStyle(.secondary)
                    }
                    .padding(14).card(radius: 16)
                }
                .buttonStyle(.plain)
                .contextMenu {
                    // le dernier reste : la synchro garderait ceux du serveur
                    if save.spots.count > 1 {
                    Button(tr("Retirer ce lieu", "Remove this place"), systemImage: "minus.circle", role: .destructive) {
                        store.update(save.id) { s in
                            s.spots.removeAll { $0.id == spot.id }
                            if s.place == spot.place { s.place = s.spots.compactMap(\.place).first }
                        }
                    }
                    }
                }
            }
        }
    }

    /// Ouvre Plans : à l'endroit trouvé, sinon sur une recherche du nom.
    private func maps(_ name: String, _ lat: Double?, _ lon: Double?) {
        var link = "http://maps.apple.com/?q=\(name.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? "")"
        if let lat, let lon { link += "&ll=\(lat),\(lon)" }
        if let u = URL(string: link) { openURL(u); Analytics.shared.log("directions") }
    }

    private func reread(_ id: UUID) {
        reading = true
        message = ""
        Task {
            let added = await store.reanalyze(id)
            reading = false
            message = switch added {
            case nil: tr("La page de la vidéo n'a pas répondu.", "The video page didn't answer.")
            case 0?: tr("Rien de nouveau dans cette vidéo.", "Nothing new in this video.")
            case 1?: tr("1 lieu ajouté.", "1 place added.")
            case let n?: tr("\(n) lieux ajoutés.", "\(n) places added.")
            }
        }
    }

    private func binding(_ save: Save, _ key: WritableKeyPath<Save, String>) -> Binding<String> {
        Binding(get: { save[keyPath: key] }, set: { v in store.update(save.id) { $0[keyPath: key] = v } })
    }
}

struct SearchView: View {
    @Environment(Store.self) private var store
    @State private var query = ""
    @Namespace private var zoom

    var body: some View { screenBody.tracked("search") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            ScrollView {
                SaveGrid(saves: results, namespace: zoom).padding(20)
            }
            .nutkinBackground()
            .navigationTitle(tr("Chercher", "Search"))
            .navigationDestination(for: UUID.self) { id in
                DetailView(id: id).navigationTransition(.zoom(sourceID: id, in: zoom))
            }
            .overlay { if results.isEmpty && !query.isEmpty { ContentUnavailableView.search(text: query) } }
        }
        .searchable(text: $query, prompt: tr("Un titre, un lieu, une playlist…", "A title, a place, a playlist…"))
        .onChange(of: query) { old, new in
            // une fois par recherche, jamais le texte tapé
            if old.isEmpty && !new.isEmpty { Analytics.shared.log("search") }
        }
    }

    private var results: [Save] {
        let all = store.library.active.sorted { $0.createdAt > $1.createdAt }
        return Search.saves(query, in: store.library, from: all)
    }
}

struct AddLinkView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
    var playlist: String?
    var onLimit: () -> Void
    @State private var text = ""
    @State private var message = ""
    @FocusState private var focused: Bool

    var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                TextField(tr("nike.com ou https://…", "nike.com or https://…"), text: $text, axis: .vertical)
                    .focused($focused)
                    .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .padding(16).card(radius: 18)
                PasteButton(payloadType: String.self) { strings in text = strings.joined(separator: " ") }
                    .buttonBorderShape(.capsule)
                Text(playlist.map { tr("Rangé dans \(store.playlist($0).emoji) \(store.playlist($0).name)", "Saved to \(store.playlist($0).emoji) \(store.playlist($0).name)") }
                     ?? tr("La playlist est choisie toute seule.", "The playlist is picked automatically."))
                    .font(.footnote).foregroundStyle(.secondary)
                if !message.isEmpty { Text(message).font(.footnote).foregroundStyle(.secondary) }
                Spacer()
            }
            .padding(20)
            .navigationTitle(tr("Garder un lien", "Save a link"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(role: .cancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(role: .confirm) { add() }.disabled(Links.first(in: text) == nil)
                }
            }
        }
        .onAppear { focused = true }
    }

    private func add() {
        let links = Links.all(in: text)
        for link in links.count > 1 ? links : [text] {
            switch store.add(link: link, text: links.count > 1 ? "" : text, playlist: playlist, pro: pro.isPro) {
            case .limit?: onLimit(); return
            case .duplicate?: if links.count <= 1 { message = tr("Déjà gardé.", "Already saved."); return }
            case .added?: break
            case nil: message = tr("Je ne trouve pas de lien.", "I can't find a link."); return
            }
        }
        dismiss()
    }
}

/// « Comment ranger » : le geste, et comment mettre Nutkin en tête de la feuille de partage d'iOS.
struct HowToView: View {
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                Section(tr("Ranger une vidéo", "Save a video")) {
                    step("1", tr("Dans TikTok, Insta ou YouTube, touche Partager.", "In TikTok, Insta or YouTube, tap Share."))
                    step("2", tr("Choisis Nutkin. Dans TikTok : « Plus » au bout de la rangée.", "Pick Nutkin. In TikTok: “More” at the end of the row."))
                    step("3", tr("La playlist est proposée : touche-la et c'est rangé.", "The playlist is suggested: tap it and it's saved."))
                    step("4", tr("Si Nutkin s'ouvre, range puis touche « ◀ TikTok » en haut à gauche pour y revenir.", "If Nutkin opens, save, then tap “◀ TikTok” at the top left to go back."))
                }
                Section(tr("Mettre Nutkin en premier", "Put Nutkin first")) {
                    step("1", tr("Sur la feuille de partage d'iPhone, fais défiler la rangée des apps et touche « Plus ».", "On the iPhone share sheet, scroll the app row and tap “More”."))
                    step("2", tr("Touche « Modifier », puis le + vert à côté de Nutkin.", "Tap “Edit”, then the green + next to Nutkin."))
                    step("3", tr("Fais glisser Nutkin tout en haut des favoris.", "Drag Nutkin to the top of favorites."))
                }
                Section {
                    Text(tr("Après un ou deux partages, iOS peut aussi proposer « Nutkin · ta playlist » tout en haut de la feuille de partage. C'est lui qui décide.",
                            "After a share or two, iOS may also suggest “Nutkin · your playlist” at the very top of the share sheet. iOS decides."))
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle(tr("Comment ranger", "How to save"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
        }
    }

    private func step(_ n: String, _ text: String) -> some View {
        Label { Text(text) } icon: { Image(systemName: "\(n).circle.fill").foregroundStyle(Theme.accent) }
    }
}
