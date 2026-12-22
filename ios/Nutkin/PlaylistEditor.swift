import NutkinCore
import SwiftUI

/// Créer ou modifier une playlist : nom, emoji (proposé d'après le nom), ajout automatique et conditions.
struct PlaylistEditor: View {
    @Environment(\.dismiss) private var dismiss
    let title: String
    let confirm: String
    var playlist: Playlist?
    let save: (String, String, PlaylistRules) -> Void

    @State private var name = ""
    @State private var emoji = "🎬"
    @State private var picked = false
    @State private var auto = true
    @State private var desc = ""
    @State private var include: [String] = []
    @State private var exclude: [String] = []
    @State private var draftIn = ""
    @State private var draftOut = ""
    @FocusState private var naming: Bool

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    HStack(spacing: 14) {
                        EmojiTile(emoji: emoji)
                        Text(name.isEmpty ? tr("Nom de la playlist", "Playlist name") : name)
                            .font(.title3.bold()).foregroundStyle(name.isEmpty ? .tertiary : .primary).lineLimit(1)
                    }
                    TextField(tr("Nom de la playlist", "Playlist name"), text: $name)
                        .focused($naming).submitLabel(.done)
                        .padding(14).background(Theme.card, in: .rect(cornerRadius: 16))
                        .onChange(of: name) { _, v in if !picked, let g = EmojiGuess.forName(v) { emoji = g } }
                    Text(picked ? tr("Un emoji pour la reconnaître", "An emoji to recognize it") : tr("Emoji choisi d'après le nom, touche-en un autre si tu veux", "Emoji picked from the name, tap another if you like"))
                        .font(.footnote).foregroundStyle(.secondary)
                    EmojiChooser(emoji: $emoji) { picked = true; naming = false }
                    Divider()
                    Toggle(isOn: $auto.animation(.smooth)) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(tr("Ajout automatique", "Auto-add")).font(.headline)
                            Text(auto ? tr("Les nouvelles trouvailles qui correspondent arrivent ici toutes seules", "New finds that match land here on their own")
                                 : tr("Rien n'arrive ici sans toi", "Nothing lands here without you"))
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                    }
                    if auto {
                        TextField(tr("Décris-la en une phrase (facultatif)", "Describe it in one sentence (optional)"), text: $desc, axis: .vertical)
                            .padding(14).background(Theme.card, in: .rect(cornerRadius: 16))
                        rules($include, $draftIn, good: true, tr("Ajoute une condition, p. ex. « recettes végétariennes »", "Add a condition, e.g. “vegetarian recipes”"))
                        rules($exclude, $draftOut, good: false, tr("Ajoute ce qu'il faut exclure, p. ex. « desserts »", "Add what to exclude, e.g. “desserts”"))
                        Text(tr("Une trouvaille qui remplit une condition vient ici. Une trouvaille qui tombe dans « exclure » ne vient jamais.",
                                "A find that meets a condition lands here. A find under “exclude” never does."))
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
                .padding(20)
            }
            .scrollDismissesKeyboard(.immediately)
            .nutkinBackground()
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(role: .close) { dismiss() } }
            }
            .safeAreaInset(edge: .bottom) {
                Button {
                    add(&include, &draftIn); add(&exclude, &draftOut)
                    save(name.trimmingCharacters(in: .whitespaces), emoji, PlaylistRules(autoAdd: auto, description: desc.trimmingCharacters(in: .whitespaces), include: include, exclude: exclude))
                    dismiss()
                } label: { Text(confirm).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6) }
                .buttonStyle(.glassProminent)
                .disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                .padding(.horizontal, 20).padding(.bottom, 8)
            }
        }
        .onAppear {
            guard let p = playlist else { naming = true; return }
            name = p.name; emoji = p.emoji; picked = true
            auto = p.rules.autoAdd; desc = p.rules.description; include = p.rules.include; exclude = p.rules.exclude
        }
    }

    private func add(_ list: inout [String], _ draft: inout String) {
        let v = draft.trimmingCharacters(in: .whitespaces)
        if !v.isEmpty && !list.contains(where: { $0.caseInsensitiveCompare(v) == .orderedSame }) { list.append(String(v.prefix(80))) }
        draft = ""
    }

    private func rules(_ list: Binding<[String]>, _ draft: Binding<String>, good: Bool, _ placeholder: String) -> some View {
        let mark = good ? "checkmark.circle.fill" : "xmark.circle.fill"
        let color: Color = good ? .green : .red
        return VStack(spacing: 0) {
            ForEach(list.wrappedValue, id: \.self) { item in
                HStack(spacing: 12) {
                    Image(systemName: mark).foregroundStyle(color)
                    Text(item)
                    Spacer()
                    Button { list.wrappedValue.removeAll { $0 == item } } label: { Image(systemName: "xmark").foregroundStyle(.secondary) }
                        .buttonStyle(.plain)
                        .accessibilityLabel(tr("Retirer « \(item) »", "Remove “\(item)”"))
                }
                .padding(.horizontal, 14).frame(minHeight: 48)
                Divider().padding(.leading, 46)
            }
            HStack(spacing: 12) {
                Image(systemName: mark).foregroundStyle(color.opacity(0.35))
                TextField(placeholder, text: draft)
                    .submitLabel(.done)
                    .onSubmit { add(&list.wrappedValue, &draft.wrappedValue) }
            }
            .padding(.horizontal, 14).frame(minHeight: 48)
        }
        .background(Theme.card, in: .rect(cornerRadius: 16))
    }
}
