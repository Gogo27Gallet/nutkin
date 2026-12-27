import NutkinCore
import SwiftUI

/// La feuille « Ranger dans Nutkin » d'Android : aperçu de la vidéo, playlist déjà choisie (tri automatique),
/// puces pour changer (un toucher range), nouvelle playlist, puis « Ranger ».
/// Elle sert dans la feuille de partage, et dans l'app quand le partage arrive par elle.
@MainActor
@Observable
final class ShareModel {
    enum Phase: Equatable { case ready, limit, noLink, saved, failed }

    private(set) var phase: Phase = .ready
    private(set) var duplicate = false
    private(set) var title = ""
    private(set) var author = ""
    private(set) var thumbnail: String? = nil
    private var place: Place? = nil
    private var music = ""
    private var transcript = ""
    private var caption = ""
    private(set) var loading = true
    private(set) var thinking = false
    private(set) var playlists: [Playlist] = []
    private(set) var selected = DefaultCollections.inboxID
    private(set) var reason = ""
    private(set) var problem = ""
    var url: String?
    private var raw: String
    private var text: String
    private var library: Library
    private var picked = false
    private var created: Playlist? = nil
    private let deliver: (PendingShare) throws -> Void
    /// Rien en commun avec l'app : elle s'ouvrira après le choix pour enregistrer.
    let opensApp: Bool

