import Foundation

public enum Platform: String, Codable, CaseIterable, Sendable {
    case tiktok, instagram, youtube, pinterest, reddit, x, facebook, snapchat, threads, linkedin, twitch, spotify, web

    public var label: String {
        switch self {
        case .tiktok: return "TikTok"
        case .instagram: return "Instagram"
        case .youtube: return "YouTube"
        case .pinterest: return "Pinterest"
        case .reddit: return "Reddit"
        case .x: return "X"
        case .facebook: return "Facebook"
        case .snapchat: return "Snapchat"
        case .threads: return "Threads"
        case .linkedin: return "LinkedIn"
        case .twitch: return "Twitch"
        case .spotify: return "Spotify"
        case .web: return "Web"
        }
    }
}

public enum Links {
    private static let domains: [(Platform, [String])] = [
        (.tiktok, ["tiktok.com", "tiktokv.com"]),
        (.instagram, ["instagram.com", "instagr.am"]),
        (.youtube, ["youtube.com", "youtu.be", "youtube-nocookie.com"]),
        (.pinterest, ["pinterest.com", "pinterest.fr", "pinterest.co.uk", "pinterest.de", "pinterest.es", "pinterest.it", "pin.it"]),
        (.reddit, ["reddit.com", "redd.it"]),
        (.x, ["x.com", "twitter.com", "t.co"]),
        (.facebook, ["facebook.com", "fb.watch", "fb.com"]),
        (.snapchat, ["snapchat.com"]),
        (.threads, ["threads.net", "threads.com"]),
        (.linkedin, ["linkedin.com", "lnkd.in"]),
        (.twitch, ["twitch.tv"]),
        (.spotify, ["spotify.com", "spotify.link"]),
    ]

    public static func host(_ url: String) -> String? {
        let s = url.contains("://") ? url : "https://" + url
        guard var h = URLComponents(string: s.trimmingCharacters(in: .whitespacesAndNewlines))?.host?.lowercased() else { return nil }
        if h.hasPrefix("www.") { h.removeFirst(4) }
        return h
    }

    public static func platform(_ url: String) -> Platform {
        guard let h = host(url) else { return .web }
        for (p, list) in domains where list.contains(where: { h == $0 || h.hasSuffix("." + $0) }) { return p }
        return .web
    }

    private static let urlPattern = try! NSRegularExpression(pattern: #"https?://[^\s<>"]+"#, options: [.caseInsensitive])
    private static let trailing = CharacterSet(charactersIn: ".,;:!?)]}'\"»…")

    public static func all(in text: String) -> [String] {
        let range = NSRange(text.startIndex..., in: text)
        return urlPattern.matches(in: text, range: range).compactMap { m in
            guard let r = Range(m.range, in: text) else { return nil }
            var s = String(text[r])
            while let last = s.unicodeScalars.last, trailing.contains(last) { s.unicodeScalars.removeLast() }
            return s.isEmpty ? nil : s
        }
    }

    /// Premier lien d'un texte partagé ; un domaine seul (« nike.com ») est accepté.
    public static func first(in text: String) -> String? {
        if let u = all(in: text).first { return u }
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if !t.contains(" "), t.contains("."), let h = host(t), h.contains("."), (h.split(separator: ".").last?.count ?? 0) >= 2 {
            return "https://" + t
        }
        return nil
    }

    private static let noise: Set<String> = [
        "si", "feature", "pp", "fbclid", "igsh", "igshid", "_t", "_r", "is_from_webapp", "sender_device",
        "is_copy_url", "share_app_id", "share_link_id", "gclid", "share_id", "mibextid", "ref_src", "ref_url",
    ]

    /// Retire les paramètres de suivi : un même contenu n'est gardé qu'une fois.
    public static func normalize(_ url: String) -> String {
        guard var c = URLComponents(string: url.trimmingCharacters(in: .whitespacesAndNewlines)), c.host != nil else { return url }
        c.fragment = nil
        let p = platform(url)
        if p == .tiktok || p == .instagram {
            c.queryItems = nil
        } else if let items = c.queryItems {
            let kept = items.filter { !noise.contains($0.name.lowercased()) && !$0.name.lowercased().hasPrefix("utm_") }
            c.queryItems = kept.isEmpty ? nil : kept
        }
        var s = c.string ?? url
        while s.hasSuffix("/") { s.removeLast() }
        return s
    }
}
