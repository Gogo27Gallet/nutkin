import Foundation
import XCTest
@testable import NutkinCore

/// Vérifie la logique avec les vraies données du dépôt (mots-clés et villes partagés avec Android).
final class CoreTests: XCTestCase {
    private var repo: URL {
        URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    }

    private func sorter() throws -> Sorter {
        let dir = repo.appendingPathComponent("tools/keywords/lang")
        let files = try FileManager.default.contentsOfDirectory(atPath: dir.path).filter { $0.hasSuffix(".txt") }.sorted()
        let block = try String(contentsOf: repo.appendingPathComponent("tools/keywords/blocklist.txt"), encoding: .utf8)
        return Sorter(languageFiles: try files.map { try String(contentsOf: dir.appendingPathComponent($0), encoding: .utf8) }, blocklist: block)
    }

    func testEveryExamplePhotoExists() {
        let folder = repo.appendingPathComponent("app/src/main/res/drawable-nodpi")
        for save in Demo.saves() {
            let file = "nk_demo_\(save.thumbnail!.dropFirst(5)).webp"
            XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent(file).path), file)
        }
    }

    func testReadsTheRenamedAppGroup() {
        let plist = "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>Entitlements</key><dict>"
            + "<key>com.apple.security.application-groups</key><array><string>group.app.nutkin.AB12CD34</string></array></dict></dict></plist>"
        let signed = Data([0x30, 0x82, 0x01]) + Data(plist.utf8) + Data([0x00, 0xff])
        XCTAssertEqual(ProvisioningProfile.appGroup(signed), "group.app.nutkin.AB12CD34")
        XCTAssertNil(ProvisioningProfile.appGroup(Data("rien".utf8)))
    }

    func testSortsManyNiches() throws {
        let s = try sorter()
        XCTAssertEqual(s.suggest("Pâtes au citron #recette", among: [])?.category, "cuisine")
        XCTAssertEqual(s.suggest("Week-end à Lisbonne #voyage", among: [])?.category, "escapades")
        XCTAssertEqual(s.suggest("Séance abdos #gym #musculation", among: [])?.category, "mouvement")
        XCTAssertEqual(s.suggest("What to cook tonight: easy dinner recipe", among: [])?.category, "cuisine")
        XCTAssertNil(s.suggest("zzz qqq", among: []))
        // on ne range que dans les niches choisies
        XCTAssertNil(s.suggest("Pâtes au citron #recette", among: ["escapades"]))
    }

    func testFindsPlaces() throws {
        let g = Gazetteer(tsv: try String(contentsOf: repo.appendingPathComponent("app/src/main/assets/places.tsv"), encoding: .utf8))
        XCTAssertFalse(g.isEmpty)
        XCTAssertNotNil(g.find("Mon week-end à Amsterdam"))
        XCTAssertNotNil(g.find("📍 lisbonne"))
        XCTAssertNil(g.find("une recette facile"))
    }

    func testLinks() {
        XCTAssertEqual(Links.first(in: "regarde https://vm.tiktok.com/ZM123/ !"), "https://vm.tiktok.com/ZM123/")
        XCTAssertEqual(Links.first(in: "nike.com"), "https://nike.com")
        XCTAssertNil(Links.first(in: "bonjour"))
        XCTAssertEqual(Links.normalize("https://www.instagram.com/reel/abcde12/?igsh=1"), "https://www.instagram.com/reel/abcde12")
        XCTAssertEqual(Links.normalize("https://youtube.com/watch?v=abc&si=x&utm_source=y"), "https://youtube.com/watch?v=abc")
        XCTAssertEqual(Links.platform("https://fr.pinterest.com/pin/1"), .pinterest)
    }

    func testImportKeepsOnlyFavourites() {
        let json = """
        {"Likes and Favourites":{"Like List":{"ItemFavoriteList":[{"link":"https://www.tiktokv.com/share/video/7364000000000000202/"}]},
          "Favourite Videos":{"FavoriteVideoList":[{"Date":"2024-02-01 10:00:00","Link":"https://www.tiktokv.com/share/video/7364000000000000203/"}]}},
          "Your Activity":{"Watch History":{"VideoList":[{"Link":"https://www.tiktokv.com/share/video/7364000000000000201/"}]}}}
        """
        let items = ImportParser.parse(name: "user_data_tiktok.json", data: Data(json.utf8))
        XCTAssertEqual(items.map(\.url), ["https://www.tiktok.com/@/video/7364000000000000203"])
        XCTAssertNotNil(items.first?.savedAt)
        XCTAssertTrue(ImportParser.parse(name: "history/watch-history.html", data: Data("https://youtu.be/dQw4w9WgXcQ".utf8)).isEmpty)
        let csv = "Video ID,Time\ndQw4w9WgXcQ,2023\n"
        XCTAssertEqual(ImportParser.parse(name: "playlists/Watch later-videos.csv", data: Data(csv.utf8)).first?.platform, .youtube)
    }

    func testLibraryLimitAndDuplicates() {
        var lib = Library()
        for i in 0..<Library.freeLimit { lib.add(Save(url: "https://a.com/\(i)", platform: .web), pro: false) }
        XCTAssertEqual(lib.add(Save(url: "https://a.com/x", platform: .web), pro: false), .limit)
        if case .duplicate = lib.add(Save(url: "https://a.com/1", platform: .web), pro: false) {} else { XCTFail() }
        if case .added = lib.add(Save(url: "https://a.com/x", platform: .web), pro: true) {} else { XCTFail() }
        if case .added = lib.add(Save(url: "https://a.com/demo", platform: .web, isExample: true), pro: false) {} else { XCTFail() }
    }

    func testStreakWithOneFrozenDay() {
        var g = Game()
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "UTC")!
        let day0 = Date(timeIntervalSince1970: 1_800_000_000)
        func d(_ n: Int) -> Date { day0.addingTimeInterval(Double(n) * 86_400) }
        g.earn(.saved, now: d(0), calendar: cal)
        g.earn(.saved, now: d(1), calendar: cal)
        XCTAssertEqual(g.streak, 2)
        g.earn(.done, now: d(3), calendar: cal)          // un jour raté : la série tient
        XCTAssertEqual(g.streak, 3)
        XCTAssertEqual(g.currentStreak(now: d(9), calendar: cal), 0)
        XCTAssertEqual(g.acorns, 7)
    }

    func testDailyPickStaysTheSameAllDayAndClusters() {
        var saves = Demo.saves()
        let now = Date()
        let first = Rediscover.daily(saves, now: now)!
        saves[saves.firstIndex { $0.id == first.id }!].lastShownAt = now
        XCTAssertEqual(Rediscover.daily(saves, now: now)?.id, first.id)
        let far = MapCluster.groups(saves, distance: 30_000_000)
        let near = MapCluster.groups(saves, distance: 500)
        XCTAssertLessThan(far.count, near.count)
        XCTAssertEqual(near.count, saves.filter { $0.place != nil }.count)
        XCTAssertEqual(far.reduce(0) { $0 + $1.saves.count }, near.count)
    }
}

