import AuthenticationServices
import CryptoKit
import NutkinCore
import SwiftUI

/// Le compte Nutkin sur l'iPhone : connexion, synchro avec les autres appareils, suppression.
@MainActor
@Observable
final class Account {
    /// Adresse et clé publiques du projet : la sécurité vient des règles du serveur, chacun ne lit que ses lignes.
    static let client = CloudClient(CloudConfig(url: "https://smeeiyqrivpuqeujjkzm.supabase.co",
                                                key: "sb_publishable__Xg0vh5MhaTVPZFUGAPLWw_FBLJaKY4"))
    static let redirect = "nutkin://auth"

    private(set) var session: CloudSession?
    /// Ce que le serveur accepte (« email », « google », « apple »).
    private(set) var providers: Set<String> = ["email"]
    private(set) var codeSentTo: String?
    private(set) var busy = false
    private(set) var syncing = false
    var problem = ""
    private(set) var lastSync = UserDefaults.standard.object(forKey: "lastSync") as? Date

    @ObservationIgnored private weak var store: Store?
    @ObservationIgnored private var again = false
    @ObservationIgnored private var pending: Task<Void, Never>?
    @ObservationIgnored private let stateFile = Shared.documents.appendingPathComponent("sync.json")

    var signedIn: Bool { session != nil }

    init() {
        session = Keychain.read("session").flatMap { try? JSONDecoder().decode(CloudSession.self, from: $0) }
    }

    func attach(_ store: Store) {
        self.store = store
        store.onLibraryChange = { [weak self] in self?.syncSoon() }
    }

    func loadProviders() async {
        if let p = try? await Self.client.providers() { providers = p }
    }

    // MARK: - connexion

    func sendCode(_ email: String) async {
        let mail = email.trimmingCharacters(in: .whitespacesAndNewlines)
        await attempt {
            try await Self.client.sendCode(email: mail)
            self.codeSentTo = mail
        }
    }

    func verify(_ code: String) async {
        guard let mail = codeSentTo else { return }
        await attempt { try await self.connect(Self.client.verify(email: mail, code: code.trimmingCharacters(in: .whitespaces))) }
    }

    func changeEmail() { codeSentTo = nil; problem = "" }

    /// Google ou Apple, dans la fenêtre sécurisée d'iOS.
    func signIn(_ provider: String, _ web: WebAuthenticationSession) async {
        let verifier = Self.random()
        let challenge = Self.base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
        guard let url = Self.client.authorizeURL(provider: provider, redirect: Self.redirect, challenge: challenge) else { return }
        do {
            let back = try await web.authenticate(using: url, callbackURLScheme: "nutkin")
            let items = URLComponents(url: back, resolvingAgainstBaseURL: false)?.queryItems ?? []
            guard let code = items.first(where: { $0.name == "code" })?.value else {
                problem = items.first(where: { $0.name == "error_description" })?.value ?? tr("Connexion impossible", "Couldn't sign in")
                return
            }
            await attempt { try await self.connect(Self.client.exchange(code: code, verifier: verifier)) }
        } catch ASWebAuthenticationSessionError.canceledLogin {
            // fenêtre fermée : rien à dire
        } catch {
            problem = tr("Connexion impossible pour l'instant.", "Couldn't sign in right now.")
        }
    }

    private func connect(_ s: CloudSession) async throws {
        session = s
        keep(s)
        codeSentTo = nil
        Analytics.shared.feature("account")
        await sync()
    }

    func signOut() {
        pending?.cancel()
        session = nil
        codeSentTo = nil
        problem = ""
        lastSync = nil
        Keychain.delete("session")
        UserDefaults.standard.removeObject(forKey: "lastSync")
        try? FileManager.default.removeItem(at: stateFile)
    }

    /// Le compte et ses données sur le serveur disparaissent ; ce qui est sur le téléphone reste.
    func deleteAccount() async {
        await attempt {
            let s = try await self.fresh()
            try await Self.client.deleteAccount(s)
            self.signOut()
        }
    }

    // MARK: - synchro

    /// Regroupe les modifications rapprochées en un seul envoi.
    func syncSoon() {
        guard signedIn else { return }
        if syncing { again = true; return }
        pending?.cancel()
        pending = Task { [weak self] in
            try? await Task.sleep(for: .seconds(4))
            if !Task.isCancelled { await self?.sync() }
        }
    }

    func sync() async {
        guard signedIn, let store, !syncing else { return }
        syncing = true
        defer { syncing = false }
        repeat {
            again = false
            do {
                let s = try await fresh()
                var state = (try? JSONDecoder().decode(SyncState.self, from: Data(contentsOf: stateFile))) ?? SyncState(userID: s.userID)
                if state.userID != s.userID { state = SyncState(userID: s.userID) }
                let collections = try await Self.client.pull(RemoteCollection.self, since: state.cursor, s)
                let saves = try await Self.client.pull(RemoteSave.self, since: state.cursor, s)
                guard session?.userID == s.userID else { return }
                let before = store.library
                let result = CloudSync.merge(before, state, collections: collections, saves: saves)
                store.applySync(result.library, previous: before)
                try await Self.client.push(result.outbox.collections, s)
                try await Self.client.push(result.outbox.saves, s)
                guard session?.userID == s.userID else { return }
                // la mémoire n'avance que si tout est arrivé : sinon on recommence, sans rien perdre
                try JSONEncoder().encode(CloudSync.acknowledge(result.state, result.outbox)).write(to: stateFile, options: .atomic)
                lastSync = Date()
                UserDefaults.standard.set(lastSync, forKey: "lastSync")
                problem = ""
                if !result.toEnrich.isEmpty { Task { await store.complete(result.toEnrich) } }
            } catch {
                report(error)
                return
            }
        } while again && signedIn
    }

