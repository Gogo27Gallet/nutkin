import Foundation

/// Voile les textes livrés avec l'app (clé, vocabulaire du tri) pour qu'ils ne se lisent pas en ouvrant le .ipa.
/// Ce n'est pas un coffre : qui démonte le programme retrouve le masque. La vraie protection d'une clé est un serveur.
public enum Veil {
    static let pad = Array("reserve-d-ecureuil".utf8)

    public static func reveal(_ veiled: String) -> String {
        guard let data = Data(base64Encoded: veiled.trimmingCharacters(in: .whitespacesAndNewlines)) else { return "" }
        return String(decoding: data.enumerated().map { $0.element ^ pad[$0.offset % pad.count] }, as: UTF8.self)
    }
}
