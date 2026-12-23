import AuthenticationServices
import CryptoKit
import NutkinCore
import SwiftUI
import UniformTypeIdentifiers

/// Sauvegarde et synchro dans le Drive de la personne : aucun compte Nutkin, aucun serveur à nous.
/// Google Drive (dossier caché, un fichier par appareil), ou un fichier qu'elle choisit (iCloud, OneDrive, Dropbox…).
@MainActor
@Observable
final class Backup {
    enum Kind: String { case drive, file }

    /// Renseigné dans Info.plist (« GoogleIOSClientID ») : sans lui, le bouton Google Drive n'apparaît pas.
    static let google: GoogleAuth? = {
        let id = Bundle.main.object(forInfoDictionaryKey: "GoogleIOSClientID") as? String ?? ""
        return id.hasSuffix(".apps.googleusercontent.com") ? GoogleAuth(clientID: id) : nil
    }()

    private(set) var kind: Kind? = UserDefaults.standard.string(forKey: "backupKind").flatMap(Kind.init(rawValue:))
    private(set) var fileName: String = UserDefaults.standard.string(forKey: "backupFile") ?? ""
    private(set) var lastSync: Date? = UserDefaults.standard.object(forKey: "lastSync") as? Date
    private(set) var syncing = false
    /// Le compte relié puis les autres appareils : qui a bien écrit dans ce Drive.
    private(set) var seen: String = UserDefaults.standard.string(forKey: "backupSeen") ?? ""
    var problem = ""

    @ObservationIgnored private weak var store: Store?
    @ObservationIgnored private var again = false
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private let stateFile = Shared.documents.appendingPathComponent("sync.json")

    func attach(_ store: Store) {
        self.store = store
        store.onLibraryChange = { [weak self] in self?.syncSoon() }
    }

    // MARK: - choisir où

    func connectDrive(_ web: WebAuthenticationSession) async {
        guard let auth = Self.google else { return }
        problem = ""
        let verifier = Self.base64URL(Data((0..<48).map { _ in UInt8.random(in: 0...255) }))
        let challenge = Self.base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
        guard let url = auth.authorizeURL(challenge: challenge) else { return }
        do {
            let back = try await web.authenticate(using: url, callbackURLScheme: auth.scheme)
            let items = URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems ?? []
            guard let code = items.first(where: { $0.name == "code" })?.value else {
                problem = tr("Google Drive n'a pas été connecté.", "Google Drive wasn't connected.")
                return
            }
            keep(try await auth.token(code: code, verifier: verifier))
            start(.drive, name: "")
            await sync()
        } catch ASWebAuthenticationSessionError.canceledLogin {
            // fenêtre fermée : rien à dire
        } catch {
            report(error)
        }
    }

    /// Un fichier choisi ou créé dans n'importe quel service de l'app Fichiers.
    func useFile(_ url: URL) async {
        problem = ""
        do {
            UserDefaults.standard.set(try ChosenFile.bookmark(url), forKey: "backupBookmark")
            start(.file, name: url.lastPathComponent)
            await sync()
        } catch {
            report(error)
        }
    }

    private func start(_ k: Kind, name: String) {
        try? FileManager.default.removeItem(at: stateFile)
        kind = k
        fileName = name
        UserDefaults.standard.set(k.rawValue, forKey: "backupKind")
        UserDefaults.standard.set(name, forKey: "backupFile")
        Analytics.shared.feature(k == .drive ? "drive_backup" : "file_backup")
    }

    /// Arrête la sauvegarde ; ce qui est déjà dans le Drive et sur le téléphone ne bouge pas.
    func disconnect() {
        pending?.cancel()
        kind = nil
        fileName = ""
        lastSync = nil
        problem = ""
        seen = ""
        for key in ["backupKind", "backupFile", "backupBookmark", "backupSeen", "lastSync"] { UserDefaults.standard.removeObject(forKey: key) }
        Keychain.delete("google")
        try? FileManager.default.removeItem(at: stateFile)
    }

    func eraseDrive() async {
        guard kind == .drive, !syncing else { return }
        syncing = true
        defer { syncing = false }
        do {
            let drive = GoogleDrive(access: try await access())
            for file in try await drive.files() { try await drive.delete(file) }
            disconnect()
        } catch {
            report(error)
        }
    }

    // MARK: - synchro

