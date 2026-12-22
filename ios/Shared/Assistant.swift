import Foundation
import NutkinCore

/// L'appel à l'IA (Jev, comme sur Android) avec la clé collée dans « Moi ». Sans clé, seul le tri par mots joue.
enum Assistant {
    enum Failure: Error {
        case refused, credit, quota, network
        var message: String {
            switch self {
            case .refused: return tr("Clé refusée par OpenRouter", "OpenRouter rejected the key")
            case .credit: return tr("Plus de crédits sur le compte IA", "The AI account is out of credits")
            case .quota: return tr("Trop de demandes, réessaie plus tard", "Too many requests, try again later")
            case .network: return tr("L'IA ne répond pas (réseau)", "The AI isn't answering (network)")
            }
        }
    }

    static var on: Bool { !Shared.aiKey.isEmpty }

    static func scores(text: String, url: String?, candidates: [Jev.Candidate]) async throws -> [String: Double] {
        var request = URLRequest(url: Jev.endpoint, timeoutInterval: 8)
        request.httpMethod = "POST"
        request.setValue("Bearer \(Shared.aiKey)", forHTTPHeaderField: "Authorization")
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Jev.body(text: text, url: url, candidates: candidates)
        let data: Data, response: URLResponse
        do { (data, response) = try await URLSession.shared.data(for: request) } catch { throw Failure.network }
        switch (response as? HTTPURLResponse)?.statusCode {
        case 200: break
        case 401, 403: throw Failure.refused
        case 402: throw Failure.credit
        case 429: throw Failure.quota
        default: throw Failure.network
        }
        let scores = Jev.scores(data, candidates: candidates)
        if scores.isEmpty { throw Failure.network }
        return scores
    }

    /// La playlist choisie par l'IA, ou nil (pas de clé, pas de texte, ou pas assez sûre).
    static func pick(text: String, url: String?, library: Library, local: String?) async throws -> (id: String, p: Double)? {
        let body = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard on, !body.isEmpty else { return nil }
        let candidates = library.aiCandidates(for: body)
        return Jev.choose(try await scores(text: body, url: url, candidates: candidates), local: local)
    }

    static func reason(_ p: Double) -> String { tr("l'IA · \(Int(p * 100)) %", "AI · \(Int(p * 100))%") }
}
