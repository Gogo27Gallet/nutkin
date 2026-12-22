import NutkinCore
import SwiftUI

/// Démo à filmer (mode caché), la même qu'Android : « Connecter » → « Démarrer » → les vidéos volent une à une
/// vers leurs playlists. C'est une mise en scène, rien n'est lu sur un compte.
struct DemoView: View {
    private enum Step { case connect, connecting, connected, running }

    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    @State private var step: Step = Shot.name == "demo" ? .running : .connect
    @State private var run = 0
    @State private var found = 0
    @State private var examples: Task<[Save], Never>?

    var body: some View { screenBody.tracked("demo") }

    @ViewBuilder private var screenBody: some View {
        NavigationStack {
            Group {
                if step == .running {
                    SortStage(spec: .demo()) {
                        PrimaryButton(tr("Voir ma bibliothèque", "See my library")) { finish(globe: false) }.padding(.horizontal, -20)
                        HStack {
                            Button(tr("Voir sur le globe", "See on the globe")) { finish(globe: true) }.buttonStyle(.glass)
                            Spacer()
                            Button(tr("Rejouer", "Replay"), systemImage: "arrow.counterclockwise") { run += 1 }.buttonStyle(.plain).fontWeight(.semibold)
                        }
                    }
                    .id(run)
                    .transition(.opacity)
                } else {
                    connect.transition(.opacity)
                }
            }
            .nutkinBackground()
            .navigationTitle(tr("Démo", "Demo"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } } }
        }
        .sensoryFeedback(.success, trigger: step == .connected)
    }

    private var connect: some View {
        VStack(spacing: 0) {
            Spacer()
            TikTokGlyph(size: 104)
                .phaseAnimator([-6.0, 6.0]) { v, y in v.offset(y: y) } animation: { _ in .easeInOut(duration: 2.4) }
            VStack(spacing: 8) {
                Text(step == .connected ? tr("TikTok est connecté", "TikTok is connected") : tr("Connecte ton TikTok", "Connect your TikTok"))
                    .serifTitle().multilineTextAlignment(.center)
                    .contentTransition(.opacity)
                if step == .connected {
                    Text(tr("\(found) favoris trouvés", "\(found) favourites found"))
                        .font(.title3.weight(.semibold)).foregroundStyle(Theme.accent).monospacedDigit().contentTransition(.numericText())
                } else {
                    Text(tr("Je récupère tes favoris et je range chaque vidéo toute seule.", "I fetch your favourites and sort every video by myself."))
                        .foregroundStyle(.secondary).multilineTextAlignment(.center)
                }
            }
            .padding(.top, 24).padding(.horizontal, 24)
            Spacer()
            switch step {
            case .connect:
                Button { connectTikTok() } label: {
                    Label(tr("Connecter TikTok", "Connect TikTok"), systemImage: "arrow.right")
                        .font(.headline).foregroundStyle(Color(.systemBackground))
                        .frame(maxWidth: .infinity).frame(height: 56).background(Color.primary, in: .capsule)
                }
                .buttonStyle(PressStyle()).padding(.horizontal, 20).padding(.bottom, 8)
            case .connecting:
                HStack(spacing: 12) {
                    ProgressView().tint(Theme.accent)
                    Text(tr("Connexion…", "Connecting…")).font(.headline)
                }
                .frame(maxWidth: .infinity).frame(height: 56).background(Theme.card, in: .capsule)
                .padding(.horizontal, 20).padding(.bottom, 8)
            default:
                PrimaryButton(tr("Démarrer", "Start")) { begin() }
                    .phaseAnimator([1.0, 1.025]) { v, s in v.scaleEffect(s) } animation: { _ in .easeInOut(duration: 0.9) }
            }
        }
    }

    private func connectTikTok() {
        withAnimation(.smooth) { step = .connecting }
        Task {
            try? await Task.sleep(for: .seconds(1.1))
            withAnimation(.smooth) { step = .connected }
            for i in 1...30 {
                try? await Task.sleep(for: .seconds(0.03))
                withAnimation { found = 412 * i / 30 }
            }
        }
    }

    private func begin() {
        // les 412 trouvailles se préparent en coulisses : l'animation ne saute aucune image
        examples = Task.detached(priority: .utility) { DemoData.saves() }
        withAnimation(.smooth) { step = .running }
    }

    private func finish(globe: Bool) {
        Task {
            let list = await examples?.value ?? DemoData.saves()
            store.addDemoLibrary(list)
            if globe { store.wantsGlobe = true }
            dismiss()
        }
    }
}
