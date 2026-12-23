import NutkinCore
import SwiftUI

/// L'emoji d'une playlist dans sa tuile (à la place d'une photo, comme sur Android).
struct EmojiTile: View {
    let emoji: String
    var size: CGFloat = 60
    var tint: Color?

    var body: some View {
        Text(emoji)
            .font(.system(size: size * 0.5))
            .frame(width: size, height: size)
            .background(tint?.opacity(0.14) ?? Theme.soft, in: .rect(cornerRadius: size * 0.3))
            .accessibilityHidden(true)
    }
}

/// Puce de choix (playlist, filtre).
struct Chip: View {
    let label: String
    var emoji: String?
    var symbol: String?
    var selected = false
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                if let emoji { Text(emoji) }
                if let symbol { Image(systemName: symbol) }
                if !label.isEmpty { Text(label).lineLimit(1) }
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(selected ? Color.white : Color.primary)
            .padding(.horizontal, 14)
            .frame(minHeight: 40)
            .background(selected ? Theme.accent : Theme.card, in: .capsule)
            .overlay(Capsule().stroke(selected ? .clear : Theme.line, lineWidth: 1))
            .contentShape(.capsule)
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// Le bouton principal : plein, orange, lisible comme un bouton dès la première image.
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
        Button(action: action) {
            Text(title).font(.headline)
                .foregroundStyle(enabled ? Color.white : Color.secondary)
                .frame(maxWidth: .infinity).frame(height: 56)
                .background {
                    Capsule().fill(enabled ? Theme.accent : Theme.line)
                        .shadow(color: Theme.accent.opacity(enabled ? 0.35 : 0), radius: 12, y: 6)
                }
                .contentShape(.capsule)
        }
        .buttonStyle(PressStyle())
        .disabled(!enabled)
        .padding(.horizontal, 20).padding(.bottom, 8)
    }
}

/// Petit enfoncement au toucher.
struct PressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.scaleEffect(configuration.isPressed ? 0.96 : 1)
            .animation(.spring(duration: 0.25, bounce: 0.4), value: configuration.isPressed)
            .sensoryFeedback(.impact(weight: .light), trigger: configuration.isPressed) { _, pressed in pressed }
    }
}

/// Entrée en scène (une fois) puis léger effet au défilement, en haut et en bas de l'écran.
struct Appear: ViewModifier {
    let index: Int
    /// Faux sur les écrans fixes : l'effet de défilement y laisserait le bas de l'écran pâle.
    var scrolls = true
    @State private var shown = false
    @Environment(\.accessibilityReduceMotion) private var reduce

    @ViewBuilder
    func body(content: Content) -> some View {
        let still = reduce
        let entering = content
            .opacity(shown || still ? 1 : 0)
            .offset(y: shown || still ? 0 : 18)
            .onAppear {
                withAnimation(.spring(duration: 0.5, bounce: 0.3).delay(Double(min(index, 8)) * 0.045)) { shown = true }
            }
        if scrolls {
            entering.scrollTransition(.interactive, axis: .vertical) { view, phase in
                view.opacity(phase.isIdentity || still ? 1 : 0.35)
                    .scaleEffect(phase.isIdentity || still ? 1 : 0.92)
            }
        } else {
            entering
        }
    }
}

extension View {
    func appear(_ index: Int = 0, scrolls: Bool = true) -> some View { modifier(Appear(index: index, scrolls: scrolls)) }
}

/// Choix d'un emoji : ceux d'Android, ou le tien au clavier.
struct EmojiChooser: View {
    @Binding var emoji: String
    var onPick: () -> Void = {}
    @State private var typed = ""
    @FocusState private var typing: Bool

    var body: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ZStack {
                    TextField("", text: $typed)
                        .focused($typing)
                        .opacity(0.02)
                        .onChange(of: typed) { _, v in
                            guard let last = v.last(where: { $0.unicodeScalars.first?.properties.isEmoji == true && !$0.isNumber }) else { return }
                            emoji = String(last); typed = ""; typing = false; onPick()
                        }
                    cell(custom ?? "＋", on: custom != nil || typing) { typing = true }
                        .accessibilityLabel(tr("Taper ton emoji", "Type your emoji"))
                }
                .frame(width: 52, height: 52)
                ForEach(DefaultCollections.emojiChoices, id: \.self) { e in
                    cell(e, on: emoji == e) { emoji = e; onPick() }
                }
            }
            .padding(.vertical, 2)
        }
        .scrollIndicators(.hidden)
    }

    private var custom: String? { emoji.isEmpty || DefaultCollections.emojiChoices.contains(emoji) ? nil : emoji }

    private func cell(_ e: String, on: Bool, _ action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(e).font(.title2)
                .frame(width: 52, height: 52)
                .background(on ? Theme.accent.opacity(0.16) : Theme.soft, in: .rect(cornerRadius: 16))
                .overlay(RoundedRectangle(cornerRadius: 16).stroke(on ? Theme.accent : .clear, lineWidth: 2))
        }
        .buttonStyle(PressStyle())
    }
}
