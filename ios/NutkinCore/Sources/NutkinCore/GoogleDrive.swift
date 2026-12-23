import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// Google Drive de la personne, par son API REST, sans SDK ni serveur à nous. Seul droit demandé : le dossier
/// caché de Nutkin (« appDataFolder ») ; le reste de son Drive est invisible.
public struct DriveError: Error, Sendable, Equatable {
    public let code: Int
    public init(code: Int) { self.code = code }
}

public struct GoogleToken: Codable, Sendable, Equatable {
    public var access: String
    public var refresh: String
    public var expiresAt: Date
}

public struct GoogleAuth: Sendable {
    public static let scope = "https://www.googleapis.com/auth/drive.appdata"
    /// Identifiant OAuth « iOS » (public) : « 123-abc.apps.googleusercontent.com ».
    public let clientID: String
    public init(clientID: String) { self.clientID = clientID }

    /// L'identifiant à l'envers : c'est l'adresse de retour que Google attend d'une app iPhone.
    public var scheme: String { clientID.split(separator: ".").reversed().joined(separator: ".") }
    public var redirect: String { scheme + ":/oauth2redirect" }

    public func authorizeURL(challenge: String) -> URL? {
        var c = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")
        c?.queryItems = [
            URLQueryItem(name: "client_id", value: clientID), URLQueryItem(name: "redirect_uri", value: redirect),
            URLQueryItem(name: "response_type", value: "code"), URLQueryItem(name: "scope", value: Self.scope),
            URLQueryItem(name: "code_challenge", value: challenge), URLQueryItem(name: "code_challenge_method", value: "S256"),
        ]
        return c?.url
    }

    public func token(code: String, verifier: String) async throws -> GoogleToken {
        try await ask(["grant_type": "authorization_code", "code": code, "code_verifier": verifier, "redirect_uri": redirect], keeping: "")
    }

    public func refresh(_ t: GoogleToken) async throws -> GoogleToken {
        try await ask(["grant_type": "refresh_token", "refresh_token": t.refresh], keeping: t.refresh)
    }

    static func form(_ fields: [String: String]) -> Data {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        let text = fields.sorted { $0.key < $1.key }
            .map { "\($0.key)=\($0.value.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")" }
            .joined(separator: "&")
        return Data(text.utf8)
    }

    private func ask(_ fields: [String: String], keeping refresh: String) async throws -> GoogleToken {
        var r = URLRequest(url: URL(string: "https://oauth2.googleapis.com/token")!, timeoutInterval: 20)
        r.httpMethod = "POST"
        r.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        r.httpBody = Self.form(fields.merging(["client_id": clientID]) { a, _ in a })
        let (data, resp) = try await URLSession.shared.data(for: r)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200, let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let access = j["access_token"] as? String else { throw DriveError(code: status) }
        let life = (j["expires_in"] as? NSNumber)?.doubleValue ?? 3600
        return GoogleToken(access: access, refresh: j["refresh_token"] as? String ?? refresh, expiresAt: Date().addingTimeInterval(life))
    }
}

public struct DriveFile: Sendable, Equatable {
    public var id: String
    public var name: String
}

public struct GoogleDrive: Sendable {
    public let access: String
    public init(access: String) { self.access = access }

    /// Les fichiers de synchro de tous les appareils.
    public func files() async throws -> [DriveFile] {
        let data = try await call("GET", "https://www.googleapis.com/drive/v3/files?spaces=appDataFolder&pageSize=100&fields=files(id,name)")
        let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        guard let list = j?["files"] as? [[String: Any]] else { throw DriveError(code: 0) }
        return list.compactMap { f in
            guard let id = f["id"] as? String, let name = f["name"] as? String, name.hasPrefix("nutkin-sync-") else { return nil }
            return DriveFile(id: id, name: name)
        }
    }

    public func read(_ file: DriveFile) async throws -> Data {
        try await call("GET", "https://www.googleapis.com/drive/v3/files/\(file.id)?alt=media")
    }

    public func update(_ file: DriveFile, _ data: Data) async throws {
        _ = try await call("PATCH", "https://www.googleapis.com/upload/drive/v3/files/\(file.id)?uploadType=media", data, "application/json")
    }

    public func create(_ name: String, _ data: Data) async throws {
        let boundary = "nutkin-\(UUID().uuidString)"
        let meta = try JSONSerialization.data(withJSONObject: ["name": name, "parents": ["appDataFolder"]])
        var body = Data("--\(boundary)\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n".utf8)
        body += meta
        body += Data("\r\n--\(boundary)\r\nContent-Type: application/json\r\n\r\n".utf8)
        body += data
        body += Data("\r\n--\(boundary)--".utf8)
        _ = try await call("POST", "https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart", body, "multipart/related; boundary=\(boundary)")
    }

    public func delete(_ file: DriveFile) async throws {
        _ = try await call("DELETE", "https://www.googleapis.com/drive/v3/files/\(file.id)")
    }

    /// Le compte Google relié : nom (pour saluer sans le redemander) et adresse.
    public func user() async throws -> (name: String, email: String) {
        let data = try await call("GET", "https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)")
        let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
        let user = j?["user"] as? [String: Any]
        return (user?["displayName"] as? String ?? "", user?["emailAddress"] as? String ?? "")
    }

    private func call(_ method: String, _ url: String, _ body: Data? = nil, _ type: String? = nil) async throws -> Data {
        guard let u = URL(string: url) else { throw DriveError(code: 0) }
        var r = URLRequest(url: u, timeoutInterval: 30)
        r.httpMethod = method
        r.setValue("Bearer " + access, forHTTPHeaderField: "Authorization")
        if let type { r.setValue(type, forHTTPHeaderField: "Content-Type") }
        r.httpBody = body
        let (data, resp) = try await URLSession.shared.data(for: r)
        let status = (resp as? HTTPURLResponse)?.statusCode ?? 0
        guard (200..<300).contains(status) else { throw DriveError(code: status) }
        return data
    }
}
