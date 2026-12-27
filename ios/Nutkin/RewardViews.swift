import NutkinCore
import SwiftUI

/// Les récompenses à l'écran : flamme, « +1 🌰 », niveau, coffre, défi, départ, bilan. Mêmes cartes que Rewards.kt.

extension Atlas {
    /// Les pays du monde embarqués (countries.tsv).
    static let bundled: Atlas? = Bundle.main.url(forResource: "countries", withExtension: "tsv")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }.map(Atlas.init(tsv:))
}

/// La flamme de la série : grise quand il n'y en a pas, de plus en plus grosse avec les jours.
struct FlameLabel: View {
    let streak: Int

    var body: some View {
        let grow = Double(min(streak, 30)) / 30
        HStack(spacing: 4) {
            Text("🔥").font(.system(size: 16 + 7 * grow))
                .opacity(streak > 0 ? 1 : 0.35)
                .phaseAnimator([1.0, 1.14]) { view, k in view.scaleEffect(streak > 0 ? k : 1) } animation: { _ in .easeInOut(duration: 1.1) }
            Text("\(streak)").font(.subheadline.weight(.bold)).monospacedDigit()
                .foregroundStyle(streak > 0 ? Theme.accent : Color.secondary)
        }
        .accessibilityElement()
        .accessibilityLabel(tr("Série de \(streak) jours", "\(streak) day streak"))
    }
}

/// « +1 🌰 » qui monte et s'efface.
struct FloatingReward: View {
    let text: String
    /// Change à chaque récompense ; 0 = rien.
    let trigger: Int

    var body: some View {
        Text(text).font(.title2.weight(.heavy)).foregroundStyle(Theme.accent)
            .keyframeAnimator(initialValue: Pose(), trigger: trigger) { view, f in
                view.scaleEffect(f.scale).offset(y: f.y).opacity(f.opacity)
            } keyframes: { _ in
                KeyframeTrack(\.opacity) { LinearKeyframe(1, duration: 0.05); LinearKeyframe(1, duration: 0.75); LinearKeyframe(0, duration: 0.35) }
                KeyframeTrack(\.y) { CubicKeyframe(-46, duration: 1.15) }
                KeyframeTrack(\.scale) { SpringKeyframe(1.2, duration: 0.35); LinearKeyframe(1.2, duration: 0.8) }
            }
            .allowsHitTesting(false)
    }

    struct Pose { var opacity = 0.0; var y = 0.0; var scale = 0.7 }
}

/// Plein écran au passage d'un niveau : l'emoji du niveau grandit, confettis, puis « Continuer ».
struct LevelUpOverlay: View {
    let game: Game
    let done: () -> Void
    @State private var grown = false
    @State private var burst = 0.0
    @Environment(\.accessibilityReduceMotion) private var reduce

    var body: some View {
        ZStack {
            Theme.canvas.ignoresSafeArea()
            RadialGradient(colors: [Theme.accent.opacity(0.22), .clear], center: .center, startRadius: 0, endRadius: 420).ignoresSafeArea()
            VStack(spacing: 8) {
                Spacer()
                Text(game.level.emoji).font(.system(size: 140)).scaleEffect(grown || reduce ? 1 : 0.25)
                Text(tr("Niveau supérieur !", "Level up!")).font(.headline).foregroundStyle(Theme.accent).appear(1, scrolls: false)
                Text(game.level.name).font(.system(.largeTitle, design: .serif).bold()).appear(2, scrolls: false)
                Text(game.next.map { tr("\(game.acorns) 🌰 · prochain niveau à \($0.threshold)", "\(game.acorns) 🌰 · next level at \($0.threshold)") }
                     ?? tr("\(game.acorns) 🌰 · le plus haut niveau", "\(game.acorns) 🌰 · the top level"))
                    .foregroundStyle(.secondary).appear(3, scrolls: false)
                Spacer()
                PrimaryButton(tr("Continuer", "Continue"), action: done)
            }
            .multilineTextAlignment(.center)
            Confetti(progress: burst, origin: UnitPoint(x: 0.5, y: 0.4), count: 90, power: 1.5).ignoresSafeArea()
        }
        .sensoryFeedback(.success, trigger: grown)
        .onAppear {
            withAnimation(.spring(duration: 0.9, bounce: 0.5)) { grown = true }
            if !reduce { withAnimation(.linear(duration: 2.6)) { burst = 1 } }
        }
    }
}

