import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

/// Partager → Nutkin : une petite feuille en verre propose la playlist, un tap et on retourne à sa vidéo.
/// Le lien est déposé dans le groupe d'apps ; l'app le range à sa prochaine ouverture.
final class ShareViewController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
        Task { @MainActor in
            let (url, text) = await read()
            show(url: url, text: text)
        }
    }

    private func read() async -> (String?, String) {
        var link: String?
        var text = ""
        for item in extensionContext?.inputItems as? [NSExtensionItem] ?? [] {
            if let t = item.attributedContentText?.string { text += " " + t }
            for p in item.attachments ?? [] {
                if p.hasItemConformingToTypeIdentifier(UTType.url.identifier), let u = try? await p.loadItem(forTypeIdentifier: UTType.url.identifier) as? URL {
                    link = u.absoluteString
                } else if p.hasItemConformingToTypeIdentifier(UTType.plainText.identifier), let s = try? await p.loadItem(forTypeIdentifier: UTType.plainText.identifier) as? String {
                    text += " " + s
                }
            }
        }
        return (link ?? Links.first(in: text), text.trimmingCharacters(in: .whitespacesAndNewlines))
    }

    private func show(url: String?, text: String) {
        let sheet = ShareSheet(url: url, text: text) { [weak self] category in
            if let url { try? Inbox.write(PendingShare(url: url, text: text, category: category), to: Shared.inbox) }
            self?.extensionContext?.completeRequest(returningItems: nil)
        } cancel: { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: nil)
        }
        let host = UIHostingController(rootView: sheet)
        host.view.backgroundColor = .clear
        addChild(host)
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(host.view)
        host.didMove(toParent: self)
    }
}

struct ShareSheet: View {
    let url: String?
    let text: String
    let save: (String?) -> Void
    let cancel: () -> Void
    @State private var suggestion: String?

    private var options: [String] {
        let mine = Shared.categories.isEmpty ? Categories.featured : Shared.categories
        guard let s = suggestion, !mine.contains(s) else { return mine }
        return [s] + mine
    }

    var body: some View {
        VStack {
            Spacer()
            VStack(spacing: 14) {
                HStack {
                    Text(url == nil ? tr("Aucun lien trouvé", "No link found") : tr("Ranger dans…", "Save to…")).font(.system(.title3, design: .serif).bold())
                    Spacer()
                    Button(role: .close, action: cancel).buttonStyle(.glass).buttonBorderShape(.circle)
                }
                if url != nil {
                    ScrollView(.horizontal) {
                        HStack(spacing: 8) {
                            ForEach(options, id: \.self) { id in
                                let c = Categories.by(id)
                                Button("\(c.emoji) \(c.name)") { suggestion = id }
                                    .buttonStyle(.plain)
                                    .padding(.horizontal, 14).padding(.vertical, 10)
                                    .glassEffect(suggestion == id ? .regular.tint(.orange).interactive() : .regular.interactive(), in: .capsule)
                            }
                        }
                    }
                    .scrollIndicators(.hidden)
                    Button { save(suggestion) } label: { Text(tr("Ranger", "Save")).font(.headline).frame(maxWidth: .infinity).padding(.vertical, 6) }
                        .buttonStyle(.glassProminent)
                        .tint(.orange)
                }
            }
            .padding(18)
            .glassEffect(.regular, in: .rect(cornerRadius: 34))
            .padding(10)
        }
        .task { suggestion = Shared.sorter().suggest(text, among: Shared.categories)?.category }
    }
}
