import NutkinCore
import SwiftUI

/// Tri éclair : sept trouvailles oubliées. Droite = bientôt, gauche = je laisse tomber, haut = déjà fait.
struct SwipeView: View {
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var deck: [Save] = []
    @State private var drag: CGSize = .zero
    @State private var sorted = 0

    var body: some View {
        NavigationStack {
            VStack(spacing: 24) {
                if let top = deck.first {
                    ZStack {
                        ForEach(Array(deck.prefix(3).enumerated().reversed()), id: \.element.id) { i, save in
                            card(save)
                                .scaleEffect(1 - Double(i) * 0.05)
                                .offset(y: Double(i) * 14)
                                .offset(i == 0 ? drag : .zero)
                                .rotationEffect(.degrees(i == 0 ? drag.width / 18 : 0))
                        }
                    }
                    .gesture(
                        DragGesture()
                            .onChanged { drag = $0.translation }
                            .onEnded { v in
                                if v.translation.width > 110 { decide(top, .keep, to: CGSize(width: 600, height: 0)) }
                                else if v.translation.width < -110 { decide(top, .archive, to: CGSize(width: -600, height: 0)) }
                                else if v.translation.height < -130 { decide(top, .done, to: CGSize(width: 0, height: -900)) }
                                else { withAnimation(.bouncy) { drag = .zero } }
                            }
                    )
                    GlassEffectContainer(spacing: 18) {
                        HStack(spacing: 18) {
                            action("xmark", tr("Laisser", "Drop"), .red) { decide(top, .archive, to: CGSize(width: -600, height: 0)) }
                            action("checkmark", Categories.by(top.category).doneLabel, .green) { decide(top, .done, to: CGSize(width: 0, height: -900)) }
                            action("heart.fill", tr("Bientôt", "Soon"), Theme.accent) { decide(top, .keep, to: CGSize(width: 600, height: 0)) }
                        }
                    }
                } else {
                    VStack(spacing: 12) {
                        Text("🌰").font(.system(size: 80))
                        Text(tr("Paquet trié", "Deck sorted")).serifTitle()
                        Text(tr("+\(sorted) noisettes. Reviens demain pour le suivant.", "+\(sorted) acorns. Come back tomorrow for the next one."))
                            .foregroundStyle(.secondary)
                        Button(tr("Terminer", "Done")) { dismiss() }.buttonStyle(.glassProminent)
                    }
                }
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .nutkinBackground()
            .navigationTitle(tr("Tri éclair", "Quick sort"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
        }
        .onAppear { deck = Rediscover.deck(store.library.saves) }
        .sensoryFeedback(.impact, trigger: sorted)
    }

    private func card(_ save: Save) -> some View {
        Thumb(save: save)
            .frame(maxWidth: .infinity)
            .frame(height: 440)
            .overlay(alignment: .bottom) {
                VStack(alignment: .leading) {
                    Text("\(Categories.by(save.category).emoji) \(Categories.by(save.category).name)").font(.caption.weight(.bold))
                    Text(save.displayTitle).font(.system(.title2, design: .serif).bold())
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(18)
                .glassEffect(.regular, in: .rect(cornerRadius: 22))
                .padding(10)
            }
            .clipShape(.rect(cornerRadius: 30))
            .shadow(color: .black.opacity(0.15), radius: 16, y: 8)
    }

    private func action(_ symbol: String, _ label: String, _ color: Color, _ run: @escaping () -> Void) -> some View {
        VStack(spacing: 6) {
            Button(action: run) { Image(systemName: symbol).font(.title2.bold()).foregroundStyle(color).frame(width: 66, height: 66) }
                .buttonStyle(.plain)
                .glassEffect(.regular.interactive(), in: .circle)
            Text(label).font(.caption)
        }
        .accessibilityElement(children: .combine)
    }

    private func decide(_ save: Save, _ choice: Triage, to: CGSize) {
        withAnimation(.easeIn(duration: 0.22)) { drag = to }
        Task {
            try? await Task.sleep(for: .milliseconds(220))
            guard deck.first?.id == save.id else { return }
            store.triage(save.id, choice)
            drag = .zero
            deck.removeFirst()
            sorted += 1
        }
    }
}
