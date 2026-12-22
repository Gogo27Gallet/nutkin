import Foundation

/// Même repli que TextFold.kt (Android) : latin en minuscules sans accents, autres écritures gardées,
/// tout le reste devient une espace. Vocabulaire et légendes passent par la même fonction.
public enum TextFold {
    public static func fold(_ s: String) -> String {
        if s.isEmpty { return "" }
        let pre = s.replacingOccurrences(of: "İ", with: "i").replacingOccurrences(of: "ı", with: "i")
            .precomposedStringWithCompatibilityMapping.lowercased()
        var out = String.UnicodeScalarView()
        var prevLatin = false
        func space() { if let l = out.last, l != " " { out.append(" ") } }
        for u in pre.unicodeScalars {
            let cp = u.value
            let cat = u.properties.generalCategory
            if cat == .nonspacingMark || cat == .spacingMark || cat == .enclosingMark {
                let arabicMark = (0x064B...0x065F).contains(cp) || cp == 0x0670 || (0x06D6...0x06ED).contains(cp)
                if !prevLatin && !arabicMark, let l = out.last, l != " " { out.append(u) }
                continue
            }
            if cp < 0x80 {
                if (cp >= 97 && cp <= 122) || (cp >= 48 && cp <= 57) { out.append(u); prevLatin = true }
                else { space(); prevLatin = false }
                continue
            }
            if !isLetterOrDigit(cat) { space(); prevLatin = false; continue }
            if isLatin(cp) {
                prevLatin = true
                if let special = latinSpecial[cp] { out.append(contentsOf: special.unicodeScalars); continue }
                for d in String(u).decomposedStringWithCanonicalMapping.unicodeScalars
                where (d.value >= 97 && d.value <= 122) || (d.value >= 48 && d.value <= 57) { out.append(d) }
                continue
            }
            prevLatin = false
            switch cp {
            case 0x0640: continue
            case 0x0623, 0x0625, 0x0622, 0x0671: out.append("ا")
            case 0x0649: out.append("ي")
            case 0x0629: out.append("ه")
            case 0x0451: out.append("е")
            default: out.append(u)
            }
        }
        while out.last == " " { out.removeLast() }
        return String(out)
    }

    private static let latinSpecial: [UInt32: String] = [
        0x00DF: "ss", 0x00E6: "ae", 0x0153: "oe", 0x00F8: "o", 0x0142: "l", 0x0111: "d", 0x00F0: "d",
        0x00FE: "th", 0x0131: "i", 0x0140: "l", 0x0127: "h", 0x0167: "t",
    ]

    private static func isLetterOrDigit(_ c: Unicode.GeneralCategory) -> Bool {
        switch c {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber: return true
        default: return false
        }
    }

    private static func isLatin(_ cp: UInt32) -> Bool {
        (0x00AA...0x024F).contains(cp) || (0x1E00...0x1EFF).contains(cp) || (0x2C60...0x2C7F).contains(cp) || (0xA720...0xA7FF).contains(cp)
    }

    static func isArabic(_ cp: UInt32) -> Bool {
        (0x0600...0x06FF).contains(cp) || (0x0750...0x077F).contains(cp) || (0x08A0...0x08FF).contains(cp)
    }

    /// Écritures sans espaces entre les mots : on y cherche des sous-chaînes.
    static func isSpaceless(_ cp: UInt32) -> Bool {
        let ranges: [ClosedRange<UInt32>] = [
            0x2E80...0x2FDF, 0x3005...0x3007, 0x3021...0x3029, 0x3041...0x309F, 0x30A1...0x30FF, 0x31F0...0x31FF,
            0x3400...0x4DBF, 0x4E00...0x9FFF, 0xF900...0xFAFF, 0x20000...0x3134F,
            0x1100...0x11FF, 0x3131...0x318E, 0xAC00...0xD7AF,
            0x0E01...0x0E5B, 0x0E81...0x0EDF, 0x1780...0x17FF, 0x1000...0x109F,
        ]
        return ranges.contains { $0.contains(cp) }
    }

    static func hasSpaceless(_ s: String) -> Bool { s.unicodeScalars.contains { isSpaceless($0.value) } }

    static func isAscii(_ s: String) -> Bool {
        s.unicodeScalars.allSatisfy { ($0.value >= 97 && $0.value <= 122) || ($0.value >= 48 && $0.value <= 57) || $0 == " " }
    }

    /// Longueur en points de code (un kanji = 1).
    static func len(_ s: String) -> Int { s.unicodeScalars.count }
}
