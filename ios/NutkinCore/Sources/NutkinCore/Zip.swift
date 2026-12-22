import Foundation

/// Lecture minimale d'un .zip (les exports des réseaux). La décompression « deflate » est fournie par l'app
/// (framework Compression d'Apple) ; ainsi la lecture du format reste testable partout.
public enum Zip {
    public struct Entry: Sendable {
        public let name: String
        let method: Int
        let compressed: Range<Int>
        let size: Int
    }

    public static func entries(_ data: Data) -> [Entry] {
        let b = [UInt8](data)
        func u16(_ i: Int) -> Int { Int(b[i]) | Int(b[i + 1]) << 8 }
        func u32(_ i: Int) -> Int { u16(i) | u16(i + 2) << 16 }
        guard b.count >= 22 else { return [] }
        var end = b.count - 22
        while end >= 0, u32(end) != 0x0605_4b50 { end -= 1 }
        guard end >= 0 else { return [] }
        var p = u32(end + 16)
        var out: [Entry] = []
        for _ in 0..<u16(end + 10) {
            guard p + 46 <= b.count, u32(p) == 0x0201_4b50 else { break }
            let nameLen = u16(p + 28), extra = u16(p + 30), comment = u16(p + 32), local = u32(p + 42)
            guard p + 46 + nameLen <= b.count, local + 30 <= b.count else { break }
            let name = String(decoding: b[(p + 46)..<(p + 46 + nameLen)], as: UTF8.self)
            let start = local + 30 + u16(local + 26) + u16(local + 28)
            let length = u32(p + 20)
            if start + length <= b.count, !name.hasSuffix("/") {
                out.append(Entry(name: name, method: u16(p + 10), compressed: start..<(start + length), size: u32(p + 24)))
            }
            p += 46 + nameLen + extra + comment
        }
        return out
    }

    public static func content(of e: Entry, in data: Data, inflate: (Data, Int) -> Data?) -> Data? {
        guard e.size <= 40_000_000 else { return nil }
        let raw = data.subdata(in: (data.startIndex + e.compressed.lowerBound)..<(data.startIndex + e.compressed.upperBound))
        switch e.method {
        case 0: return raw
        case 8: return inflate(raw, e.size)
        default: return nil
        }
    }

    /// Tous les enregistrés d'un export zippé.
    public static func items(_ data: Data, inflate: (Data, Int) -> Data?) -> [ImportParser.Item] {
        var out: [ImportParser.Item] = []
        for e in entries(data) {
            let ext = (e.name as NSString).pathExtension.lowercased()
            guard ["json", "csv", "html", "htm", "txt", "js"].contains(ext), !ImportParser.skipped(e.name),
                  let content = content(of: e, in: data, inflate: inflate) else { continue }
            out += ImportParser.parse(name: e.name, data: content)
        }
        return ImportParser.dedup(out)
    }
}
