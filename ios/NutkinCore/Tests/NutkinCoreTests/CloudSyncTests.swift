import Foundation
import XCTest
@testable import NutkinCore

/// Un serveur en mémoire qui se comporte comme le schéma : une ligne par uid, synced_at posé par lui.
private final class FakeServer {
    var clock: Int64 = 1_000
    var collections: [String: RemoteCollection] = [:]
    var saves: [String: RemoteSave] = [:]

    func push(_ box: CloudSync.Outbox) {
        for var r in box.collections { clock += 1; r.syncedAt = clock; collections[r.uid] = r }
        for var r in box.saves { clock += 1; r.syncedAt = clock; saves[r.uid] = r }
    }
}

/// Un appareil : sa bibliothèque et sa mémoire de synchro.
private struct Device {
    var lib = Library()
    var state = SyncState(userID: "u")
    var now = Date(timeIntervalSince1970: 1_800_000_000)

    init(_ playlists: [String] = []) { lib.ensurePlaylists(chosen: playlists) }

    @discardableResult
    mutating func sync(_ server: FakeServer) -> CloudSync.Result {
        now += 60
        let c = server.collections.values.filter { $0.syncedAt > state.cursor }
        let s = server.saves.values.filter { $0.syncedAt > state.cursor }
        let r = CloudSync.merge(lib, state, collections: Array(c), saves: Array(s), now: now)
        server.push(r.outbox)
        lib = r.library
        state = CloudSync.acknowledge(r.state, r.outbox)
        return r
    }

    /// Plus rien à envoyer après avoir tout reçu : pas de va-et-vient sans fin.
    mutating func isQuiet(_ server: FakeServer) -> Bool { _ = sync(server); return sync(server).outbox.isEmpty }
}

final class CloudSyncTests: XCTestCase {
    private func save(_ url: String, _ title: String, category: String = "cuisine") -> Save {
        Save(url: url, platform: .tiktok, title: title, caption: title, category: category, createdAt: Date(timeIntervalSince1970: 1_700_000_000.123))
    }

    func testAddEditDeleteTravelBetweenTwoDevices() {
        let server = FakeServer()
        var a = Device(), b = Device()
        a.lib.add(save("https://t/1", "Pâtes"), pro: true)
        a.sync(server)
        b.sync(server)
        XCTAssertEqual(b.lib.saves.map(\.title), ["Pâtes"])
        XCTAssertEqual(b.lib.saves[0].id, a.lib.saves[0].id)
        XCTAssertEqual(b.lib.saves[0].category, "cuisine")
        XCTAssertTrue(a.isQuiet(server))
        XCTAssertTrue(b.isQuiet(server))

        b.lib.update(b.lib.saves[0].id) { $0.note = "ce soir"; $0.favorite = true; $0.doneAt = Date() }
        XCTAssertEqual(b.sync(server).outbox.saves.count, 1)
        a.sync(server)
        XCTAssertEqual(a.lib.saves[0].note, "ce soir")
        XCTAssertTrue(a.lib.saves[0].favorite)
        XCTAssertNotNil(a.lib.saves[0].doneAt)
        XCTAssertTrue(a.isQuiet(server))

        a.lib.delete(a.lib.saves[0].id)
        a.sync(server)
        b.sync(server)
        XCTAssertTrue(b.lib.saves.isEmpty)
        XCTAssertTrue(b.isQuiet(server))
        XCTAssertNotNil(server.saves.values.first?.deletedAt)
    }

    func testPlaylistsRenameCreateDeleteAndRules() {
        let server = FakeServer()
        var a = Device(["cuisine"]), b = Device(["tables"])
        a.sync(server)
        b.sync(server)
        // les playlists de départ se réunissent au lieu de se doubler
        XCTAssertEqual(b.lib.playlists.filter { $0.slug == "cuisine" }.count, 1)
        XCTAssertEqual(server.collections.keys.filter { $0 == "default-cuisine" }.count, 1)

        a.lib.editPlaylist("cuisine", name: "Mes recettes", emoji: "🥘", rules: PlaylistRules(include: ["gratin"]))
        let posters = a.lib.createPlaylist(name: "Posters", emoji: "🖼️")
        a.lib.add(save("https://t/2", "Affiche", category: posters), pro: true)
        a.lib.deletePlaylist("style")
        a.sync(server)
        b.sync(server)
        XCTAssertEqual(b.lib.playlist("cuisine").name, "Mes recettes")
        XCTAssertEqual(b.lib.playlist("cuisine").emoji, "🥘")
        XCTAssertEqual(b.lib.playlist("cuisine").rules.include, ["gratin"])
        XCTAssertEqual(b.lib.playlist(posters).name, "Posters")
        XCTAssertEqual(b.lib.saves.first?.category, posters)
        XCTAssertFalse(b.lib.playlists.contains { $0.id == "style" })
        XCTAssertTrue(a.isQuiet(server))
        XCTAssertTrue(b.isQuiet(server))
    }

    func testAFreshDeviceDoesNotUndoARename() {
        let server = FakeServer()
        var a = Device()
        a.lib.editPlaylist("cuisine", name: "Miam", emoji: "🥘", rules: PlaylistRules())
        a.sync(server)
        var fresh = Device()
        fresh.sync(server)
        XCTAssertEqual(fresh.lib.playlist("cuisine").name, "Miam")
        XCTAssertEqual(server.collections["default-cuisine"]?.name, "Miam")
    }

    func testChangingTheLanguageIsNotAChange() {
        let server = FakeServer()
        let french = L10n.french
        defer { L10n.french = french }
        L10n.french = true
        var a = Device()
        a.sync(server)
        a.sync(server)
        L10n.french = false
        XCTAssertTrue(a.sync(server).outbox.isEmpty)
    }

