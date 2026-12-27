import Foundation

/// Petites expressions régulières sur des positions UTF-16, comme les chaînes Kotlin : le code porté d'Android reste le même.
struct Rx: @unchecked Sendable {
    let re: NSRegularExpression

    init(_ pattern: String) {
        // les motifs sont constants : une erreur se voit au premier test
        re = try! NSRegularExpression(pattern: pattern)
    }

    struct Match {
        let range: NSRange
        let groups: [String?]
        var start: Int { range.location }
        var end: Int { range.location + range.length }
        var value: String { groups[0] ?? "" }
        func group(_ i: Int) -> String { i < groups.count ? groups[i] ?? "" : "" }
    }

    private func match(_ r: NSTextCheckingResult, _ s: NSString) -> Match {
        Match(range: r.range, groups: (0..<r.numberOfRanges).map { i in
            let g = r.range(at: i)
            return g.location == NSNotFound ? nil : s.substring(with: g)
        })
    }

    func find(_ s: String, from: Int = 0) -> Match? {
        let ns = s as NSString
        guard from <= ns.length, let r = re.firstMatch(in: s, options: [.withTransparentBounds], range: NSRange(location: from, length: ns.length - from)) else { return nil }
        return match(r, ns)
    }

    func all(_ s: String) -> [Match] {
        let ns = s as NSString
        return re.matches(in: s, range: NSRange(location: 0, length: ns.length)).map { match($0, ns) }
    }

    func contains(_ s: String) -> Bool { find(s) != nil }

    func replacing(_ s: String, with template: String) -> String {
        re.stringByReplacingMatches(in: s, range: NSRange(location: 0, length: (s as NSString).length), withTemplate: template)
    }

    func replacingFirst(_ s: String, with value: String = "") -> String {
        guard let m = find(s) else { return s }
        return (s as NSString).replacingCharacters(in: m.range, with: value)
    }

    func split(_ s: String) -> [String] {
        let ns = s as NSString
        var out: [String] = []
        var from = 0
        for m in all(s) where m.range.length > 0 {
            out.append(ns.substring(with: NSRange(location: from, length: m.start - from)))
            from = m.end
        }
        out.append(ns.substring(from: from))
        return out
    }
}

extension String {
    /// Longueur et découpe en positions UTF-16.
    var u16: Int { (self as NSString).length }
    func sub(_ from: Int, _ to: Int) -> String { (self as NSString).substring(with: NSRange(location: from, length: max(0, to - from))) }
    func sub(from: Int) -> String { (self as NSString).substring(from: min(from, u16)) }
}