    /// `preferred` : la playlist touchée dans les suggestions d'iOS.
    init(url: String?, text: String, preferred: String? = nil, snapshot: ShareSnapshot, opensApp: Bool = false, deliver: @escaping (PendingShare) throws -> Void) {
        var lib = snapshot.library
        if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }
        library = lib
        raw = url ?? ""
        self.url = url.map(Links.normalize)
        self.text = text
        self.deliver = deliver
        self.opensApp = opensApp
        playlists = lib.playlists
        if let preferred, lib.playlists.contains(where: { $0.id == preferred }) {
            selected = preferred
            picked = true
        }
        guard let link = self.url else { phase = .noLink; loading = false; return }
        if snapshot.urls.contains(link) { duplicate = true }
        else if !snapshot.pro && !Shared.limitOff && snapshot.realCount >= Library.freeLimit { phase = .limit }
        title = text.replacingOccurrences(of: raw, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    /// L'aperçu de la vidéo (titre et hashtags) : c'est lui qui permet de choisir la playlist.
    func load() async {
        guard let url, phase == .ready else { loading = false; return }
        sort()
        if let m = await Fetcher.metadata(for: url) {
            if let t = m.title, !t.isEmpty { title = t }
            author = m.author ?? ""
            thumbnail = m.image
            place = m.place
            music = m.music
            transcript = m.transcript
            caption = m.caption ?? ""
            sort()
        }
        loading = false
        await think()
    }

    private var everything: String {
        [title, text.replacingOccurrences(of: raw, with: " ")].joined(separator: " ")
    }

    /// Le tri par mots, immédiat.
    private func sort() {
        guard !picked else { return }
        let place = Shared.places.find(everything)?.name
        guard let m = library.suggest(everything, place: place, sorter: Shared.sorter) else { return }
        select(m.id)
        reason = m.reason
    }

    /// Puis l'IA, si une clé est là : elle comprend le sens, pas seulement les mots.
    private func think() async {
        guard !picked, phase == .ready, Assistant.on else { return }
        thinking = true
        defer { thinking = false }
        do {
            let local = selected == DefaultCollections.inboxID ? nil : selected
            if let m = try await Assistant.pick(text: everything, url: url, library: library, local: local), !picked, phase == .ready {
                select(m.id)
                reason = Assistant.reason(m.p)
            }
        } catch {
            problem = (error as? Assistant.Failure)?.message ?? ""
        }
    }

    /// Choisit, en ajoutant à la liste la playlist « à la demande » si elle n'existe pas encore.
    private func select(_ id: String) {
        if id.hasPrefix("v:"), let def = DefaultCollections.def(String(id.dropFirst(2))) {
            var p = Playlist(def); p.id = id
            var all = library.playlists
            all.insert(p, at: max(0, all.count - 1))
            playlists = all
        } else {
            playlists = library.playlists
        }
        selected = id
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
        guard let url, phase == .ready else { return }
        var share = PendingShare(url: url, text: text, category: selected, title: title.isEmpty ? nil : title,
                                 author: author.isEmpty ? nil : author, thumbnail: thumbnail, newPlaylist: created, place: place)
        share.music = music.isEmpty ? nil : music
        share.transcript = transcript.isEmpty ? nil : transcript
        share.caption = caption.isEmpty ? nil : caption
        // rien n'a été choisi et l'IA n'a pas fini (ou rien n'a parlé) : l'app triera elle-même
        if !picked && (thinking || selected == DefaultCollections.inboxID) { share.category = nil }
        do { try deliver(share); phase = .saved } catch { phase = .failed }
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
                VStack(spacing: 12) {
                    Spacer()
                    FlyToPlaylist(emoji: model.selectedPlaylist.emoji, thumbnail: model.thumbnail)
                    Text(tr("Rangé", "Saved")).serifTitle()
                    Text(tr("dans \(model.selectedPlaylist.name)", "in \(model.selectedPlaylist.name)")).foregroundStyle(.secondary)
                    Spacer()
                }
                .frame(maxWidth: .infinity)
                .padding(24)
                    .task {
                        await Suggestions.donate(model.selectedPlaylist)
                        // assez long pour voir la trouvaille arriver dans sa playlist
                        try? await Task.sleep(for: .seconds(model.opensApp ? 1.6 : 2.3))
                        close(true)
                    }
            case .limit: confirm("🌰", tr("Tes 30 places gratuites sont prises", "Your 30 free spots are taken"), tr("Ouvre Nutkin pour passer à Pro.", "Open Nutkin to go Pro."))
            case .noLink: confirm("🔗", tr("Aucun lien trouvé", "No link found"), tr("Partage l'adresse d'une vidéo ou d'une page.", "Share the address of a video or a page."))
            case .failed:
                confirm("⚠️", tr("Pas enregistré", "Not saved"), tr("Le lien est copié : ouvre Nutkin et touche « Garder un lien ».", "The link is copied: open Nutkin and tap “Save a link”."))
                    .onAppear { UIPasteboard.general.string = model.url }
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
        ScrollView {
            VStack(alignment: .leading, spacing: 18) {
                preview
                VStack(alignment: .leading, spacing: 8) {
                    Text(model.duplicate ? tr("Déjà gardée. La déplacer ?", "Already saved. Move it?") : tr("Touche une playlist pour ranger", "Tap a playlist to save"))
                        .font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
                    Flow(spacing: 8) {
                        ForEach(model.playlists) { p in
                            Chip(label: p.name, emoji: p.emoji, selected: p.id == model.selected) {
                                naming = false
                                withAnimation(.smooth) { model.choose(p.id); model.save() }
                            }
                        }
                        Chip(label: tr("Nouvelle", "New"), symbol: "plus", selected: creating) {
                            withAnimation(.smooth) { creating.toggle() }
                            naming = creating
                        }
                    }
                    if model.thinking {
                        Label(tr("L'IA regarde la vidéo…", "AI is looking at the video…"), systemImage: "sparkles")
                            .font(.footnote.weight(.medium)).foregroundStyle(.secondary)
                    } else if !model.reason.isEmpty {
                        Label(tr("Choisie d'après \(model.reason)", "Picked from \(model.reason)"), systemImage: "sparkles")
                            .font(.footnote.weight(.medium)).foregroundStyle(Theme.accent)
                    } else if !model.problem.isEmpty {
                        Label(model.problem, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(.secondary)
                    }
                }
                if creating { creator }
            }
            .padding(.horizontal, 20).padding(.vertical, 12)
        }
        .safeAreaInset(edge: .bottom) {
            let p = model.selectedPlaylist
            PrimaryButton(model.duplicate ? tr("Déplacer dans \(p.emoji) \(p.name)", "Move to \(p.emoji) \(p.name)") : tr("Ranger dans \(p.emoji) \(p.name)", "Save to \(p.emoji) \(p.name)")) {
                naming = false
                withAnimation(.smooth) { model.save() }
            }
        }
        .scrollDismissesKeyboard(.immediately)
    }

    private var creator: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                TextField(tr("Nom de la playlist", "Playlist name"), text: $name)
                    .focused($naming).submitLabel(.done)
                    .padding(14).background(Theme.card, in: .rect(cornerRadius: 16))
                    .onChange(of: name) { _, v in if !emojiPicked, let g = EmojiGuess.forName(v) { emoji = g } }
                Button(tr("Créer et ranger", "Create and save")) {
                    naming = false
                    withAnimation(.smooth) {
                        model.create(name: name, emoji: emoji)
                        model.save()
                        creating = false
                    }
                }
                .buttonStyle(.glassProminent)
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            EmojiChooser(emoji: $emoji) { emojiPicked = true; naming = false }
        }
    }

