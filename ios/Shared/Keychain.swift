import Foundation
import Security

/// Second passage entre la feuille de partage et l'app quand l'installation n'accorde pas de groupe d'apps :
/// le trousseau. Aucun groupe n'est précisé : si la signature en donne un commun, ça passe, sinon chacun
/// ne voit que ses éléments et rien ne casse.
enum Keychain {
    private static func query(_ account: String?) -> [CFString: Any] {
        var q: [CFString: Any] = [kSecClass: kSecClassGenericPassword, kSecAttrService: "app.nutkin.shared"]
        if let account { q[kSecAttrAccount] = account }
        return q
    }

    static func write(_ account: String, _ data: Data) -> Bool {
        let update = SecItemUpdate(query(account) as CFDictionary, [kSecValueData: data] as CFDictionary)
        if update == errSecSuccess { return true }
        var item = query(account)
        item[kSecValueData] = data
        item[kSecAttrAccessible] = kSecAttrAccessibleAfterFirstUnlock
        return SecItemAdd(item as CFDictionary, nil) == errSecSuccess
    }

    static func read(_ account: String) -> Data? {
        var q = query(account)
        q[kSecReturnData] = true
        var out: CFTypeRef?
        return SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess ? out as? Data : nil
    }

    static func accounts() -> [String] {
        var q = query(nil)
        q[kSecReturnAttributes] = true
        q[kSecMatchLimit] = kSecMatchLimitAll
        var out: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let items = out as? [[String: Any]] else { return [] }
        return items.compactMap { $0[kSecAttrAccount as String] as? String }
    }

    static func delete(_ account: String) { SecItemDelete(query(account) as CFDictionary) }
}
