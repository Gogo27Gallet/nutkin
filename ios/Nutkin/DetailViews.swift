import NutkinCore
import SwiftUI

struct DetailView: View {
    @Environment(Store.self) private var store
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    let id: UUID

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
                    if let place = save.place {
                        Button {
                            if let u = URL(string: "http://maps.apple.com/?q=\(place.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? "")&ll=\(place.lat),\(place.lon)") { openURL(u) }
                        } label: {
                            Label(tr("\(place.name) dans Plans", "\(place.name) in Maps"), systemImage: "mappin.and.ellipse")
                        }
                        .buttonStyle(.glass)
                    }
                    TextField(tr("Une note pour toi…", "A note to self…"), text: binding(save, \.note), axis: .vertical)
                        .padding(14).card(radius: 16)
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
                        Button { openURL(u) } label: { Label(tr("Ouvrir", "Open"), systemImage: "play.fill") }
                            .buttonStyle(.glassProminent)
                    }
                }
                .padding(.horizontal, 20)
            }
        }
        .ownsBottom()
        .sensoryFeedback(.success, trigger: save.doneAt != nil)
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
    }

    private var results: [Save] {
        let q = TextFold.fold(query)
        let all = store.library.active.sorted { $0.createdAt > $1.createdAt }
        guard !q.isEmpty else { return all }
        return all.filter { s in
            TextFold.fold([s.title, s.caption, s.author, s.note, s.place?.name ?? "", store.playlist(s.category).name, s.platform.label].joined(separator: " ")).contains(q)
        }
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
