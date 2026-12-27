import NutkinCore
import SwiftUI

/// Mode cuisine : les ingrédients à cocher, les étapes une par une, l'écran qui reste allumé.
struct CookView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    let title: String
    let recipe: Recipe
    let video: URL?
    @State private var got: Set<Int> = []
    @State private var done: Set<Int> = []

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    Text(title).font(.system(.title2, design: .serif).bold())
                    if !recipe.ingredients.isEmpty {
                        Text(tr("Ingrédients", "Ingredients")).font(.title3.bold()).padding(.top, 8)
                        ForEach(Array(recipe.ingredients.enumerated()), id: \.offset) { i, text in
                            line(got.contains(i) ? "✓" : "○", text, got.contains(i), nil) { got.formSymmetricDifference([i]) }
                        }
                    }
                    if !recipe.steps.isEmpty {
                        Text(tr("Étapes", "Steps")).font(.title3.bold()).padding(.top, 14)
                        ForEach(Array(recipe.steps.enumerated()), id: \.offset) { i, step in
                            line(done.contains(i) ? "✓" : "\(i + 1)", step.text, done.contains(i), step.seconds) { done.formSymmetricDifference([i]) }
                        }
                    }
                    Text(tr("Recette lue dans la vidéo et sa légende : vérifie les quantités.", "Recipe read from the video and its caption: check the amounts."))
                        .font(.footnote).foregroundStyle(.secondary).padding(.top, 8)
                }
                .padding(20)
            }
            .nutkinBackground()
            .navigationTitle(tr("Cuisiner", "Cook"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } }
                if let video {
                    ToolbarItem(placement: .primaryAction) {
                        Button(tr("Revoir la vidéo", "Watch the video again"), systemImage: "play.fill") { openURL(video) }
                    }
                }
            }
        }
        .sensoryFeedback(.selection, trigger: got)
        .sensoryFeedback(.selection, trigger: done)
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false }
    }

    private func line(_ mark: String, _ text: String, _ checked: Bool, _ seconds: Int?, _ toggle: @escaping () -> Void) -> some View {
        Button(action: toggle) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(mark).font(.body.bold()).foregroundStyle(Theme.accent).frame(minWidth: 22)
                VStack(alignment: .leading, spacing: 4) {
                    Text(text).strikethrough(checked).foregroundStyle(checked ? Color.secondary : Color.primary).multilineTextAlignment(.leading)
                    if let seconds {
                        Text(tr("à \(Transcript.clock(seconds)) dans la vidéo", "at \(Transcript.clock(seconds)) in the video"))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(14).card(radius: 16)
        }
        .buttonStyle(.plain)
        .accessibilityValue(checked ? tr("Fait", "Done") : tr("À faire", "To do"))
    }
}

/// Les playlists en plus : la trouvaille reste dans la sienne et apparaît aussi dans celles cochées.
struct AlsoPicker: View {
    @Environment(Store.self) private var store
    @Environment(\.dismiss) private var dismiss
    let id: UUID

    var body: some View {
        let save = store.library.saves.first { $0.id == id }
        NavigationStack {
            List {
                Section {
                    ForEach(store.playlists.filter { $0.id != save?.category }) { p in
                        let on = save?.also.contains(p.id) == true
                        Button { store.setAlso(id, p.id, !on) } label: {
                            HStack {
                                Text("\(p.emoji) \(p.name)").foregroundStyle(Color.primary)
                                Spacer()
                                if on { Image(systemName: "checkmark").foregroundStyle(Theme.accent) }
                            }
                        }
                    }
                } footer: {
                    Text(tr("Elle reste dans sa playlist principale et apparaît aussi dans celles que tu coches.",
                            "It stays in its main playlist and also shows up in the ones you tick."))
                }
            }
            .navigationTitle(tr("Aussi dans…", "Also in…"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button(role: .confirm) { dismiss() } } }
        }
        .sensoryFeedback(.selection, trigger: save?.also)
    }
}