    /// Regroupe les modifications rapprochées en une seule écriture.
    func syncSoon() {
        guard kind != nil else { return }
        if syncing { again = true; return }
        pending?.cancel()
        pending = Task { [weak self] in
            try? await Task.sleep(for: .seconds(4))
            if !Task.isCancelled { await self?.sync() }
        }
    }

    func sync() async {
        guard let kind, !syncing else { return }
        syncing = true
        defer { syncing = false }
        repeat {
            again = false
            do {
                switch kind {
                case .drive: try await syncDrive()
                case .file: try await syncFile()
                }
                guard self.kind == kind else { return }
                lastSync = Date()
                UserDefaults.standard.set(lastSync, forKey: "lastSync")
                problem = ""
            } catch {
                report(error)
                return
            }
        } while again && self.kind != nil
    }

    private func syncDrive() async throws {
        let drive = GoogleDrive(access: try await access())
        let name = "nutkin-sync-ios-\(Self.deviceID).json"
        var documents: [SyncDocument] = []
        var mine: (file: DriveFile, document: SyncDocument)?
        var others: [String] = []
        let names = ["android": "Android", "ios": "iPhone", "web": tr("Ordinateur", "Computer")]
        for file in try await drive.files() {
            // dossier caché à nous : un fichier abîmé est simplement remplacé
            let data = try await drive.read(file)
            let document = (try? SyncDocument.read(data)) ?? SyncDocument()
            documents.append(document)
            if file.name == name {
                mine = (file, document)
            } else if let json = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any], let saves = json["saves"] as? [[String: Any]] {
                let parts = file.name.split(separator: "-")
                let kind = parts.count > 2 ? String(parts[2]) : "?"
                others.append("\(names[kind] ?? kind) \(saves.filter { ($0["deleted_at"] as? NSNumber) == nil }.count)")
            }
        }
        guard kind == .drive, let merged = merge(documents) else { return }
        let new = try merged.document.data()
        if let mine {
            if merged.document != mine.document { try await drive.update(mine.file, new) }
        } else {
            try await drive.create(name, new)
        }
        try remember(merged.state)
        let email = (try? await drive.user().email) ?? ""
        let line = others.isEmpty ? tr("Aucun autre appareil pour l'instant", "No other device yet")
            : tr("Autres appareils : ", "Other devices: ") + others.joined(separator: " · ")
        seen = [email, line].filter { !$0.isEmpty }.joined(separator: "\n")
        UserDefaults.standard.set(seen, forKey: "backupSeen")
    }

    private func syncFile() async throws {
        let url = try ChosenFile.url()
        let open = url.startAccessingSecurityScopedResource()
        defer { if open { url.stopAccessingSecurityScopedResource() } }
        let data = try await Task.detached { try ChosenFile.read(url) }.value
        let current = try SyncDocument.read(data)
        guard kind == .file, let merged = merge([current]) else { return }
        if merged.document != current || data.isEmpty {
            let new = try merged.document.data()
            try await Task.detached { try ChosenFile.write(url, new) }.value
        }
        try remember(merged.state)
    }

    /// Fusionne et applique à la bibliothèque, sans attente entre la lecture et l'écriture.
    private func merge(_ documents: [SyncDocument]) -> (document: SyncDocument, state: SyncState)? {
        guard let store, let kind else { return nil }
        let state = (try? JSONDecoder().decode(SyncState.self, from: Data(contentsOf: stateFile))) ?? SyncState(userID: kind.rawValue)
        let before = store.library
        let result = DocSync.run(before, state, documents)
        store.applySync(result.library, previous: before)
        if !result.toEnrich.isEmpty { Task { await store.complete(result.toEnrich) } }
        return (result.document, result.state)
    }

    /// La mémoire n'avance qu'une fois l'écriture réussie : sinon on recommence, sans rien perdre.
    private func remember(_ state: SyncState) throws {
        try JSONEncoder().encode(state).write(to: stateFile, options: .atomic)
    }

    /// Prénom du compte Google ; vide si on ne l'a pas.
    func accountFirstName() async -> String {
        guard kind == .drive, let token = try? await access(),
              let full = try? await GoogleDrive(access: token).user().name else { return "" }
        return String(full.split(separator: " ").first ?? "")
    }

    // MARK: - outils

    private func access() async throws -> String {
        guard let auth = Self.google, let data = Keychain.read("google"),
              let token = try? JSONDecoder().decode(GoogleToken.self, from: data) else { throw DriveError(code: 401) }
        if token.expiresAt > Date().addingTimeInterval(60) { return token.access }
        do {
            let new = try await auth.refresh(token)
            keep(new)
            return new.access
        } catch let e as DriveError where e.code == 400 || e.code == 401 {
            throw DriveError(code: 401)
        }
    }

    private func keep(_ token: GoogleToken) {
        if let d = try? JSONEncoder().encode(token) { _ = Keychain.write("google", d) }
    }

    private func report(_ error: Error) {
        if error is SyncDocument.NotNutkin {
            disconnect()
            problem = tr("Ce fichier n'est pas une sauvegarde Nutkin : je n'y ai pas touché.", "That file isn't a Nutkin backup: I left it untouched.")
        } else if let e = error as? DriveError, e.code == 401 {
            disconnect()
            problem = tr("Reconnecte Google Drive pour continuer la sauvegarde.", "Reconnect Google Drive to keep backing up.")
        } else if error is DriveError {
            problem = tr("Google Drive a refusé. Réessaie plus tard.", "Google Drive refused. Try again later.")
        } else if error is URLError {
            problem = tr("Hors ligne : on réessaiera.", "Offline: we'll try again.")
        } else {
            problem = tr("Fichier de sauvegarde inaccessible. On réessaiera.", "Can't reach the backup file. We'll try again.")
        }
    }

    private static var deviceID: String {
        if let id = UserDefaults.standard.string(forKey: "deviceID") { return id }
        let id = UUID().uuidString.lowercased()
        UserDefaults.standard.set(id, forKey: "deviceID")
        return id
    }

    private static func base64URL(_ d: Data) -> String {
        d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
}

