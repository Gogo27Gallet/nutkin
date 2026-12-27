import NutkinCore
import SwiftUI

/// Une adresse à faire tomber sur la carte du reveal.
struct RevealPin: Equatable {
    let name: String
    let lat: Double
    let lon: Double
}

/// Positions 0..1 des épingles, écartées quand elles se touchent (quatre restos dans la même rue). Même calcul que sur Android.
func revealLayout(_ pins: [RevealPin]) -> [CGPoint] {
    if pins.isEmpty { return [] }
    let k = max(cos(pins.map(\.lat).reduce(0, +) / Double(pins.count) * .pi / 180), 0.2)
    let xs = pins.map { $0.lon * k }, ys = pins.map { -$0.lat }
    let span = max(xs.max()! - xs.min()!, ys.max()! - ys.min()!, 0.002)
    let cx = (xs.max()! + xs.min()!) / 2, cy = (ys.max()! + ys.min()!) / 2
    var out = pins.indices.map { CGPoint(x: 0.5 + (xs[$0] - cx) / span * 0.64, y: 0.55 + (ys[$0] - cy) / span * 0.6) }
    for _ in 0..<60 {
        for i in out.indices {
            for j in (i + 1)..<out.count {
                var dx = out[j].x - out[i].x, dy = out[j].y - out[i].y
                if dx == 0 && dy == 0 { dx = 0.01 * CGFloat((j % 3) - 1); dy = 0.01 }
                let d = sqrt(dx * dx + dy * dy)
                if d < 0.19 {
                    let push = (0.19 - d) / 2 / max(d, 0.0001)
                    out[i].x -= dx * push; out[i].y -= dy * push
                    out[j].x += dx * push; out[j].y += dy * push
                }
            }
        }
        out = out.map { CGPoint(x: min(max($0.x, 0.12), 0.88), y: min(max($0.y, 0.2), 0.9)) }
    }
    return out
}

/// Fond de carte dessiné : parcs, rivière, rues. Identique sur Android et iPhone, sans réseau.
struct PaperMap: View {
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let light = scheme == .light
        Canvas { context, size in
            let w = size.width, h = size.height
            let park = Theme.color(light ? 0xD7EBC8 : 0x243A2A)
            let water = Theme.color(light ? 0xB9DCF2 : 0x1C3A52)
            let road = Theme.color(light ? 0xFFFFFF : 0x343944)
            context.fill(Path(roundedRect: CGRect(x: w * 0.06, y: h * 0.1, width: w * 0.3, height: h * 0.2), cornerRadius: w * 0.06), with: .color(park))
            context.fill(Path(roundedRect: CGRect(x: w * 0.62, y: h * 0.68, width: w * 0.34, height: h * 0.22), cornerRadius: w * 0.08), with: .color(park))
            var river = Path()
            river.move(to: CGPoint(x: -w * 0.1, y: h * 0.82))
            river.addCurve(to: CGPoint(x: w * 1.1, y: h * 0.18), control1: CGPoint(x: w * 0.3, y: h * 0.55), control2: CGPoint(x: w * 0.55, y: h * 0.62))
            context.stroke(river, with: .color(water), style: StrokeStyle(lineWidth: w * 0.085, lineCap: .round))
            for (i, y) in [0.18, 0.42, 0.66, 0.9].enumerated() {
                var line = Path()
                line.move(to: CGPoint(x: -10, y: h * y)); line.addLine(to: CGPoint(x: w + 10, y: h * (y + (i % 2 == 0 ? 0.07 : -0.05))))
                context.stroke(line, with: .color(road), lineWidth: w * 0.028)
            }
            for (i, x) in [0.12, 0.38, 0.57, 0.82].enumerated() {
                var line = Path()
                line.move(to: CGPoint(x: w * x, y: -10)); line.addLine(to: CGPoint(x: w * (x + (i % 2 == 0 ? 0.08 : -0.06)), y: h + 10))
                context.stroke(line, with: .color(road), lineWidth: w * 0.022)
            }
        }
        .background(Theme.color(light ? 0xF3EFE6 : 0x202329))
    }
}

/// « 5 adresses trouvées ! » : les épingles tombent une à une sur la carte, avec une petite vibration.
struct RevealView: View {
    let pins: [RevealPin]
    let emoji: String
    let see: () -> Void
    let close: () -> Void
    @State private var fallen = 0
    @State private var landed = 0
    @State private var burst = 0.0
    @Environment(\.accessibilityReduceMotion) private var reduce

    private var shown: [RevealPin] { Array(pins.prefix(12)) }

    var body: some View {
        let layout = revealLayout(shown)
        VStack(spacing: 14) {
            VStack(spacing: 4) {
                Text(tr("\(pins.count) adresses trouvées !", "\(pins.count) places found!")).font(.system(.title, design: .serif).bold())
                Text(tr("Toutes sorties d'une seule vidéo.", "All from a single video.")).foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.center).padding(.top, 12)
            GeometryReader { geo in
                ZStack {
                    PaperMap()
                    ForEach(shown.indices, id: \.self) { i in
                        VStack(spacing: 0) {
                            Text("📍").font(.system(size: 38))
                            Text(shown[i].name).font(.caption.weight(.semibold)).lineLimit(1)
                                .padding(.horizontal, 9).padding(.vertical, 3).background(Theme.canvas, in: .capsule)
                        }
                        .frame(width: 120)
                        .offset(y: i < fallen ? 0 : -260)
                        .opacity(i < fallen ? 1 : 0)
                        .position(x: geo.size.width * layout[i].x, y: geo.size.height * layout[i].y - 12)
                    }
                    Confetti(progress: burst, origin: UnitPoint(x: 0.5, y: 0.35), count: 60, power: 1.2)
                }
            }
            .clipShape(.rect(cornerRadius: 28))
            .overlay(alignment: .topTrailing) {
                Text("\(emoji) \(landed)/\(shown.count)").font(.footnote.weight(.bold)).monospacedDigit()
                    .padding(.horizontal, 12).padding(.vertical, 6).background(Theme.canvas, in: .capsule).padding(12)
            }
            .padding(.horizontal, 20)
            VStack(spacing: 4) {
                PrimaryButton(tr("Les voir sur la carte", "See them on the map"), action: see)
                Button(tr("Plus tard", "Later"), action: close).font(.headline).foregroundStyle(.secondary).frame(minHeight: 44).buttonStyle(PressStyle())
            }
            .padding(.bottom, 8)
        }
        .nutkinBackground()
        .sensoryFeedback(.impact(weight: .medium), trigger: landed)
        .task {
            if reduce { fallen = shown.count; landed = shown.count; return }
            let gap = shown.count > 6 ? 170 : 300
            try? await Task.sleep(for: .milliseconds(450))
            for i in shown.indices {
                withAnimation(.spring(duration: 0.55, bounce: 0.45)) { fallen = i + 1 }
                try? await Task.sleep(for: .milliseconds(200))
                landed = i + 1
                try? await Task.sleep(for: .milliseconds(gap - 200 > 0 ? gap - 200 : 0))
            }
            withAnimation(.linear(duration: 1.8)) { burst = 1 }
        }
    }
}
