import AuthenticationServices
import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

struct OwnGoal: Hashable { let emoji: String; let name: String }

/// Les étapes d'Android : bienvenue, prénom, provenance et statistiques, envies, geste, globe, préparation, offre.
struct OnboardingView: View {
    @Environment(Store.self) private var store
    @Environment(Backup.self) private var backup
    @Environment(\.webAuthenticationSession) private var web
    @State private var pickingFile = false
    @State private var explainDrive = false
    /// Google connecté dès le premier écran : la page sauvegarde n'a plus rien à demander.
    @State private var connected = false
    @State private var page = ["onboardingname": 1, "onboardingabout": 2, "onboardingbackup": 3, "onboardinggoals": 4, "onboardinggesture": 5,
                              "onboardingglobe": 6, "onboardingallow": 7, "onboardingsetup": 8][Shot.name ?? ""] ?? 0
    @State private var forward = true
    @State private var name = ""
    @State private var goals: [String] = []
    @State private var own: [OwnGoal] = []
    @State private var paywall = false
    @State private var notifications = WeekendIdeas.on
    @State private var trying = false
    @State private var link = ""
    @State private var looking = false
    @State private var linkProblem = false
    @State private var win: UUID?

    private let last = 8

    var body: some View {
        VStack(spacing: 0) {
            if page > 0 {
                HStack(spacing: 12) {
                    Button { go(page == 4 && connected ? 2 : page - 1) } label: { Image(systemName: "chevron.left").font(.headline).frame(width: 44, height: 44) }
                        .buttonStyle(.plain).glassEffect(.regular.interactive(), in: .circle)
                        .accessibilityLabel(tr("Retour", "Back"))
                    ProgressView(value: Double(page), total: Double(last)).tint(Theme.accent)
                }
                .padding(.horizontal, 16)
            }
            ZStack {
                switch page {
                case 0: welcome
                case 1: namePage
                case 2: AboutPage { go(connected ? 4 : 3) }
                case 3: backupPage
                case 4: goalsPage
                case 5: gesturePage
                case 6: globePage
                case 7: allowPage
                default: SetupPage(goals: goals, own: own) { paywall = true }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .transition(.asymmetric(insertion: .move(edge: forward ? .trailing : .leading).combined(with: .opacity),
                                    removal: .opacity))
            .id(page)
        }
        .nutkinBackground()
        .sheet(isPresented: $paywall, onDismiss: {
            Analytics.shared.log("onboarding_done", ["goals": .list(goals.sorted()), "custom_goals": .number(own.count)])
            store.onboarded = true
        }) { PaywallView(from: "onboarding") }
        // où l'on s'arrête, et le temps passé sur chaque étape
        .onChange(of: page, initial: true) { old, new in
            if old != new { Analytics.shared.disappear("onboarding_\(stepName(old))") }
            Analytics.shared.log("onboarding_step", ["step": .text(stepName(new))])
            Analytics.shared.appear("onboarding_\(stepName(new))")
        }
        .onDisappear { Analytics.shared.disappear("onboarding_\(stepName(page))") }
        .sensoryFeedback(.selection, trigger: page)
        .sensoryFeedback(.selection, trigger: goals)
    }

    private func stepName(_ i: Int) -> String {
        ["welcome", "name", "about", "backup", "goals", "gesture", "globe", "allow", "setup"][min(max(i, 0), 8)]
    }

    private func go(_ to: Int) {
        forward = to > page
        hideKeyboard()
        withAnimation(.spring(duration: 0.45, bounce: 0.2)) { page = to }
    }

    private func scaffold<C: View>(_ button: String, enabled: Bool = true, _ next: @escaping () -> Void, @ViewBuilder _ content: () -> C) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) { content() }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20).padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.immediately)
        .safeAreaInset(edge: .bottom) { PrimaryButton(button, enabled: enabled, action: next) }
    }

    private func heading(_ title: String, _ subtitle: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.system(.largeTitle, design: .serif).bold())
            Text(subtitle).foregroundStyle(.secondary)
        }
        .appear(0, scrolls: false)
    }

    // MARK: - pages

    private var welcome: some View {
        GeometryReader { geo in
            VStack(spacing: 12) {
                Spacer(minLength: 0)
                EmojiHero(size: min(300, max(150, geo.size.height - 505)))
                Spacer(minLength: 0)
                Text(tr("Partage. Nutkin range.", "Share it. Nutkin sorts it."))
                    .font(.system(size: 36, weight: .bold, design: .serif)).multilineTextAlignment(.center)
                Text(tr("Garde ce que tu vois sur TikTok, Instagram et YouTube. Retrouve-le en un instant, et même sur une carte.",
                        "Keep what you find on TikTok, Instagram and YouTube. Find it again in a second, even on a map."))
                    .multilineTextAlignment(.center).foregroundStyle(.secondary)
                PrimaryButton(tr("Commencer", "Get started")) { acceptTerms(); go(1) }.padding(.horizontal, -20).padding(.top, 8).padding(.bottom, -8)
                if Backup.google != nil {
                    googleButton
                    Text(tr("Facultatif, sans créer de compte", "Optional, no account to create")).font(.caption).foregroundStyle(.secondary)
                }
                if backup.syncing { ProgressView(tr("Je retrouve tes trouvailles…", "Getting your finds back…")).font(.footnote) }
                if !backup.problem.isEmpty { Text(backup.problem).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center) }
                Button(tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file")) { pickingFile = true }
                    .font(.footnote).foregroundStyle(.secondary).buttonStyle(PressStyle())
                    .fileImporter(isPresented: $pickingFile, allowedContentTypes: [.json]) { result in
                        if case .success(let url) = result { acceptTerms(); Task { await startWithFile(url) } }
                    }
                AcceptLine()
            }
            .padding(.horizontal, 20).padding(.bottom, 8)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    private var googleButton: some View {
        Button { explainDrive = true } label: { GoogleButtonLabel(tr("Sauvegarder avec Google Drive", "Back up with Google Drive")) }
            .buttonStyle(PressStyle())
            .disabled(backup.syncing)
            .driveExplainer($explainDrive) { acceptTerms(); Task { await startWithGoogle() } }
    }

    // ce qui existe déjà revient et on ne refait rien ; sinon on continue, connecté
    private func startWithGoogle() async {
        await backup.connectDrive(web)
        guard backup.kind == .drive, backup.problem.isEmpty else { return }
        let first = await backup.accountFirstName()
        if name.isEmpty, !first.isEmpty { name = first; store.firstName = first }
        await afterRestore()
    }

    private func startWithFile(_ url: URL) async {
        await backup.useFile(url)
        guard backup.kind == .file, backup.problem.isEmpty else { return }
        await afterRestore()
    }

    private func afterRestore() async {
        while backup.syncing { try? await Task.sleep(for: .milliseconds(200)) }
        if store.library.saves.contains(where: { !$0.isExample }) {
            store.ensurePlaylists()
            store.onboarded = true
        } else {
            connected = true
            go(1)
        }
    }

    private var namePage: some View {
        scaffold(name.trimmingCharacters(in: .whitespaces).isEmpty ? tr("Passer", "Skip") : tr("Continuer", "Continue"), {
            store.firstName = String(name.trimmingCharacters(in: .whitespaces).prefix(24))
            go(2)
        }) {
            heading(tr("Comment je t'appelle ?", "What should I call you?"), tr("Juste pour te parler comme il faut.", "Just so I can talk to you properly."))
            TextField(tr("Ton prénom", "Your first name"), text: $name)
                .textContentType(.givenName).textInputAutocapitalization(.words).submitLabel(.next)
                .font(.title3)
                .padding(16).background(Theme.card, in: .rect(cornerRadius: 18))
                .onSubmit { store.firstName = String(name.trimmingCharacters(in: .whitespaces).prefix(24)); go(2) }
            if !name.trimmingCharacters(in: .whitespaces).isEmpty {
                Text(tr("Enchanté, \(name.trimmingCharacters(in: .whitespaces)).", "Nice to meet you, \(name.trimmingCharacters(in: .whitespaces)).")).font(.headline)
            }
            ThemeChoice()
        }
    }

    private var goalsPage: some View {
        scaffold(tr("Continuer", "Continue"), enabled: !goals.isEmpty || !own.isEmpty, { go(5) }) {
            heading(store.firstName.isEmpty ? tr("Qu'est-ce que tu aimes garder ?", "What do you like to save?") : tr("Qu'est-ce que tu aimes garder, \(store.firstName) ?", "What do you like to save, \(store.firstName)?"),
                    tr("Choisis tout ce qui te parle. Je crée tes playlists avec ça.", "Pick everything that speaks to you. I'll build your playlists from it."))
            ForEach(Array(DefaultCollections.goals.enumerated()), id: \.element.key) { i, d in
                OptionCard(emoji: d.emoji, title: d.goal, subtitle: d.hint, selected: goals.contains(d.key)) {
                    hideKeyboard()
                    withAnimation(.bouncy) { if let at = goals.firstIndex(of: d.key) { goals.remove(at: at) } else { goals.append(d.key) } }
                }
                .appear(i + 1, scrolls: false)
            }
            ForEach(own, id: \.self) { g in
                OptionCard(emoji: g.emoji, title: g.name, subtitle: tr("Ta playlist à toi", "Your own playlist"), selected: true) {
                    withAnimation(.bouncy) { own.removeAll { $0 == g } }
                }
            }
            AddOwnGoal { g in
                if !own.contains(where: { $0.name.caseInsensitiveCompare(g.name) == .orderedSame }) { withAnimation(.bouncy) { own.append(g) } }
            }
        }
    }

    private var firstPlaylist: (emoji: String, name: String, key: String) {
        let d = DefaultCollections.ordered(goals)[0]
        return (d.emoji, d.name, d.key)
    }

    @ViewBuilder private var gesturePage: some View {
        if trying || win != nil { tryPage }
        else {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    heading(tr("Partage, c'est rangé", "Share, and it's sorted"),
                            tr("Dans n'importe quelle app : Partager, Nutkin. La playlist est proposée toute seule, tu la touches et c'est rangé.", "In any app: Share, Nutkin. The playlist is suggested for you, tap it and it's saved."))
                    ShareDemoView(emoji: firstPlaylist.emoji, playlist: firstPlaylist.name, key: firstPlaylist.key)
                        .frame(maxWidth: .infinity).appear(3, scrolls: false)
                }
                .padding(.horizontal, 20).padding(.vertical, 16)
            }
            .safeAreaInset(edge: .bottom) {
                VStack(spacing: 0) {
                    PrimaryButton(tr("Essayer avec une vraie vidéo", "Try it with a real video")) { withAnimation(.smooth) { trying = true } }
                    later(tr("Plus tard", "Later"))
                }
            }
        }
    }

    private func later(_ label: String) -> some View {
        Button(label) { go(6) }.font(.headline).foregroundStyle(.secondary).frame(maxWidth: .infinity, minHeight: 44).buttonStyle(PressStyle())
    }

    /// La première victoire en moins d'une minute : coller un lien et voir ce que Nutkin en tire.
    private var tryPage: some View {
        let save = win.flatMap { id in store.library.saves.first { $0.id == id } }
        let done = save != nil && !looking
        return ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let save, done {
                    heading(tr("C'est rangé !", "Saved!"), tr("Voilà ce que ça donne, et ça prend deux secondes depuis n'importe quelle app.", "That's how it looks, and it takes two seconds from any app."))
                    winCard(save)
                } else {
                    heading(tr("Colle une vidéo", "Paste a video"), tr("Dans TikTok, Insta ou YouTube : Partager, puis Copier le lien. Reviens et colle-le ici.", "In TikTok, Insta or YouTube: Share, then Copy link. Come back and paste it here."))
                    TextField("https://…", text: $link)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .padding(16).background(Theme.card, in: .rect(cornerRadius: 18))
                        .accessibilityLabel(tr("Lien de la vidéo", "Video link"))
                        .onSubmit { tryLink() }
                    if looking { ProgressView().frame(maxWidth: .infinity).padding(.top, 8) }
                    if linkProblem {
                        Text(tr("Je ne trouve pas de lien. Copie celui d'une vidéo TikTok, Insta ou YouTube.", "I can't find a link. Copy one from a TikTok, Insta or YouTube video."))
                            .font(.footnote).foregroundStyle(.red)
                    }
                }
            }
            .padding(.horizontal, 20).padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.immediately)
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 0) {
                PrimaryButton(done ? tr("Continuer", "Continue") : looking ? tr("Je regarde ta vidéo…", "Looking at your video…") : link.isEmpty ? tr("Coller le lien", "Paste the link") : tr("Ranger", "Save it"), enabled: !looking) {
                    if done { go(6); return }
                    if link.isEmpty { link = (UIPasteboard.general.string ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
                    if !link.isEmpty { tryLink() }
                }
                if !done { later(tr("Passer", "Skip")) }
            }
        }
        .overlay { if done, let save { WinBurst().id(save.id) } }
        .sensoryFeedback(.success, trigger: done)
    }

    private func winCard(_ save: Save) -> some View {
        let p = store.playlist(save.category)
        let places = save.spots.isEmpty ? (save.place.map { [$0.name] } ?? []) : save.spots.map(\.name)
        return VStack(alignment: .leading, spacing: 10) {
            Thumb(save: save, emoji: p.emoji, tint: p.hex).frame(maxWidth: .infinity).frame(height: 190).clipShape(.rect(cornerRadius: 14))
            Text(save.displayTitle).font(.headline).lineLimit(2)
            Text(tr("Dans \(p.emoji) \(p.name)", "In \(p.emoji) \(p.name)")).font(.subheadline.weight(.bold)).foregroundStyle(Theme.accent).appear(3, scrolls: false)
            ForEach(Array(places.prefix(5).enumerated()), id: \.offset) { i, name in
                Text("📍 \(name)").appear(i + 5, scrolls: false)
            }
            Text("+1 🌰").font(.title3.bold()).foregroundStyle(Theme.accent).appear(8, scrolls: false)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(14).card()
        .appear(1, scrolls: false)
    }

    private func tryLink() {
        guard !looking else { return }
        hideKeyboard()
        linkProblem = false
        store.start(goals: goals, custom: own.map { ($0.emoji, $0.name) })
        var id: UUID?
        switch store.add(link: link, pro: true) {
        case .added(let i), .duplicate(let i): id = i
        default: linkProblem = true
        }
        guard let id else { return }
        looking = true
        win = id
        Task {
            // le temps de l'aperçu et des lieux, sans faire attendre plus de 12 secondes
            for _ in 0..<60 where store.enriching.contains(id) { try? await Task.sleep(for: .milliseconds(200)) }
            looking = false
            Analytics.shared.feature("first_win")
        }
    }

    private var globePage: some View {
        GlobeTour { go(7) }
    }

    // facultatif : où garder une copie, ou retrouver celle d'un autre appareil
    private var backupPage: some View {
        scaffold(tr("Continuer", "Continue"), { go(4) }) {
            CloudHero()
            heading(tr("Retrouve tout, partout", "Find everything, everywhere"),
                    tr("Facultatif : garde une copie dans ton Drive et retrouve tout sur un autre appareil.", "Optional: keep a copy in your Drive and get everything back on another device."))
            BackupOnboarding()
        }
    }

    // ce que l'app demanderait plus tard, demandé maintenant
    private var allowPage: some View {
        scaffold(tr("Continuer", "Continue"), { go(8) }) {
            heading(tr("Une dernière chose", "One last thing"),
                    tr("Facultatif. Tu peux changer d'avis à tout moment dans Moi.", "Optional. You can change your mind any time in Me."))
            VStack(alignment: .leading, spacing: 10) {
                Text("🔔 Notifications").font(.headline)
                Text(tr("Vendredi des adresses à tester, samedi de quoi regarder.", "Places to try on Friday, something to watch on Saturday."))
                    .font(.footnote).foregroundStyle(.secondary)
                if notifications {
                    Label(tr("Activées", "On"), systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                } else {
                    Button(tr("Autoriser", "Allow")) {
                        Task {
                            notifications = await WeekendIdeas.set(true, library: store.library)
                            if notifications { Analytics.shared.feature("weekend_ideas") }
                        }
                    }
                    .buttonStyle(.glass)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(16).card()
        }
    }
}

private struct OptionCard: View {
    let emoji: String
    let title: String
    let subtitle: String
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 14) {
                EmojiTile(emoji: emoji, size: 46)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline).multilineTextAlignment(.leading)
                    Text(subtitle).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
                Image(systemName: selected ? "checkmark.circle.fill" : "circle").font(.title3).foregroundStyle(selected ? Theme.accent : .secondary)
                    .contentTransition(.symbolEffect(.replace))
            }
            .padding(12)
            .background(selected ? Theme.accent.opacity(0.13) : Theme.card, in: .rect(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(selected ? Theme.accent : .clear, lineWidth: 2))
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// « Ajouter le tien » : la carte s'ouvre en champ, avec le choix de l'emoji.
private struct AddOwnGoal: View {
    let add: (OwnGoal) -> Void
    @State private var open = false
    @State private var text = ""
    @State private var emoji = "✨"
    @State private var picked = false
    @FocusState private var typing: Bool

    var body: some View {
        if open {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    TextField(tr("Ex. : Mangas, Déco, Vins nature", "E.g. Manga, Decor, Natural wines"), text: $text)
                        .focused($typing).submitLabel(.done).onSubmit(submit)
                        .onChange(of: text) { _, v in if !picked, let g = EmojiGuess.forName(v) { emoji = g } }
                        .padding(14).background(Theme.card, in: .rect(cornerRadius: 16))
                    Button(action: submit) { Image(systemName: text.isEmpty ? "xmark" : "checkmark").font(.headline).frame(width: 44, height: 44) }
                        .buttonStyle(.plain).glassEffect(.regular.interactive(), in: .circle)
                        .accessibilityLabel(text.isEmpty ? tr("Fermer", "Close") : tr("Ajouter", "Add"))
                }
                EmojiChooser(emoji: $emoji) { picked = true; typing = false }
            }
        } else {
            Button { withAnimation(.smooth) { open = true }; typing = true } label: {
                HStack(spacing: 14) {
                    Image(systemName: "plus").font(.headline).foregroundStyle(.white).frame(width: 46, height: 46).background(Theme.accent, in: .circle)
                    Text(tr("Ajouter le tien", "Add your own")).font(.headline)
                    Spacer()
                }
                .padding(12).background(Theme.card, in: .rect(cornerRadius: 22))
            }
            .buttonStyle(PressStyle())
        }
    }

    private func submit() {
        let name = text.trimmingCharacters(in: .whitespaces)
        if !name.isEmpty { add(OwnGoal(emoji: emoji, name: String(name.prefix(32)))) }
        typing = false
        text = ""; emoji = "✨"; picked = false
        withAnimation(.smooth) { open = false }
    }
}

/// L'accueil : la pile au centre, les playlists qui viennent se ranger autour. Que des emojis, aucune photo.
struct EmojiHero: View {
    var size: CGFloat = 300
    @State private var shown = false
    private let tiles: [(String, CGFloat, CGFloat, Double)] = [
        ("🍝", -0.36, -0.28, -10), ("🧳", 0.34, -0.32, 9), ("🍷", -0.39, 0.12, 7),
        ("🏃", 0.38, 0.08, -8), ("🎵", -0.17, 0.38, -5), ("💡", 0.22, 0.36, 11),
    ]

    var body: some View {
        ZStack {
            Circle().fill(Theme.accent.opacity(0.10)).frame(width: size * 0.74, height: size * 0.74)
            if let path = Bundle.main.path(forResource: "Logo", ofType: "png"), let img = UIImage(contentsOfFile: path) {
                Image(uiImage: img).resizable().frame(width: size * 0.4, height: size * 0.4)
                    .clipShape(.rect(cornerRadius: size * 0.09))
                    .shadow(color: .black.opacity(0.18), radius: 18, y: 10)
                    .scaleEffect(shown ? 1 : 0.6)
                    .animation(.spring(duration: 0.6, bounce: 0.45), value: shown)
            }
            ForEach(Array(tiles.enumerated()), id: \.offset) { i, t in
                Text(t.0).font(.system(size: size * 0.11))
                    .frame(width: size * 0.2, height: size * 0.2)
                    .card(radius: size * 0.06)
                    .rotationEffect(.degrees(shown ? t.3 : 0))
                    .offset(x: shown ? t.1 * size : 0, y: shown ? t.2 * size : 0)
                    .opacity(shown ? 1 : 0)
                    .animation(.spring(duration: 0.7, bounce: 0.35).delay(0.15 + Double(i) * 0.07), value: shown)
                    .phaseAnimator([0.0, i % 2 == 0 ? -7.0 : 7.0]) { v, y in v.offset(y: y) } animation: { _ in .easeInOut(duration: 1.8 + Double(i) * 0.15) }
            }
        }
        .frame(width: size, height: size)
        .onAppear { shown = true }
        .accessibilityHidden(true)
    }
}

private struct TourStop: Identifiable {
    let id: Int
    let lat: Double
    let lon: Double
    let emoji: String
    let title: String
    let place: String
}

/// « Tes lieux, sur un globe » : la caméra fait le tour de six trouvailles.
private struct GlobeTour: View {
    let next: () -> Void
    @State private var flight = Flight(lat: 30, lon: 0)
    @State private var current: Int?
    @State private var touring = true

    private var stops: [TourStop] {
        [
            TourStop(id: 0, lat: 38.71, lon: -9.14, emoji: "🧳", title: tr("Lisbonne en 3 jours", "Lisbon in 3 days"), place: tr("Lisbonne, Portugal", "Lisbon, Portugal")),
            TourStop(id: 1, lat: 48.86, lon: 2.38, emoji: "🍷", title: tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), place: tr("Paris 11e", "Paris 11th")),
            TourStop(id: 2, lat: 41.9, lon: 12.5, emoji: "🍝", title: tr("Les vraies pâtes au citron", "Real lemon pasta"), place: tr("Rome, Italie", "Rome, Italy")),
            TourStop(id: 3, lat: 35.66, lon: 139.7, emoji: "☕", title: tr("Le café caché de Shibuya", "The hidden café in Shibuya"), place: tr("Tokyo, Japon", "Tokyo, Japan")),
            TourStop(id: 4, lat: 36.27, lon: -121.8, emoji: "🚐", title: tr("Road trip sur la côte", "Coastal road trip"), place: tr("Big Sur, Californie", "Big Sur, California")),
            TourStop(id: 5, lat: 44.84, lon: -0.57, emoji: "🏃", title: tr("Boucle de 5 km sur les quais", "5K loop along the river"), place: "Bordeaux"),
        ]
    }

    private static let ids = (0..<6).map { _ in UUID() }

    /// Date fixe : sinon chaque image referait les épingles.
    private var pins: [Save] {
        stops.map { s in
            Save(id: Self.ids[s.id], url: "tour:\(s.id)", platform: .web, title: s.title, category: "tour\(s.id)",
                 place: Place(name: s.place, lat: s.lat, lon: s.lon), createdAt: Date(timeIntervalSince1970: 0))
        }
    }

    var body: some View {
        GlobeMap(groups: MapCluster.groups(pins, distance: 0), selected: current.map { Self.ids[$0] }, flight: flight,
                 emojis: Dictionary(uniqueKeysWithValues: stops.map { ("tour\($0.id)", $0.emoji) }),
                 onDistance: { _ in },
                 onTap: { g in
                     guard let i = Self.ids.firstIndex(of: g.saves[0].id) else { return }
                     touring = false
                     fly(stops[i])
                 })
        .ignoresSafeArea()
        .simultaneousGesture(DragGesture(minimumDistance: 4).onChanged { _ in touring = false })
        .safeAreaInset(edge: .top) {
            VStack(alignment: .leading, spacing: 4) {
                Text(tr("Tes lieux, sur un globe", "Your places, on a globe")).font(.system(.title, design: .serif).bold())
                Text(tr("Chaque vidéo avec un lieu devient une épingle. Tourne, incline, zoome : il est à toi.", "Every video with a place becomes a pin. Spin it, tilt it, zoom: it's yours."))
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            .padding(16).frame(maxWidth: .infinity, alignment: .leading)
            .glassEffect(.regular, in: .rect(cornerRadius: 24))
            .padding(.horizontal, 12).padding(.top, 8)
        }
        .safeAreaInset(edge: .bottom) {
            VStack(spacing: 10) {
                if let i = current {
                    HStack(spacing: 12) {
                        EmojiTile(emoji: stops[i].emoji, size: 54)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(stops[i].title).font(.subheadline.weight(.semibold)).lineLimit(2)
                            Text("📍 \(stops[i].place)").font(.footnote).foregroundStyle(Theme.accent)
                        }
                        Spacer(minLength: 0)
                    }
                    .padding(10).glassEffect(.regular, in: .rect(cornerRadius: 22))
                    .padding(.horizontal, 20)
                    .id(i)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
                PrimaryButton(tr("Continuer", "Continue"), action: next)
            }
        }
        .task {
            try? await Task.sleep(for: .seconds(1))
            var i = 0
            while touring && !Task.isCancelled {
                fly(stops[i % stops.count])
                try? await Task.sleep(for: .seconds(3.6))
                i += 1
            }
        }
    }

    private func fly(_ s: TourStop) {
        flight = Flight(id: flight.id + 1, lat: s.lat, lon: s.lon, distance: 4_000_000)
        withAnimation(.bouncy) { current = s.id }
    }
}

/// Les playlists se créent, puis des vidéos d'exemple volent s'y ranger : c'est ce que fera l'app (Setup d'Android).
private struct SetupPage: View {
    @Environment(Store.self) private var store
    let goals: [String]
    let own: [OwnGoal]
    let next: () -> Void
    @State private var done = false

    private var spec: SortSpec {
        let chosen = goals.compactMap { DefaultCollections.def($0) }
        let defs = chosen.isEmpty && own.isEmpty ? DefaultCollections.goals.filter { DefaultCollections.fallbackKeys.contains($0.key) } : chosen
        var lists = defs.map { SortList(emoji: $0.emoji, name: $0.name, photos: SortSpec.photos($0.key)) }
        lists += own.map { SortList(emoji: $0.emoji, name: $0.name, photos: SortSpec.photos("style")) }
        lists = Array(lists.prefix(8))
        lists.append(SortList(emoji: Playlist.inbox.emoji, name: Playlist.inbox.name, photos: SortSpec.photos("inspirations")))
        return SortSpec(lists: lists, counts: lists.indices.map { $0 == lists.count - 1 ? 3 : 9 }, duration: 4.5)
    }

    var body: some View {
        SortStage(spec: spec, title: { d in d ? tr("C'est prêt", "It's ready") : tr("Je range tes premières vidéos", "Sorting your first videos") },
                  onDone: { done = true }) {
            PrimaryButton(tr("Continuer", "Continue"), action: next).padding(.horizontal, -20)
        }
        .task { store.start(goals: goals, custom: own.map { ($0.emoji, $0.name) }) }
    }
}

/// Clair ou sombre, choisi dès le début (blanc par défaut).
struct ThemeChoice: View {
    @AppStorage("theme") private var theme = "light"

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Tu préfères", "You prefer")).font(.subheadline.weight(.semibold)).foregroundStyle(.secondary)
            HStack(spacing: 12) {
                card(false)
                card(true)
            }
        }
        .sensoryFeedback(.selection, trigger: theme)
    }

    private func card(_ dark: Bool) -> some View {
        let on = theme == (dark ? "dark" : "light")
        let paper = dark ? Color.black : Color.white
        let block = dark ? Color(red: 0.11, green: 0.11, blue: 0.12) : Color(red: 0.956, green: 0.956, blue: 0.96)
        let ink = dark ? Color.white : Color.black
        return Button {
            withAnimation(.smooth) { theme = dark ? "dark" : "light" }
            Analytics.shared.log("theme", ["mode": .text(theme)])
        } label: {
            VStack(spacing: 10) {
                VStack(alignment: .leading, spacing: 7) {
                    Capsule().fill(ink).frame(width: 52, height: 7)
                    RoundedRectangle(cornerRadius: 8).fill(block).frame(height: 30)
                    RoundedRectangle(cornerRadius: 8).fill(block).frame(height: 30)
                }
                .padding(12)
                .background(paper, in: .rect(cornerRadius: 16))
                .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(on ? Theme.accent : Theme.line, lineWidth: on ? 3 : 1) }
                Label(dark ? tr("Sombre", "Dark") : tr("Clair", "Light"), systemImage: on ? "checkmark.circle.fill" : "circle")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(on ? Theme.accent : Color.secondary)
            }
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

/// Les confettis de la première victoire.
private struct WinBurst: View {
    @State private var t = 0.0
    var body: some View {
        Confetti(progress: t, count: 60).onAppear { withAnimation(.linear(duration: 2)) { t = 1 } }
    }
}
