import Intents
import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

/// Partager → Nutkin. Deux chemins :
/// - la feuille et l'app partagent leur dossier : on choisit la playlist ici et on retourne à sa vidéo ;
/// - sinon (installation gratuite sans groupe d'apps) : on ouvre Nutkin avec le lien, qui affiche la même feuille.
final class ShareViewController: UIViewController {
    private var finished = false

    override func viewDidLoad() {
        super.viewDidLoad()
        Shared.applyLanguage()
        view.backgroundColor = UIColor(Theme.canvas)
        Task { @MainActor in
            let (url, text) = await read()
            // la playlist touchée dans les suggestions en haut de la feuille d'iOS
            let preferred = (extensionContext?.intent as? INSendMessageIntent)?.conversationIdentifier
            if let url, !Shared.linked {
                await handOff(PendingShare(url: url, text: text, category: preferred))
            } else {
                show(url: url, text: text, preferred: preferred)
            }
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

    private func show(url: String?, text: String, preferred: String?) {
        let model = ShareModel(url: url, text: text, preferred: preferred, snapshot: Shared.snapshot()) { share in
            try Inbox.write(share, to: Shared.inbox)
        }
        host(ShareSheet(model: model) { [weak self] _ in self?.finish() })
    }

    private func host<V: View>(_ root: V) {
        let controller = UIHostingController(rootView: root)
        addChild(controller)
        controller.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(controller.view)
        NSLayoutConstraint.activate([
            controller.view.topAnchor.constraint(equalTo: view.topAnchor),
            controller.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            controller.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            controller.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
        ])
        controller.didMove(toParent: self)
    }

    private func handOff(_ share: PendingShare) async {
        host(Text(tr("Ouverture de Nutkin…", "Opening Nutkin…")).font(.headline).frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.canvas))
        // la chaîne des réponses n'existe qu'une fois la feuille à l'écran
        for _ in 0..<40 where view.window == nil { try? await Task.sleep(for: .milliseconds(50)) }
        var responder: UIResponder? = self
        while let r = responder {
            if let application = r as? UIApplication, let link = share.appURL, open(link, in: application, or: share) { return }
            responder = r.next
        }
        giveUp(share)
    }

    /// Une extension n'a pas droit à `UIApplication.open` à la compilation (Xcode refuse), et l'ancien
    /// `openURL:` ne fait plus rien depuis iOS 18 : on appelle donc la méthode actuelle par son nom.
    /// Apple ne le garantit pas ; si ça échoue, le lien est copié.
    private func open(_ link: URL, in application: UIApplication, or share: PendingShare) -> Bool {
        let selector = NSSelectorFromString("openURL:options:completionHandler:")
        guard application.responds(to: selector) else { return false }
        typealias Open = @convention(c) (NSObject, Selector, NSURL, NSDictionary, (@convention(block) (Bool) -> Void)?) -> Void
        let call = unsafeBitCast(application.method(for: selector), to: Open.self)
        let done: @convention(block) (Bool) -> Void = { [weak self] ok in
            Task { @MainActor in
                if ok { self?.finish() } else { self?.giveUp(share) }
            }
        }
        call(application, selector, link as NSURL, NSDictionary(), done)
        return true
    }

    private func giveUp(_ share: PendingShare) {
        UIPasteboard.general.string = share.url
        for child in children { child.view.removeFromSuperview(); child.removeFromParent() }
        host(VStack(spacing: 16) {
            Text("📋").font(.system(size: 64))
            Text(tr("Lien copié", "Link copied")).serifTitle()
            Text(tr("Ouvre Nutkin et touche « Garder un lien ».", "Open Nutkin and tap “Save a link”.")).foregroundStyle(.secondary).multilineTextAlignment(.center)
            PrimaryButton("OK") { [weak self] in self?.finish() }
        }
        .padding(24).frame(maxWidth: .infinity, maxHeight: .infinity).background(Theme.canvas))
    }

    private func finish() {
        guard !finished else { return }
        finished = true
        extensionContext?.completeRequest(returningItems: nil)
    }
}
