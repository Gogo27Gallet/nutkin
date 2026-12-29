import Foundation
import NutkinCore

/// Version installée hors de l'App Store (Sideloadly, Xcode) : un profil est embarqué. Celle de l'App Store n'en a pas.
enum Build {
    static let testing = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision") != nil
}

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
    /// Une installation gratuite peut ne pas accorder de groupe d'apps : on essaie alors le trousseau.
    private static var grouped: Bool { container != nil && FileManager.default.fileExists(atPath: snapshotFile.path) }
    static var linked: Bool { grouped || Keychain.read("snapshot") != nil }

    static var inbox: URL { folder.appendingPathComponent("inbox", isDirectory: true) }
    private static var snapshotFile: URL { folder.appendingPathComponent("share.json") }

    static func write(_ snapshot: ShareSnapshot) {
        guard let data = try? JSONEncoder().encode(snapshot) else { return }
        try? data.write(to: snapshotFile, options: .atomic)
        _ = Keychain.write("snapshot", data)
    }

    static func snapshot() -> ShareSnapshot {
        let data = grouped ? try? Data(contentsOf: snapshotFile) : Keychain.read("snapshot")
        if let data, let s = try? JSONDecoder().decode(ShareSnapshot.self, from: data) { return s }
        var lib = Library()
        lib.ensurePlaylists(chosen: [])
        return ShareSnapshot(lib, pro: false)
    }

    /// Dépose un partage pour l'app (seulement quand `linked`).
    static func deliver(_ share: PendingShare) throws {
        if grouped { return try Inbox.write(share, to: inbox) }
        let data = try JSONEncoder().encode(share)
        guard Keychain.write("inbox." + UUID().uuidString, data) else { throw CocoaError(.fileWriteUnknown) }
    }

    /// Tout ce que la feuille a déposé, du plus ancien au plus récent.
    static func pending() -> [PendingShare] {
        var out = Inbox.drain(inbox)
        for account in Keychain.accounts() where account.hasPrefix("inbox.") {
            if let d = Keychain.read(account), let s = try? JSONDecoder().decode(PendingShare.self, from: d) { out.append(s) }
            Keychain.delete(account)
        }
        return out.sorted { $0.date < $1.date }
    }

    /// Réglages lus aussi par la feuille de partage : la langue et la limite gratuite.
    static var defaults: UserDefaults { UserDefaults(suiteName: group) ?? .standard }

    static func applyLanguage() {
        let system = Locale.preferredLanguages.first?.hasPrefix("fr") ?? false
        L10n.french = defaults.string(forKey: "language").map { $0 == "fr" } ?? system
    }

    static var limitOff: Bool { Build.testing && defaults.bool(forKey: "limitOff") }

    /// Clé ajoutée à l'application au moment de la fabriquer (jamais dans le dépôt).
    static let builtInKey = Veil.reveal(text("index", "dat"))

    /// Clé PUBLIQUE d'envoi PostHog, ajoutée de même. Vide : aucune mesure ne quitte le téléphone.
    static let statsKey = Veil.reveal(text("stats", "dat"))

    /// La clé OpenRouter : celle collée dans « Moi », sinon celle de l'application.
    static var aiKey: String {
        get {
            let own = defaults.string(forKey: "aiKey") ?? ""
            return own.isEmpty ? builtInKey : own
        }
        set {
            let key = newValue.trimmingCharacters(in: .whitespacesAndNewlines)
            defaults.set(key == builtInKey ? "" : key, forKey: "aiKey")
        }
    }

    static func text(_ name: String, _ ext: String) -> String {
        guard let u = Bundle.main.url(forResource: name, withExtension: ext) else { return "" }
        return (try? String(contentsOf: u, encoding: .utf8)) ?? ""
    }

    /// Le vocabulaire du tri d'Android, tel qu'il l'embarque.
    static let sorter = Playlists(keywords: Veil.reveal(text("words", "dat")))
    static let places = Gazetteer(tsv: text("places", "tsv"))
}

enum Fetcher {
    private static let agent = "Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148"