/// Le coffre du jour : une trouvaille oubliée, face cachée ; un tap la retourne comme une carte (+2 🌰).
struct ChestCard: View {
    let save: Save
    let playlist: Playlist
    let opened: Bool
    let open: () -> Void
    let see: () -> Void
    @State private var angle = 0.0
    @State private var reward = 0
    @State private var taps = 0

    var body: some View {
        Button {
            if opened || angle >= 180 { see(); return }
            taps += 1
            open()
            withAnimation(.easeInOut(duration: 0.55)) { angle = 180 } completion: { reward += 1 }
        } label: {
            Color.clear.frame(height: 132).modifier(Flip(angle: angle, front: front, back: back))
        }
        .buttonStyle(PressStyle())
        .overlay(alignment: .topTrailing) { FloatingReward(text: "+2 🌰", trigger: reward).padding(14) }
        .sensoryFeedback(.success, trigger: reward)
        .sensoryFeedback(.impact, trigger: taps)
        .onAppear { if opened { angle = 180 } }
        .accessibilityHint(opened ? tr("Revoir", "Look again") : tr("Ouvrir le coffre", "Open the chest"))
    }

    private var front: some View {
        HStack(spacing: 16) {
            Text("🎁").font(.system(size: 52))
                .phaseAnimator([0.0, -5]) { view, y in view.offset(y: y) } animation: { _ in .easeInOut(duration: 1.1) }
            VStack(alignment: .leading, spacing: 3) {
                Text(tr("Coffre du jour", "Daily chest")).font(.title2.bold())
                Text(tr("Une trouvaille oubliée se cache dedans. Touche pour la retourner.", "A forgotten find is hiding inside. Tap to flip it.")).font(.footnote)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .foregroundStyle(.white)
        .padding(18)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(LinearGradient(colors: [Theme.color(0xFF9A4D), Theme.color(0xD9520A)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 22))
    }

    private var back: some View {
        HStack(spacing: 14) {
            Thumb(save: save, emoji: playlist.emoji, tint: playlist.hex).frame(width: 86, height: 108).clipShape(.rect(cornerRadius: 14))
            VStack(alignment: .leading, spacing: 4) {
                Text(tr("Tu avais gardé ça", "You saved this")).font(.footnote.weight(.bold)).foregroundStyle(Theme.accent)
                Text(save.displayTitle).font(.subheadline.weight(.semibold)).lineLimit(2)
                Text(ageLabel(save.createdAt) + " · " + tr("Touche pour revoir", "Tap to watch again")).font(.footnote).foregroundStyle(.secondary).lineLimit(1)
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .padding(12)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .card()
    }

    /// Les deux faces d'une carte : on change de face à mi-course.
    private struct Flip<Front: View, Back: View>: ViewModifier, Animatable {
        var angle: Double
        let front: Front
        let back: Back
        var animatableData: Double { get { angle } set { angle = newValue } }

        func body(content: Content) -> some View {
            content.overlay {
                ZStack {
                    if angle <= 90 { front }
                    else { back.rotation3DEffect(.degrees(180), axis: (0, 1, 0)) }
                }
            }
            .rotation3DEffect(.degrees(angle), axis: (0, 1, 0), perspective: 0.4)
        }
    }
}

/// Défi du week-end : tester une adresse gardée, +20 noisettes.
struct ChallengeCard: View {
    let done: Bool
    let open: () -> Void

    var body: some View {
        let tint = done ? Color.green : Theme.accent
        Button(action: open) {
            HStack(spacing: 14) {
                Text(done ? "🏆" : "🧭").font(.system(size: 38))
                VStack(alignment: .leading, spacing: 3) {
                    Text(done ? tr("Défi réussi !", "Challenge done!") : tr("Défi du week-end", "Weekend challenge")).font(.headline)
                    Text(done ? tr("+20 🌰 gagnées. Rendez-vous vendredi prochain.", "+20 🌰 earned. See you next Friday.")
                              : tr("Teste 1 adresse gardée avant dimanche soir, puis marque-la « Fait ».", "Try 1 saved address before Sunday night, then mark it done."))
                        .font(.footnote).foregroundStyle(.secondary)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
                if !done { Text("+20 🌰").font(.subheadline.weight(.bold)).foregroundStyle(Theme.accent) }
            }
            .padding(16)
            .background(tint.opacity(0.13), in: .rect(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(tint, lineWidth: 2))
            .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
    }
}

/// Petite ligne « départ déjà lancé » : une barre, le prochain pas, et la croix.
struct StartProgress: View {
    let done: Int
    let total: Int
    let next: String
    let open: () -> Void
    let dismiss: () -> Void
    @State private var shown = 0.0

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(tr("Ton départ : déjà \(done * 100 / total) %", "Your start: already \(done * 100 / total)%")).font(.subheadline.weight(.bold))
                Spacer()
                Button(action: dismiss) { Image(systemName: "xmark").foregroundStyle(.secondary).frame(width: 36, height: 36).contentShape(.rect) }
                    .buttonStyle(.plain).accessibilityLabel(tr("Masquer", "Hide"))
            }
            GeometryReader { geo in
                Capsule().fill(Theme.soft).overlay(alignment: .leading) { Capsule().fill(Theme.accent).frame(width: geo.size.width * shown) }
            }
            .frame(height: 10).padding(.trailing, 10)
            Text(tr("Prochain pas : \(next) →", "Next step: \(next) →")).font(.footnote).foregroundStyle(.secondary)
        }
        .padding(.init(top: 6, leading: 16, bottom: 14, trailing: 6))
        .card()
        .contentShape(.rect)
        .onTapGesture(perform: open)
        .onAppear { withAnimation(.spring(duration: 1.1, bounce: 0.25).delay(0.25)) { shown = Double(done) / Double(total) } }
        .onChange(of: done) { _, d in withAnimation(.spring) { shown = Double(d) / Double(total) } }
    }
}

/// « Ton bilan de la semaine est prêt » : ouvre les stories.
struct StoryCard: View {
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack(spacing: 16) {
                Text("▶").font(.title2).frame(width: 64, height: 64).overlay(Circle().stroke(.white, lineWidth: 3))
                    .phaseAnimator([1.0, 1.08]) { view, k in view.scaleEffect(k) } animation: { _ in .easeInOut(duration: 1.1) }
                VStack(alignment: .leading, spacing: 3) {
                    Text(tr("Ton bilan de la semaine", "Your week in review")).font(.headline)
                    Text(tr("Prêt à regarder, comme une story", "Ready to watch, story style")).font(.footnote)
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .foregroundStyle(.white)
            .padding(18)
            .background(LinearGradient(colors: [Theme.color(0x7B5CFF), Theme.color(0xFF6B8A)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 22))
        }
        .buttonStyle(PressStyle())
    }
}

/// La flamme touchée sur l'accueil : série, gel, rappel.
struct StreakSheet: View {
    @Environment(Store.self) private var store

    var body: some View {
        let game = store.library.game
        let s = game.currentStreak()
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                GameHeader(game: game)
                Text(s == 0 ? tr("Garde une trouvaille, ouvre ton coffre ou coche « Fait » : ta série repart.", "Save a find, open your chest or mark one done to start a streak.")
                            : tr("\(s) jours d'affilée, record : \(game.bestStreak). Un jour raté par semaine est pardonné.", "\(s) days in a row, best: \(game.bestStreak). One missed day a week is forgiven."))
                    .foregroundStyle(.secondary)
                Text(tr("🌰 Garder +1 · Trier +1 · Coffre +2 · Fait +5 · Défi +20", "🌰 Save +1 · Sort +1 · Chest +2 · Done +5 · Challenge +20")).font(.footnote)
                StreakReminderToggle()
            }
            .padding(24)
        }
        .presentationDetents([.medium])
    }
}

/// « Me prévenir avant que ma série s'arrête » : désactivé tant que la personne ne le demande pas.
struct StreakReminderToggle: View {
    @Environment(Store.self) private var store
    @AppStorage("streakReminder") private var on = false

    var body: some View {
        Toggle(isOn: Binding(get: { on }, set: { v in Task { on = await StreakReminder.set(v, game: store.library.game) } })) {
            VStack(alignment: .leading, spacing: 2) {
                Text(tr("Me prévenir avant que ma série s'arrête", "Warn me before my streak ends"))
                Text(tr("Une seule notification, à 19 h, et seulement si besoin", "One notification at 7 pm, only when needed")).font(.caption).foregroundStyle(.secondary)
            }
        }
        .tint(Theme.accent)
    }
}

/// « 🌍 9 pays sur 195 ».
struct WorldCard: View {
    let countries: [String]

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("🌍 " + tr("\(countries.count) pays sur \(Atlas.worldTotal)", "\(countries.count) of \(Atlas.worldTotal) countries")).font(.headline)
            GeometryReader { geo in
                Capsule().fill(Theme.soft).overlay(alignment: .leading) {
                    Capsule().fill(Theme.accent).frame(width: countries.isEmpty ? 0 : max(10, geo.size.width * Double(countries.count) / Double(Atlas.worldTotal)))
                }
            }
            .frame(height: 8)
            Text(countries.isEmpty ? tr("Garde une adresse et ton premier pays s'allume sur le globe.", "Save a place and your first country lights up on the globe.")
                                   : countries.map(Atlas.flag).joined(separator: " "))
                .font(countries.isEmpty ? .footnote : .title2).foregroundStyle(.secondary)
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
    }
}

/// Les trouvailles d'une playlist qui ont une image, les plus récentes d'abord (4 au plus).
func coverSaves(_ saves: [Save]) -> [Save] {
    Array(saves.filter { $0.thumbnail != nil }.sorted { $0.createdAt > $1.createdAt }.prefix(4))
}

/// Couverture faite des images de la playlist, l'emoji en pastille.
struct PlaylistCover: View {
    let pics: [Save]
    let emoji: String
    var size: CGFloat = 60

    var body: some View {
        grid.frame(width: size, height: size).clipShape(.rect(cornerRadius: size * 0.24))
            .overlay(alignment: .bottomTrailing) {
                Text(emoji).font(.system(size: size * 0.2))
                    .frame(width: size * 0.42, height: size * 0.42)
                    .background(Theme.canvas, in: .circle).overlay(Circle().stroke(Theme.line))
                    .offset(x: 5, y: 5)
            }
            .accessibilityHidden(true)
    }

    private func pic(_ i: Int) -> some View {
        Color.clear.overlay { Thumb(save: pics[i], emoji: emoji) }.clipped()
    }

    @ViewBuilder private var grid: some View {
        let gap: CGFloat = 1.5
        switch pics.count {
        case 1: pic(0)
        case 2: HStack(spacing: gap) { pic(0); pic(1) }
        case 3: HStack(spacing: gap) { pic(0); VStack(spacing: gap) { pic(1); pic(2) } }
        default: VStack(spacing: gap) { HStack(spacing: gap) { pic(0); pic(1) }; HStack(spacing: gap) { pic(2); pic(3) } }
        }
    }
}
