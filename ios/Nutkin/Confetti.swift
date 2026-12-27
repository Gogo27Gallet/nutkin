import SwiftUI

/// Les confettis d'Android (ConfettiBurst) : jaillissent d'un point, freinent, retombent, s'effacent.
struct Confetti: View, Animatable {
    var progress: Double
    var origin = UnitPoint(x: 0.5, y: 0.2)
    var count = 70
    var power = 1.15

    var animatableData: Double {
        get { progress }
        set { progress = newValue }
    }

    private static let colors: [Color] = [Theme.accent, .yellow, .green, .blue, .pink, .purple]

    var body: some View {
        Canvas { context, size in
            guard progress > 0, progress < 1 else { return }
            let o = CGPoint(x: origin.x * size.width, y: origin.y * size.height)
            var rng = SeededNoise(state: 42)
            let alpha = 1 - min(max((progress - 0.65) / 0.35, 0), 1)
            for i in 0..<count {
                let angle = (-90 + (rng.next() - 0.5) * 150) * .pi / 180
                let speed = (260 + rng.next() * 420) * power
                let spin = (rng.next() - 0.5) * 900
                let w = 4 + rng.next() * 3, h = 8 + rng.next() * 5
                let time = max(progress - rng.next() * 0.08, 0) * 1.7
                guard time > 0 else { continue }
                let drag = (1 - exp(-2.6 * time)) / 2.6
                var c = context
                let dx: Double = cos(angle) * speed * drag
                let dy: Double = sin(angle) * speed * drag + 310 * time * time
                c.translateBy(x: o.x + CGFloat(dx), y: o.y + CGFloat(dy))
                c.rotate(by: .degrees(spin * time))
                c.opacity = alpha
                c.fill(Path(roundedRect: CGRect(x: -w / 2, y: -h / 2, width: w, height: h), cornerRadius: 1.5), with: .color(Self.colors[i % Self.colors.count]))
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

/// Un hasard qui redonne la même suite : la même animation à chaque image.
struct SeededNoise {
    var state: UInt64
    mutating func next() -> Double {
        state &+= 0x9E37_79B9_7F4A_7C15
        var z = state
        z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
        z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
        return Double((z ^ (z >> 31)) >> 11) / Double(1 << 53)
    }
}
