import NutkinCore
import SwiftUI
import UserNotifications

/// L'état de l'app : la bibliothèque sur le disque et tout ce qui la modifie.
@MainActor
@Observable
final class Store {
    private(set) var library: Library { didSet { persist() } }
    var onboarded: Bool { didSet { UserDefaults.standard.set(onboarded, forKey: "onboarded") } }
    var limitHit = false

    @ObservationIgnored let sorter: Sorter
    @ObservationIgnored let places: Gazetteer
    @ObservationIgnored private let file: URL

    init() {
        let folder = Shared.folder
        file = folder.appendingPathComponent("library.json")
        library = (try? JSONDecoder().decode(Library.self, from: Data(contentsOf: file))) ?? Library()
        onboarded = UserDefaults.standard.bool(forKey: "onboarded")
        sorter = Shared.sorter()
        places = Gazetteer(tsv: Shared.text("places", "tsv"))
        if let shot = Shot.name {
            library = Shot.library
            onboarded = shot != "onboarding"
        }
    }

    private func persist() {
        do { try JSONEncoder().encode(library).write(to: file, options: .atomic) }
        catch { print("Nutkin : bibliothèque non écrite, \(error)") }
    }

    // MARK: - choix

    func setCategories(_ ids: [String]) {
        library.categories = ids
        Shared.saveCategories(ids)
    }

    // MARK: - ajouter

    /// Range un lien : tout de suite avec le texte connu, puis complété par l'aperçu du réseau.
    @discardableResult
    func add(link: String, text: String = "", category: String? = nil, pro: Bool) -> Library.AddResult? {
        guard let raw = Links.first(in: link) else { return nil }
        let url = Links.normalize(raw)
        let caption = text.replacingOccurrences(of: raw, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        var save = Save(url: url, platform: Links.platform(url), title: String(caption.prefix(140)), category: category ?? Categories.inbox.id)
        save = Filing.file(save, text: caption, sorter: sorter, places: places, among: library.categories)
        let result = library.add(save, pro: pro)
        switch result {
        case .added(let id): Task { await enrich(id, caption: caption) }
        case .limit: limitHit = true
        case .duplicate: break
        }
        return result
    }

    private func enrich(_ id: UUID, caption: String) async {
        guard let save = library.saves.first(where: { $0.id == id }), let meta = await Fetcher.metadata(for: save.url) else { return }
        let categories = library.categories      // lu avant d'écrire : pas d'accès croisé à la bibliothèque
        library.update(id) { s in
            if let t = meta.title, !t.isEmpty { s.title = String(t.prefix(140)) }
            s.author = meta.author ?? s.author
            s.thumbnail = meta.image ?? s.thumbnail
            s = Filing.file(s, text: caption, sorter: sorter, places: places, among: categories)
        }
    }

    func drainInbox(pro: Bool) async {
        for share in Inbox.drain(Shared.inbox) {
            add(link: share.url, text: share.text, category: share.category, pro: pro)
        }
    }

    // MARK: - importer

    /// Ajoute les enregistrés d'un export ; sans Pro, les 100 plus récents. Rend le nombre ajouté.
    func importItems(_ items: [ImportParser.Item], pro: Bool, progress: (Int) -> Void) async -> Int {
        let sorted = items.sorted { ($0.savedAt ?? .distantPast) > ($1.savedAt ?? .distantPast) }
        var added = 0
        for item in pro ? sorted : Array(sorted.prefix(100)) {
            if library.saves.contains(where: { $0.url == item.url }) { continue }
            var save = Save(url: item.url, platform: item.platform, createdAt: item.savedAt ?? Date())
            let meta = await Fetcher.metadata(for: item.url)
            save.title = String((meta?.title ?? "").prefix(140))
            save.author = meta?.author ?? ""
            save.thumbnail = meta?.image
            save = Filing.file(save, text: "", sorter: sorter, places: places, among: library.categories)
            // l'import a sa propre limite (100), la limite des 30 ne s'applique pas
            if case .added = library.add(save, pro: true) { added += 1 }
            progress(added)
        }
        return added
    }

    // MARK: - modifier

    func toggleDone(_ id: UUID) { library.toggleDone(id) }
    func update(_ id: UUID, _ change: (inout Save) -> Void) { library.update(id, change) }
    func delete(_ id: UUID) { library.delete(id) }

    func markShown(_ id: UUID) { library.update(id) { $0.lastShownAt = Date() } }

    /// Carte triée d'un balayage : gardée pour bientôt, rangée de côté, ou déjà faite.
    func triage(_ id: UUID, _ choice: Triage) {
        switch choice {
        case .keep: library.update(id) { $0.lastShownAt = Date() }
        case .archive: library.update(id) { $0.archived = true }
        case .done: library.toggleDone(id)
        }
        library.game.earn(.sorted)
    }

    func addExamples() {
        library.removeExamples()
        for save in Demo.saves() { library.add(save, pro: true) }
    }

    func removeExamples() { library.removeExamples() }

    // MARK: - rappel quotidien (la pioche)

    func setDailyReminder(_ on: Bool) async -> Bool {
        let center = UNUserNotificationCenter.current()
        center.removePendingNotificationRequests(withIdentifiers: ["daily"])
        guard on, (try? await center.requestAuthorization(options: [.alert, .sound])) == true else { return false }
        let content = UNMutableNotificationContent()
        content.title = tr("Ta pioche du jour 🌰", "Today's pick 🌰")
        content.body = tr("Une trouvaille que tu avais oubliée t'attend.", "A find you had forgotten is waiting.")
        let trigger = UNCalendarNotificationTrigger(dateMatching: DateComponents(hour: 18, minute: 30), repeats: true)
        try? await center.add(UNNotificationRequest(identifier: "daily", content: content, trigger: trigger))
        return true
    }
}

enum Triage { case keep, archive, done }

enum Fetcher {
    /// L'aperçu officiel (oEmbed) sinon les balises de la page. Jamais d'erreur : au pire, rien.
    static func metadata(for url: String) async -> Metadata? {
        if url.hasPrefix("https://nutkin.app/exemple/") { return nil }
        func get(_ u: URL) async -> Data? {
            var r = URLRequest(url: u, timeoutInterval: 8)
            r.setValue("Mozilla/5.0 (iPhone; CPU iPhone OS 26_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148", forHTTPHeaderField: "User-Agent")
            guard let (data, resp) = try? await URLSession.shared.data(for: r), (resp as? HTTPURLResponse)?.statusCode == 200 else { return nil }
            return data
        }
        if let o = MetadataParser.oembed(for: url), let d = await get(o), let m = MetadataParser.parseOEmbed(d) { return m }
        guard let u = URL(string: url), let d = await get(u) else { return nil }
        let m = MetadataParser.parseHTML(String(decoding: d.prefix(600_000), as: UTF8.self))
        return m.title == nil && m.image == nil ? nil : m
    }
}