final class ZipTests: XCTestCase {
    func testReadsAZippedExport() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: dir.appendingPathComponent("saved"), withIntermediateDirectories: true)
        try Data("https://www.instagram.com/p/C1abcDEF/".utf8).write(to: dir.appendingPathComponent("saved/saved_posts.html"))
        let p = Process()
        p.executableURL = URL(fileURLWithPath: "/usr/bin/zip")
        p.currentDirectoryURL = dir
        p.arguments = ["-q", "-0", "-r", "e.zip", "saved"]
        try p.run(); p.waitUntilExit()
        let data = try Data(contentsOf: dir.appendingPathComponent("e.zip"))
        XCTAssertEqual(Zip.items(data) { _, _ in nil }.map(\.url), ["https://www.instagram.com/p/C1abcDEF"])
    }
}

final class InboxTests: XCTestCase {
    func testShareGoesThroughTheInboxAndGetsFiled() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try Inbox.write(PendingShare(url: "https://vm.tiktok.com/ZM1/", text: "Recette : pâtes au citron #recette"), to: dir)
        let got = Inbox.drain(dir)
        XCTAssertEqual(got.count, 1)
        XCTAssertTrue(Inbox.drain(dir).isEmpty)
        let sorter = Sorter(languageFiles: ["[cuisine]\n#recette, recette\n[escapades]\nvoyage"])
        let places = Gazetteer(tsv: "rome\tRome\t41.9\t12.5\t100\tville")
        let s = Filing.file(Save(url: got[0].url, platform: .tiktok), text: got[0].text, sorter: sorter, places: places, among: [])
        XCTAssertEqual(s.category, "cuisine")
        XCTAssertNil(s.place)
        let t = Filing.file(Save(url: "u", platform: .web, title: "Trois jours à Rome"), text: "", sorter: sorter, places: places, among: [])
        XCTAssertEqual(t.place?.name, "Rome")
        XCTAssertEqual(t.category, "escapades")
    }
}
