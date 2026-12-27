import XCTest
@testable import NutkinCore

/// Les mêmes cas que VideoAnalysisTest.kt (Android).
final class VideoTests: XCTestCase {
    private static let gazetteer: Gazetteer = {
        let repo = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("../../../..").standardized
        return Gazetteer(tsv: (try? String(contentsOf: repo.appendingPathComponent("app/src/main/assets/places.tsv"), encoding: .utf8)) ?? "")
    }()

    private func names(_ text: String, _ transcript: String = "") -> [String] {
        PlaceFinder.selected(PlaceFinder.all(text, gazetteer: Self.gazetteer, transcript: transcript)).map(\.name)
    }

    private func said(_ lines: (Int, String)...) -> String { Transcript.encode(lines.map { TimedLine($0.0, $0.1) }) }

    func testPlacesOnlySpoken() {
        let t = said((0, "My favourite restaurants in Rome"), (6, "first up is Da Marco al 12"), (14, "for carbonara go to Osteria della Luna"),
                     (22, "my favourite place for pizza is Forno Bianco"), (38, "head to Colle Verde for dinner"),
                     (52, "last but not least we have Piccolo Sole"), (61, "Gelato Nonna is located near the river"))
        XCTAssertEqual(names("Best restaurants in Rome #rome", t),
                       ["Da Marco al 12", "Osteria della Luna", "Forno Bianco", "Colle Verde", "Piccolo Sole", "Gelato Nonna"])
        XCTAssertEqual(Transcript.timeOf("Osteria della Luna", in: Transcript.parse(t)), 14)
        XCTAssertEqual(Transcript.clock(Transcript.timeOf("Piccolo Sole", in: Transcript.parse(t)) ?? -1), "0:52")
    }

    func testCaptionSpellingWins() {
        let t = said((3, "Restaurants in Rome. head to Casamonco for pizza"))
        XCTAssertEqual(names("Best restaurants in Rome (my list) Da Enzo (book) Roma Bella (cheap) Casa Manco (at the market)", t),
                       ["Da Enzo", "Roma Bella", "Casa Manco"])
    }

    func testNumberedListWithStreets() {
        let found = PlaceFinder.all("7 ristoranti a Roma! 📍Ecco tutti gli indirizzi: 1️⃣ Movie Restaurant Via Jaspers 54 (Ponte Mammolo) 2️⃣ La leggenda di Avalon Via Terni 21 (San Giovanni) 📍Seguimi per altre curiosità!",
                                    gazetteer: Self.gazetteer).filter { !$0.isArea }
        XCTAssertEqual(found.map(\.name), ["Movie Restaurant", "La leggenda di Avalon"])
        XCTAssertEqual(found.last?.address, "Via Terni 21, San Giovanni")
    }

    func testMarkerNote() {
        XCTAssertEqual(names("Rome food spots 📍Trapizzino (multiple locations) 📍Bonci (near the Vatican)"), ["Trapizzino", "Bonci"])
    }

    func testSubtitles() {
        let vtt = "WEBVTT\n\n\n00:00:00.020 --> 00:00:03.140\nSecond on the list is\n\n00:00:03.200 --> 00:00:05.000\nNannarella in Trastevere.\n\n00:01:05.000 --> 00:01:08.000\nSave this video.\n"
        XCTAssertEqual(Transcript.fromSubtitles(vtt), [TimedLine(0, "Second on the list is Nannarella in Trastevere."), TimedLine(65, "Save this video.")])
        let json = #"{"utterances":[{"text":"add two eggs","start_time":4100},{"text":"and mix","start_time":6000}]}"#
        XCTAssertEqual(Transcript.fromSubtitles(json), [TimedLine(4, "add two eggs"), TimedLine(6, "and mix")])
    }

    func testRecipeFromCaption() throws {
        let r = try XCTUnwrap(RecipeParser.parse(title: "Gâteau au yaourt", caption: "Recette facile 🍰\nIngrédients :\n- 1 pot de yaourt\n- 3 œufs\n- 200 g de farine\nPréparation :\n1. Mélange le yaourt et les œufs\n2. Ajoute la farine\n3. Enfourne 30 min\n#recette", transcript: ""))
        XCTAssertEqual(r.ingredients, ["1 pot de yaourt", "3 œufs", "200 g de farine"])
        XCTAssertEqual(r.steps.map(\.text), ["Mélange le yaourt et les œufs", "Ajoute la farine", "Enfourne 30 min"])
    }