/// Le fichier choisi par la personne : on en garde un « marque-page » pour le retrouver.
enum ChosenFile {
    static func bookmark(_ url: URL) throws -> Data {
        let open = url.startAccessingSecurityScopedResource()
        defer { if open { url.stopAccessingSecurityScopedResource() } }
        return try url.bookmarkData()
    }

    static func url() throws -> URL {
        guard let mark = UserDefaults.standard.data(forKey: "backupBookmark") else { throw CocoaError(.fileNoSuchFile) }
        var stale = false
        let url = try URL(resolvingBookmarkData: mark, bookmarkDataIsStale: &stale)
        if stale, let fresh = try? bookmark(url) { UserDefaults.standard.set(fresh, forKey: "backupBookmark") }
        return url
    }

    /// La lecture coordonnée télécharge d'abord le fichier s'il n'est que dans le nuage.
    static func read(_ url: URL) throws -> Data {
        var failure: NSError?
        var out: Swift.Result<Data, Error> = .failure(CocoaError(.fileReadUnknown))
        NSFileCoordinator().coordinate(readingItemAt: url, options: [], error: &failure) { u in out = Swift.Result { try Data(contentsOf: u) } }
        if let failure { throw failure }
        return try out.get()
    }

    static func write(_ url: URL, _ data: Data) throws {
        var failure: NSError?
        var out: Swift.Result<Void, Error> = .failure(CocoaError(.fileWriteUnknown))
        NSFileCoordinator().coordinate(writingItemAt: url, options: .forReplacing, error: &failure) { u in out = Swift.Result { try data.write(to: u) } }
        if let failure { throw failure }
        try out.get()
    }
}

/// Un fichier vide à poser là où la personne veut ; la première synchro le remplit.
struct EmptyBackup: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }
    init() {}
    init(configuration: ReadConfiguration) throws {}
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: Data()) }
}

/// La partie « Sauvegarde » de l'écran Moi.
struct BackupSection: View {
    @Environment(Backup.self) private var backup
    @Environment(\.webAuthenticationSession) private var web
    @State private var creating = false
    @State private var picking = false
    @State private var explainDrive = false
    @State private var erasing = false

    var body: some View {
        Section {
            if let kind = backup.kind { connected(kind) } else { choices }
            if backup.syncing { ProgressView() }
        } header: {
            Text(tr("Sauvegarde", "Backup"))
        } footer: {
            Text(!backup.problem.isEmpty ? backup.problem
                 : backup.kind != nil ? tr("Connecte le même Drive sur un autre appareil pour y retrouver tes trouvailles.", "Connect the same Drive on another device to get your finds there.")
                 : tr("Facultatif : la copie va dans TON Drive. Nutkin n'a aucun serveur qui la reçoit.", "Optional: the copy goes to YOUR Drive. No Nutkin server receives it."))
        }
    }

