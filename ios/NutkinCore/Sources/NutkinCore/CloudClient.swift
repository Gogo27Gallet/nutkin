import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Le compte Nutkin : Supabase par son API REST, sans SDK. Même contrat qu'Android et l'extension.
public struct CloudConfig: Sendable {
    public let url: String
    /// Clé publique (« anon » / « publishable ») : la sécurité vient des règles RLS du schéma.
    public let key: String
    public init(url: String, key: String) { self.url = url; self.key = key }
}

public struct CloudSession: Codable, Sendable, Equatable {
    public var accessToken: String
    public var refreshToken: String
    public var expiresAt: Date
    public var userID: String
    public var email: String

    public init(accessToken: String, refreshToken: String, expiresAt: Date, userID: String, email: String) {
        self.accessToken = accessToken; self.refreshToken = refreshToken; self.expiresAt = expiresAt
        self.userID = userID; self.email = email
    }
}

public struct CloudError: Error, Sendable, Equatable {
    public let code: Int
    public let message: String
    public init(code: Int, message: String) { self.code = code; self.message = message }
}

public struct CloudClient: Sendable {
    public let config: CloudConfig
    private let session: URLSession
    private static let page = 1000

    public init(_ config: CloudConfig, session: URLSession = .shared) { self.config = config; self.session = session }

    // MARK: - connexion

    /// Les façons de se connecter activées sur le serveur : les boutons n'apparaissent que pour elles.
    public func providers() async throws -> Set<String> {
        let data = try await call("GET", "/auth/v1/settings")
        let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        let external = j?["external"] as? [String: Any] ?? [:]
        return Set(external.compactMap { ($0.value as? Bool) == true ? $0.key : nil })
    }

    public func sendCode(email: String) async throws {
        _ = try await call("POST", "/auth/v1/otp", body: ["email": email, "create_user": true])
    }

    public func verify(email: String, code: String) async throws -> CloudSession {
        try read(await call("POST", "/auth/v1/verify", body: ["type": "email", "email": email, "token": code]), email: email)
    }

    /// Connexion Google ou Apple par le navigateur (PKCE).
    public func authorizeURL(provider: String, redirect: String, challenge: String) -> URL? {
        var c = URLComponents(string: config.url + "/auth/v1/authorize")
        c?.queryItems = [
            URLQueryItem(name: "provider", value: provider), URLQueryItem(name: "redirect_to", value: redirect),
            URLQueryItem(name: "code_challenge", value: challenge), URLQueryItem(name: "code_challenge_method", value: "s256"),
        ]
        return c?.url
    }

    public func exchange(code: String, verifier: String) async throws -> CloudSession {
        try read(await call("POST", "/auth/v1/token?grant_type=pkce", body: ["auth_code": code, "code_verifier": verifier]), email: "")
    }

    public func refresh(_ s: CloudSession) async throws -> CloudSession {
        try read(await call("POST", "/auth/v1/token?grant_type=refresh_token", body: ["refresh_token": s.refreshToken]), email: s.email)
    }

    /// Supprime le compte et tout ce qu'il contient sur le serveur (fonction `delete_account` du schéma).
    public func deleteAccount(_ s: CloudSession) async throws {
        _ = try await call("POST", "/rest/v1/rpc/delete_account", body: [String: Any](), token: s.accessToken)
    }

    private func read(_ data: Data, email: String) throws -> CloudSession {
        guard let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let access = j["access_token"] as? String, let refresh = j["refresh_token"] as? String else {
            throw CloudError(code: 0, message: "réponse inattendue")
        }
        let user = j["user"] as? [String: Any]
        let life = (j["expires_in"] as? NSNumber)?.doubleValue ?? 3600
        return CloudSession(accessToken: access, refreshToken: refresh, expiresAt: Date().addingTimeInterval(life),
                            userID: user?["id"] as? String ?? "", email: (user?["email"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? email)
    }

    // MARK: - données

    /// Tout ce qui a changé sur le serveur depuis le curseur, suppressions comprises.
    public func pull<Row: SyncRow>(_ type: Row.Type, since: Int64, _ s: CloudSession) async throws -> [Row] {
        var out: [Row] = []
        var cursor = since
        while true {
            let data = try await call("GET", "/rest/v1/\(Row.table)?select=*&synced_at=gt.\(cursor)&order=synced_at.asc&limit=\(Self.page)", token: s.accessToken)
            let rows = try JSONDecoder().decode([Row].self, from: data)
            out += rows
            guard rows.count == Self.page, let last = rows.last?.syncedAt else { return out }
            cursor = last
        }
    }

    public func push<Row: SyncRow>(_ rows: [Row], _ s: CloudSession) async throws {
        var start = 0
        while start < rows.count {
            let chunk = rows[start..<min(start + 200, rows.count)].map { row -> Row in
                var r = row
                r.userID = s.userID
                return r
            }
            _ = try await call("POST", "/rest/v1/\(Row.table)?on_conflict=user_id,uid", data: JSONEncoder().encode(Array(chunk)),
                               token: s.accessToken, prefer: "resolution=merge-duplicates,return=minimal")
            start += 200
        }
    }

    // MARK: - HTTP

    private func call(_ method: String, _ path: String, body: [String: Any]? = nil, data: Data? = nil,
                      token: String? = nil, prefer: String? = nil) async throws -> Data {
        guard let url = URL(string: config.url + path) else { throw CloudError(code: 0, message: "adresse invalide") }
        var r = URLRequest(url: url, timeoutInterval: 20)
        r.httpMethod = method
        r.setValue(config.key, forHTTPHeaderField: "apikey")
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        if let token { r.setValue("Bearer " + token, forHTTPHeaderField: "Authorization") }
        if let prefer { r.setValue(prefer, forHTTPHeaderField: "Prefer") }
        if let data { r.httpBody = data } else if let body { r.httpBody = try JSONSerialization.data(withJSONObject: body) }
        let (out, resp) = try await session.data(for: r)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else {
            let j = (try? JSONSerialization.jsonObject(with: out)) as? [String: Any]
            let message = (j?["msg"] ?? j?["error_description"] ?? j?["message"]) as? String
            throw CloudError(code: status, message: message ?? "Erreur \(status)")
        }
        return out
    }
}
