import NutkinCore
import SwiftUI

/// Une playlist de l'animation et les photos qui y volent.
struct SortList: Hashable {
    let emoji: String
    let name: String
    let photos: [Int]
}

struct SortSpec {
    let lists: [SortList]
    let counts: [Int]
    let duration: Double

    static func photos(_ key: String) -> [Int] {
        (DemoData.pools[key] ?? DemoData.pools["inspirations"] ?? []).map { DemoData.photos[$0] }
    }

    /// La démo à filmer : les 412 trouvailles, avec les mêmes parts que la bibliothèque d'exemples.
    static func demo() -> SortSpec {
        let keys = ["cuisine", "escapades", "tables", "mouvement", "inspirations", "style"]
        let lists = keys.compactMap { k in DefaultCollections.def(k).map { SortList(emoji: $0.emoji, name: $0.name, photos: photos(k)) } }
        return SortSpec(lists: lists, counts: [113, 103, 78, 41, 45, 32], duration: 9)
    }
}

/// Toutes les vidéos calculées d'avance : à chaque image, il ne reste qu'à lire où elles en sont.
private struct SortPlan {
    struct Flight { let start: Double, duration: Double, to: Int, photo: Int, sway: CGFloat, rotation: Double }
    static let lead = 0.55
    static let longest = 0.62

    let flights: [Flight]
    /// prefix[m][i] : combien des m premières vidéos vont dans la playlist i.
    let prefix: [[Int]]
    let end: Double

    init(_ spec: SortSpec) {
        var rng = SeededNoise(state: 11)
        var order: [Int] = []
        for (i, n) in spec.counts.enumerated() { order += Array(repeating: i, count: n) }
        for i in stride(from: order.count - 1, to: 0, by: -1) { order.swapAt(i, Int(rng.next() * Double(i + 1))) }
        let total = order.count
        var list: [Flight] = []
        var running = [Int](repeating: 0, count: spec.lists.count)
        var prefix = [running]
        for k in 0..<total {
            // départ lent (on voit les premières vidéos une à une), plein régime au milieu
            var low = 0.0, high = 1.0
            for _ in 0..<24 {
                let x = (low + high) / 2
                if Double(total) * (0.3 * x + 0.7 * x * x * (3 - 2 * x)) >= Double(k + 1) { high = x } else { low = x }
            }
            let to = order[k]
            let photos = spec.lists[to].photos
            list.append(Flight(start: Self.lead + high * spec.duration, duration: 0.5 + rng.next() * 0.12, to: to,
                               photo: photos.isEmpty ? 0 : photos[k % photos.count],
                               sway: CGFloat((rng.next() - 0.5) * 220), rotation: (rng.next() - 0.5) * 36))
            running[to] += 1
            prefix.append(running)
        }
        flights = list
        self.prefix = prefix
        end = Self.lead + spec.duration + Self.longest
    }

    private func started(before t: Double) -> Int {
        var low = 0, high = flights.count
        while low < high {
            let mid = (low + high) / 2
            if flights[mid].start < t { low = mid + 1 } else { high = mid }
        }
        return low
    }

    struct Frame {
        var counts: [Int]
        var pulses: [Double]
        var flying: [(Flight, Double)]
        var landed: Int { counts.reduce(0, +) }
    }

    func frame(_ t: Double) -> Frame {
        let first = started(before: t - 0.85), last = started(before: t)
        var f = Frame(counts: prefix[first], pulses: Array(repeating: 0, count: prefix[0].count), flying: [])
        for flight in flights[first..<last] {
            let landed = flight.start + flight.duration
            if landed <= t {
                f.counts[flight.to] += 1
                f.pulses[flight.to] = max(f.pulses[flight.to], 1 - (t - landed) * 5)
            } else {
                f.flying.append((flight, (t - flight.start) / flight.duration))
            }
        }
        return f
    }
}

/// Le rangement d'Android (SortStage) : des centaines de vraies photos volent une à une vers leurs playlists,
/// les tuiles rebondissent, les compteurs montent, coche et confettis à la fin.
struct SortStage<Actions: View>: View {
    let spec: SortSpec
    var title: ((Bool) -> String)?
    var onDone: () -> Void = {}
    @ViewBuilder let actions: () -> Actions

    @State private var plan: SortPlan?
    @State private var start = Date.distantFuture
    @State private var done = false
    @State private var doneAt = Date.distantFuture
    /// Confettis retombés : plus rien ne bouge, on arrête de redessiner.
    @State private var settled = false
    @State private var tiles: [Int: CGRect] = [:]
    @State private var source = CGPoint.zero
    @State private var images: [Int: UIImage] = [:]
    @Environment(\.accessibilityReduceMotion) private var reduce

    private var total: Int { spec.counts.reduce(0, +) }

    var body: some View {
        TimelineView(.animation(paused: settled)) { timeline in
            let frame = plan.map { $0.frame(done ? $0.end + 2 : timeline.date.timeIntervalSince(start)) }
            stage(frame)
                .overlay { if !done, let frame { flights(frame) } }
                .overlay { if done { Confetti(progress: timeline.date.timeIntervalSince(doneAt) / 1.7) } }
        }
        .coordinateSpace(.named("sort"))
        .task {
            let plan = SortPlan(spec)
            // les photos d'abord (décodées hors du fil principal), puis le départ
            let wanted = Set(spec.lists.flatMap(\.photos))
            images = await Task.detached(priority: .userInitiated) { () -> [Int: UIImage] in
                var found: [Int: UIImage] = [:]
                for n in wanted { found[n] = DemoImages.image(n) }
                return found
            }.value
            start = Date()
            self.plan = plan
            try? await Task.sleep(for: .seconds(reduce ? 0.3 : plan.end + 0.25))
            guard !Task.isCancelled else { return }
            doneAt = Date()
            withAnimation(.spring(duration: 0.55, bounce: 0.3)) { done = true }
            onDone()
            try? await Task.sleep(for: .seconds(2))
            settled = true
        }
        .sensoryFeedback(.success, trigger: done)
    }

