import MapKit
import NutkinCore
import SwiftUI

/// Photo de couverture d'une envie, comme sur Android.
private func goalPhoto(_ key: String) -> String {
    switch key {
    case "cuisine": return "photo:pasta"
    case "escapades": return "photo:lisbon"
    case "tables": return "photo:table"
    case "mouvement": return "photo:run"
    case "inspirations": return "photo:coffee"
    default: return "photo:style"
    }
}

struct OwnGoal: Hashable { let emoji: String; let name: String }

/// Les étapes d'Android : bienvenue, prénom, envies, geste, globe, préparation, offre.
struct OnboardingView: View {
    @Environment(Store.self) private var store
    @State private var page = Shot.name == "onboardinggoals" ? 2 : Shot.name == "onboardinggesture" ? 3 : Shot.name == "onboardingsetup" ? 5 : 0
    @State private var forward = true
    @State private var name = ""
    @State private var goals: [String] = []
    @State private var own: [OwnGoal] = []
    @State private var paywall = false

    private let last = 5

    var body: some View {
        VStack(spacing: 0) {
            if page > 0 {
                HStack(spacing: 12) {
                    Button { go(page - 1) } label: { Image(systemName: "chevron.left").font(.headline).frame(width: 44, height: 44) }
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
                case 2: goalsPage
                case 3: gesturePage
                case 4: globePage
                default: SetupPage(goals: goals, own: own) { paywall = true }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .transition(.asymmetric(insertion: .move(edge: forward ? .trailing : .leading).combined(with: .opacity),
                                    removal: .opacity))
            .id(page)
        }
        .nutkinBackground()
        .sheet(isPresented: $paywall, onDismiss: { store.onboarded = true }) { PaywallView() }
        .sensoryFeedback(.selection, trigger: page)
        .sensoryFeedback(.selection, trigger: goals)
    }

    private func go(_ to: Int) {
        forward = to > page
        withAnimation(.spring(duration: 0.45, bounce: 0.2)) { page = to }
    }

    private func scaffold<C: View>(_ button: String, enabled: Bool = true, _ next: @escaping () -> Void, @ViewBuilder _ content: () -> C) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) { content() }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, 20).padding(.vertical, 16)
        }
        .scrollDismissesKeyboard(.interactively)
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
        VStack(spacing: 14) {
            Spacer()
            PolaroidStack()
            Spacer()
            Text(tr("Partage. Nutkin range.", "Share it. Nutkin sorts it."))
                .font(.system(size: 36, weight: .bold, design: .serif)).multilineTextAlignment(.center).appear(2, scrolls: false)
            Text(tr("Garde ce que tu vois sur TikTok, Instagram et YouTube. Retrouve-le en un instant, et même sur une carte.",
                    "Keep what you find on TikTok, Instagram and YouTube. Find it again in a second, even on a map."))
                .multilineTextAlignment(.center).foregroundStyle(.secondary).appear(4, scrolls: false)
            PrimaryButton(tr("Commencer", "Get started")) { go(1) }.appear(6, scrolls: false)
            Text(tr("Sans compte · 100 % sur ton téléphone · sans pub", "No account · 100% on your phone · no ads"))
                .font(.footnote).foregroundStyle(.secondary).appear(8, scrolls: false)
        }
        .padding(.horizontal, 20).padding(.bottom, 8)
    }

    private var namePage: some View {
        scaffold(name.trimmingCharacters(in: .whitespaces).isEmpty ? tr("Passer", "Skip") : tr("Continuer", "Continue"), {
            store.firstName = String(name.trimmingCharacters(in: .whitespaces).prefix(24))
            go(2)
        }) {
            heading(tr("Comment je t'appelle ?", "What should I call you?"), tr("Ton prénom reste sur ton téléphone. Il sert juste à te parler comme il faut.", "Your first name stays on your phone. It's just so I can talk to you properly."))
            TextField(tr("Ton prénom", "Your first name"), text: $name)
                .textContentType(.givenName).textInputAutocapitalization(.words).submitLabel(.next)
                .font(.title3)
                .padding(16).background(Theme.card, in: .rect(cornerRadius: 18))
                .onSubmit { store.firstName = String(name.trimmingCharacters(in: .whitespaces).prefix(24)); go(2) }
            if !name.trimmingCharacters(in: .whitespaces).isEmpty {
                Text(tr("Enchanté, \(name.trimmingCharacters(in: .whitespaces)).", "Nice to meet you, \(name.trimmingCharacters(in: .whitespaces)).")).font(.headline)
            }
        }
    }

    private var goalsPage: some View {
        scaffold(tr("Continuer", "Continue"), enabled: !goals.isEmpty || !own.isEmpty, { go(3) }) {
            heading(store.firstName.isEmpty ? tr("Qu'est-ce que tu aimes garder ?", "What do you like to save?") : tr("Qu'est-ce que tu aimes garder, \(store.firstName) ?", "What do you like to save, \(store.firstName)?"),
                    tr("Choisis tout ce qui te parle. Je crée tes playlists avec ça.", "Pick everything that speaks to you. I'll build your playlists from it."))
            ForEach(Array(DefaultCollections.goals.enumerated()), id: \.element.key) { i, d in
                OptionCard(emoji: d.emoji, title: d.goal, subtitle: d.hint, photo: goalPhoto(d.key), selected: goals.contains(d.key)) {
                    withAnimation(.bouncy) { if let at = goals.firstIndex(of: d.key) { goals.remove(at: at) } else { goals.append(d.key) } }
                }
                .appear(i + 1, scrolls: false)
            }
            ForEach(own, id: \.self) { g in
                OptionCard(emoji: g.emoji, title: g.name, subtitle: tr("Ta playlist à toi", "Your own playlist"), photo: nil, selected: true) {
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

    private var gesturePage: some View {
        scaffold(tr("Continuer", "Continue"), { go(4) }) {
            heading(tr("Partage, c'est rangé", "Share, and it's sorted"),
                    tr("Dans n'importe quelle app : Partager, Nutkin. La playlist est choisie toute seule, tu n'as qu'à toucher « Ranger ».", "In any app: Share, Nutkin. The playlist is picked by itself, you just tap “Save”."))
            ShareDemo(emoji: firstPlaylist.emoji, playlist: firstPlaylist.name, photo: goalPhoto(firstPlaylist.key))
                .frame(maxWidth: .infinity).appear(3, scrolls: false)
        }
    }

    private var globePage: some View {
        GlobeTour { go(5) }
    }
}

struct PrimaryButton: View {
    let title: String
    var enabled = true
    let action: () -> Void

    init(_ title: String, enabled: Bool = true, action: @escaping () -> Void) {
        self.title = title
        self.enabled = enabled
        self.action = action
    }

    var body: some View {
        Button(action: action) { Text(title).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 8) }
            .buttonStyle(.glassProminent)
            .disabled(!enabled)
            .padding(.horizontal, 20).padding(.bottom, 8)
    }
}

private struct OptionCard: View {
    let emoji: String
    let title: String
    let subtitle: String
    let photo: String?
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
                if let photo, let img = DemoImages.image(named: photo) {
                    Image(uiImage: img).resizable().scaledToFill().frame(width: 44, height: 56).clipShape(.rect(cornerRadius: 10))
                        .rotationEffect(.degrees(selected ? 5 : 0))
                }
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
                EmojiChooser(emoji: $emoji) { picked = true }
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
        text = ""; emoji = "✨"; picked = false
        withAnimation(.smooth) { open = false }
    }
}

/// Les polaroïds de l'accueil, qui tombent en place puis respirent.
private struct PolaroidStack: View {
    @State private var shown = false
    private let cards: [(String, Double, CGFloat, CGFloat, String)] = [
        ("photo:lisbon", -13, -92, 8, "🧳"), ("photo:pasta", 11, 92, -6, "🍝"), ("photo:table", -4, -28, 26, "🍷"), ("photo:run", 5, 34, -30, "🏃"),
    ]

    var body: some View {
        ZStack {
            ForEach(Array(cards.enumerated()), id: \.offset) { i, c in
                if let img = DemoImages.image(named: c.0) {
                    VStack(spacing: 8) {
                        Image(uiImage: img).resizable().scaledToFill().frame(width: 140, height: 170).clipShape(.rect(cornerRadius: 10))
                        Capsule().fill(Color(white: 0.85)).frame(width: 70, height: 7)
                    }
                    .padding(9).background(.white, in: .rect(cornerRadius: 16))
                    .shadow(color: .black.opacity(0.18), radius: 12, y: 8)
                    .overlay(alignment: .topTrailing) {
                        Text(c.4).font(.title2).padding(8).background(.white, in: .circle).shadow(radius: 4).offset(x: 12, y: -12)
                    }
                    .rotationEffect(.degrees(shown ? c.1 : 0))
                    .offset(x: shown ? c.2 : 0, y: shown ? c.3 : 500)
                    .animation(.spring(duration: 0.8, bounce: 0.35).delay(Double(i) * 0.12), value: shown)
                }
            }
        }
        .frame(height: 290)
        .phaseAnimator([0.0, -7.0]) { v, y in v.offset(y: y) } animation: { _ in .easeInOut(duration: 2.2) }
        .onAppear { shown = true }
        .accessibilityHidden(true)
    }
}

/// Le geste en boucle : la vidéo, « Partager », la feuille Nutkin avec la playlist déjà choisie, « Rangé ».
private struct ShareDemo: View {
    let emoji: String
    let playlist: String
    let photo: String

    var body: some View {
        PhaseAnimator([0, 1, 2, 3]) { step in
            ZStack(alignment: .bottom) {
                Color.clear.overlay {
                    if let img = DemoImages.image(named: photo) { Image(uiImage: img).resizable().scaledToFill() }
                }
                .clipped()
                VStack(spacing: 14) {
                    Image(systemName: "heart.fill")
                    Image(systemName: "bubble.right.fill")
                    Image(systemName: "arrowshape.turn.up.right.fill")
                        .scaleEffect(step == 1 ? 1.5 : 1)
                        .foregroundStyle(step == 1 ? Theme.accent : .white)
                }
                .font(.title2).foregroundStyle(.white).shadow(radius: 4)
                .frame(maxWidth: .infinity, alignment: .trailing).padding(.trailing, 14).padding(.bottom, 70)
                if step >= 2 {
                    VStack(spacing: 10) {
                        if step == 2 {
                            Text(tr("Ranger dans Nutkin", "Save to Nutkin")).font(.subheadline.weight(.bold))
                            Text("\(emoji) \(playlist)").font(.subheadline.weight(.semibold)).foregroundStyle(.white)
                                .padding(.horizontal, 14).padding(.vertical, 8).background(Theme.accent, in: .capsule)
                            Text(tr("Ranger", "Save")).font(.subheadline.weight(.bold)).foregroundStyle(.white)
                                .frame(maxWidth: .infinity).padding(.vertical, 10).background(Color.black, in: .capsule)
                        } else {
                            Text(emoji).font(.system(size: 44))
                            Text(tr("Rangé", "Saved")).font(.headline)
                            Text(tr("dans \(playlist)", "in \(playlist)")).font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    .padding(16).frame(maxWidth: .infinity)
                    .background(Theme.canvas, in: .rect(cornerRadius: 26))
                    .padding(8)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
        } animation: { step in
            .spring(duration: 0.5, bounce: 0.25).delay(step == 0 ? 1.4 : step == 1 ? 1.2 : step == 2 ? 0.5 : 1.7)
        }
        .frame(width: 210, height: 390)
        .clipShape(.rect(cornerRadius: 34))
        .padding(6)
        .background(.black, in: .rect(cornerRadius: 40))
        .accessibilityElement()
        .accessibilityLabel(tr("Démonstration : Partager, Nutkin, ta playlist, Rangé.", "Demo: Share, Nutkin, your playlist, Saved."))
    }
}

private struct TourStop: Identifiable {
    let id: Int
    let lat: Double
    let lon: Double
    let emoji: String
    let photo: String
    let title: String
    let place: String
}

/// « Tes lieux, sur un globe » : la caméra fait le tour de six trouvailles.
private struct GlobeTour: View {
    let next: () -> Void
    @State private var camera: MapCameraPosition = .camera(MapCamera(centerCoordinate: .init(latitude: 30, longitude: 0), distance: 30_000_000))
    @State private var current: Int?
    @State private var touring = true

    private var stops: [TourStop] {
        [
            TourStop(id: 0, lat: 38.71, lon: -9.14, emoji: "🧳", photo: "photo:lisbon", title: tr("Lisbonne en 3 jours", "Lisbon in 3 days"), place: tr("Lisbonne, Portugal", "Lisbon, Portugal")),
            TourStop(id: 1, lat: 48.86, lon: 2.38, emoji: "🍷", photo: "photo:table", title: tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), place: tr("Paris 11e", "Paris 11th")),
            TourStop(id: 2, lat: 41.9, lon: 12.5, emoji: "🍝", photo: "photo:pasta", title: tr("Les vraies pâtes au citron", "Real lemon pasta"), place: tr("Rome, Italie", "Rome, Italy")),
            TourStop(id: 3, lat: 35.66, lon: 139.7, emoji: "☕", photo: "photo:coffee", title: tr("Le café caché de Shibuya", "The hidden café in Shibuya"), place: tr("Tokyo, Japon", "Tokyo, Japan")),
            TourStop(id: 4, lat: 36.27, lon: -121.8, emoji: "🚐", photo: "photo:roadtrip", title: tr("Road trip sur la côte", "Coastal road trip"), place: tr("Big Sur, Californie", "Big Sur, California")),
            TourStop(id: 5, lat: 44.84, lon: -0.57, emoji: "🏃", photo: "photo:run", title: tr("Boucle de 5 km sur les quais", "5K loop along the river"), place: "Bordeaux"),
        ]
    }

    var body: some View {
        Map(position: $camera) {
            ForEach(stops) { s in
                Annotation(s.place, coordinate: .init(latitude: s.lat, longitude: s.lon)) {
                    Text(s.emoji).font(.title3)
                        .frame(width: 40, height: 40).background(.white, in: .circle)
                        .overlay(Circle().stroke(current == s.id ? Theme.accent : .white, lineWidth: 3))
                        .scaleEffect(current == s.id ? 1.35 : 1)
                        .onTapGesture { touring = false; fly(s) }
                }
                .annotationTitles(.hidden)
            }
        }
        .mapStyle(.hybrid(elevation: .realistic, pointsOfInterest: .excludingAll))
        .mapControlVisibility(.hidden)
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
                if let i = current, let img = DemoImages.image(named: stops[i].photo) {
                    HStack(spacing: 12) {
                        Image(uiImage: img).resizable().scaledToFill().frame(width: 54, height: 70).clipShape(.rect(cornerRadius: 12))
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
        withAnimation(.easeInOut(duration: 1.6)) {
            camera = .camera(MapCamera(centerCoordinate: .init(latitude: s.lat, longitude: s.lon), distance: 4_000_000))
        }
        withAnimation(.bouncy) { current = s.id }
    }
}

/// Les playlists se créent, puis des vidéos d'exemple volent s'y ranger : c'est ce que fera l'app.
private struct SetupPage: View {
    @Environment(Store.self) private var store
    let goals: [String]
    let own: [OwnGoal]
    let next: () -> Void
    @State private var landed = 0
    @State private var flying = false

    private var tiles: [(emoji: String, name: String)] {
        let chosen = DefaultCollections.goals.filter { goals.contains($0.key) }
        var list: [(emoji: String, name: String)] = (chosen.isEmpty && own.isEmpty ? DefaultCollections.goals.filter { DefaultCollections.fallbackKeys.contains($0.key) } : chosen).map { ($0.emoji, $0.name) }
        list += own.map { ($0.emoji, $0.name) }
        list.append((Playlist.inbox.emoji, Playlist.inbox.name))
        return Array(list.prefix(9))
    }

    private let photos = [102, 49, 42, 103, 20, 21, 75, 43, 56, 17, 24, 26, 23, 57, 63, 70, 36, 64]
    private var total: Int { min(photos.count, tiles.count * 2 + 4) }
    private var done: Bool { landed >= total }

    var body: some View {
        GeometryReader { geo in
            let columns = 3
            let cell = CGSize(width: (geo.size.width - 60) / 3, height: 100)
            let top = geo.size.height * 0.44
            VStack(spacing: 0) {
                VStack(spacing: 14) {
                    Gauge(value: Double(landed), in: 0...Double(total)) { EmptyView() } currentValueLabel: {
                        Image(systemName: done ? "checkmark" : "sparkles").font(.title2.bold()).contentTransition(.symbolEffect(.replace))
                    }
                    .gaugeStyle(.accessoryCircularCapacity).tint(Theme.accent).scaleEffect(1.4).padding(.top, 24)
                    Text(done ? tr("C'est prêt", "It's ready") : tr("Je range tes premières vidéos", "Sorting your first videos"))
                        .font(.system(.title, design: .serif).bold()).multilineTextAlignment(.center)
                }
                .frame(height: top, alignment: .top)
                LazyVGrid(columns: Array(repeating: GridItem(.fixed(cell.width), spacing: 10), count: columns), spacing: 10) {
                    ForEach(tiles.indices, id: \.self) { i in
                        let count = (landed + tiles.count - 1 - i) / tiles.count
                        VStack(spacing: 4) {
                            Text(tiles[i].emoji).font(.title)
                            Text(tiles[i].name).font(.caption.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.7)
                            Text("\(count)").font(.caption).foregroundStyle(.secondary).monospacedDigit().contentTransition(.numericText())
                        }
                        .frame(width: cell.width, height: cell.height)
                        .card(radius: 20)
                        .scaleEffect(flying && !done && (landed - 1) % tiles.count == i ? 1.07 : 1)
                        .appear(i, scrolls: false)
                    }
                }
                Spacer(minLength: 0)
            }
            .frame(maxWidth: .infinity)
            .overlay {
                if !done {
                    let i = landed % tiles.count
                    let target = CGPoint(x: 20 + cell.width / 2 + CGFloat(i % columns) * (cell.width + 10),
                                         y: top + cell.height / 2 + CGFloat(i / columns) * (cell.height + 10))
                    if let img = DemoImages.image(photos[landed % photos.count]) {
                        Image(uiImage: img).resizable().scaledToFill()
                            .frame(width: 72, height: 96).clipShape(.rect(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).stroke(.white, lineWidth: 3))
                            .shadow(radius: 8, y: 4)
                            .scaleEffect(flying ? 0.3 : 1)
                            .rotationEffect(.degrees(flying ? 0 : Double((landed * 37) % 30 - 15)))
                            .position(flying ? target : CGPoint(x: geo.size.width / 2, y: top - 70))
                            .id(landed)
                    }
                }
            }
        }
        .safeAreaInset(edge: .bottom) { PrimaryButton(tr("Continuer", "Continue"), enabled: done, action: next) }
        .task {
            store.start(goals: goals, custom: own.map { ($0.emoji, $0.name) })
            try? await Task.sleep(for: .seconds(0.7))
            while landed < total && !Task.isCancelled {
                withAnimation(.easeIn(duration: 0.26)) { flying = true }
                try? await Task.sleep(for: .seconds(0.27))
                flying = false
                withAnimation(.bouncy) { landed += 1 }
                try? await Task.sleep(for: .seconds(0.05))
            }
        }
        .sensoryFeedback(.success, trigger: done)
    }
}
