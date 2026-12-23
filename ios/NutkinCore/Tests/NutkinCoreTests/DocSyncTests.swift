import Foundation
import XCTest
@testable import NutkinCore

/// Le Drive : des fichiers nommés, lus et écrits en entier.
private final class Drive {
    var files: [String: Data] = [:]
}

private struct Phone {
    var lib = Library()
    var state = SyncState(userID: "drive")
    var now = Date(timeIntervalSince1970: 1_800_000_000)
    let name: String
    /// true : un seul fichier partagé (autre Drive) ; false : un fichier par appareil (Google Drive).
    var shared = false

    init(_ name: String, shared: Bool = false) {
        self.name = name
        self.shared = shared
        lib.ensurePlaylists(chosen: [])
    }

    /// Rend true si le fichier a été réécrit.
    @discardableResult
    mutating func sync(_ drive: Drive) throws -> Bool {
        now += 60
        let mine = shared ? "Nutkin.json" : name
        let docs = try drive.files.values.map { try SyncDocument.read($0) }
        let r = DocSync.run(lib, state, docs, now: now)
        lib = r.library
        state = r.state
        let before = try drive.files[mine].map { try SyncDocument.read($0) } ?? SyncDocument()
        guard r.document != before else { return false }
        drive.files[mine] = try r.document.data()
        return true
    }
}

final class DocSyncTests: XCTestCase {
    private func save(_ url: String, _ title: String) -> Save {
        Save(url: url, platform: .tiktok, title: title, caption: title, category: "cuisine", createdAt: Date(timeIntervalSince1970: 1_700_000_000.123))
    }

    private func travel(shared: Bool) throws {
        let drive = Drive()
        var a = Phone("a", shared: shared), b = Phone("b", shared: shared)
        a.lib.add(save("https://t/1", "Pâtes"), pro: true)
        try a.sync(drive)
        try b.sync(drive)
        XCTAssertEqual(b.lib.saves.map(\.title), ["Pâtes"])
        try a.sync(drive)
        XCTAssertFalse(try a.sync(drive), "plus rien à écrire")
        try b.sync(drive)
        XCTAssertFalse(try b.sync(drive), "plus rien à écrire")

        b.lib.update(b.lib.saves[0].id) { $0.note = "ce soir" }
        try b.sync(drive)
        try a.sync(drive)
        XCTAssertEqual(a.lib.saves[0].note, "ce soir")

        a.lib.delete(a.lib.saves[0].id)
        try a.sync(drive)
        try b.sync(drive)
        XCTAssertTrue(b.lib.saves.isEmpty)
        try a.sync(drive)
        XCTAssertTrue(a.lib.saves.isEmpty, "une suppression ne revient pas")
    }

    func testOneFilePerDevice() throws { try travel(shared: false) }
    func testOneSharedFile() throws { try travel(shared: true) }

    func testNewPhoneGetsEverythingBack() throws {
        let drive = Drive()
        var a = Phone("a")
        a.lib.add(save("https://t/1", "Pâtes"), pro: true)
        a.lib.add(save("https://t/2", "Riz"), pro: true)
        try a.sync(drive)
        var new = Phone("c")
        try new.sync(drive)
        XCTAssertEqual(Set(new.lib.saves.map(\.title)), ["Pâtes", "Riz"])
    }

    func testErasedBackupIsRebuilt() throws {
        let drive = Drive()
        var a = Phone("a")
        a.lib.add(save("https://t/1", "Pâtes"), pro: true)
        try a.sync(drive)
        drive.files = [:]
        try a.sync(drive)
        var b = Phone("b")
        try b.sync(drive)
        XCTAssertEqual(b.lib.saves.map(\.title), ["Pâtes"])
    }

    func testForeignFileIsNeverOverwritten() {
        XCTAssertThrowsError(try SyncDocument.read(Data("{\"recettes\": []}".utf8)))
        XCTAssertThrowsError(try SyncDocument.read(Data("bonjour".utf8)))
        XCTAssertEqual(try SyncDocument.read(Data()), SyncDocument())
    }

    /// Ce qu'écrivent Android et l'extension : des champs absents ou nuls.
    func testReadsSparseRows() throws {
        let json = """
        {"app":"nutkin","version":1,"collections":[{"uid":"default-inbox","name":"En vrac","updated_at":1}],
         "saves":[{"uid":"0a0b0c0d-0000-4000-8000-000000000001","url":"https://youtu.be/x","thumbnail_url":null,"updated_at":5}]}
        """
        let doc = try SyncDocument.read(Data(json.utf8))
        var b = Phone("b")
        let r = DocSync.run(b.lib, b.state, [doc])
        b.lib = r.library
        XCTAssertEqual(b.lib.saves.map(\.url), ["https://youtu.be/x"])
        XCTAssertEqual(r.toEnrich.count, 1)
    }

    func testGoogleSignInAddresses() {
        let auth = GoogleAuth(clientID: "123-abc.apps.googleusercontent.com")
        XCTAssertEqual(auth.redirect, "com.googleusercontent.apps.123-abc:/oauth2redirect")
        XCTAssertTrue(auth.authorizeURL(challenge: "c")!.absoluteString.contains("drive.appdata"))
        XCTAssertEqual(String(decoding: GoogleAuth.form(["a": "x/y+z", "b": "é"]), as: UTF8.self), "a=x%2Fy%2Bz&b=%C3%A9")
    }
}
