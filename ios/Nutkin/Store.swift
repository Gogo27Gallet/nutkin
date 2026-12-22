import NutkinCore
import SwiftUI
import UserNotifications

/// L'état de l'app : la bibliothèque sur le disque et tout ce qui la modifie.
@MainActor
@Observable
final class Store {
    private(set) var library: Library { didSet { persist() } }
    var onboarded: Bool { didSet { UserDefaults.standard.set(onboarded, forKey: "onboarded") } }
    var firstName: String { didSet { UserDefaults.standard.set(firstName, forKey: "firstName") } }
    /// « fr », « en » ou nil (comme le téléphone).
    var language: String? {
        didSet { Shared.defaults.set(language, forKey: "language"); Shared.applyLanguage() }
    }
    /// Mode démo : plus de limite des 30 (les achats ne fonctionnent pas sur une installation gratuite).
    var limitOff: Bool { didSet { Shared.defaults.set(limitOff, forKey: "limitOff") } }
    var limitHit = false

    @ObservationIgnored private let file: URL
    @ObservationIgnored private var pro = UserDefaults.standard.bool(forKey: "pro")

    init() {
        Shared.applyLanguage()
        file = Shared.folder.appendingPathComponent("library.json")
        library = (try? JSONDecoder().decode(Library.self, from: Data(contentsOf: file))) ?? Library()
        onboarded = UserDefaults.standard.bool(forKey: "onboarded")
        firstName = UserDefaults.standard.string(forKey: "firstName") ?? ""
        language = Shared.defaults.string(forKey: "language")
        limitOff = Shared.limitOff
        if let shot = Shot.name {
            library = Shot.library
            onboarded = !shot.hasPrefix("onboarding")
            firstName = "Léa"
        }
        if library.playlists.isEmpty && onboarded { library.ensurePlaylists(chosen: []) }
        Shared.write(ShareSnapshot(library, pro: pro))
    }

    private func persist() {
        do { try JSONEncoder().encode(library).write(to: file, options: .atomic) }
        catch { print("Nutkin : bibliothèque non écrite, \(error)") }
        Shared.write(ShareSnapshot(library, pro: pro))
    }

    func setPro(_ on: Bool) {
        pro = on
        Shared.write(ShareSnapshot(library, pro: on))
    }

    // MARK: - playlists

    var playlists: [Playlist] { library.playlists }
    func playlist(_ id: String) -> Playlist { library.playlist(id) }

    func start(goals: [String], custom: [(emoji: String, name: String)]) {
        library.ensurePlaylists(chosen: goals)
        for c in custom where !library.playlists.contains(where: { $0.name.caseInsensitiveCompare(c.name) == .orderedSame }) {
            library.createPlaylist(name: c.name, emoji: c.emoji)
        }
    }

    @discardableResult
    func createPlaylist(name: String, emoji: String, rules: PlaylistRules) -> String {
        library.createPlaylist(name: name, emoji: emoji, rules: rules)
    }

    func editPlaylist(_ id: String, name: String, emoji: String, rules: PlaylistRules) {
        library.editPlaylist(id, name: name, emoji: emoji, rules: rules)
    }

    func deletePlaylist(_ id: String) { library.deletePlaylist(id) }

    // MARK: - ajouter

    /// Range un lien : tout de suite avec le texte connu, puis complété (et trié) par l'aperçu du réseau.
    @discardableResult
    func add(link: String, text: String = "", playlist: String? = nil, pro: Bool) -> Library.AddResult? {
        guard let raw = Links.first(in: link) else { return nil }
        let url = Links.normalize(raw)
        let caption = text.replacingOccurrences(of: raw, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        var lib = library
        if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }
        var save = Save(url: url, platform: Links.platform(url), title: String(caption.prefix(140)), caption: caption,
                        category: playlist ?? DefaultCollections.inboxID)
        if playlist == nil { save = lib.file(save, sorter: Shared.sorter, places: Shared.places) }
        let result = lib.add(save, pro: pro || limitOff)
        switch result {
        case .added(let id):
            library = lib
            Task { await enrich(id, sort: playlist == nil) }
        case .limit: limitHit = true
        case .duplicate: break
        }
        return result
    }

    private func enrich(_ id: UUID, sort: Bool) async {
        guard let save = library.saves.first(where: { $0.id == id }), let meta = await Fetcher.metadata(for: save.url) else { return }
        var lib = library
        guard var s = lib.saves.first(where: { $0.id == id }) else { return }
        if let t = meta.title, !t.isEmpty {
            s.title = String(t.prefix(140))
            s.caption = t
        }
        s.author = meta.author ?? s.author
        s.thumbnail = meta.image ?? s.thumbnail
        if sort { s = lib.file(s, sorter: Shared.sorter, places: Shared.places) }
        else if s.place == nil { s.place = Shared.places.find(s.caption) }
        lib.update(id) { $0 = s }
        library = lib
    }