    @ViewBuilder private var choices: some View {
        if Backup.google != nil {
            Button { explainDrive = true } label: { Label { Text(tr("Connecter Google Drive", "Connect Google Drive")) } icon: { GoogleG(size: 20) } }
                .driveExplainer($explainDrive) { Task { await backup.connectDrive(web) } }
        }
        Button { creating = true } label: { Label(tr("Sauvegarder dans iCloud ou un autre Drive", "Back up to iCloud or another Drive"), systemImage: "icloud.and.arrow.up") }
            .fileExporter(isPresented: $creating, document: EmptyBackup(), contentType: .json, defaultFilename: "Nutkin") { result in
                if case .success(let url) = result { Task { await backup.useFile(url) } }
            }
        Button { picking = true } label: { Label(tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file"), systemImage: "folder") }
            .fileImporter(isPresented: $picking, allowedContentTypes: [.json]) { result in
                if case .success(let url) = result { Task { await backup.useFile(url) } }
            }
    }

    @ViewBuilder private func connected(_ kind: Backup.Kind) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(kind == .drive ? "Google Drive" : backup.fileName).font(.body.weight(.semibold))
            Text(backup.lastSync.map { tr("Sauvegardé le \($0.formatted(date: .abbreviated, time: .shortened))", "Backed up \($0.formatted(date: .abbreviated, time: .shortened))") }
                 ?? tr("Pas encore sauvegardé", "Not backed up yet"))
                .font(.footnote).foregroundStyle(.secondary)
        }
        if kind == .drive, !backup.seen.isEmpty {
            Text(backup.seen).font(.footnote).foregroundStyle(.secondary)
        }
        Button(tr("Synchroniser maintenant", "Sync now")) { Task { await backup.sync() } }.disabled(backup.syncing)
        Button(tr("Arrêter la sauvegarde", "Stop backing up")) { backup.disconnect() }
        if kind == .drive {
            Button(tr("Effacer la copie de Google Drive", "Erase the Google Drive copy"), role: .destructive) { erasing = true }
                .confirmationDialog(tr("Effacer la copie de Google Drive ?", "Erase the Google Drive copy?"), isPresented: $erasing, titleVisibility: .visible) {
                    Button(tr("Effacer", "Erase"), role: .destructive) { Task { await backup.eraseDrive() } }
                } message: {
                    Text(tr("Ce qui est sur ce téléphone reste.", "What is on this phone stays."))
                }
        }
    }
}

/// Les mêmes choix que dans « Moi », proposés dès l'accueil.
struct BackupOnboarding: View {
    @Environment(Backup.self) private var backup
    @Environment(\.webAuthenticationSession) private var web
    @State private var creating = false
    @State private var picking = false
    @State private var explainDrive = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if let kind = backup.kind {
                let place: String = kind == .drive ? "Google Drive" : backup.fileName
                Label(tr("Sauvegarde activée : \(place)", "Backup on: \(place)"), systemImage: "checkmark.circle.fill")
                    .font(.headline).foregroundStyle(.green)
            } else {
                if Backup.google != nil {
                    row("", "Google Drive", tr("Automatique, dans un dossier caché de ton Drive", "Automatic, in a hidden folder of your Drive"), google: true) {
                        explainDrive = true
                    }
                    .driveExplainer($explainDrive) { Task { await backup.connectDrive(web) } }
                }
                row("📁", tr("iCloud ou un autre Drive", "iCloud or another Drive"), tr("Crée le fichier de sauvegarde où tu veux", "Create the backup file wherever you like")) {
                    creating = true
                }
                .fileExporter(isPresented: $creating, document: EmptyBackup(), contentType: .json, defaultFilename: "Nutkin") { result in
                    if case .success(let url) = result { Task { await backup.useFile(url) } }
                }
                row("🔄", tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file"), tr("Tout revient sur ce téléphone", "Everything comes back to this phone")) {
                    picking = true
                }
                .fileImporter(isPresented: $picking, allowedContentTypes: [.json]) { result in
                    if case .success(let url) = result { Task { await backup.useFile(url) } }
                }
            }
            if backup.syncing { ProgressView() }
            if !backup.problem.isEmpty { Text(backup.problem).font(.footnote).foregroundStyle(.red) }
        }
    }

    private func row(_ emoji: String, _ title: String, _ subtitle: String, google: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 14) {
                if google { GoogleG(size: 24) } else { Text(emoji).font(.title2) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline)
                    Text(subtitle).font(.footnote).foregroundStyle(.secondary)
                }
                Spacer()
            }
            .padding(16).card()
        }
        .buttonStyle(.plain)
    }
}

