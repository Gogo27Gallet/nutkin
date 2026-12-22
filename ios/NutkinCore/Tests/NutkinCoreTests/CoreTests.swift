import Foundation
import XCTest
@testable import NutkinCore

/// Vérifie la logique avec les vraies données du dépôt (mots-clés et villes partagés avec Android).
final class CoreTests: XCTestCase {
    private var repo: URL {
        URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    }

    func testEveryExamplePhotoExists() {
        let folder = repo.appendingPathComponent("app/src/main/res/drawable-nodpi")
        for save in Demo.saves() + DemoData.saves() {
            let t = save.thumbnail!
            let file = t.hasPrefix("demo:") ? "nk_demo_\(t.dropFirst(5)).webp" : "nk_photo_\(t.dropFirst(6)).webp"
            XCTAssertTrue(FileManager.default.fileExists(atPath: folder.appendingPathComponent(file).path), file)
        }
    }

    func testDemoLibraryIsTheAndroidOne() {
        let demo = DemoData.saves()
        XCTAssertEqual(demo.count, 412)
        XCTAssertEqual(Set(demo.map(\.url)).count, 412)
        var lib = Library()
        lib.addExamples(demo)
        XCTAssertEqual(lib.saves(in: "cuisine").count, 113)
        XCTAssertEqual(lib.saves(in: "escapades").count, 103)
        XCTAssertEqual(lib.playlists.last?.id, "inbox")
        lib.removeExamples()
        XCTAssertTrue(lib.saves.isEmpty)
    }

    func testPlaylistsCreateEditDeleteAndAutoCreate() {
        var lib = Library()
        lib.ensurePlaylists(chosen: ["tables"])
        XCTAssertEqual(lib.playlists.first?.id, "tables")
        XCTAssertEqual(lib.playlists.last?.id, "inbox")
        XCTAssertFalse(lib.playlists.contains { $0.slug == "musique" })
        let sorter = SortingParityTests.sorter
        // un clip partagé crée « Musique », comme sur Android
        let clip = lib.file(Save(url: "https://a/1", platform: .tiktok, title: "Nouveau clip officiel #musique"), sorter: sorter, places: nil)
        XCTAssertEqual(clip.category, "musique")
        XCTAssertTrue(lib.playlists.contains { $0.slug == "musique" })
        lib.add(clip, pro: false)
        lib.deletePlaylist("musique")
        XCTAssertEqual(lib.saves[0].category, "inbox")
        // supprimée : pas recréée toute seule, le clip va dans sa playlist parente
        XCTAssertEqual(lib.file(Save(url: "https://a/2", platform: .tiktok, title: "Nouveau clip officiel #musique"), sorter: sorter, places: nil).category, "culture")
        // une condition écrite par la personne l'emporte
        let id = lib.createPlaylist(name: "Posters", emoji: "🖼️", rules: PlaylistRules(include: ["affiches de concert"]))
        XCTAssertEqual(lib.suggest("Mes affiches de concert préférées #musique", sorter: sorter)?.id, id)
        lib.editPlaylist(id, name: "Posters", emoji: "🖼️", rules: PlaylistRules(autoAdd: false, include: ["affiches de concert"]))
        XCTAssertNotEqual(lib.suggest("Mes affiches de concert préférées", sorter: sorter)?.id, id)
    }

    func testReadsTheLibraryOfTheFirstIPhoneVersion() throws {
        let json = """
        {"saves":[{"id":"7C1C6A7E-0000-0000-0000-000000000001","url":"https://a.com/1","platform":"tiktok","title":"Clip","author":"",
          "category":"musique","note":"","createdAt":700000000,"archived":false,"isExample":false}],
         "categories":["cuisine","tables"],"game":{"acorns":3,"streak":1,"bestStreak":1,"freezes":1}}
        """
        let lib = try JSONDecoder().decode(Library.self, from: Data(json.utf8))
        XCTAssertEqual(lib.saves.count, 1)
        XCTAssertEqual(lib.saves[0].category, "musique")
        XCTAssertEqual(lib.playlists.first?.id, "cuisine")
        XCTAssertTrue(lib.playlists.contains { $0.id == "musique" })
        let again = try JSONDecoder().decode(Library.self, from: JSONEncoder().encode(lib))
        XCTAssertEqual(again.playlists, lib.playlists)
    }

    func testEmojiFromName() {
        for (name, emoji) in [("Poster Idées", "🖼️"), ("Mangas à lire", "📚"), ("Steakhouses", "🥩"), ("Films d'action", "🎬"),
                              ("Road trip Portugal", "🧳"), ("Déco salon", "🏠"), ("À faire", "✅"), ("Vins nature", "🍷")] {
            XCTAssertEqual(EmojiGuess.forName(name), emoji, name)
        }
        XCTAssertNil(EmojiGuess.forName("zzz"))
    }

