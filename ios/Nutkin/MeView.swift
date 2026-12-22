import NutkinCore
import SwiftUI

struct MeView: View {
    @Environment(Store.self) private var store
    @Environment(Pro.self) private var pro
    @AppStorage("dailyReminder") private var reminder = false
    @AppStorage("devMode") private var devMode = false
    @State private var taps = 0
    @State private var paywall = false
    @State private var demo = Shot.name == "demo"

    var body: some View {
        let lib = store.library
        NavigationStack {
            List {
                Section {
                    GameHeader(game: lib.game).listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                }
                Section(tr("Tes badges", "Your badges")) {
                    ScrollView(.horizontal) {
                        HStack(spacing: 14) { ForEach(badges, id: \.title) { b in badge(b) } }.padding(.vertical, 6)
                    }
                    .scrollIndicators(.hidden)
                }
                Section(tr("Ton mois", "Your month")) {
                    RecapCard(recap: recap).listRowInsets(EdgeInsets()).listRowBackground(Color.clear)
                    ShareLink(item: recapImage, preview: SharePreview(tr("Mon mois sur Nutkin", "My month on Nutkin"), image: recapImage)) {
                        Label(tr("Partager mon récap", "Share my recap"), systemImage: "square.and.arrow.up")
                    }
                }
                Section {
                    Toggle(tr("Pioche du jour à 18 h 30", "Daily pick at 6:30 pm"), isOn: Binding(
                        get: { reminder },
                        set: { on in Task { reminder = await store.setDailyReminder(on) } }
                    ))
                    if !pro.isPro { Button("Nutkin Pro", systemImage: "star.fill") { paywall = true } }
                }
                if devMode {
                    Section(tr("Mode démo", "Demo mode")) {
                        Button(tr("Ajouter des exemples", "Add examples")) { store.addExamples() }
                        Button(tr("Retirer les exemples", "Remove examples")) { store.removeExamples() }
                        Button(tr("Démo à filmer", "Demo to film")) { demo = true }
                    }
                }
                Section {
                    Text("Nutkin \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "")")
                        .font(.footnote).foregroundStyle(.secondary)
                        .onTapGesture { taps += 1; if taps >= 5 { taps = 0; devMode.toggle() } }
                }
            }
            .scrollContentBackground(.hidden)
            .nutkinBackground()
            .navigationTitle(tr("Moi", "Me"))
            .sheet(isPresented: $paywall) { PaywallView() }
            .fullScreenCover(isPresented: $demo) { DemoView() }
        }
    }

    /// Tant qu'il n'y a que des exemples, on les compte : l'écran ne reste pas à zéro.
    private var counted: [Save] {
        let real = store.library.saves.filter { !$0.isExample }
        return real.isEmpty ? store.library.saves : real
    }

    // MARK: badges

    private struct Badge { let emoji: String; let title: String; let have: Int; let goal: Int }

    private var badges: [Badge] {
        let s = counted
        let done = s.filter { $0.doneAt != nil }
        return [
            Badge(emoji: "🌰", title: tr("Première noisette", "First acorn"), have: s.count, goal: 1),
            Badge(emoji: "👩‍🍳", title: tr("Chef", "Chef"), have: done.filter { $0.category == "cuisine" }.count, goal: 5),
            Badge(emoji: "🌍", title: tr("Explorateur", "Explorer"), have: Set(s.compactMap { $0.place?.name }).count, goal: 10),
            Badge(emoji: "✅", title: tr("Pas qu'un collectionneur", "Not just a hoarder"), have: done.count, goal: 10),
            Badge(emoji: "🔥", title: tr("Une semaine d'affilée", "A week in a row"), have: store.library.game.bestStreak, goal: 7),
            Badge(emoji: "🎨", title: tr("Touche-à-tout", "All-rounder"), have: Set(s.map(\.category)).count, goal: 6),
        ]
    }

    private func badge(_ b: Badge) -> some View {
        let won = b.have >= b.goal
        return VStack(spacing: 6) {
            Gauge(value: Double(min(b.have, b.goal)), in: 0...Double(b.goal)) { Text(b.emoji) } currentValueLabel: { Text(b.emoji) }
                .gaugeStyle(.accessoryCircularCapacity)
                .tint(Theme.accent)
                .grayscale(won ? 0 : 1)
            Text(b.title).font(.caption2).multilineTextAlignment(.center).frame(width: 78)
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue("\(min(b.have, b.goal)) / \(b.goal)")
    }

    // MARK: récap

    private var recap: Recap {
        let since = Date().addingTimeInterval(-30 * 86_400)
        let month = counted.filter { $0.createdAt >= since }
        let top = Dictionary(grouping: month, by: \.category).max { $0.value.count < $1.value.count }?.key
        return Recap(saved: month.count, done: counted.filter { ($0.doneAt ?? .distantPast) >= since }.count,
                     places: Set(month.compactMap { $0.place?.name }).count, top: top.map { Categories.by($0) })
    }

    private var recapImage: Image {
        let renderer = ImageRenderer(content: RecapCard(recap: recap).frame(width: 360))
        renderer.scale = 3
        return renderer.uiImage.map(Image.init(uiImage:)) ?? Image(systemName: "square.stack")
    }
}

struct Recap { let saved: Int; let done: Int; let places: Int; let top: NutkinCore.Niche? }

/// Le récap du mois, pensé pour être partagé en story.
struct RecapCard: View {
    let recap: Recap

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(tr("Mon mois sur Nutkin", "My month on Nutkin")).font(.system(.headline, design: .serif))
            HStack {
                stat(recap.saved, tr("gardées", "saved"))
                stat(recap.done, tr("faites", "done"))
                stat(recap.places, tr("lieux", "places"))
            }
            if let top = recap.top { Text(tr("Ta niche du mois : \(top.emoji) \(top.name)", "Your top topic: \(top.emoji) \(top.name)")).font(.subheadline) }
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .foregroundStyle(.white)
        .background(LinearGradient(colors: [Theme.color(0xFF8A3D), Theme.color(0xC2410C)], startPoint: .topLeading, endPoint: .bottomTrailing), in: .rect(cornerRadius: 24))
    }

    private func stat(_ n: Int, _ label: String) -> some View {
        VStack(alignment: .leading) {
            Text("\(n)").font(.system(size: 34, weight: .heavy, design: .rounded))
            Text(label).font(.caption)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}
