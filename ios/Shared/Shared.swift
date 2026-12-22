import Foundation
import NutkinCore

/// Ce que l'app et sa feuille de partage mettent en commun (groupe d'apps).
enum Shared {
    static let group: String = {
        let profile = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision").flatMap { try? Data(contentsOf: $0) }
        return profile.flatMap { ProvisioningProfile.appGroup($0) } ?? "group.app.nutkin"
    }()

    static let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
    static var documents: URL { FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0] }
    static var folder: URL { container ?? documents }

    /// Vu de la feuille de partage : écrit-elle là où l'app lit ? L'app y pose son instantané à chaque lancement.
    /// Une installation gratuite peut ne pas accorder de groupe d'apps : chacune a alors son dossier à elle.
    static var linked: Bool { container != nil && FileManager.default.fileExists(atPath: snapshotFile.path) }

    static var inbox: URL { folder.appendingPathComponent("inbox", isDirectory: true) }
    private static var snapshotFile: URL { folder.appendingPathComponent("share.json") }

    static func write(_ snapshot: ShareSnapshot) {
        try? JSONEncoder().encode(snapshot).write(to: snapshotFile, options: .atomic)
    }

    static func snapshot() -> ShareSnapshot {
        if let d = try? Data(contentsOf: snapshotFile), let s = try? JSONDecoder().decode(ShareSnapshot.self, from: d) { return s }
        var lib = Library()
        lib.ensurePlaylists(chosen: [])
        return ShareSnapshot(lib, pro: false)
    }

    /// Réglages lus aussi par la feuille de partage : la langue et la limite gratuite.
    static var defaults: UserDefaults { UserDefaults(suiteName: group) ?? .standard }

    static func applyLanguage() {
        let system = Locale.preferredLanguages.first?.hasPrefix("fr") ?? false
        L10n.french = defaults.string(forKey: "language").map { $0 == "fr" } ?? system
    }

    static var limitOff: Bool { defaults.bool(forKey: "limitOff") }

    /// La clé OpenRouter collée dans « Moi » : elle reste sur le téléphone, elle n'est pas dans l'application livrée.
    static var aiKey: String {
        get { defaults.string(forKey: "aiKey") ?? "" }
        set { defaults.set(newValue.trimmingCharacters(in: .whitespacesAndNewlines), forKey: "aiKey") }
    }

    static func text(_ name: String, _ ext: String) -> String {
        guard let u = Bundle.main.url(forResource: name, withExtension: ext) else { return "" }
        return (try? String(contentsOf: u, encoding: .utf8)) ?? ""
    }

    /// Le vocabulaire du tri d'Android, tel qu'il l'embarque.
    static let sorter = Playlists(keywords: text("Keywords", "kt"))
    static let places = Gazetteer(tsv: text("places", "tsv"))
}

enum Fetcher {
    private static let agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"

    private static func get(_ u: URL) async -> (Data, URL)? {
        var r = URLRequest(url: u, timeoutInterval: 8)
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        guard let (data, resp) = try? await URLSession.shared.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return (data, resp.url ?? u)
    }

    private static func oembed(_ url: String) async -> Metadata? {
        guard let o = MetadataParser.oembed(for: url), let (d, _) = await get(o) else { return nil }
        return MetadataParser.parseOEmbed(d)
    }

    /// L'aperçu officiel (oEmbed) sinon les balises de la page. Jamais d'erreur : au pire, rien.
    static func metadata(for url: String) async -> Metadata? {
        if url.hasPrefix(Demo.prefix) { return nil }
        if let m = await oembed(url) { return m }
        guard let u = URL(string: url), let (d, final) = await get(u) else { return nil }
        // lien court (vm.tiktok.com/…) : l'aperçu officiel veut l'adresse complète, obtenue après redirection
        if final.absoluteString != url, let m = await oembed(Links.normalize(final.absoluteString)) { return m }
        let m = MetadataParser.parseHTML(String(decoding: d.prefix(600_000), as: UTF8.self))
        return m.title == nil && m.image == nil ? nil : m
    }
}