    func testReadsTheRenamedAppGroup() {
        let plist = "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>Entitlements</key><dict>"
            + "<key>com.apple.security.application-groups</key><array><string>group.app.nutkin.AB12CD34</string></array></dict></dict></plist>"
        let signed = Data([0x30, 0x82, 0x01]) + Data(plist.utf8) + Data([0x00, 0xff])
        XCTAssertEqual(ProvisioningProfile.appGroup(signed), "group.app.nutkin.AB12CD34")
        XCTAssertNil(ProvisioningProfile.appGroup(Data("rien".utf8)))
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
        var saves = DemoData.saves()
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
        let sorter = SortingParityTests.sorter
        let places = Gazetteer(tsv: "rome\tRome\t41.9\t12.5\t100\tville")
        var lib = Library()
        lib.ensurePlaylists(chosen: [])
        let f = lib.file(Save(url: got[0].url, platform: .tiktok, title: got[0].text), sorter: sorter, places: places)
        XCTAssertEqual(f.category, "cuisine")
        XCTAssertNil(f.place)
        let t = lib.file(Save(url: "u", platform: .web, title: "Trois jours à Rome"), sorter: sorter, places: places)
        XCTAssertEqual(t.place?.name, "Rome")
        XCTAssertEqual(t.category, "escapades")
    }

    func testGenericPageTitlesAreIgnored() {
        XCTAssertNil(MetadataParser.parseHTML("<title>TikTok - Make Your Day</title>").title)
        XCTAssertNil(MetadataParser.parseHTML("<meta property=\"og:title\" content=\"Instagram\">").title)
        XCTAssertEqual(MetadataParser.parseHTML("<title>Pâtes au citron</title>").title, "Pâtes au citron")
    }
}

final class ShareAndAITests: XCTestCase {
    func testShareSurvivesTheAppURL() throws {
        let share = PendingShare(url: "https://vm.tiktok.com/abc/?a=1&b=2", text: "Pâtes 🍝 & citron + ail #recette",
                                 category: "cuisine", title: "Une recette", newPlaylist: Playlist(customName: "Vins", customEmoji: "🍷"))
        let url = try XCTUnwrap(share.appURL)
        XCTAssertEqual(url.scheme, "nutkin")
        XCTAssertEqual(PendingShare(appURL: url), share)
        XCTAssertNil(PendingShare(appURL: URL(string: "nutkin://share?d=nimporte")!))
        XCTAssertNil(PendingShare(appURL: URL(string: "https://nutkin.app")!))
    }

    func testJevRequestAndAnswer() throws {
        var lib = Library()
        lib.ensurePlaylists(chosen: ["escapades"])
        let candidates = lib.aiCandidates(for: "un concert")
        XCTAssertTrue(candidates.contains { $0.id == "v:musique" })
        XCTAssertFalse(candidates.contains { $0.id == Playlist.inbox.id })
        let body = try XCTUnwrap(JSONSerialization.jsonObject(with: Jev.body(text: "un concert", url: nil, candidates: candidates)) as? [String: Any])
        XCTAssertEqual(body["model"] as? String, Jev.model)
        let answer = Data(#"{"answers":{"playlist":{"probabilities":{"p0":0.1,"p1":0.8,"none":0.1}}}}"#.utf8)
        let scores = Jev.scores(answer, candidates: candidates)
        XCTAssertEqual(Jev.choose(scores, local: nil)?.id, candidates[1].id)
        XCTAssertNil(Jev.choose(["a": 0.4], local: nil))
        XCTAssertNil(Jev.choose(["a": 0.6, "b": 0.1], local: "b"))
        XCTAssertNil(Jev.choose(["a": 0.56, "b": 0.5], local: nil))
    }

    func testChosenGoalsComeFirst() throws {
        var lib = Library()
        lib.ensurePlaylists(chosen: [])
        let own = lib.createPlaylist(name: "Vins", emoji: "🍷")
        lib.prioritize(["mouvement", own])
        XCTAssertEqual(Array(lib.playlists.prefix(2).map(\.id)), ["mouvement", own])
        XCTAssertEqual(lib.playlists.last?.isInbox, true)
        let back = try JSONDecoder().decode(Library.self, from: JSONEncoder().encode(lib))
        XCTAssertEqual(back.focus, ["mouvement", own])
    }
}

final class TelemetryTests: XCTestCase {
    func testBodyIsAnonymous() throws {
        let data = try XCTUnwrap(Telemetry.body(key: "phc_x", id: "abc",
                                                events: [TelemetryEvent("onboarding_done", ["goals": .list(["cuisine"])], at: Date(timeIntervalSince1970: 0))],
                                                common: ["platform": .text("ios"), "pro": .flag(false)]))
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(json["api_key"] as? String, "phc_x")
        let e = try XCTUnwrap((json["batch"] as? [[String: Any]])?.first)
        XCTAssertEqual(e["event"] as? String, "onboarding_done")
        XCTAssertEqual(e["timestamp"] as? String, "1970-01-01T00:00:00Z")
        let p = try XCTUnwrap(e["properties"] as? [String: Any])
        XCTAssertEqual(p["distinct_id"] as? String, "abc")
        XCTAssertEqual(p["platform"] as? String, "ios")
        XCTAssertEqual(p["goals"] as? [String], ["cuisine"])
        XCTAssertEqual(p["$process_person_profile"] as? Bool, false)
    }

