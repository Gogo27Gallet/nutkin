import NutkinCore
import SwiftUI

/// La feuille « Ranger dans Nutkin » d'Android : aperçu de la vidéo, playlist déjà choisie (tri automatique),
/// puces pour changer, nouvelle playlist, puis « Ranger ».
@MainActor
@Observable
final class ShareModel {
    enum Phase: Equatable { case ready, duplicate, limit, noLink, saved }

    private(set) var phase: Phase = .ready
    private(set) var title = ""
    private(set) var author = ""
    private(set) var thumbnail: String? = nil
    private(set) var loading = true
    private(set) var playlists: [Playlist] = []
    private(set) var selected = DefaultCollections.inboxID
    private(set) var reason = ""
    var url: String?
    private var text: String
    private var library: Library
    private var picked = false
    private var created: Playlist? = nil

    init(url: String?, text: String) {
        let snapshot = Shared.snapshot()
        var lib = snapshot.library
        if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }
        library = lib
        self.url = url.map(Links.normalize)
        self.text = text
        playlists = lib.playlists
        guard let link = self.url else { phase = .noLink; loading = false; return }
        if snapshot.urls.contains(link) { phase = .duplicate }
        else if !snapshot.pro && !Shared.limitOff && snapshot.realCount >= Library.freeLimit { phase = .limit }
        title = caption(for: url ?? "")
        sort()
    }

    private func caption(for raw: String) -> String {
        text.replacingOccurrences(of: raw, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// L'aperçu de la vidéo (titre et hashtags) : c'est lui qui permet de choisir la playlist.
    func load() async {
        guard let url, phase == .ready else { loading = false; return }
        if let m = await Fetcher.metadata(for: url) {
            if let t = m.title, !t.isEmpty { title = t }
            author = m.author ?? ""
            thumbnail = m.image
            sort()
        }
        loading = false
    }

    /// La liste affichée : « En vrac » à la fin, et la playlist à la demande proposée si elle n'existe pas encore.
    private func sort() {
        guard !picked else { return }
        let full = [title, text].joined(separator: " ")
        let place = Shared.places.find(full)?.name
        playlists = library.playlists
        guard let m = library.suggest(full, place: place, sorter: Shared.sorter) else { return }
        if m.virtual, let def = DefaultCollections.def(m.key) {
            var p = Playlist(def); p.id = m.id
            playlists.insert(p, at: max(0, playlists.count - 1))
        }
        selected = m.id
        reason = m.reason
    }

    func choose(_ id: String) { picked = true; selected = id; reason = "" }

    func create(name: String, emoji: String) {
        let id = library.createPlaylist(name: name, emoji: emoji)
        created = library.playlists.first { $0.id == id }
        playlists = library.playlists
        choose(id)
    }

    var selectedPlaylist: Playlist { playlists.first { $0.id == selected } ?? .inbox }

    func save() {
        guard let url else { return }
        var share = PendingShare(url: url, text: text, category: selected, title: title.isEmpty ? nil : title,
                                 author: author.isEmpty ? nil : author, thumbnail: thumbnail, newPlaylist: created)
        // rien n'a parlé et rien n'a été choisi : l'app retentera avec ses propres aperçus
        if selected == DefaultCollections.inboxID && !picked { share.category = nil }
        try? Inbox.write(share, to: Shared.inbox)
        phase = .saved
    }
}

struct ShareSheet: View {
    @State var model: ShareModel
    /// Ferme la feuille ; `true` après un rangement.
    let close: (Bool) -> Void
    @State private var creating = false
    @State private var name = ""
    @State private var emoji = "✨"
    @State private var emojiPicked = false
    @FocusState private var naming: Bool

    var body: some View {
        VStack(spacing: 0) {
            header
            switch model.phase {
            case .ready: ready
            case .saved:
                confirm(model.selectedPlaylist.emoji, tr("Rangé", "Saved"), tr("dans \(model.selectedPlaylist.name)", "in \(model.selectedPlaylist.name)"))
                    .task { try? await Task.sleep(for: .seconds(1.1)); close(true) }
            case .duplicate: confirm("👌", tr("Déjà rangé", "Already saved"), tr("Tu l'avais déjà gardé.", "You'd already kept it."))
            case .limit: confirm("🌰", tr("Tes 30 places gratuites sont prises", "Your 30 free spots are taken"), tr("Ouvre Nutkin pour passer à Pro.", "Open Nutkin to go Pro."))
            case .noLink: confirm("🔗", tr("Aucun lien trouvé", "No link found"), tr("Partage l'adresse d'une vidéo ou d'une page.", "Share the address of a video or a page."))
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .background(Theme.canvas.ignoresSafeArea())
        .tint(Theme.accent)
        .task { await model.load() }
        .sensoryFeedback(.success, trigger: model.phase == .saved)
    }

    private var header: some View {
        HStack(spacing: 10) {
            if let logo = Bundle.main.path(forResource: "Logo", ofType: "png").flatMap(UIImage.init(contentsOfFile:)) {
                Image(uiImage: logo).resizable().frame(width: 30, height: 30).clipShape(.rect(cornerRadius: 8))
            }
            Text(tr("Ranger dans Nutkin", "Save to Nutkin")).font(.headline)
            Spacer()
            Button { close(false) } label: {
                Image(systemName: "xmark").font(.footnote.weight(.bold)).foregroundStyle(.secondary)
                    .frame(width: 30, height: 30).background(Theme.soft, in: .circle)
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(tr("Fermer", "Close"))
        }
        .padding(.leading, 20).padding(.trailing, 12).padding(.top, 14).padding(.bottom, 6)
    }

    private var ready: some View {
        ScrollViewReader { _ in
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    preview
                    VStack(alignment: .leading, spacing: 8) {
                        Text(tr("Dans quelle playlist ?", "Which playlist?")).font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
                        Flow(spacing: 8) {
                            ForEach(model.playlists) { p in
                                Chip(label: p.name, emoji: p.emoji, selected: p.id == model.selected) { model.choose(p.id) }
                            }
                            Chip(label: tr("Nouvelle", "New"), symbol: "plus", selected: creating) {
                                withAnimation(.smooth) { creating.toggle() }
                                naming = creating
                            }
                        }
                        if !model.reason.isEmpty {
                            Label(tr("Choisie d'après \(model.reason)", "Picked from \(model.reason)"), systemImage: "sparkles")
                                .font(.footnote.weight(.medium)).foregroundStyle(Theme.accent)
                        }
                    }
                    if creating { creator }
                }
                .padding(.horizontal, 20).padding(.vertical, 12)
            }
        }
        .safeAreaInset(edge: .bottom) {
            Button { withAnimation(.smooth) { model.save() } } label: {
                Text(tr("Ranger", "Save")).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8)
            }
            .buttonStyle(.glassProminent)
            .padding(.horizontal, 20).padding(.bottom, 8)
        }
    }

    private var creator: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                TextField(tr("Nom de la playlist", "Playlist name"), text: $name)
                    .focused($naming)
                    .padding(14).background(Theme.card, in: .rect(cornerRadius: 16))
                    .onChange(of: name) { _, v in if !emojiPicked, let g = EmojiGuess.forName(v) { emoji = g } }
                Button(tr("Créer", "Create")) {
                    model.create(name: name, emoji: emoji)
                    name = ""; emoji = "✨"; emojiPicked = false
                    withAnimation(.smooth) { creating = false }
                }
                .buttonStyle(.glassProminent)
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            EmojiChooser(emoji: $emoji) { emojiPicked = true }
        }
    }

    private var preview: some View {
        HStack(alignment: .top, spacing: 14) {
            ZStack {
                Rectangle().fill(Theme.soft)
                Image(systemName: "play.fill").foregroundStyle(.tertiary)
                if let t = model.thumbnail, let u = URL(string: t) {
                    AsyncImage(url: u) { $0.resizable().scaledToFill() } placeholder: { ProgressView() }
                } else if model.loading {
                    ProgressView()
                }
            }
            .frame(width: 84, height: 112)
            .clipShape(.rect(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 6) {
                Text(model.title.isEmpty ? (model.loading ? tr("Je regarde la vidéo…", "Looking at the video…") : (model.url.flatMap(Links.host) ?? "")) : model.title)
                    .font(.subheadline.weight(.semibold)).lineLimit(4)
                Text([model.url.map { Links.platform($0).label } ?? "", model.author].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(.footnote).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer(minLength: 0)
        }
        .padding(12)
        .card()
    }

    private func confirm(_ big: String, _ title: String, _ subtitle: String) -> some View {
        VStack(spacing: 12) {
            Spacer()
            Text(big).font(.system(size: 72)).symbolEffect(.bounce)
            Text(title).serifTitle().multilineTextAlignment(.center)
            Text(subtitle).foregroundStyle(.secondary).multilineTextAlignment(.center)
            Spacer()
            if model.phase != .saved {
                Button { close(false) } label: { Text("OK").font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8) }
                    .buttonStyle(.glassProminent)
            }
        }
        .padding(24)
    }
}

/// Puces à la ligne, comme un paragraphe.
struct Flow: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let w = proposal.width ?? 320
        return CGSize(width: w, height: place(in: w, subviews).height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, p) in zip(subviews, place(in: bounds.width, subviews).points) {
            view.place(at: CGPoint(x: bounds.minX + p.x, y: bounds.minY + p.y), proposal: ProposedViewSize(width: bounds.width, height: nil))
        }
    }

    private func place(in width: CGFloat, _ views: Subviews) -> (points: [CGPoint], height: CGFloat) {
        var points: [CGPoint] = [], x: CGFloat = 0, y: CGFloat = 0, row: CGFloat = 0
        for v in views {
            let s = v.sizeThatFits(ProposedViewSize(width: width, height: nil))
            if x > 0 && x + s.width > width { x = 0; y += row + spacing; row = 0 }
            points.append(CGPoint(x: x, y: y))
            x += s.width + spacing
            row = max(row, s.height)
        }
        return (points, y + row)
    }
}
