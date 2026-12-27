import NutkinCore
import SwiftUI
import UserNotifications

/// L'état de l'app : la bibliothèque sur le disque et tout ce qui la modifie.
@MainActor
@Observable
final class Store {
    private(set) var library: Library {
        didSet {
            persist()
            // la série a bougé : le rappel du soir est recalé
            if library.game != oldValue.game { let game = library.game; Task { await StreakReminder.schedule(game) } }
        }
    }
    /// Bilan ou adresses qui tombent, à montrer en plein écran.
    var moment: Moment?
    /// Vidéos dont les lieux sont en train d'être situés : on les fête une fois tous posés.
    private(set) var locating: Set<UUID> = []
    /// Liens collés dont l'aperçu et les lieux arrivent encore.
    private(set) var enriching: Set<UUID> = []
    var onboarded: Bool { didSet { UserDefaults.standard.set(onboarded, forKey: "onboarded") } }
    var firstName: String { didSet { UserDefaults.standard.set(firstName, forKey: "firstName") } }
    /// « fr », « en » ou nil (comme le téléphone).
    var language: String? {
        didSet { Shared.defaults.set(language, forKey: "language"); Shared.applyLanguage() }
    }
    /// Mode démo : plus de limite des 30 (les achats ne fonctionnent pas sur une installation gratuite).
    var limitOff: Bool { didSet { Shared.defaults.set(limitOff, forKey: "limitOff") } }
    var limitHit = false
    /// Un partage arrivé en ouvrant l'app (installation sans dossier commun) : la feuille « Ranger » s'affiche.
    var incoming: IncomingShare?
    /// Message bref en haut de l'écran (« Rangé dans … »).
    var notice: String?
    @ObservationIgnored private var repaired: Set<UUID> = []
    /// Lieux déjà cherchés sur la carte pendant ce lancement.
    @ObservationIgnored private var tried: Set<String> = []
    /// La synchro du compte : prévenue après chaque modification.
    @ObservationIgnored var onLibraryChange: (() -> Void)?
    @ObservationIgnored private var applyingSync = false
    /// Écrans qui ont leurs propres boutons en bas : « Garder un lien » s'efface.
    var bottomTaken: Set<UUID> = []
    /// « Voir sur le globe » depuis la démo.
    var wantsGlobe = false
    /// La trouvaille que le globe doit montrer (« Les voir sur la carte »).
    var mapFocus: UUID?
    /// La clé de l'IA (collée dans « Moi ») et ce qui ne va pas, le cas échéant.
    var aiKey: String { didSet { Shared.aiKey = aiKey; aiProblem = "" } }
    private(set) var aiProblem = ""
    private(set) var lastShare: Date? { didSet { UserDefaults.standard.set(lastShare, forKey: "lastShare") } }

    @ObservationIgnored private let file: URL
    @ObservationIgnored private var pro = UserDefaults.standard.bool(forKey: "pro")
    /// Écritures sur le disque dans l'ordre, hors du fil principal : une grosse bibliothèque ne fait plus saccader.
    @ObservationIgnored private let disk = DispatchQueue(label: "app.nutkin.disk", qos: .utility)

    /// Après une restauration : une copie venue de l'ordinateur n'a pas forcément de playlists.
    func ensurePlaylists() {
        if library.playlists.isEmpty { library.ensurePlaylists(chosen: []) }
    }

    init() {
        Shared.applyLanguage()
        file = Shared.folder.appendingPathComponent("library.json")
        // le dossier commun vient d'apparaître (nouvelle signature) : on y emporte la bibliothèque
        let old = Shared.documents.appendingPathComponent("library.json")
        if Shared.container != nil, !FileManager.default.fileExists(atPath: file.path) { try? FileManager.default.copyItem(at: old, to: file) }
        aiKey = Shared.aiKey
        lastShare = UserDefaults.standard.object(forKey: "lastShare") as? Date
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
        // l'instantané doit exister tout de suite : c'est lui que la feuille de partage cherche
        Shared.write(ShareSnapshot(library, pro: pro))
        DemoImages.prewarm(library.saves.prefix(60).compactMap(\.thumbnail))
        Task.detached(priority: .utility) { _ = Shared.sorter; _ = Shared.places }
    }

    private func persist() {
        let snapshot = self.library, isPro = self.pro, target = self.file
        disk.async {
            do { try JSONEncoder().encode(snapshot).write(to: target, options: .atomic) }
            catch { print("Nutkin : bibliothèque non écrite, \(error)") }
            Shared.write(ShareSnapshot(snapshot, pro: isPro))
        }
        if !applyingSync { onLibraryChange?() }
    }