    func testAffiliateCodesAndSlots() throws {
        XCTAssertEqual(Telemetry.refCode(" lea 10 "), "LEA10")
        XCTAssertNil(Telemetry.refCode("a"))
        XCTAssertNil(Telemetry.refCode("<script>"))
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Europe/Paris")!
        let tuesday = cal.date(from: DateComponents(year: 2026, month: 12, day: 22, hour: 9))!
        let friday = cal.date(from: DateComponents(year: 2026, month: 12, day: 25, hour: 18))!
        XCTAssertEqual(Nudges.next(after: tuesday, weekday: 6, hour: 18, calendar: cal), friday)
        XCTAssertEqual(Nudges.next(after: friday, weekday: 6, hour: 18, calendar: cal), cal.date(byAdding: .day, value: 7, to: friday))
    }
}

final class ShareRoutesTests: XCTestCase {
    func testNoLonelyTile() {
        XCTAssertEqual(Rows.balanced(4).map(\.count), [2, 2])
        XCTAssertEqual(Rows.balanced(7).map(\.count), [3, 2, 2])
        XCTAssertEqual(Rows.balanced(6).map(\.count), [3, 3])
        XCTAssertEqual(Rows.balanced(1).map(\.count), [1])
        XCTAssertEqual(Rows.balanced(0), [])
        XCTAssertEqual(Rows.balanced(5), [0..<3, 3..<5])
    }

    func testSaveLinkKeepsTheChoice() throws {
        let share = PendingShare(url: "https://vm.tiktok.com/x", category: "tables", title: "Bistrot")
        let url = try XCTUnwrap(share.saveURL)
        XCTAssertEqual(url.host, "save")
        XCTAssertEqual(PendingShare(appURL: url)?.category, "tables")
    }
}

final class VeilTests: XCTestCase {
    func testMatchesTheBuildScript() {
        // python3 ios/veil.py sur « sk-test é »
        XCTAssertEqual(Veil.reveal("pas du base64 !"), "")
        XCTAssertEqual(Veil.reveal("AQ5eERcFEQ2nhA==\n"), "sk-test é")
    }
}

final class TikTokPageTests: XCTestCase {
    private func page(_ scope: String, _ item: String) -> String {
        "<html><script id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\" type=\"application/json\">{\"__DEFAULT_SCOPE__\":{\"\(scope)\":{\"itemInfo\":{\"itemStruct\":\(item)}}}}</script></html>"
    }

    func testReadsPhoneAndDesktopPages() throws {
        let item = #"{"desc":"Pâtes au citron #recette","author":{"nickname":"Léa","uniqueId":"lea"},"video":{"cover":"https://p16.example/c.jpg"},"poi":{"name":"Chez Nino","latitude":"41.9","longitude":"12.5"}}"#
        for scope in ["webapp.reflow.video.detail", "webapp.video-detail"] {
            let m = try XCTUnwrap(MetadataParser.parseTikTokPage(page(scope, item)))
            XCTAssertEqual(m.title, "Pâtes au citron #recette")
            XCTAssertEqual(m.author, "Léa")
            XCTAssertEqual(m.image, "https://p16.example/c.jpg")
            XCTAssertEqual(m.place?.name, "Chez Nino")
            XCTAssertEqual(m.place?.lon, 12.5)
        }
    }

    func testNothingToRead() {
        XCTAssertNil(MetadataParser.parseTikTokPage("<title>TikTok - Make Your Day</title>"))
        XCTAssertNil(MetadataParser.parseTikTokPage(page("webapp.video-detail", "{}")))
        XCTAssertNil(MetadataParser.parseHTML("<title>Watch the full video now! TikTok</title>").title)
    }
}
