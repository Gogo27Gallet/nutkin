import Foundation

public struct Metadata: Equatable, Sendable {
    public var title: String?
    public var author: String?
    public var image: String?
    public init(title: String? = nil, author: String? = nil, image: String? = nil) { self.title = title; self.author = author; self.image = image }
}

public enum MetadataParser {
    /// Adresse de l'aperçu officiel (oEmbed) quand le réseau en propose un.
    public static func oembed(for url: String) -> URL? {
        let base: String
        switch Links.platform(url) {
        case .tiktok: base = "https://www.tiktok.com/oembed"
        case .youtube: base = "https://www.youtube.com/oembed"
        case .reddit: base = "https://www.reddit.com/oembed"
        case .spotify: base = "https://open.spotify.com/oembed"
        default: return nil
        }
        var c = URLComponents(string: base)
        c?.queryItems = [URLQueryItem(name: "url", value: url), URLQueryItem(name: "format", value: "json")]
        return c?.url
    }

    public static func parseOEmbed(_ data: Data) -> Metadata? {
        guard let j = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] else { return nil }
        let m = Metadata(title: j["title"] as? String, author: j["author_name"] as? String, image: j["thumbnail_url"] as? String)
        return (m.title?.isEmpty == false || m.image != nil) ? m : nil
    }

    /// Balises og: d'une page web.
    public static func parseHTML(_ html: String) -> Metadata {
        func meta(_ property: String) -> String? {
            let patterns = [
                "<meta[^>]+(?:property|name)=[\"']\(property)[\"'][^>]*?content=[\"']([^\"']*)[\"']",
                "<meta[^>]+content=[\"']([^\"']*)[\"'][^>]*?(?:property|name)=[\"']\(property)[\"']",
            ]
            for p in patterns {
                guard let re = try? NSRegularExpression(pattern: p, options: [.caseInsensitive]),
                      let m = re.firstMatch(in: html, range: NSRange(html.startIndex..., in: html)),
                      let r = Range(m.range(at: 1), in: html) else { continue }
                let v = unescape(String(html[r]))
                if !v.isEmpty { return v }
            }
            return nil
        }
        var title = meta("og:title")
        if title == nil, let a = html.range(of: "<title>", options: .caseInsensitive), let b = html.range(of: "</title>", options: .caseInsensitive), a.upperBound < b.lowerBound {
            title = unescape(String(html[a.upperBound..<b.lowerBound])).trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return Metadata(title: title ?? meta("og:description"), author: meta("author"), image: meta("og:image"))
    }

    static func unescape(_ s: String) -> String {
        var out = s
        for (k, v) in [("&quot;", "\""), ("&#39;", "'"), ("&#x27;", "'"), ("&apos;", "'"), ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " "), ("&amp;", "&")] {
            out = out.replacingOccurrences(of: k, with: v)
        }
        return out
    }
}
