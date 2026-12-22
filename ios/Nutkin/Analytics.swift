import NutkinCore
import SwiftUI

/// Statistiques d'usage, envoyées à PostHog (serveurs en Europe) UNIQUEMENT après un « oui » clair.
/// Avant la réponse, les mesures restent en mémoire : « oui » les envoie, « non » les jette.
/// Aucun contenu, aucun identifiant publicitaire : rien à demander au titre du suivi entre applications.
@MainActor
@Observable
final class Analytics {
    static let shared = Analytics()

    /// nil : pas encore demandé.
    private(set) var consent: Bool? = UserDefaults.standard.object(forKey: "statsConsent") as? Bool
    var ref: String = UserDefaults.standard.string(forKey: "statsRef") ?? "" { didSet { UserDefaults.standard.set(ref, forKey: "statsRef") } }
    var source: String = UserDefaults.standard.string(forKey: "statsSource") ?? "" { didSet { UserDefaults.standard.set(source, forKey: "statsSource") } }

    @ObservationIgnored private var queue: [TelemetryEvent] = []
    /// Les écrans empilés (onglet, puis page, puis feuille) : le temps va à celui du dessus.
    @ObservationIgnored private var stack: [String] = []
    @ObservationIgnored private var screen: String?
    @ObservationIgnored private var since = Date()
    @ObservationIgnored private var active = false

    /// Identifiant aléatoire, propre à cette installation : sert aussi à demander l'effacement.
    var id: String {
        if let v = UserDefaults.standard.string(forKey: "statsID") { return v }
        let v = UUID().uuidString.lowercased()
        UserDefaults.standard.set(v, forKey: "statsID")
        return v
    }

    func setConsent(_ yes: Bool) {
        consent = yes
        UserDefaults.standard.set(yes, forKey: "statsConsent")
        if yes { flush() } else { queue = [] }
    }

    func log(_ name: String, _ props: [String: TelemetryEvent.Value] = [:]) {
        guard consent != false, Shot.name == nil else { return }
        queue.append(TelemetryEvent(name, props))
        if queue.count > Telemetry.maxQueue { queue.removeFirst(queue.count - Telemetry.maxQueue) }
        if queue.count >= 20 { flush() }
    }

    func feature(_ name: String) { log("feature_used", ["feature": .text(name)]) }

    // MARK: - temps par écran

    func appear(_ name: String) { stack.append(name); show(stack.last) }

    func disappear(_ name: String) {
        if let i = stack.lastIndex(of: name) { stack.remove(at: i) }
        show(stack.last)
    }

    private func show(_ name: String?) {
        guard name != screen else { return }
        closeScreen()
        screen = name
        since = Date()
    }

    private func closeScreen() {
        guard let screen else { return }
        let seconds = Int(Date().timeIntervalSince(since))
        if (1...3600).contains(seconds) { log("screen_time", ["screen": .text(screen), "seconds": .number(seconds)]) }
    }

    func foreground() {
        guard !active else { return }
        active = true
        log("app_opened")
        screen = stack.last
        since = Date()
    }

    func background() {
        active = false
        closeScreen()
        screen = nil
        flush()
    }

    func flush() {
        guard consent == true, !Telemetry.projectKey.isEmpty, !queue.isEmpty, let url = URL(string: Telemetry.endpoint) else { return }
        let batch = queue
        queue = []
        var common: [String: TelemetryEvent.Value] = [
            "platform": .text("ios"),
            "app_version": .text(Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""),
            "lang": .text(tr("fr", "en")),
            "pro": .flag(UserDefaults.standard.bool(forKey: "pro")),
        ]
        if !ref.isEmpty { common["ref"] = .text(ref) }
        if !source.isEmpty { common["source"] = .text(source) }
        guard let body = Telemetry.body(key: Telemetry.projectKey, id: id, events: batch, common: common) else { return }
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = body
        Task {
            let response = try? await URLSession.shared.data(for: request).1
            if (response as? HTTPURLResponse).map({ (200..<300).contains($0.statusCode) }) != true {
                queue = Array((batch + queue).suffix(Telemetry.maxQueue))
            }
        }
    }

    /// « Supprimer mes données » : accord, identifiant, code, mesures en attente.
    func reset() {
        queue = []
        for k in ["statsConsent", "statsRef", "statsSource", "statsID"] { UserDefaults.standard.removeObject(forKey: k) }
        consent = nil; ref = ""; source = ""
    }
}

private struct Tracked: ViewModifier {
    let screen: String
    func body(content: Content) -> some View {
        content.onAppear { Analytics.shared.appear(screen) }.onDisappear { Analytics.shared.disappear(screen) }
    }
}

extension View {
    /// Compte le temps passé sur cet écran (si la personne l'accepte).
    func tracked(_ screen: String) -> some View { modifier(Tracked(screen: screen)) }
}