    private var preview: some View {
        HStack(alignment: .top, spacing: 14) {
            ZStack {
                Rectangle().fill(Theme.soft)
                Image(systemName: "play.fill").foregroundStyle(.tertiary)
                if let t = model.thumbnail, let u = URL(string: t) {
                    RemoteImage(url: u)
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
            PrimaryButton("OK") { close(false) }
        }
        .padding(24)
    }
}

/// La trouvaille s'envole vers sa playlist, qui rebondit : « +1 🌰 ».
private struct FlyToPlaylist: View {
    let emoji: String
    let thumbnail: String?
    @State private var fly = 0.0
    @State private var bounce = 1.0
    @State private var landed = false
    @State private var started = false

    var body: some View {
        ZStack(alignment: .top) {
            Text(emoji).font(.system(size: 46)).frame(width: 88, height: 88)
                .background(Theme.card, in: .rect(cornerRadius: 26))
                .scaleEffect(bounce).padding(.top, 4)
            Color.clear.frame(width: 68, height: 88).modifier(Flight(progress: fly, card: card))
                .padding(.top, 76)
            Text("+1 🌰").font(.title2.weight(.heavy)).foregroundStyle(Theme.accent)
                .offset(x: 66, y: landed ? 4 : 34).opacity(landed ? 1 : 0)
        }
        .frame(height: 170)
        .sensoryFeedback(.impact, trigger: started)
        .sensoryFeedback(.success, trigger: landed)
        .task {
            try? await Task.sleep(for: .milliseconds(350))
            started = true
            withAnimation(.easeInOut(duration: 0.62)) { fly = 1 }
            try? await Task.sleep(for: .milliseconds(620))
            bounce = 1.35
            withAnimation(.spring(duration: 0.5, bounce: 0.6)) { bounce = 1 }
            withAnimation(.easeOut(duration: 0.4)) { landed = true }
        }
    }

    private var card: some View {
        ZStack {
            Theme.card
            if let t = thumbnail, let u = URL(string: t) {
                AsyncImage(url: u) { $0.resizable().scaledToFill() } placeholder: { Text("🎬").font(.title) }
            } else {
                Text("🎬").font(.title)
            }
        }
        .frame(width: 68, height: 88).clipShape(.rect(cornerRadius: 14))
        .shadow(color: .black.opacity(0.25), radius: 10, y: 5)
    }

    /// La trajectoire en arc, image par image.
    private struct Flight<Card: View>: ViewModifier, Animatable {
        var progress: Double
        let card: Card
        var animatableData: Double { get { progress } set { progress = newValue } }

        func body(content: Content) -> some View {
            content.overlay {
                card
                    .scaleEffect(1 - 0.78 * progress)
                    .rotationEffect(.degrees(-8 + 26 * progress))
                    .offset(x: sin(progress * .pi) * 46, y: -progress * 76)
                    .opacity(progress >= 1 ? 0 : progress > 0.85 ? (1 - progress) / 0.15 : 1)
            }
        }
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
