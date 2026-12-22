import NutkinCore
import SwiftUI

struct CollectionView: View {
    @Environment(Store.self) private var store
    let category: NutkinCore.Niche
    @State private var todoOnly = false
    @Namespace private var zoom

    var body: some View {
        let all = store.library.saves(in: category.id)
        let shown = todoOnly ? all.filter { $0.doneAt == nil } : all
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    Text("\(all.filter { $0.doneAt != nil }.count) / \(all.count) · \(category.doneLabel)")
                        .font(.subheadline).foregroundStyle(.secondary)
                    Spacer()
                    Toggle(tr("À faire", "To do"), isOn: $todoOnly.animation(.smooth)).toggleStyle(.button).buttonStyle(.glass)
                }
                if let surprise = shown.filter({ $0.doneAt == nil }).randomElement() {
                    NavigationLink(value: surprise.id) {
                        Label(tr("Surprends-moi", "Surprise me"), systemImage: "dice.fill").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.glassProminent)
                }
                SaveGrid(saves: shown, namespace: zoom)
            }
            .padding(20)
        }
        .nutkinBackground()
        .navigationTitle("\(category.emoji) \(category.name)")
        .overlay {
            if shown.isEmpty {
                ContentUnavailableView(tr("Rien ici pour l'instant", "Nothing here yet"), systemImage: category.symbol)
            }
        }
    }
}

struct SaveGrid: View {
    @Environment(Store.self) private var store
    let saves: [Save]
    let namespace: Namespace.ID

    var body: some View {
        LazyVGrid(columns: [GridItem(.flexible(), spacing: 12, alignment: .top), GridItem(.flexible(), alignment: .top)], spacing: 16) {
            ForEach(saves) { save in
                NavigationLink(value: save.id) {
                    VStack(alignment: .leading, spacing: 6) {
                        Thumb(save: save)
                            .frame(height: 200)
                            .frame(maxWidth: .infinity)
                            .clipShape(.rect(cornerRadius: 18))
                            .overlay(alignment: .topTrailing) {
                                if save.doneAt != nil {
                                    Image(systemName: "checkmark.circle.fill").font(.title3).foregroundStyle(.white, .green).padding(8)
                                }
                            }
                        Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2)
                        Text(save.platform.label).font(.caption).foregroundStyle(.secondary)
                    }
                }
                .buttonStyle(.plain)
                .matchedTransitionSource(id: save.id, in: namespace)
                .contextMenu {
                    Button(Categories.by(save.category).doneLabel, systemImage: "checkmark") { store.toggleDone(save.id) }
                    Button(tr("Supprimer", "Delete"), systemImage: "trash", role: .destructive) { store.delete(save.id) }
                }
            }
        }
    }
}

struct DetailView: View {
    @Environment(Store.self) private var store
    @Environment(\.openURL) private var openURL
    @Environment(\.dismiss) private var dismiss
    let id: UUID

    var body: some View {
        if let save = store.library.saves.first(where: { $0.id == id }) {
            content(save)
        } else {
            ContentUnavailableView(tr("Trouvaille supprimée", "Find deleted"), systemImage: "trash")
        }
    }

    private func content(_ save: Save) -> some View {
        let cat = Categories.by(save.category)
        return ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                Thumb(save: save)
                    .frame(height: 360)
                    .frame(maxWidth: .infinity)
                    .backgroundExtensionEffect()
                VStack(alignment: .leading, spacing: 14) {
                    Text(save.displayTitle).font(.system(.title, design: .serif).bold())
                    Text([save.platform.label, save.author].filter { !$0.isEmpty }.joined(separator: " · "))
                        .foregroundStyle(.secondary)
                    Picker("Playlist", selection: binding(save, \.category)) {
                        ForEach(Categories.all + [Categories.inbox]) { Text("\($0.emoji) \($0.name)").tag($0.id) }
                    }
                    .pickerStyle(.menu)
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
                        Label(save.doneAt == nil ? tr("Marquer « \(cat.doneLabel) »", "Mark “\(cat.doneLabel)”") : cat.doneLabel,
                              systemImage: save.doneAt == nil ? "circle" : "checkmark.circle.fill")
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

    var body: some View {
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
        .searchable(text: $query, prompt: tr("Un titre, un lieu, une niche…", "A title, a place, a topic…"))
    }

    private var results: [Save] {
        let q = Sorter.fold(query)
        guard !q.isEmpty else { return store.library.active }
        return store.library.active.filter { s in
            Sorter.fold([s.title, s.author, s.note, s.place?.name ?? "", Categories.by(s.category).name, s.platform.label].joined(separator: " ")).contains(q)
        }
    }
}

struct AddLinkView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @Environment(\.dismiss) private var dismiss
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
            switch store.add(link: link, text: links.count > 1 ? "" : text, pro: pro.isPro) {
            case .limit?: onLimit(); return
            case .duplicate?: if links.count <= 1 { message = tr("Déjà gardé.", "Already saved."); return }
            case .added?: break
            case nil: message = tr("Je ne trouve pas de lien.", "I can't find a link."); return
            }
        }
        dismiss()
    }
}
