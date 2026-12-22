import Foundation

/// Lit les fichiers d'export officiels (TikTok, Instagram, YouTube, Pinterest) : favoris et enregistrés
/// seulement, jamais l'historique, les « j'aime » ni les messages.
public enum ImportParser {
    public struct Item: Equatable, Sendable {
        public let url: String
        public let platform: Platform
        public let savedAt: Date?
    }

    /// Fichiers à ne jamais lire, sauf si leur nom dit « favoris » ou « enregistrés ».
    public static func skipped(_ path: String) -> Bool {
        let p = "/" + path.lowercased()
        let name = p.split(separator: "/").last.map(String.init) ?? ""
        if ["favorite", "favourite", "saved", "enregistr", "watch later", "watch-later", "playlist", "pins", "board"].contains(where: name.contains) { return false }
        return ["history", "historique", "search", "recherche", "browsing", "messages", "inbox", "direct", "comment", "like", "j'aime",
                "login", "following", "followers", "subscriptions", "abonnements", "chat", "viewed", "watched", "advertis"].contains(where: p.contains)
    }

    public static func parse(name: String, data: Data) -> [Item] {
        if skipped(name) { return [] }
        let text = String(decoding: data, as: UTF8.self)
        let lower = name.lowercased()
        if lower.hasSuffix(".json"), let json = try? JSONSerialization.jsonObject(with: data) {
            var favorites: [Item] = []
            if text.range(of: "favou?rite ?video", options: [.regularExpression, .caseInsensitive]) != nil {
                walk(json, inside: false, into: &favorites)
                return dedup(favorites)
            }
        }
        if lower.hasSuffix(".csv") { let ids = youtubeCSV(text); if !ids.isEmpty { return ids } }
        if lower.hasSuffix(".txt"), text.contains("Link:") {
            let lines = text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }
            let items = lines.filter { $0.hasPrefix("Link:") || $0.hasPrefix("Video Link:") }
                .compactMap { item(String($0.drop(while: { $0 != ":" }).dropFirst()), nil) }
            if !items.isEmpty { return dedup(items) }
        }
        let unescaped = text.replacingOccurrences(of: "\\/", with: "/").replacingOccurrences(of: "&amp;", with: "&")
        return dedup(Links.all(in: unescaped).compactMap { item($0, nil) })
    }

    private static func walk(_ node: Any, inside: Bool, into out: inout [Item]) {
        if let d = node as? [String: Any] {
            if inside, let link = (d["Link"] ?? d["link"] ?? d["VideoLink"]) as? String, let it = item(link, date((d["Date"] ?? d["date"]) as? String)) {
                out.append(it); return
            }
            for key in d.keys.sorted() {
                let k = key.lowercased()
                if ["history", "browsing", "sound", "hashtag", "effect", "comment", "search", "share", "message", "collection"].contains(where: k.contains) { continue }
                let favorite = k.contains("favorite") || k.contains("favourite")
                if k.contains("like") && !favorite { continue }
                walk(d[key]!, inside: inside || (favorite && k.contains("video")), into: &out)
            }
        } else if let a = node as? [Any] {
            for v in a { walk(v, inside: inside, into: &out) }
        }
    }

    private static func youtubeCSV(_ text: String) -> [Item] {
        let rows = text.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        guard let header = rows.firstIndex(where: { $0.lowercased().contains("video id") || $0.lowercased().contains("id vid") || $0.lowercased().contains("id de la vid") }) else { return [] }
        return dedup(rows.dropFirst(header + 1).compactMap { row in
            let id = row.split(separator: ",").first.map { $0.trimmingCharacters(in: CharacterSet(charactersIn: " \"")) } ?? ""
            guard id.range(of: "^[A-Za-z0-9_-]{11}$", options: .regularExpression) != nil else { return nil }
            return Item(url: "https://www.youtube.com/watch?v=\(id)", platform: .youtube, savedAt: nil)
        })
    }

    private static func capture(_ s: String, _ pattern: String) -> String? {
        guard let re = try? NSRegularExpression(pattern: pattern, options: .caseInsensitive),
              let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), let r = Range(m.range(at: 1), in: s) else { return nil }
        return String(s[r])
    }

    /// Lien canonique d'une publication (nil si ce n'en est pas une).
    public static func item(_ raw: String, _ date: Date?) -> Item? {
        let s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        switch Links.platform(s) {
        case .tiktok:
            if let id = capture(s, "/(?:video|v)/(\\d{8,25})") { return Item(url: "https://www.tiktok.com/@/video/\(id)", platform: .tiktok, savedAt: date) }
            if capture(s, "(v[mt]\\.tiktok\\.com/[A-Za-z0-9]+)") != nil { return Item(url: Links.normalize(s), platform: .tiktok, savedAt: date) }
        case .instagram:
            if let path = capture(s, "instagram\\.com/(?:[A-Za-z0-9._]+/)?((?:p|reel|reels|tv)/[A-Za-z0-9_-]{5,})") {
                return Item(url: "https://www.instagram.com/" + path.replacingOccurrences(of: "reels/", with: "reel/"), platform: .instagram, savedAt: date)
            }
        case .youtube:
            if let id = capture(s, "(?:v=|shorts/|youtu\\.be/)([A-Za-z0-9_-]{11})") { return Item(url: "https://www.youtube.com/watch?v=\(id)", platform: .youtube, savedAt: date) }
        case .pinterest:
            if let id = capture(s, "/pin/([0-9A-Za-z_-]{6,})") { return Item(url: "https://www.pinterest.com/pin/\(id)", platform: .pinterest, savedAt: date) }
            if capture(s, "(pin\\.it/[A-Za-z0-9]+)") != nil { return Item(url: Links.normalize(s), platform: .pinterest, savedAt: date) }
        default:
            break
        }
        return nil
    }

    static func date(_ s: String?) -> Date? {
        guard let s, s.count >= 19 else { return nil }
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.date(from: String(s.prefix(19)).replacingOccurrences(of: "T", with: " "))
    }

    public static func dedup(_ items: [Item]) -> [Item] {
        var seen = Set<String>()
        return items.filter { seen.insert($0.url).inserted }
    }
}