/// 📱 ↔ ☁️ ↔ 💻 : ce que la sauvegarde relie.
struct CloudHero: View {
    var body: some View {
        HStack(spacing: 10) {
            tile("📱", 62, Theme.card)
            arrow
            tile("☁️", 84, Theme.accent)
            arrow
            tile("💻", 62, Theme.card)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .accessibilityHidden(true)
    }

    private var arrow: some View { Text("⇄").font(.headline).foregroundStyle(Theme.accent) }

    private func tile(_ emoji: String, _ size: CGFloat, _ color: Color) -> some View {
        Text(emoji).font(.system(size: size * 0.45))
            .frame(width: size, height: size)
            .background(color, in: .rect(cornerRadius: size * 0.3))
            .shadow(color: .black.opacity(0.1), radius: 10, y: 5)
    }
}

// MARK: - Google

/// Le « G » de Google, couleurs officielles : uniquement sur ce qui mène chez Google.
struct GoogleG: View {
    var size: CGFloat = 20
    var body: some View {
        if let path = Bundle.main.path(forResource: "Google", ofType: "png"), let img = UIImage(contentsOfFile: path) {
            Image(uiImage: img).resizable().frame(width: size, height: size).accessibilityHidden(true)
        }
    }
}

/// Le bouton blanc avec le « G » de Google.
struct GoogleButtonLabel: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        HStack(spacing: 10) {
            GoogleG()
            Text(text).font(.headline).foregroundStyle(Color.black)
        }
        .frame(maxWidth: .infinity).frame(height: 54)
        .background(Color.white, in: .capsule)
        .overlay(Capsule().stroke(Color.black.opacity(0.12)))
        .contentShape(.capsule)
    }
}

/// Avant l'écran de Google, dont le texte fait peur : ce que Nutkin peut voir, et ce qu'il ne peut pas.
private struct DriveExplainerSheet: View {
    let go: () -> Void
    let cancel: () -> Void
    @State private var height: CGFloat = 480

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(tr("Une copie dans ton Drive", "A copy in your Drive")).font(.system(.title2, design: .serif).bold())
                line("🙅", tr("Aucun compte à créer", "No account to create"), tr("Google sert seulement à garder ta sauvegarde chez toi.", "Google is only used to keep your backup with you."))
                line("🔒", tr("Nutkin ne voit que son dossier", "Nutkin only sees its own folder"), tr("Pas tes photos, tes documents ni tes mails.", "Not your photos, documents or emails."))
                line("👋", tr("Ton nom et ton adresse", "Your name and address"), tr("Juste pour te saluer et montrer quel Drive est branché.", "Only to greet you and show which Drive is connected."))
                Text(tr("Google va te demander d'autoriser Nutkin : c'est pour ce dossier. Tu peux arrêter quand tu veux dans Moi.",
                        "Google will ask you to allow Nutkin: that's for this folder. You can stop any time in Me."))
                    .font(.footnote).foregroundStyle(.secondary)
                Button(action: go) { GoogleButtonLabel(tr("Continuer vers Google", "Continue to Google")) }.buttonStyle(.plain)
                Button(tr("Pas maintenant", "Not now"), action: cancel)
                    .font(.subheadline.weight(.semibold)).foregroundStyle(.secondary).frame(maxWidth: .infinity)
            }
            .padding(.horizontal, 20).padding(.top, 28).padding(.bottom, 12)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { height = $0 }
        }
        .scrollBounceBehavior(.basedOnSize)
        .presentationDetents([.height(height)])
        .presentationDragIndicator(.visible)
    }

    private func line(_ emoji: String, _ title: String, _ text: String) -> some View {
        HStack(alignment: .top, spacing: 12) {
            Text(emoji).font(.title3)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.headline)
                Text(text).font(.footnote).foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

private struct DriveExplainerModifier: ViewModifier {
    @Binding var isPresented: Bool
    let connect: () -> Void
    @State private var agreed = false

    func body(content: Content) -> some View {
        // Google ne peut s'ouvrir qu'une fois la feuille refermée
        content.sheet(isPresented: $isPresented, onDismiss: { if agreed { agreed = false; connect() } }) {
            DriveExplainerSheet(go: { agreed = true; isPresented = false }, cancel: { isPresented = false })
        }
    }
}

extension View {
    func driveExplainer(_ isPresented: Binding<Bool>, connect: @escaping () -> Void) -> some View {
        modifier(DriveExplainerModifier(isPresented: isPresented, connect: connect))
    }
}