    private static let desktop = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130 Safari/537.36"
    private static let robot = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"

    private static func get(_ u: URL, agent: String = Fetcher.agent) async -> (Data, URL)? {
        var r = URLRequest(url: u, timeoutInterval: 8)
        r.setValue(agent, forHTTPHeaderField: "User-Agent")
        r.setValue(L10n.french ? "fr-FR,fr;q=0.9,en;q=0.6" : "en-US,en;q=0.9", forHTTPHeaderField: "Accept-Language")
        guard let (data, resp) = try? await URLSession.shared.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
        return (data, resp.url ?? u)
    }

    private static func oembed(_ url: String) async -> Metadata? {
        guard let o = MetadataParser.oembed(for: url), let (d, _) = await get(o) else { return nil }
        return MetadataParser.parseOEmbed(d)
    }

    private static func html(_ data: Data) -> String { String(decoding: data.prefix(1_500_000), as: UTF8.self) }

    /// La page de la vidéo d'abord (comme Android), puis l'aperçu officiel, puis les balises données aux robots d'aperçu.
    private static func tiktok(_ url: String) async -> Metadata? {
        guard let u = URL(string: url) else { return nil }
        var full = url
        for browser in [agent, desktop] {
            guard let (d, final) = await get(u, agent: browser) else { continue }
            if let m = MetadataParser.parseTikTokPage(html(d)) { return m }
            // lien court (vm.tiktok.com/…) : l'adresse complète est celle obtenue après redirection
            full = Links.normalize(final.absoluteString)
        }
        if let m = await oembed(full) { return m }
        guard let (d, _) = await get(u, agent: robot) else { return nil }
        let m = MetadataParser.parseHTML(html(d))
        return m.title == nil && m.image == nil ? nil : m
    }

    private static let instagramCode = #"instagram\.com/(?:[^/?#]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)"#

    private static func instagram(_ url: String) async -> Metadata? {
        guard let r = url.range(of: instagramCode, options: .regularExpression),
              let code = url[r].split(separator: "/").last,
              let u = URL(string: "https://www.instagram.com/p/\(code)/embed/captioned/"),
              // avec un nom de navigateur complet, Instagram sert une page vide de ces données
              let (d, _) = await get(u, agent: "Mozilla/5.0") else { return nil }
        return MetadataParser.parseInstagramEmbed(html(d))
    }

    /// Ce que la page ne donne pas d'un coup : les sous-titres TikTok, la description YouTube.
    private static func complete(_ found: Metadata, _ url: String) async -> Metadata {
        var m = found
        if let s = m.subtitles, let u = URL(string: s), let (d, _) = await get(u) {
            let spoken = Transcript.fromSubtitles(String(decoding: d.prefix(300_000), as: UTF8.self))
            m.transcript = Transcript.encode(Transcript.parse(m.transcript) + spoken)
        } else if Links.platform(url) == .youtube, let u = URL(string: url), let (d, _) = await get(u, agent: desktop),
                  let description = MetadataParser.parseYouTubeDescription(html(d)) {
            m.caption = [m.title, description].compactMap { $0 }.joined(separator: "\n")
        }
        return m
    }

    /// L'aperçu officiel (oEmbed) sinon les balises de la page. Jamais d'erreur : au pire, rien.
    static func metadata(for url: String) async -> Metadata? {
        if url.hasPrefix(Demo.prefix) { return nil }
        guard let m = await preview(for: url) else { return nil }
        return await complete(m, url)
    }

    private static func preview(for url: String) async -> Metadata? {
        if Links.platform(url) == .tiktok { return await tiktok(url) }
        if Links.platform(url) == .instagram, let m = await instagram(url) { return m }
        if let m = await oembed(url) { return m }
        guard let u = URL(string: url), let (d, final) = await get(u) else { return nil }
        if final.absoluteString != url, let m = await oembed(Links.normalize(final.absoluteString)) { return m }
        let m = MetadataParser.parseHTML(String(decoding: d.prefix(600_000), as: UTF8.self))
        return m.title == nil && m.image == nil ? nil : m
    }
}
