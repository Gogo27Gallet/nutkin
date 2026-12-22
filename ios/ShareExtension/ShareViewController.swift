import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

/// Partager → Nutkin : la feuille remplit tout l'écran de partage, propose la playlist, un tap et on retourne
/// à sa vidéo. Le lien est déposé dans le groupe d'apps ; l'app le range à sa prochaine ouverture.
final class ShareViewController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        Shared.applyLanguage()
        view.backgroundColor = UIColor(Theme.canvas)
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
        let sheet = ShareSheet(model: ShareModel(url: url, text: text)) { [weak self] _ in
            self?.extensionContext?.completeRequest(returningItems: nil)
        }
        let host = UIHostingController(rootView: sheet)
        addChild(host)
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(host.view)
        host.didMove(toParent: self)
    }
}