    func testRecipeSpoken() throws {
        let t = said((2, "today we make my favourite pasta recipe."), (5, "add 200 grams of spaghetti to boiling water."),
                     (12, "whisk two eggs with 50 grams of parmesan."), (20, "pour it over the pasta and serve."))
        let r = try XCTUnwrap(RecipeParser.parse(title: "Carbonara", caption: "so good #pasta", transcript: t))
        XCTAssertTrue(r.ingredients.contains { $0.hasPrefix("200 grams of spaghetti") }, "\(r.ingredients)")
        XCTAssertTrue(r.ingredients.contains("two eggs"), "\(r.ingredients)")
        XCTAssertEqual(r.steps.map(\.seconds), [5, 12, 20])
        XCTAssertNil(RecipeParser.parse(title: "Best restaurants in Rome", caption: "Add this to your list! Serve yourself. 1. Da Enzo 2. Bonci", transcript: said((3, "you have to try this place."))))
    }

    func testFuzzySearch() {
        let items = ["Trattoria Da Enzo à Rome", "Recette de gâteau au chocolat", "Plage cachée au Portugal", "Casa Manco pizza"]
        func find(_ q: String) -> [String] { FuzzySearch.rank(q, items) { [FuzzySearch.Field($0, 1)] } }
        XCTAssertEqual(find("resto rome").first, items[0])
        XCTAssertEqual(find("chocolat gateau").first, items[1])
        XCTAssertEqual(find("gataeu choco").first, items[1])
        XCTAssertEqual(find("beach portugal").first, items[2])
        XCTAssertEqual(find("casamanco").first, items[3])
        XCTAssertEqual(find("piza").first, items[3])
        XCTAssertTrue(find("zzzzqqq").isEmpty)
        XCTAssertFalse(find("pizza inconnue").isEmpty)
    }
}

final class AnalysisTests: XCTestCase {
    func testFoundPlacesAreKeptOnceAndTheFirstVenueBecomesTheMainOne() {
        var lib = Library()
        lib.ensurePlaylists(chosen: [])
        var save = Save(url: "https://www.tiktok.com/@a/video/1", platform: .tiktok)
        save.place = Place(name: "Rome", lat: 41.9, lon: 12.5)
        _ = lib.add(save, pro: true)
        let found = PlaceFinder.all("Rome food spots 📍Trapizzino (multiple locations) 📍Bonci (near the Vatican)", gazetteer: nil)
        XCTAssertEqual(lib.addFound(save.id, found), 2)
        XCTAssertEqual(lib.addFound(save.id, found), 0)
        let first = lib.saves[0].spots[0]
        lib.locate(save.id, spot: first.id, lat: 41.91, lon: 12.45, address: "Via x 1")
        XCTAssertEqual(lib.saves[0].place?.name, "Trapizzino")
        lib.locate(save.id, spot: lib.saves[0].spots[1].id, lat: 41.90, lon: 12.44, address: "")
        XCTAssertEqual(lib.saves[0].place?.name, "Trapizzino")
        XCTAssertEqual(MapCluster.groups(lib.saves, distance: 500).count, 2)
        XCTAssertEqual(MapCluster.groups(lib.saves, distance: 30_000_000).first?.saves.count, 1)
    }

    func testSearchAlsoPlaylistsAndMatches() {
        var lib = Library()
        lib.ensurePlaylists(chosen: ["cuisine"])
        var save = Save(url: "https://a.example/1", platform: .web, title: "Gâteau au chocolat")
        save.music = "Espresso — Sabrina Carpenter"
        _ = lib.add(save, pro: true)
        let other = lib.createPlaylist(name: "Voyage à Rome", emoji: "✈️")
        lib.setAlso(save.id, other, true)
        XCTAssertEqual(lib.saves(in: other).count, 1)
        XCTAssertEqual(Search.saves("rome gateau", in: lib, from: lib.active).count, 1)
        XCTAssertEqual(Search.saves("sabrina", in: lib, from: lib.active).count, 1)
        XCTAssertTrue(Search.saves("surf", in: lib, from: lib.active).isEmpty)
        XCTAssertTrue(PlaceMatch.matches("Da Enzo", "Trattoria Da Enzo al 29"))
        XCTAssertTrue(PlaceMatch.matches("Casa Manco", "Casamanco"))
        XCTAssertFalse(PlaceMatch.matches("Forno Bianco", "Farmacia Centrale"))
    }
}
