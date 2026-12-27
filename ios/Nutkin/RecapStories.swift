import NutkinCore
import SwiftUI

/// Bilan du dimanche, façon stories : on touche à droite pour avancer, à gauche pour revenir.
struct RecapStories: View {
    @Environment(Store.self) private var store
    let story: WeekStory
    let close: () -> Void
    /// Page de départ (captures).
    @State var index = 0
    @State private var progress = 0.0

    private enum Slide { case intro, saves, top, places, end }
    private static let seconds = 4.5

    private var slides: [Slide] {
        var s: [Slide] = [.intro, .saves]
        if story.topCategory != nil { s.append(.top) }
        if story.places > 0 { s.append(.places) }
        s.append(.end)
        return s
    }

    var body: some View {
        let slide = slides[min(index, slides.count - 1)]
        GeometryReader { geo in
            ZStack {
                LinearGradient(colors: colors(slide), startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea()
                content(slide)
                    .id(index)
                    .transition(.asymmetric(insertion: .scale(scale: 0.9).combined(with: .opacity), removal: .opacity))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .padding(.horizontal, 28)
            }
            .contentShape(.rect)
            .onTapGesture { point in
                if point.x < geo.size.width / 3 { go(index - 1) }
                else if index < slides.count - 1 { go(index + 1) }
                else { close() }
            }
        }
        .overlay(alignment: .top) { bars }
        .foregroundStyle(.white)
        .multilineTextAlignment(.center)
        .sensoryFeedback(.selection, trigger: index)
        .task(id: index) {
            var t = Transaction(); t.disablesAnimations = true
            withTransaction(t) { progress = 0 }
            withAnimation(.linear(duration: Self.seconds)) { progress = 1 }
            try? await Task.sleep(for: .seconds(Self.seconds))
            if !Task.isCancelled && index < slides.count - 1 && Shot.name == nil { go(index + 1) }
        }
    }

    private func go(_ i: Int) { withAnimation(.smooth(duration: 0.35)) { index = max(0, i) } }

    private var bars: some View {
        VStack(alignment: .trailing, spacing: 6) {
            HStack(spacing: 4) {
                ForEach(slides.indices, id: \.self) { i in
                    Capsule().fill(.white.opacity(0.3)).frame(height: 4).overlay(alignment: .leading) {
                        GeometryReader { g in Capsule().fill(.white).frame(width: g.size.width * (i < index ? 1 : i == index ? progress : 0)) }
                    }
                }
            }
            Button(action: close) { Image(systemName: "xmark").font(.headline).frame(width: 44, height: 44).contentShape(.rect) }
                .buttonStyle(.plain).accessibilityLabel(tr("Fermer", "Close"))
        }
        .padding(.horizontal, 14).padding(.top, 8)
    }

    private func colors(_ s: Slide) -> [Color] {
        let hex: (UInt32, UInt32)
        switch s {
        case .intro: hex = (0xFF9A4D, 0xC2410C)
        case .saves: hex = (0x5B7CFF, 0x2233A8)
        case .top: hex = (0xFF6B8A, 0x9B1F55)
        case .places: hex = (0x27B879, 0x0C5B4A)
        case .end: hex = (0x3A2A5E, 0x17121F)
        }
        return [Theme.color(hex.0), Theme.color(hex.1)]
    }

    @ViewBuilder private func content(_ s: Slide) -> some View {
        let top = story.topCategory.map { store.playlist($0) }
        let game = store.library.game
        VStack(spacing: 14) {
            switch s {
            case .intro:
                emoji("🌰")
                big(tr("Ta semaine", "Your week"))
                sub(tr("Touche pour avancer", "Tap to move on"))
            case .saves:
                CountUp(value: story.saves.count)
                sub(story.saves.count > 1 ? tr("trouvailles gardées", "finds saved") : tr("trouvaille gardée", "find saved"))
                Fan(saves: Array(story.saves.prefix(5)))
                if story.done > 0 { sub(tr("dont \(story.done) déjà testées ✅", "\(story.done) already tried ✅")) }
            case .top:
                emoji(top?.emoji ?? "🎬")
                sub(tr("Ta playlist de la semaine", "Your playlist of the week"))
                big(top?.name ?? "")
            case .places:
                CountUp(value: story.places)
                sub(story.places > 1 ? tr("adresses sur ta carte", "places on your map") : tr("adresse sur ta carte", "place on your map"))
                if !story.countries.isEmpty {
                    Text(story.countries.prefix(8).map(Atlas.flag).joined(separator: " ")).font(.system(size: 40))
                    sub(story.countries.count > 1 ? tr("pays cette semaine", "countries this week") : tr("pays cette semaine", "country this week"))
                }
            case .end:
                emoji(game.level.emoji)
                big("🔥 \(game.currentStreak())  ·  \(game.acorns) 🌰")
                sub(tr("\(game.level.name) · à dimanche prochain !", "\(game.level.name) · see you next Sunday!"))
                ShareLink(item: tr("Ma semaine sur Nutkin : \(story.saves.count) trouvailles, \(story.places) adresses, série de \(game.currentStreak()) jours 🔥 https://nutkin.app",
                                   "My week on Nutkin: \(story.saves.count) finds, \(story.places) places, \(game.currentStreak())-day streak 🔥 https://nutkin.app")) {
                    Label(tr("Partager mon bilan", "Share my recap"), systemImage: "square.and.arrow.up")
                        .font(.headline).foregroundStyle(.black).frame(maxWidth: .infinity).frame(height: 56).background(.white, in: .capsule)
                }
                .padding(.top, 10)
                Button(action: close) { Text(tr("Terminer", "Done")).font(.headline).frame(maxWidth: .infinity).frame(height: 48).background(.black, in: .capsule) }
                    .buttonStyle(PressStyle())
            }
        }
    }

    private func emoji(_ e: String) -> some View {
        Text(e).font(.system(size: 120))
            .phaseAnimator([0.0, -10]) { view, y in view.offset(y: y) } animation: { _ in .easeInOut(duration: 1.2) }
    }
    private func big(_ t: String) -> some View { Text(t).font(.system(size: 36, weight: .bold, design: .serif)).appear(1, scrolls: false) }
    private func sub(_ t: String) -> some View { Text(t).font(.title3.weight(.semibold)).opacity(0.92).appear(2, scrolls: false) }
}

/// Un grand nombre qui monte jusqu'à sa valeur.
private struct CountUp: View {
    let value: Int
    @State private var shown = 0

    var body: some View {
        Text("\(shown)").font(.system(size: 110, weight: .heavy, design: .serif)).monospacedDigit().contentTransition(.numericText(value: Double(shown)))
            .onAppear { withAnimation(.smooth(duration: 0.9)) { shown = value } }
    }
}

/// Les dernières images, en éventail.
private struct Fan: View {
    @Environment(Store.self) private var store
    let saves: [Save]
    @State private var open = 0.0

    var body: some View {
        ZStack {
            ForEach(Array(saves.enumerated()), id: \.element.id) { i, s in
                let k = Double(i) - Double(saves.count - 1) / 2
                let p = store.playlist(s.category)
                Thumb(save: s, emoji: p.emoji, tint: p.hex)
                    .frame(width: 104, height: 140).clipShape(.rect(cornerRadius: 14))
                    .rotationEffect(.degrees(k * 7 * open))
                    .offset(x: k * 58 * open, y: abs(k) * 10)
            }
        }
        .frame(height: 180)
        .onAppear { withAnimation(.spring(duration: 0.7, bounce: 0.4).delay(0.3)) { open = 1 } }
    }
}
