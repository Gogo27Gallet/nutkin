import Foundation

/// Une mesure d'usage, sans aucun contenu (ni lien, ni titre, ni nom, ni lieu). Mêmes noms que sur Android.
public struct TelemetryEvent: Sendable {
    public enum Value: Sendable, Hashable { case text(String), number(Int), flag(Bool), list([String]) }
    public let name: String
    public let props: [String: Value]
    public let at: Date
    public init(_ name: String, _ props: [String: Value] = [:], at: Date = Date()) {
        self.name = name; self.props = props; self.at = at
    }
}

public enum Telemetry {
    /// Clé PUBLIQUE d'envoi PostHog (« phc_… »). Vide : aucune mesure ne quitte le téléphone.
    public static let projectKey = ""
    public static let endpoint = "https://eu.i.posthog.com/batch/"
    public static let maxQueue = 500

    /// Corps de l'envoi par lot : identifiant aléatoire, aucun profil de personne.
    public static func body(key: String, id: String, events: [TelemetryEvent], common: [String: TelemetryEvent.Value]) -> Data? {
        let stamp = ISO8601DateFormatter()
        let batch: [[String: Any]] = events.map { e in
            var p: [String: Any] = [:]
            for (k, v) in common.merging(e.props, uniquingKeysWith: { _, new in new }) {
                switch v {
                case .text(let s): p[k] = s
                case .number(let n): p[k] = n
                case .flag(let b): p[k] = b
                case .list(let l): p[k] = l
                }
            }
            p["distinct_id"] = id
            p["$process_person_profile"] = false
            return ["event": e.name, "properties": p, "timestamp": stamp.string(from: e.at)]
        }
        return try? JSONSerialization.data(withJSONObject: ["api_key": key, "batch": batch] as [String: Any])
    }

    /// Code d'affiliation : lettres et chiffres, en majuscules, 3 à 20 caractères.
    public static func refCode(_ raw: String) -> String? {
        let code = raw.uppercased().filter { !$0.isWhitespace }
        let ok = code.allSatisfy { ($0.isASCII && ($0.isLetter || $0.isNumber)) || $0 == "_" || $0 == "-" }
        return ok && (3...20).contains(code.count) ? code : nil
    }
}

/// Idées du week-end : quand, et quoi dire.
public enum Nudges {
    /// Prochain créneau strictement après `now` (`weekday` : 1 = dimanche … 6 = vendredi, 7 = samedi).
    public static func next(after now: Date, weekday: Int, hour: Int, minute: Int = 0, calendar: Calendar = .current) -> Date? {
        calendar.nextDate(after: now, matching: DateComponents(hour: hour, minute: minute, second: 0, weekday: weekday), matchingPolicy: .nextTime)
    }

    public static func tables(_ count: Int) -> (title: String, body: String) {
        (tr("Ce week-end, on sort ? 🍷", "Going out this weekend? 🍷"),
         count == 1 ? tr("Une adresse gardée t'attend.", "A saved spot is waiting for you.")
                    : tr("\(min(count, 3)) adresses à tester parmi les tiennes.", "\(min(count, 3)) places to try from your list."))
    }

    public static func screen(_ title: String) -> (title: String, body: String) {
        (tr("Soirée film ? 🎬", "Movie night? 🎬"),
         title.isEmpty ? tr("Tu as gardé de quoi voir ce soir.", "You saved something to watch tonight.")
                       : tr("« \(title.prefix(60)) » t'attend.", "“\(title.prefix(60))” is waiting for you."))
    }
}