    private func stage(_ frame: SortPlan.Frame?) -> some View {
        VStack(spacing: 0) {
            counter(frame?.landed ?? 0)
            Spacer(minLength: 8)
            origin
            Spacer(minLength: 8)
            grid(frame)
            if done {
                VStack(spacing: 8, content: actions).padding(.top, 16).transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .padding(.horizontal, 20).padding(.bottom, 12)
    }

    @ViewBuilder
    private func counter(_ landed: Int) -> some View {
        let share: CGFloat = CGFloat(landed) / CGFloat(max(total, 1))
        if let title {
            Text(title(done)).font(.system(.title, design: .serif).bold()).multilineTextAlignment(.center)
                .frame(maxWidth: .infinity).padding(.top, 4)
        }
        Text("\(landed)").font(.system(size: 80, weight: .heavy, design: .rounded)).monospacedDigit()
        Text(done ? tr("vidéos rangées", "videos sorted") : tr("sur \(total) rangées", "of \(total) sorted"))
            .foregroundStyle(done ? Color.primary : Color.secondary)
        Capsule().fill(Theme.line).frame(height: 10)
            .overlay(alignment: .leading) {
                GeometryReader { g in
                    Capsule().fill(LinearGradient(colors: [Theme.accent, .green], startPoint: .leading, endPoint: .trailing))
                        .frame(width: max(g.size.width * share, 10))
                }
            }
            .padding(.top, 14)
    }

    /// La source : d'où partent les vidéos, puis une grosse coche verte.
    private var origin: some View {
        ZStack {
            if done {
                Image(systemName: "checkmark").font(.system(size: 30, weight: .heavy)).foregroundStyle(.white)
                    .frame(width: 64, height: 64).background(.green, in: .circle)
                    .transition(.scale.combined(with: .opacity))
            } else {
                TikTokGlyph(size: 64)
            }
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("sort")) } action: { source = CGPoint(x: $0.midX, y: $0.midY) }
    }

    private func grid(_ frame: SortPlan.Frame?) -> some View {
        VStack(spacing: 10) {
            ForEach(Array(stride(from: 0, to: spec.lists.count, by: 3)), id: \.self) { row in
                HStack(spacing: 10) {
                    ForEach(row..<row + 3, id: \.self) { i in
                        if i < spec.lists.count {
                            tile(i, count: frame?.counts[i] ?? 0, pulse: frame?.pulses[i] ?? 0)
                        } else {
                            Color.clear.frame(maxWidth: .infinity, maxHeight: 1)
                        }
                    }
                }
            }
        }
    }

    private func tile(_ i: Int, count: Int, pulse: Double) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                Text(spec.lists[i].emoji).font(.system(size: 26))
                Spacer(minLength: 2)
                Text("\(count)").font(.title3.bold()).monospacedDigit()
            }
            Spacer(minLength: 0)
            Text(spec.lists[i].name).font(.caption).foregroundStyle(.secondary).lineLimit(2).multilineTextAlignment(.leading)
        }
        .padding(12)
        .frame(maxWidth: .infinity, alignment: .leading)
        .frame(height: spec.lists.count > 6 ? 90 : 104)
        .background(Theme.card, in: .rect(cornerRadius: 20))
        .overlay(RoundedRectangle(cornerRadius: 20).stroke(Theme.accent.opacity(pulse), lineWidth: 2))
        .scaleEffect(1 + 0.08 * pulse)
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("sort")) } action: { tiles[i] = $0 }
    }

    /// Les vidéos en vol, par-dessus tout, dessinées d'un bloc.
    private func flights(_ frame: SortPlan.Frame) -> some View {
        Canvas { context, _ in
            let w: CGFloat = 54, h: CGFloat = 88
            let card = Path(roundedRect: CGRect(x: -w / 2, y: -h / 2, width: w, height: h), cornerRadius: 9)
            for (f, progress) in frame.flying {
                guard let target = tiles[f.to], let image = images[f.photo] else { continue }
                let p = CGFloat(min(max(progress, 0), 1))
                // part en douceur, finit vite
                let e: CGFloat = p * p * (3 - 2 * p) * 0.35 + p * p * p * 0.65
                let to = CGPoint(x: target.midX, y: target.midY)
                let control = CGPoint(x: (source.x + to.x) / 2 + f.sway, y: min(source.y, to.y) - 40)
                let u = 1 - e
                let x: CGFloat = u * u * source.x + 2 * u * e * control.x + e * e * to.x
                let y: CGFloat = u * u * source.y + 2 * u * e * control.y + e * e * to.y
                var c = context
                c.translateBy(x: x, y: y)
                c.rotate(by: .degrees(f.rotation * Double(1 - e) + f.rotation * 0.5 * sin(Double(e) * 3.14)))
                c.scaleBy(x: 1 - 0.62 * e, y: 1 - 0.62 * e)
                c.opacity = p > 0.88 ? Double((1 - p) / 0.12) : 1
                c.fill(card.offsetBy(dx: 1, dy: 5), with: .color(.black.opacity(0.22)))
                var inside = c
                inside.clip(to: card)
                let scale = max(w / max(image.size.width, 1), h / max(image.size.height, 1))
                let size = CGSize(width: image.size.width * scale, height: image.size.height * scale)
                inside.draw(Image(uiImage: image), in: CGRect(x: -size.width / 2, y: -size.height / 2, width: size.width, height: size.height))
                c.stroke(card, with: .color(.white), lineWidth: 2.5)
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}
