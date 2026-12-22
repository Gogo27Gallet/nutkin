import Foundation
import NutkinCore

/// Ce que l'app et sa feuille de partage mettent en commun (groupe d'apps).
enum Shared {
    static let group: String = {
        let profile = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision").flatMap { try? Data(contentsOf: $0) }
        return profile.flatMap { ProvisioningProfile.appGroup($0) } ?? "group.app.nutkin"
    }()

    static var folder: URL {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
            ?? FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    static var inbox: URL { folder.appendingPathComponent("inbox", isDirectory: true) }

    static func saveCategories(_ ids: [String]) { UserDefaults(suiteName: group)?.set(ids, forKey: "categories") }
    static var categories: [String] { UserDefaults(suiteName: group)?.stringArray(forKey: "categories") ?? [] }

    static func text(_ name: String, _ ext: String) -> String {
        guard let u = Bundle.main.url(forResource: name, withExtension: ext) else { return "" }
        return (try? String(contentsOf: u, encoding: .utf8)) ?? ""
    }

    static func sorter() -> Sorter {
        let urls = Bundle.main.urls(forResourcesWithExtension: "txt", subdirectory: "lang") ?? []
        let files = urls.sorted { $0.lastPathComponent < $1.lastPathComponent }.compactMap { try? String(contentsOf: $0, encoding: .utf8) }
        return Sorter(languageFiles: files, blocklist: text("blocklist", "txt"))
    }
}