    func testTheSameLinkSavedOnBothSidesBeforeSigningInIsKeptOnce() {
        let server = FakeServer()
        var a = Device(), b = Device()
        a.lib.add(save("https://t/3", "Ramen"), pro: true)
        var mine = save("https://t/3", "Ramen")
        mine.note = "celui de B"
        b.lib.add(mine, pro: true)
        a.sync(server)
        b.sync(server)
        XCTAssertEqual(b.lib.saves.count, 1)
        a.sync(server)
        XCTAssertEqual(a.lib.saves.count, 1)
        XCTAssertEqual(a.lib.saves[0].note, "celui de B")
        XCTAssertEqual(server.saves.values.filter { $0.deletedAt == nil }.count, 1)
    }

    func testExamplesStayOnThePhone() {
        let server = FakeServer()
        var a = Device()
        a.lib.addExamples(Demo.saves())
        a.sync(server)
        XCTAssertTrue(server.saves.isEmpty)
    }

    func testAndroidPlacesSurviveAnIPhoneEdit() throws {
        let server = FakeServer()
        let json = """
        [{"uid":"5b0c9e0a-1111-4222-8333-944444444444","url":"https://t/4","platform":"TikTok","title":"4 restos","place_name":"Tonnarello",
          "place_address":"Via x","lat":41.9,"lon":12.4,"meta_status":"DONE","favorite":false,"done":false,"thumbnail_url":"https://i/1.jpg",
          "places":[{"uid":"p1","name":"Tonnarello","position":0},{"uid":"p2","name":"Two Sizes","position":1}],
          "collection_uid":"default-tables","note":"","caption":"4 restos","author":"a","created_at":1700000000000,"updated_at":5,"synced_at":2000}]
        """
        let row = try JSONDecoder().decode([RemoteSave].self, from: Data(json.utf8))[0]
        server.saves[row.uid] = row
        server.clock = 3000
        var a = Device()
        a.sync(server)
        XCTAssertEqual(a.lib.saves[0].place?.name, "Tonnarello")
        XCTAssertEqual(a.lib.saves[0].category, "tables")
        XCTAssertEqual(a.lib.saves[0].platform, .tiktok)
        XCTAssertTrue(a.isQuiet(server))
        a.lib.update(a.lib.saves[0].id) { $0.note = "réserver" }
        a.sync(server)
        let after = server.saves[row.uid]!
        XCTAssertEqual(after.note, "réserver")
        XCTAssertEqual(after.places, row.places)
        XCTAssertEqual(after.placeAddress, "Via x")
        XCTAssertEqual(after.createdAt, 1_700_000_000_000)
    }

    func testPlacesMusicAndExtraPlaylistsTravel() {
        let server = FakeServer()
        var a = Device(["cuisine", "tables"]), b = Device()
        var s = save("https://t/9", "Rome")
        s.music = "Espresso — Sabrina Carpenter"
        s.transcript = "0|head to Da Enzo"
        s.spots = [Spot(name: "Da Enzo", lat: 41.0, lon: 12.5), Spot(name: "Bonci")]
        a.lib.add(s, pro: true)
        a.lib.setAlso(s.id, "tables", true)
        a.sync(server)
        b.sync(server)
        XCTAssertEqual(b.lib.saves[0].spots.map(\.name), ["Da Enzo", "Bonci"])
        XCTAssertEqual(b.lib.saves[0].music, s.music)
        XCTAssertEqual(b.lib.saves[0].transcript, s.transcript)
        XCTAssertEqual(b.lib.saves[0].also, ["tables"])
        XCTAssertTrue(a.isQuiet(server))
        XCTAssertTrue(b.isQuiet(server))
        b.lib.setAlso(b.lib.saves[0].id, "tables", false)
        b.lib.update(b.lib.saves[0].id) { $0.spots.removeLast() }
        b.sync(server)
        a.sync(server)
        XCTAssertEqual(a.lib.saves[0].also, [])
        XCTAssertEqual(a.lib.saves[0].spots.map(\.name), ["Da Enzo"])
        XCTAssertTrue(a.isQuiet(server))
    }

    func testALinkSentFromTheComputerAsksForItsPreview() {
        let server = FakeServer()
        server.saves["x"] = RemoteSave(uid: "0f8a7c1e-2222-4333-8444-955555555555", url: "https://site/page", metaStatus: "PENDING",
                                       createdAt: 1_700_000_000_000, updatedAt: 10, syncedAt: 2000)
        server.clock = 3000
        var a = Device()
        let r = a.sync(server)
        XCTAssertEqual(r.toEnrich.count, 1)
        XCTAssertEqual(a.lib.saves[0].category, DefaultCollections.inboxID)
    }

    func testRowsSentToTheServerAllHaveTheSameFields() throws {
        let server = FakeServer()
        var a = Device()
        a.lib.add(save("https://t/5", "A"), pro: true)
        var placed = save("https://t/6", "B")
        placed.place = Place(name: "Rome", lat: 41.9, lon: 12.5)
        a.lib.add(placed, pro: true)
        let box = a.sync(server).outbox
        let objects = try JSONSerialization.jsonObject(with: JSONEncoder().encode(box.saves)) as! [[String: Any]]
        XCTAssertEqual(Set(objects.map { $0.keys.sorted().joined() }).count, 1)
    }

    func testTheStateCanBeKeptOnDisk() throws {
        let server = FakeServer()
        var a = Device()
        a.lib.add(save("https://t/7", "A"), pro: true)
        a.sync(server)
        a.state = try JSONDecoder().decode(SyncState.self, from: JSONEncoder().encode(a.state))
        XCTAssertTrue(a.sync(server).outbox.isEmpty)
    }
}