    /// Ce que la synchro a reçu : écrit seulement si quelque chose a changé, sans relancer un envoi.
    func applySync(_ new: Library, previous: Library) {
        guard (try? Self.canonical(new)) != (try? Self.canonical(previous)) else { return }
        applyingSync = true
        library = new
        applyingSync = false
    }

    private static func canonical(_ l: Library) throws -> Data {
        let e = JSONEncoder()
        e.outputFormatting = [.sortedKeys]
        return try e.encode(l)
    }

    /// Les liens arrivés de l'ordinateur sans titre ni image.
    func complete(_ ids: [UUID]) async {
        for id in ids.prefix(30) {
            await enrich(id, sort: library.saves.first(where: { $0.id == id })?.category == DefaultCollections.inboxID)
        }
    }

    /// Avant de passer en arrière-plan : tout est écrit.
    func flush() { disk.sync {} }

    var snapshot: ShareSnapshot { ShareSnapshot(library, pro: pro || limitOff) }

    func setPro(_ on: Bool) {
        pro = on
        Shared.write(ShareSnapshot(library, pro: on))
    }

    // MARK: - playlists

    var playlists: [Playlist] { library.playlists }
    func playlist(_ id: String) -> Playlist { library.playlist(id) }

    func start(goals: [String], custom: [(emoji: String, name: String)]) {
        var lib = library
        lib.ensurePlaylists(chosen: goals)
        var chosen = goals
        for c in custom {
            if let p = lib.playlists.first(where: { $0.name.caseInsensitiveCompare(c.name) == .orderedSame }) { chosen.append(p.id) }
            else { chosen.append(lib.createPlaylist(name: c.name, emoji: c.emoji)) }
        }
        // ce que la personne a choisi passe devant, partout
        lib.prioritize(chosen)
        library = lib
    }

