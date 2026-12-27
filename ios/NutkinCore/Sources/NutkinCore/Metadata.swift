import Foundation

public struct Metadata: Equatable, Sendable {
    public var title: String?
    public var author: String?
    public var image: String?
    /// Le lieu indiqué par le créateur de la vidéo.
    public var place: Place?
    /// La légende entière quand la page la donne (sinon le titre en tient lieu).
    public var caption: String?
    /// « Titre — artiste » ; vide pour un son original.
    public var music = ""
    /// Ce qui est écrit à l'écran et dit (voir `Transcript`).
    public var transcript = ""
    public var subtitles: String?
    public init(title: String? = nil, author: String? = nil, image: String? = nil, place: Place? = nil) {
        self.title = title; self.author = author; self.image = image; self.place = place
    }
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

    /// Page web TikTok (comme sur Android) : légende, auteur, couverture et lieu. L'oEmbed de TikTok
    /// ne renvoie souvent plus qu'un lecteur, sans titre ni image.
    public static func parseTikTokPage(_ html: String) -> Metadata? {
        guard let id = html.range(of: "id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\""),
              let open = html.range(of: ">", range: id.upperBound..<html.endIndex),
              let close = html.range(of: "</script>", range: open.upperBound..<html.endIndex),
              let root = (try? JSONSerialization.jsonObject(with: Data(html[open.upperBound..<close.lowerBound].utf8))) as? [String: Any],
              let scope = root["__DEFAULT_SCOPE__"] as? [String: Any],
              // ordinateur : « video-detail » ; téléphone : « reflow.video.detail »
              let detail = (scope["webapp.video-detail"] ?? scope["webapp.reflow.video.detail"]) as? [String: Any],
              let item = (detail["itemInfo"] as? [String: Any])?["itemStruct"] as? [String: Any]
        else { return nil }
        func text(_ v: Any?) -> String? { (v as? String).flatMap { $0.isEmpty ? nil : $0 } }
        let author = item["author"] as? [String: Any]
        let video = item["video"] as? [String: Any]
        let photos = (item["imagePost"] as? [String: Any])?["images"] as? [[String: Any]]
        let photo = ((photos?.first?["imageURL"] as? [String: Any])?["urlList"] as? [String])?.first
        var place: Place?
        if let poi = item["poi"] as? [String: Any], let name = text(poi["name"]),
           let lat = Double("\(poi["latitude"] ?? "")"), let lon = Double("\(poi["longitude"] ?? "")") {
            place = Place(name: name, lat: lat, lon: lon)
        }
        let desc = text(item["desc"])
        // publications en photos : leur titre est à part de la légende
        let photoTitle = text((item["imagePost"] as? [String: Any])?["title"]).flatMap { $0 == desc ? nil : $0 }
        let caption = [photoTitle, desc].compactMap { $0 }.joined(separator: "\n")
        var m = Metadata(title: caption.isEmpty ? nil : caption, author: text(author?["nickname"]) ?? text(author?["uniqueId"]),
                         image: text(video?["cover"]) ?? text(video?["originCover"]) ?? photo, place: place)
        m.caption = m.title
        if let song = item["music"] as? [String: Any] {
            m.music = musicName(song["title"] as? String ?? "", song["authorName"] as? String ?? "", original: song["original"] as? Bool ?? false)
        }
        let screen = (item["stickersOnItem"] as? [[String: Any]] ?? []).compactMap { sticker -> TimedLine? in
            let t = (sticker["stickerText"] as? [String] ?? []).map { $0.replacingOccurrences(of: "\u{00a0}", with: " ").trimmingCharacters(in: .whitespaces) }
                .joined(separator: " ").trimmingCharacters(in: .whitespaces)
            return t.isEmpty ? nil : TimedLine(-1, t)
        }
        m.transcript = Transcript.encode(screen)
        m.subtitles = subtitles(video)
        return m.title == nil && m.image == nil ? nil : m
    }

    /// Les sous-titres écrits par le créateur, sinon ceux reconnus dans la langue de la vidéo, sinon une traduction.
    private static func subtitles(_ video: [String: Any]?) -> String? {
        func rank(_ s: [String: Any]) -> Int {
            switch s["Source"] as? String { case "LC": 0; case "ASR": 1; case "MT": 3; default: 2 }
        }
        return (video?["subtitleInfos"] as? [[String: Any]] ?? [])
            .filter { ($0["Url"] as? String)?.hasPrefix("https://") == true }
            .min { rank($0) < rank($1) }?["Url"] as? String
    }

