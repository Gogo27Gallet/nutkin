import NutkinCore
import SwiftUI

/// Démo à filmer (mode caché) : « Connecter » → « Démarrer » → les vidéos volent dans les playlists.
/// C'est une mise en scène, rien n'est lu sur un compte.
struct DemoView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var step = Shot.name == "demo" ? 3 : 0
    @State private var start = Shot.name == "demo" ? Date() : Date.distantFuture

    private let total = 412
    private let duration = 9.0
    private let tiles: [(String, [Int], Int)] = [
        ("cuisine", [102, 75, 23, 107, 112], 113), ("escapades", [49, 43, 57, 61, 74], 103), ("tables", [42, 56, 63, 129], 78),
        ("mouvement", [103, 17, 70, 22], 41), ("inspirations", [20, 24, 36, 60], 45), ("style", [21, 26, 64, 65], 32),
    ]

    var body: some View {
        NavigationStack {
            Group {
                if step < 3 { connect } else { sorting }
            }
            .nutkinBackground()
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
        }
        .sensoryFeedback(.success, trigger: step)
    }

    private var connect: some View {
        VStack(spacing: 20) {
            Spacer()
            Image(systemName: "music.note").font(.system(size: 52, weight: .bold)).foregroundStyle(.white)
                .frame(width: 112, height: 112).background(.black, in: .rect(cornerRadius: 28))
            Text(step == 2 ? tr("TikTok est connecté", "TikTok is connected") : tr("Connecte ton TikTok", "Connect your TikTok"))
                .font(.system(.largeTitle, design: .serif).bold())
            Text(step == 2 ? tr("\(total) favoris trouvés", "\(total) favourites found") : tr("Chaque vidéo se range toute seule.", "Every video sorts itself."))
                .foregroundStyle(step == 2 ? Theme.accent : .secondary)
            Spacer()
            if step == 1 {
                ProgressView(tr("Connexion…", "Connecting…"))
            } else {
                Button {
                    if step == 0 {
                        step = 1
                        Task { try? await Task.sleep(for: .seconds(1.1)); withAnimation(.smooth) { step = 2 } }
                    } else {
                        start = Date()
                        withAnimation(.smooth) { step = 3 }
                    }
                } label: {
                    Text(step == 0 ? tr("Connecter TikTok", "Connect TikTok") : tr("Démarrer", "Start")).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
            }
        }
        .padding(24)
    }

    /// Part des vidéos arrivées à l'instant t : départ lent puis plein régime.
    private func fraction(_ t: Double) -> Double {
        let x = min(max(t / duration, 0), 1)
        return 0.3 * x + 0.7 * x * x * (3 - 2 * x)
    }

    private var sorting: some View {
        GeometryReader { geo in
            TimelineView(.animation) { timeline in
                let t = timeline.date.timeIntervalSince(start)
                let landed = Int(Double(total) * fraction(t - 0.6))
                let cell = CGSize(width: (geo.size.width - 60) / 3, height: 108)
                let origin = CGPoint(x: geo.size.width / 2, y: geo.size.height * 0.36)
                ZStack {
                    VStack(spacing: 6) {
                        Text("\(landed)").font(.system(size: 84, weight: .heavy, design: .rounded)).monospacedDigit().contentTransition(.numericText())
                        Text(landed >= total ? tr("vidéos rangées", "videos sorted") : tr("sur \(total) rangées", "of \(total) sorted")).foregroundStyle(.secondary)
                        ProgressView(value: Double(landed), total: Double(total)).tint(Theme.accent).padding(.horizontal, 24)
                        Spacer()
                    }
                    ForEach(tiles.indices, id: \.self) { i in
                        let cat = DefaultCollections.def(tiles[i].0).map { Playlist($0) } ?? .inbox
                        VStack(spacing: 6) {
                            Text(cat.emoji).font(.title)
                            Text("\(landed * tiles[i].2 / total)").font(.title2.bold()).monospacedDigit()
                            Text(cat.name).font(.caption).foregroundStyle(.secondary).lineLimit(1).minimumScaleFactor(0.7)
                        }
                        .frame(width: cell.width, height: cell.height)
                        .card()
                        .position(center(i, cell: cell, height: geo.size.height))
                    }
                    // les vidéos en vol : vingt à la fois au plus
                    ForEach(flights(t)) { f in
                        let i = f.n % tiles.count
                        let p = f.progress
                        let e = p * p
                        let to = center(i, cell: cell, height: geo.size.height)
                        let at = bezier(origin, to, sway: CGFloat((f.n * 73) % 200 - 100), e)
                        if let img = DemoImages.image(tiles[i].1[(f.n / tiles.count) % tiles[i].1.count]) {
                            Image(uiImage: img).resizable().scaledToFill()
                                .frame(width: 56, height: 88)
                                .clipShape(.rect(cornerRadius: 10))
                                .overlay(RoundedRectangle(cornerRadius: 10).stroke(.white, lineWidth: 2.5))
                                .shadow(radius: 5, y: 3)
                                .scaleEffect(1 - 0.6 * e)
                                .rotationEffect(.degrees(Double((f.n * 37) % 36 - 18) * (1 - e)))
                                .opacity(p > 0.88 ? (1 - p) / 0.12 : 1)
                                .position(at)
                        }
                    }
                }
            }
        }
    }

    private func center(_ i: Int, cell: CGSize, height: CGFloat) -> CGPoint {
        CGPoint(x: 20 + cell.width / 2 + CGFloat(i % 3) * (cell.width + 10),
                y: height - 24 - cell.height / 2 - CGFloat(1 - i / 3) * (cell.height + 10))
    }

    /// Arc entre le logo et la playlist.
    private func bezier(_ a: CGPoint, _ b: CGPoint, sway: CGFloat, _ t: CGFloat) -> CGPoint {
        let c = CGPoint(x: (a.x + b.x) / 2 + sway, y: a.y - 50)
        let u = 1 - t
        let x: CGFloat = u * u * a.x + 2 * u * t * c.x + t * t * b.x
        let y: CGFloat = u * u * a.y + 2 * u * t * c.y + t * t * b.y
        return CGPoint(x: x, y: y)
    }

    private struct Flight: Identifiable {
        let n: Int
        let progress: CGFloat
        var id: Int { n }
    }

    private func flights(_ t: Double) -> [Flight] {
        let flight = 0.55
        let gone = Int(Double(total) * fraction(t - 0.6))
        let started = Int(Double(total) * fraction(t - 0.6 + flight))
        guard started > gone else { return [] }
        let step = max(1, (started - gone) / 20)
        return stride(from: gone, to: started, by: step).map { n in
            Flight(n: n, progress: CGFloat(1 - Double(n - gone) / Double(started - gone)))
        }
    }
}