    // MARK: - outils

    private func fresh() async throws -> CloudSession {
        guard let s = session else { throw CloudError(code: 401, message: "") }
        if s.expiresAt > Date().addingTimeInterval(60) { return s }
        do {
            let new = try await Self.client.refresh(s)
            session = new
            keep(new)
            return new
        } catch let e as CloudError where e.code == 400 || e.code == 401 || e.code == 403 {
            signOut()
            throw CloudError(code: 401, message: tr("Reconnecte-toi pour synchroniser.", "Sign in again to sync."))
        }
    }

    private func keep(_ s: CloudSession) {
        if let d = try? JSONEncoder().encode(s) { _ = Keychain.write("session", d) }
    }

    private func attempt(_ work: () async throws -> Void) async {
        busy = true
        problem = ""
        defer { busy = false }
        do { try await work() } catch { report(error) }
    }

    private func report(_ error: Error) {
        if let e = error as? CloudError {
            switch e.code {
            case 429: problem = tr("Trop d'essais : attends quelques minutes.", "Too many tries: wait a few minutes.")
            case 403 where codeSentTo != nil: problem = tr("Code incorrect ou expiré.", "Wrong or expired code.")
            default: problem = e.message
            }
        } else if error is URLError {
            problem = tr("Serveur injoignable : on réessaiera.", "Can't reach the server: we'll try again.")
        } else {
            problem = tr("Synchro impossible pour l'instant.", "Couldn't sync right now.")
        }
    }

    private static func random() -> String { base64URL(Data((0..<48).map { _ in UInt8.random(in: 0...255) })) }

    private static func base64URL(_ d: Data) -> String {
        d.base64EncodedString().replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }
}

/// La partie « Compte » de l'écran Moi.
struct AccountSection: View {
    @Environment(Account.self) private var account
    @Environment(\.webAuthenticationSession) private var web
    @State private var email = ""
    @State private var code = ""
    @State private var deleting = false

    var body: some View {
        Section {
            if let s = account.session { connected(s) }
            else if let mail = account.codeSentTo { codeEntry(mail) }
            else { signIn }
            if account.busy || account.syncing { ProgressView() }
        } header: {
            Text(tr("Compte", "Account"))
        } footer: {
            Text(!account.problem.isEmpty ? account.problem
                 : account.signedIn ? tr("Tes trouvailles te suivent sur Android, iPhone et ordinateur.", "Your finds follow you on Android, iPhone and computer.")
                 : tr("Facultatif : pour retrouver tes trouvailles sur tes autres appareils. Sans mot de passe.", "Optional: to get your finds on your other devices. No password."))
        }
    }

    @ViewBuilder private var signIn: some View {
        if account.providers.contains("apple") {
            Button { Task { await account.signIn("apple", web) } } label: { Label(tr("Continuer avec Apple", "Continue with Apple"), systemImage: "apple.logo") }
        }
        if account.providers.contains("google") {
            Button { Task { await account.signIn("google", web) } } label: { Label(tr("Continuer avec Google", "Continue with Google"), systemImage: "g.circle.fill") }
        }
        TextField(tr("ton@email.com", "you@email.com"), text: $email)
            .textContentType(.emailAddress).keyboardType(.emailAddress)
            .textInputAutocapitalization(.never).autocorrectionDisabled()
            .task { await account.loadProviders() }
        Button(tr("Recevoir un code par e-mail", "Get a code by email")) { hideKeyboard(); Task { await account.sendCode(email) } }
            .disabled(!email.contains("@") || account.busy)
    }

    @ViewBuilder private func codeEntry(_ mail: String) -> some View {
        Text(tr("Code envoyé à \(mail). Regarde tes mails.", "Code sent to \(mail). Check your email.")).font(.footnote).foregroundStyle(.secondary)
        TextField(tr("Code reçu", "Your code"), text: $code).textContentType(.oneTimeCode).keyboardType(.numberPad)
        Button(tr("Se connecter", "Sign in")) { hideKeyboard(); Task { await account.verify(code); code = "" } }
            .disabled(code.count < 6 || account.busy)
        Button(tr("Changer d'e-mail", "Change email")) { code = ""; account.changeEmail() }
    }

    @ViewBuilder private func connected(_ s: CloudSession) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(s.email.isEmpty ? tr("Connecté", "Signed in") : s.email).font(.body.weight(.semibold))
            Text(account.lastSync.map { tr("Synchronisé le \($0.formatted(date: .abbreviated, time: .shortened))", "Synced \($0.formatted(date: .abbreviated, time: .shortened))") }
                 ?? tr("Pas encore synchronisé", "Not synced yet"))
                .font(.footnote).foregroundStyle(.secondary)
        }
        Button(tr("Synchroniser maintenant", "Sync now")) { Task { await account.sync() } }.disabled(account.syncing)
        Button(tr("Se déconnecter", "Sign out")) { account.signOut() }
        Button(tr("Supprimer mon compte", "Delete my account"), role: .destructive) { deleting = true }
            .confirmationDialog(tr("Supprimer ton compte ?", "Delete your account?"), isPresented: $deleting, titleVisibility: .visible) {
                Button(tr("Supprimer le compte", "Delete account"), role: .destructive) { Task { await account.deleteAccount() } }
            } message: {
                Text(tr("Le compte et tout ce qui est synchronisé seront effacés du serveur. Ce qui est sur ce téléphone reste. Impossible de revenir en arrière. Un abonnement en cours se résilie à part, dans les réglages de ton identifiant Apple.",
                        "The account and everything synced will be erased from the server. What is on this phone stays. This can't be undone. A running subscription is cancelled separately, in your Apple ID settings."))
            }
    }
}