    public static func musicName(_ title: String, _ artist: String, original: Bool) -> String {
        let t = title.trimmingCharacters(in: .whitespaces)
        let originals = ["original sound", "original audio", "son original", "sonido original", "suono originale", "som original", "originalton", "оригинальный", "オリジナル", "الصوت الأصلي"]
        if original || t.isEmpty || originals.contains(where: { t.lowercased().hasPrefix($0) }) { return "" }
        let a = artist.trimmingCharacters(in: .whitespaces)
        return String((a.isEmpty ? t : "\(t) — \(a)").prefix(160))
    }

    private static let igContext = Rx(#""contextJSON":("[^"\\]*+(?:\\.[^"\\]*+)*+")"#)
    private static let ytDescription = Rx(#""attributedDescription":\{"content":("[^"\\]*+(?:\\.[^"\\]*+)*+")|"shortDescription":("[^"\\]*+(?:\\.[^"\\]*+)*+")"#)

    private static func unquote(_ s: String) -> String? {
        (try? JSONSerialization.jsonObject(with: Data(s.utf8), options: [.fragmentsAllowed])) as? String
    }

    /// Page intégrable d'une publication Instagram publique : légende, auteur, image, lieu et musique, sans connexion.
    public static func parseInstagramEmbed(_ html: String) -> Metadata? {
        guard let quoted = igContext.find(html)?.group(1), let text = unquote(quoted),
              let root = (try? JSONSerialization.jsonObject(with: Data(text.utf8))) as? [String: Any],
              let media = (root["gql_data"] as? [String: Any])?["shortcode_media"] as? [String: Any] else { return nil }
        let edges = (media["edge_media_to_caption"] as? [String: Any])?["edges"] as? [[String: Any]]
        let caption = (edges?.first?["node"] as? [String: Any])?["text"] as? String
        let owner = (media["owner"] as? [String: Any])?["username"] as? String
        let image = (media["display_url"] as? String).flatMap { $0.hasPrefix("https://") ? $0 : nil }
        var m = Metadata(title: caption.flatMap { $0.isEmpty ? nil : $0 }, author: owner, image: image)
        m.caption = m.title
        if let song = media["clips_music_attribution_info"] as? [String: Any] {
            m.music = musicName(song["song_name"] as? String ?? "", song["artist_name"] as? String ?? "", original: song["uses_original_audio"] as? Bool ?? false)
        }
        return m.title == nil && m.image == nil ? nil : m
    }

    /// La description d'une vidéo YouTube (les adresses et recettes y sont souvent).
    public static func parseYouTubeDescription(_ html: String) -> String? {
        guard let match = ytDescription.find(html),
              let text = unquote(match.group(1).isEmpty ? match.group(2) : match.group(1))?.trimmingCharacters(in: .whitespacesAndNewlines),
              !text.isEmpty else { return nil }
        return String(text.prefix(5000))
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
        var title = meta("og:title").flatMap { isGeneric($0) ? nil : $0 }
        if title == nil, let a = html.range(of: "<title>", options: .caseInsensitive), let b = html.range(of: "</title>", options: .caseInsensitive), a.upperBound < b.lowerBound {
            let t = unescape(String(html[a.upperBound..<b.lowerBound])).trimmingCharacters(in: .whitespacesAndNewlines)
            if !isGeneric(t) { title = t }
        }
        let description = meta("og:description").flatMap { isGeneric($0) ? nil : $0 }
        return Metadata(title: title ?? description, author: meta("author"), image: meta("og:image"))
    }

    /// Les titres de page qui ne disent rien de la vidéo (accueil du réseau, mur de connexion), comme sur Android.
    static func isGeneric(_ t: String) -> Bool {
        let n = TextFold.fold(t).trimmingCharacters(in: CharacterSet(charactersIn: " .•"))
        let exact: Set<String> = ["instagram", "tiktok", "youtube", "connexion", "log in", "login", "se connecter", "reddit", "x", "facebook",
                                  "pinterest", "snapchat", "threads", "linkedin", "twitch", "vimeo", "spotify", "soundcloud", "dailymotion"]
        let starts = ["log in", "connexion", "login", "tiktok - make your day", "tiktok make your day", "reddit - dive", "x. it's what",
                      "x (formerly", "facebook - log", "sign in", "watch the full video", "just a moment", "access denied", "attention required"]
        return n.isEmpty || exact.contains(n) || starts.contains { n.hasPrefix($0) }
    }

    static func unescape(_ s: String) -> String {
        var out = s
        for (k, v) in [("&quot;", "\""), ("&#39;", "'"), ("&#x27;", "'"), ("&apos;", "'"), ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " "), ("&amp;", "&")] {
            out = out.replacingOccurrences(of: k, with: v)
        }
        return out
    }
}
