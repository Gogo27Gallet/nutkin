import Foundation

/// Une phrase de la vidéo : dite à telle seconde, ou affichée à l'écran (seconds = -1).
public struct TimedLine: Equatable, Sendable {
    public var seconds: Int
    public var text: String
    public init(_ seconds: Int, _ text: String) { self.seconds = seconds; self.text = text }
}

/// Ce qui est dit (sous-titres) et écrit à l'écran dans une vidéo. Même format que Transcript.kt (Android) :
/// une ligne par phrase, « secondes⇥texte ».
public enum Transcript {
    public static let maxChars = 8_000

    public static func encode(_ lines: [TimedLine]) -> String {
        var out = ""
        for l in lines {
            let t = l.text.replacingOccurrences(of: "\t", with: " ").replacingOccurrences(of: "\n", with: " ").trimmingCharacters(in: .whitespaces)
            if t.isEmpty { continue }
            if out.u16 + t.u16 > maxChars { break }
            if !out.isEmpty { out += "\n" }
            out += "\(l.seconds)\t\(t)"
        }
        return out
    }

    public static func parse(_ stored: String) -> [TimedLine] {
        stored.split(separator: "\n").compactMap { row in
            guard let tab = row.firstIndex(of: "\t"), let s = Int(row[..<tab]) else { return nil }
            return TimedLine(s, String(row[row.index(after: tab)...]))
        }
    }

    /// Le texte seul, pour la recherche et le classement.
    public static func plain(_ stored: String) -> String { parse(stored).map(\.text).joined(separator: " ") }

    /// Sous-titres TikTok : WebVTT, ou JSON {"utterances":[…]} pour ceux ajoutés par le créateur.
    public static func fromSubtitles(_ body: String) -> [TimedLine] {
        // les sous-titres du créateur sont déjà découpés en phrases ; la reconnaissance vocale en petits bouts
        body.trimmingCharacters(in: .whitespacesAndNewlines).hasPrefix("{") ? utterances(body) : merge(vtt(body))
    }

    private static func utterances(_ body: String) -> [TimedLine] {
        guard let j = (try? JSONSerialization.jsonObject(with: Data(body.utf8))) as? [String: Any],
              let list = j["utterances"] as? [[String: Any]] else { return [] }
        return list.compactMap { o in
            let text = (o["text"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            return text.isEmpty ? nil : TimedLine((o["start_time"] as? Int ?? 0) / 1000, text)
        }
    }

    private static let cueTime = Rx(#"(?:(\d+):)?(\d{1,2}):(\d{2})[.,]\d+\s*-->"#)
    private static let tag = Rx("<[^>]+>")

    private static func vtt(_ body: String) -> [TimedLine] {
        var out: [TimedLine] = []
        var at = -1
        var text = ""
        func flush() {
            let t = text.trimmingCharacters(in: .whitespaces)
            if at >= 0, !t.isEmpty { out.append(TimedLine(at, t)) }
            text = ""
            at = -1
        }
        for raw in body.components(separatedBy: .newlines) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if let m = cueTime.find(line) {
                flush()
                at = (Int(m.group(1)) ?? 0) * 3600 + (Int(m.group(2)) ?? 0) * 60 + (Int(m.group(3)) ?? 0)
            } else if line.isEmpty {
                flush()
            } else if at >= 0 {
                text += tag.replacing(line, with: "") + " "
            }
        }
        flush()
        return out
    }

    /// Les sous-titres arrivent en petits bouts : on recolle les phrases, en gardant l'heure de leur début.
    static func merge(_ lines: [TimedLine]) -> [TimedLine] {
        var out: [TimedLine] = []
        var start = 0
        var text = ""
        for l in lines {
            if !text.isEmpty, l.seconds - start > 7 || text.u16 > 120 {
                out.append(TimedLine(start, text)); text = ""
            }
            if text.isEmpty { start = l.seconds } else { text += " " }
            text += l.text.trimmingCharacters(in: .whitespaces)
            if let last = l.text.trimmingCharacters(in: .whitespaces).last, ".!?。".contains(last) {
                out.append(TimedLine(start, text)); text = ""
            }
        }
        if !text.isEmpty { out.append(TimedLine(start, text)) }
        return out
    }

    /// À quelle seconde ce nom est dit (orthographe approchée : les sous-titres écorchent les noms).
    public static func timeOf(_ name: String, in lines: [TimedLine]) -> Int? {
        let spoken = lines.filter { $0.seconds >= 0 }
        if spoken.isEmpty { return nil }
        let words = FuzzySearch.words(name)
        if words.isEmpty { return nil }
        // le nom entier d'abord, puis sans le dernier mot, puis son mot le plus parlant
        let telling = words.filter { $0.u16 >= 5 }.max { $0.u16 < $1.u16 }
        let candidates = (stride(from: words.count, through: 1, by: -1).map { words.prefix($0).joined() } + (telling.map { [$0] } ?? [])).filter { $0.u16 >= 4 }
        let heard = spoken.map { FuzzySearch.words($0.text) }
        for target in candidates {
            let slack = target.u16 >= 8 ? 2 : target.u16 >= 6 ? 1 : 0
            for (i, line) in spoken.enumerated() {
                // un nom peut être coupé entre deux phrases : on lit la suivante avec
                let here = heard[i] + (i + 1 < heard.count ? heard[i + 1] : [])
                for from in heard[i].indices {
                    var joined = ""
                    for to in from..<min(here.count, from + words.count + 2) {
                        joined += here[to]
                        if abs(joined.u16 - target.u16) <= slack, FuzzySearch.distance(joined, target, max: slack) <= slack { return line.seconds }
                        if joined.u16 > target.u16 + slack { break }
                    }
                }
            }
        }
        return nil
    }

    public static func clock(_ seconds: Int) -> String { String(format: "%d:%02d", seconds / 60, seconds % 60) }
}
