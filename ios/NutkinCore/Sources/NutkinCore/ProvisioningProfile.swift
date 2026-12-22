import Foundation

/// Une installation « maison » (Sideloadly, AltStore) renomme le groupe d'apps en re-signant.
/// Le vrai nom est alors dans le profil embarqué dans l'application.
public enum ProvisioningProfile {
    public static func appGroup(_ data: Data, containing name: String = "app.nutkin") -> String? {
        let groups = entitlements(data)?["com.apple.security.application-groups"] as? [String] ?? []
        // l'outil peut avoir donné un tout autre nom : le même premier groupe pour l'app et sa feuille
        return groups.first { $0.contains(name) } ?? groups.sorted().first
    }

    private static func entitlements(_ data: Data) -> [String: Any]? {
        // le profil est une enveloppe signée autour d'un plist en clair
        guard let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8), in: start.lowerBound..<data.endIndex),
              let plist = try? PropertyListSerialization.propertyList(from: data.subdata(in: start.lowerBound..<end.upperBound), format: nil) as? [String: Any],
              let entitlements = plist["Entitlements"] as? [String: Any]
        else { return nil }
        return entitlements
    }
}
