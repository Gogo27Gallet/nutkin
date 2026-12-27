import XCTest
@testable import NutkinCore

final class RewardTests: XCTestCase {
    var cal: Calendar { var c = Calendar(identifier: .gregorian); c.timeZone = TimeZone(identifier: "Europe/Paris")!; return c }
    func date(_ d: Int, _ h: Int = 12) -> Date { cal.date(from: DateComponents(year: 2026, month: 3, day: d, hour: h))! }
    static let atlas = Atlas(tsv: try! String(contentsOfFile: URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().appendingPathComponent("../../../../app/src/main/assets/countries.tsv").standardized.path, encoding: .utf8))

    func testWeek() {
        // 2 mars 2026 : un lundi
        XCTAssertEqual(Game.weekday(date(2), calendar: cal), 0)
        XCTAssertEqual(Game.weekday(date(8), calendar: cal), 6)
        XCTAssertEqual(Game.week(date(2, 0), calendar: cal), Game.week(date(8, 23), calendar: cal))
        XCTAssertNotEqual(Game.week(date(8), calendar: cal), Game.week(date(9), calendar: cal))
    }

    func testChallengeOncePerWeekend() {
        var g = Game()
        XCTAssertFalse(g.completeChallenge(date(4), calendar: cal))   // mercredi
        XCTAssertTrue(g.completeChallenge(date(6), calendar: cal))    // vendredi
        XCTAssertFalse(g.completeChallenge(date(7), calendar: cal))
        XCTAssertEqual(g.acorns, 20)
        XCTAssertTrue(g.completeChallenge(date(13), calendar: cal))
    }

    func testChestOncePerDay() {
        var g = Game()
        XCTAssertTrue(g.openChest(date(3), calendar: cal))
        XCTAssertFalse(g.openChest(date(3, 23), calendar: cal))
        XCTAssertTrue(g.openChest(date(4, 0), calendar: cal))
        XCTAssertEqual(g.acorns, 4)
    }

    func testRecapSundayAndMonday() {
        var g = Game()
        XCTAssertFalse(g.recapReady(date(7), calendar: cal))
        XCTAssertTrue(g.recapReady(date(8), calendar: cal))
        XCTAssertEqual(Game.recapKey(date(9), calendar: cal), Game.recapKey(date(8), calendar: cal))
        g.seeRecap(date(8), calendar: cal)
        XCTAssertFalse(g.recapReady(date(9), calendar: cal))
    }

    func testStreakReminder() {
        var g = Game()
        g.earn(.saved, now: date(2), calendar: cal)
        XCTAssertNil(g.streakReminder(date(2), calendar: cal))       // un seul jour : rien
        g.earn(.saved, now: date(3), calendar: cal)
        XCTAssertEqual(g.streakReminder(date(3), calendar: cal), date(4, 19))
        XCTAssertEqual(g.streakReminder(date(4, 9), calendar: cal), date(4, 19))
        XCTAssertNil(g.streakReminder(date(4, 20), calendar: cal))
    }

    func testLevelUpOnce() {
        var g = Game()
        XCTAssertNil(g.pendingLevel)
        g.acorns = 30
        XCTAssertEqual(g.pendingLevel, 1)
        g.acknowledgeLevel()
        XCTAssertNil(g.pendingLevel)
    }

    func testOldGameStillDecodes() throws {
        let g = try JSONDecoder().decode(Game.self, from: Data(#"{"acorns":7,"streak":1,"bestStreak":2,"freezes":1}"#.utf8))
        XCTAssertEqual(g.acorns, 7)
        XCTAssertNil(g.chestDay)
    }

    func testCountries() {
        let a = Self.atlas
        XCTAssertEqual(a.country(lat: 48.8566, lon: 2.3522), "FR")
        XCTAssertEqual(a.country(lat: 35.68, lon: 139.69), "JP")
        XCTAssertEqual(a.country(lat: 38.7223, lon: -9.1393), "PT")   // Lisbonne, au bord de l'eau
        XCTAssertEqual(a.country(lat: 1.29, lon: 103.85), "SG")
        XCTAssertEqual(a.country(lat: 25.2, lon: 55.27), "AE")
        XCTAssertEqual(a.country(lat: 40.71, lon: -74.0), "US")
        XCTAssertEqual(a.country(lat: -8.65, lon: 115.21), "ID")      // Bali
        XCTAssertNil(a.country(lat: 30, lon: -40))                    // plein océan
        XCTAssertEqual(a.unlocked([(48.85, 2.35), (43.6, 1.44), (41.9, 12.49)]), ["FR", "IT"])
        XCTAssertEqual(Atlas.flag("FR"), "🇫🇷")
        XCTAssertFalse(a.rings("FR").isEmpty)
    }
}