    /// Ce que la feuille de partage a déposé.
    func drainInbox(pro: Bool) async {
        for share in Inbox.drain(Shared.inbox) {
            var lib = library
            if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }
            if let p = share.newPlaylist { lib.insertPlaylist(p) }
            let url = Links.normalize(share.url)
            let caption = share.text.replacingOccurrences(of: share.url, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
            var save = Save(url: url, platform: Links.platform(url), title: String((share.title ?? caption).prefix(140)),
                            caption: share.title ?? caption, author: share.author ?? "", thumbnail: share.thumbnail,
                            createdAt: share.date)
            if let c = share.category {
                save.category = lib.materialize(c)
                save.place = Shared.places.find(save.caption)
            } else {
                save = lib.file(save, sorter: Shared.sorter, places: Shared.places)
            }
            switch lib.add(save, pro: pro || limitOff) {
            case .added(let id):
                library = lib
                if share.title == nil || share.thumbnail == nil { await enrich(id, sort: share.category == nil) }
            case .limit: limitHit = true
            case .duplicate: break
            }
        }
    }

    // MARK: - importer

    /// Ajoute les enregistrés d'un export ; sans Pro, les 100 plus récents. Rend le nombre ajouté.
    func importItems(_ items: [ImportParser.Item], pro: Bool, progress: (Int) -> Void) async -> Int {
        let sorted = items.sorted { ($0.savedAt ?? .distantPast) > ($1.savedAt ?? .distantPast) }
        var added = 0
        if library.playlists.isEmpty { library.ensurePlaylists(chosen: []) }
        for item in pro || limitOff ? sorted : Array(sorted.prefix(100)) {
            if library.saves.contains(where: { $0.url == item.url }) { continue }
            let meta = await Fetcher.metadata(for: item.url)
            var lib = library
            var save = Save(url: item.url, platform: item.platform, title: String((meta?.title ?? "").prefix(140)),
                            caption: meta?.title ?? "", author: meta?.author ?? "", thumbnail: meta?.image,
                            createdAt: item.savedAt ?? Date())
            save = lib.file(save, sorter: Shared.sorter, places: Shared.places)
            // l'import a sa propre limite (100), la limite des 30 ne s'applique pas
            if case .added = lib.add(save, pro: true) { added += 1; library = lib }
            progress(added)
        }
        return added
    }

    // MARK: - modifier

    func toggleDone(_ id: UUID) { library.toggleDone(id) }
    func toggleFavorite(_ id: UUID) { library.update(id) { $0.favorite.toggle() } }
    func update(_ id: UUID, _ change: (inout Save) -> Void) { library.update(id, change) }
    func delete(_ id: UUID) { library.delete(id) }
    func move(_ ids: Set<UUID>, to playlist: String) {
        var lib = library
        for id in ids { lib.update(id) { $0.category = playlist } }
        library = lib
    }
    func delete(_ ids: Set<UUID>) {
        var lib = library
        for id in ids { lib.delete(id) }
        library = lib
    }
    /// Annuler une suppression.
    func restore(_ save: Save) {
        var lib = library
        lib.saves.append(save)
        lib.saves.sort { $0.createdAt > $1.createdAt }
        library = lib
    }

    func markShown(_ id: UUID) { library.update(id) { $0.lastShownAt = Date() } }
    func earnSorted() { library.game.earn(.sorted) }

    // MARK: - exemples

    /// « Voir avec des exemples » : les sept d'Android.
    func addBasicExamples() {
        var lib = library
        lib.addExamples(Demo.saves())
        library = lib
    }

    /// Mode démo : les 412 trouvailles rangées dans les playlists, avec photos et lieux.
    func addDemoLibrary() {
        var lib = library
        lib.addExamples(DemoData.saves())
        library = lib
    }

    func removeExamples() { library.removeExamples() }

    // MARK: - données

    func exportFile() -> URL? {
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("nutkin-export.json")
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted]
        encoder.dateEncodingStrategy = .iso8601
        do { try encoder.encode(library).write(to: url, options: .atomic); return url } catch { return nil }
    }

    func wipe() {
        library = Library()
        firstName = ""
        onboarded = false
    }

    // MARK: - rappel quotidien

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
