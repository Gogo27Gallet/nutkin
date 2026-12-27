import NutkinCore
import SwiftUI

/// Un moment plein écran (bilan, adresses qui tombent), demandé par un écran et dessiné au-dessus de tout.
enum Moment: Equatable {
    case recap(WeekStory)
    case reveal([RevealPin], emoji: String, save: UUID)
}

/// « +1 🌰 », défi réussi, niveau, bilan, adresses trouvées, et Pro proposé juste après une belle réussite. Comme sur Android.
struct Moments: ViewModifier {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    /// Faux quand une feuille ou un autre écran occupe la place : on ne coupe jamais un geste.
    let calm: Bool
    let showOnMap: (UUID) -> Void
    let paywall: () -> Void
    @State private var gained = 0
    @State private var reward = 0
    @State private var toast = false
    @State private var burst = 0.0
    @State private var nudge: String?
    @AppStorage("proNudgeAt") private var nudgedAt = 0.0

    func body(content: Content) -> some View {
        let game = store.library.game
        content
            .overlay(alignment: .top) { FloatingReward(text: "+\(gained) 🌰", trigger: reward).padding(.top, 56) }
            .overlay { moment(game) }
            .overlay(alignment: .top) {
                if toast {
                    ZStack(alignment: .top) {
                        Confetti(progress: burst, count: 70, power: 1.3).ignoresSafeArea()
                        Text(tr("🏆 Défi réussi ! +20 🌰", "🏆 Challenge done! +20 🌰")).font(.headline)
                            .foregroundStyle(Theme.canvas).padding(.horizontal, 20).padding(.vertical, 12).background(Color.primary, in: .capsule)
                            .padding(.top, 12)
                    }
                    .allowsHitTesting(false)
                    .transition(.opacity)
                }
            }
            .animation(.smooth, value: store.moment)
            .sensoryFeedback(.impact(weight: .light), trigger: reward)
            .sensoryFeedback(.success, trigger: toast) { _, on in on }
            .onChange(of: game.acorns) { old, new in
                let delta = new - old
                if delta > 0 && delta < 20 { gained = delta; reward += 1 }
            }
            .onChange(of: game.challengeWeek) { old, new in
                guard new != nil, new != old else { return }
                Task {
                    burst = 0
                    withAnimation(.smooth) { toast = true }
                    withAnimation(.linear(duration: 2.2)) { burst = 1 }
                    try? await Task.sleep(for: .seconds(3.2))
                    withAnimation(.smooth) { toast = false }
                }
            }
            .sheet(isPresented: Binding(get: { nudge != nil }, set: { if !$0 { nudge = nil } })) {
                nudgeSheet.presentationDetents([.height(330)])
            }
    }

    @ViewBuilder private func moment(_ game: Game) -> some View {
        switch store.moment {
        case .recap(let story)?:
            RecapStories(story: story) { store.seeRecap(); store.moment = nil }.transition(.opacity)
        case .reveal(let pins, let emoji, let id)?:
            RevealView(pins: pins, emoji: emoji, see: { store.moment = nil; showOnMap(id) }) {
                store.moment = nil
                praise(tr("\(pins.count) adresses d'un coup !", "\(pins.count) places in one go!"))
            }
            .transition(.opacity)
        case .none:
            if calm && game.pendingLevel != nil && (Shot.name == nil || Shot.name == "levelup") {
                LevelUpOverlay(game: game) {
                    let level = store.library.game.level.name
                    store.acknowledgeLevel()
                    praise(tr("Te voilà \(level) !", "You're now a \(level)!"))
                }
                .transition(.opacity)
            }
        }
    }

    /// Au plus une fois par semaine, et pas avant d'avoir vraiment essayé l'app.
    private func praise(_ what: String) {
        let now = Date().timeIntervalSince1970
        guard !pro.isPro, store.library.saves.filter({ !$0.isExample }).count >= 8, now - nudgedAt >= 7 * 86_400 else { return }
        nudgedAt = now
        nudge = what
    }

    private var nudgeSheet: some View {
        VStack(spacing: 10) {
            Text("✨").font(.largeTitle)
            Text(nudge ?? "").font(.system(.title2, design: .serif).bold())
            Text(tr("Avec Nutkin Pro, ta réserve n'a plus de limite : tout ce que tu gardes reste là.", "With Nutkin Pro your stash has no limit: everything you keep stays."))
                .foregroundStyle(.secondary)
            PrimaryButton(tr("Découvrir Nutkin Pro", "Discover Nutkin Pro")) { nudge = nil; paywall() }.padding(.horizontal, -20).padding(.top, 8)
            Button(tr("Plus tard", "Later")) { nudge = nil }.font(.headline).foregroundStyle(.secondary).frame(minHeight: 44)
        }
        .multilineTextAlignment(.center)
        .padding(24)
    }
}