    @discardableResult
    func createPlaylist(name: String, emoji: String, rules: PlaylistRules) -> String {
        Analytics.shared.feature("new_playlist")
        return library.createPlaylist(name: name, emoji: emoji, rules: rules)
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
            Analytics.shared.feature("add_link")
            Analytics.shared.log("save_added", ["platform": .text(save.platform.rawValue), "via": .text("add")])
            enriching.insert(id)
            Task { await enrich(id, sort: playlist == nil); enriching.remove(id) }
        case .limit: limitHit = true
        case .duplicate: break
        }
        return result
    }

    private func enrich(_ id: UUID, sort: Bool) async {
        guard let save = library.saves.first(where: { $0.id == id }) else { return }
        var metaPlace: Place?
        if let meta = await Fetcher.metadata(for: save.url) {
            metaPlace = meta.place
            if let image = meta.image { await RemoteImage.keep(image) }
            var lib = library
            guard var s = lib.saves.first(where: { $0.id == id }) else { return }
            if let t = meta.title, !t.isEmpty {
                s.title = String(t.prefix(140))
                s.caption = meta.caption ?? t
            } else if let c = meta.caption {
                s.caption = c
            }
            s.music = meta.music.isEmpty ? s.music : meta.music
            s.transcript = meta.transcript.isEmpty ? s.transcript : meta.transcript
            s.author = meta.author ?? s.author
            s.thumbnail = meta.image ?? s.thumbnail
            s.place = meta.place ?? s.place
            if sort { s = lib.file(s, sorter: Shared.sorter, places: Shared.places) }
            else if s.place == nil { s.place = Shared.places.find(s.caption) }
            lib.update(id) { $0 = s }
            library = lib
        }
        if sort { await assist(id) }
        await analyze(id, poi: metaPlace)
        if let s = library.saves.first(where: { $0.id == id }) {
            Analytics.shared.log("save_analyzed", ["platform": .text(s.platform.rawValue), "places": .number(s.spots.count),
                                                   "speech": .flag(!s.transcript.isEmpty), "music": .flag(!s.music.isEmpty)])
        }
    }

    // MARK: - ce que dit la vidéo

    /// Tous les lieux de la légende et des paroles. Rend le nombre ajouté.
    private func extract(_ id: UUID, poi: Place? = nil) async -> Int {
        guard let s = library.saves.first(where: { $0.id == id }), !s.isExample else { return 0 }
        let text = s.caption.hasPrefix(s.title) ? s.caption : "\(s.title)\n\(s.caption)"
        let author = s.author, transcript = s.transcript
        let found = await Task.detached(priority: .utility) {
            PlaceFinder.all(text, gazetteer: Shared.places, poi: poi, author: author, transcript: transcript)
        }.value
        var lib = library
        let added = lib.addFound(id, found)
        if added > 0 { library = lib }
        return added
    }

    @discardableResult
    private func analyze(_ id: UUID, poi: Place? = nil) async -> Int {
        locating.insert(id)
        defer { locating.remove(id) }
        let added = await extract(id, poi: poi)
        await locate(id)
        return added
    }

    /// Situe sur la carte les lieux pas encore trouvés.
    func locate(_ id: UUID) async {
        guard let s = library.saves.first(where: { $0.id == id }), !s.isExample else { return }
        for spot in s.spots.filter({ $0.lat == nil && !tried.contains($0.id) }).prefix(15) {
            tried.insert(spot.id)
            guard let at = await Geocoder.find(spot) else { continue }
            library.locate(id, spot: spot.id, lat: at.lat, lon: at.lon, address: at.address)
        }
    }

    /// « Analyser à nouveau » : pour les vidéos gardées avant que l'app sache lire les paroles.
    /// Rend le nombre de lieux ajoutés, ou nil si la page n'a pas répondu.
    func reanalyze(_ id: UUID) async -> Int? {
        guard let save = library.saves.first(where: { $0.id == id }), let meta = await Fetcher.metadata(for: save.url) else { return nil }
        library.update(id) { s in
            // une légende coupée (aperçu court) est remplacée par la complète
            if let c = meta.caption ?? meta.title, c.count > s.caption.count { s.caption = c }
            if s.author.isEmpty { s.author = meta.author ?? "" }
            s.thumbnail = s.thumbnail ?? meta.image
            if !meta.music.isEmpty { s.music = meta.music }
            if !meta.transcript.isEmpty { s.transcript = meta.transcript }
        }
        tried.subtract(library.saves.first(where: { $0.id == id })?.spots.map(\.id) ?? [])
        let added = await analyze(id, poi: meta.place)
        Analytics.shared.log("reanalyze", ["platform": .text(save.platform.rawValue), "added": .number(added)])
        return added
    }

    /// Les vidéos gardées sans titre ni image (lecture ratée) sont relues, une fois par lancement.
    func repairPreviews() async {
        let broken = library.saves.filter {
            !$0.isExample && $0.platform == .tiktok && ($0.thumbnail == nil || $0.title.isEmpty) && !repaired.contains($0.id)
        }.prefix(15)
        repaired.formUnion(broken.map(\.id))
        for save in broken { await enrich(save.id, sort: save.category == DefaultCollections.inboxID) }
    }

    // MARK: - l'IA

    /// L'IA relit la trouvaille et la change de playlist si elle est sûre d'elle.
    @discardableResult
    private func assist(_ id: UUID) async -> Bool {
        guard Assistant.on, let save = library.saves.first(where: { $0.id == id }) else { return false }
        let text = [save.title, save.caption == save.title ? "" : save.caption].joined(separator: " ")
        do {
            let local = save.category == DefaultCollections.inboxID ? nil : save.category
            let match = try await Assistant.pick(text: text, url: save.url, library: library, local: local)
            aiProblem = ""
            // la personne a pu la déplacer entre-temps : son choix gagne
            guard let match, library.saves.first(where: { $0.id == id })?.category == save.category else { return false }
            var lib = library
            let category = lib.materialize(match.id)
            lib.update(id) { $0.category = category }
            library = lib
            return category != save.category
        } catch {
            aiProblem = (error as? Assistant.Failure)?.message ?? ""
            return false
        }
    }

    /// « Ranger En vrac avec l'IA » : rend le nombre de trouvailles rangées.
    func sortInboxWithAI() async -> Int {
        var moved = 0
        for save in library.saves(in: DefaultCollections.inboxID) {
            if await assist(save.id) { moved += 1 }
            if !aiProblem.isEmpty { break }
        }
        return moved
    }

    /// Le bouton « Tester » : une recette évidente doit aller dans « À cuisiner ».
    func testAI() async -> String {
        var sample = Library()
        sample.ensurePlaylists(chosen: ["cuisine"])
        let text = "Pâtes crémeuses au citron en 15 minutes #recette"
        do {
            _ = try await Assistant.scores(text: text, url: nil, candidates: sample.aiCandidates(for: text))
            aiProblem = ""
            return tr("L'IA répond ✓", "The AI is answering ✓")
        } catch {
            aiProblem = (error as? Assistant.Failure)?.message ?? tr("L'IA ne répond pas", "The AI isn't answering")
            return aiProblem
        }
    }

    // MARK: - ce qui vient du partage

    /// Ce que la feuille de partage a déposé.
    func drainInbox(pro: Bool) async {
        for share in Shared.pending() { receive(share, pro: pro) }
    }

    /// Range un partage : la playlist choisie est respectée, sinon les mots puis l'IA décident.
    /// Rend la phrase à afficher quand le partage arrive par l'adresse de l'app.
    @discardableResult
    func receive(_ share: PendingShare, pro: Bool) -> String? {
        var lib = library
        if lib.playlists.isEmpty { lib.ensurePlaylists(chosen: []) }
        if let p = share.newPlaylist { lib.insertPlaylist(p) }
        let url = Links.normalize(share.url)
        let caption = share.text.replacingOccurrences(of: share.url, with: " ").trimmingCharacters(in: .whitespacesAndNewlines)
        var save = Save(url: url, platform: Links.platform(url), title: String((share.title ?? caption).prefix(140)),
                        caption: share.caption ?? share.title ?? caption, author: share.author ?? "", thumbnail: share.thumbnail,
                        createdAt: share.date)
        save.place = share.place
        save.music = share.music ?? ""
        save.transcript = share.transcript ?? ""
        if let t = share.thumbnail { Task { await RemoteImage.keep(t) } }
        if let c = share.category {
            save.category = lib.materialize(c)
            save.place = save.place ?? Shared.places.find(save.caption)
        } else {
            save = lib.file(save, sorter: Shared.sorter, places: Shared.places)
        }
        lastShare = Date()
        Analytics.shared.feature("share")
        switch lib.add(save, pro: pro || limitOff) {
        case .added(let id):
            library = lib
            Analytics.shared.log("save_added", ["platform": .text(save.platform.rawValue), "via": .text("share")])
            if share.title == nil || share.thumbnail == nil || share.category == nil {
                Task { await enrich(id, sort: share.category == nil) }
            } else {
                Task { await analyze(id, poi: share.place) }
            }
            let p = playlist(save.category)
            return tr("\(p.emoji) Rangé dans \(p.name)", "\(p.emoji) Saved to \(p.name)")
        case .duplicate(let id):
            // déjà gardée : la playlist touchée devient la sienne
            if share.category != nil { lib.update(id) { $0.category = save.category }; library = lib }
            return tr("Déjà gardée", "Already saved")
        case .limit: limitHit = true
        }
        return nil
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
                            caption: meta?.caption ?? meta?.title ?? "", author: meta?.author ?? "", thumbnail: meta?.image,
                            createdAt: item.savedAt ?? Date())
            save.music = meta?.music ?? ""
            save.transcript = meta?.transcript ?? ""
            save = lib.file(save, sorter: Shared.sorter, places: Shared.places)
            // l'import a sa propre limite (100), la limite des 30 ne s'applique pas
            if case .added(let id) = lib.add(save, pro: true) {
                added += 1
                library = lib
                // les lieux sont repérés tout de suite, situés à l'ouverture (la carte d'Apple limite les demandes)
                _ = await extract(id, poi: meta?.place)
                // ce que les mots n'ont pas su ranger : l'IA le relit
                if save.category == DefaultCollections.inboxID { await assist(id) }
            }
            progress(added)
        }
        Analytics.shared.log("feature_used", ["feature": .text("import"), "count": .number(added)])
        return added
    }

    // MARK: - modifier

    func toggleDone(_ id: UUID) { library.toggleDone(id); Analytics.shared.log("done") }
    func toggleFavorite(_ id: UUID) { library.update(id) { $0.favorite.toggle() }; Analytics.shared.log("favorite") }
    func setAlso(_ id: UUID, _ playlist: String, _ on: Bool) {
        var lib = library
        let target = on ? lib.materialize(playlist) : playlist
        lib.setAlso(id, target, on)
        library = lib
        Analytics.shared.log("also_playlist", ["on": .flag(on)])
    }
    func update(_ id: UUID, _ change: (inout Save) -> Void) { library.update(id, change) }
    func delete(_ id: UUID) { library.delete(id); Analytics.shared.log("delete") }
    func move(_ ids: Set<UUID>, to playlist: String) {
        var lib = library
        for id in ids { lib.update(id) { $0.category = playlist; $0.also.removeAll { $0 == playlist } } }
        Analytics.shared.log("move_playlist", ["count": .number(ids.count)])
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
    func openChest() { if library.game.openChest() { Analytics.shared.feature("chest") } }
    func seeRecap() { library.game.seeRecap() }
    func acknowledgeLevel() { library.game.acknowledgeLevel() }

    // MARK: - exemples

    /// « Voir avec des exemples » : les sept d'Android.
    func addBasicExamples() {
        var lib = library
        lib.addExamples(Demo.saves())
        library = lib
    }

    /// Mode démo : les 412 trouvailles rangées dans les playlists, avec photos et lieux.
    func addDemoLibrary(_ saves: [Save]? = nil) {
        var lib = library
        lib.addExamples(saves ?? DemoData.saves())
        library = lib
        DemoImages.prewarm(lib.saves.prefix(60).compactMap(\.thumbnail))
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
        aiKey = Shared.builtInKey
        lastShare = nil
        Suggestions.forgetAll()
        library = Library()
        firstName = ""
        onboarded = false
    }
}

struct IncomingShare: Identifiable {
    let id = UUID()
    let share: PendingShare
}
