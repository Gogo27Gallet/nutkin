import Foundation
import XCTest
@testable import NutkinCore

/// Les cas du tri d'Android (MultilingualPlaylistsTest.kt et PlaylistRulesTest.kt), rejoués sur la version iPhone.
final class SortingParityTests: XCTestCase {
    static let sorter: Playlists = {
        let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("app/src/main/java/app/nutkin/core/Keywords.kt")
        return Playlists(keywords: try! String(contentsOf: url, encoding: .utf8))
    }()

    private var sorter: Playlists { Self.sorter }
    private var seeded: [Playlists.Candidate] { DefaultCollections.seededKeys.map { Playlists.Candidate(id: $0, key: $0, name: $0) } }
    private var all: [Playlists.Candidate] { seeded + Playlists.virtualCandidates(Set(DefaultCollections.seededKeys)) }
    private func key(_ t: String) -> String? { sorter.suggest(t, among: all)?.key }

    func testKeywordsAreReadFromAndroid() {
        let chunks = Playlists.parse("""
        val chunks = linkedMapOf(
            "cuisine" to listOf(
                \"\"\"
        recette
        #tabkh
        \"\"\",
                \"\"\"
        meal prep
        \"\"\",
            ),
        )
        """)
        XCTAssertEqual(chunks.map(\.0), ["cuisine"])
        XCTAssertEqual(chunks[0].1, ["recette", "#tabkh", "meal prep"])
    }

    func testSameAnswersAsAndroid() {
        XCTAssertEqual(TextFold.fold("Crème Brûlée !"), "creme brulee", "Crème Brûlée !")
        XCTAssertEqual(TextFold.fold("Straße Broetchen"), "strasse broetchen", "Straße Broetchen")
        XCTAssertEqual(TextFold.fold("TARİFLER kahvaltı"), "tarifler kahvalti", "TARİFLER kahvaltı")
        XCTAssertEqual(TextFold.fold("Łódź żółw"), "lodz zolw", "Łódź żółw")
        XCTAssertEqual(TextFold.fold("Рецепт Ёлка"), "рецепт елка", "Рецепт Ёлка")
        XCTAssertEqual(TextFold.fold("وَصَفَات"), "وصفات", "وَصَفَات")
        XCTAssertEqual(TextFold.fold("レシピ"), "レシピ", "レシピ")
        XCTAssertEqual(TextFold.fold("ｹﾞｰﾑ"), "ゲーム", "ｹﾞｰﾑ")
        XCTAssertEqual(TextFold.fold("레시피"), "레시피", "레시피")
        XCTAssertEqual(TextFold.fold("रेसिपी"), "रेसिपी", "रेसिपी")
        XCTAssertEqual(TextFold.fold("食谱，ＡＢＣ"), "食谱 abc", "食谱，ＡＢＣ")
        XCTAssertEqual(key("Tortilla de patatas fácil 😍 #recetas #cocina"), "cuisine", "Tortilla de patatas fácil 😍 #recetas #cocina")
        XCTAssertEqual(key("Las mejores calas de Mallorca #viajes #vacaciones"), "escapades", "Las mejores calas de Mallorca #viajes #vacaciones")
        XCTAssertEqual(key("Mi perrito haciendo travesuras #perro #mascotas"), "animaux", "Mi perrito haciendo travesuras #perro #mascotas")
        XCTAssertEqual(key("Bolo de cenoura caseiro, receita da vovó #receitas"), "cuisine", "Bolo de cenoura caseiro, receita da vovó #receitas")
        XCTAssertEqual(key("Treino de pernas na academia #treino #musculação"), "mouvement", "Treino de pernas na academia #treino #musculação")
        XCTAssertEqual(key("Roteiro de 3 dias em Lisboa #viagem #dicasdeviagem"), "escapades", "Roteiro de 3 dias em Lisboa #viagem #dicasdeviagem")
        XCTAssertEqual(key("Carbonara originale con guanciale #ricette #cucinaitaliana"), "cuisine", "Carbonara originale con guanciale #ricette #cucinaitaliana")
        XCTAssertEqual(key("Weekend fuori porta tra i borghi della Toscana #viaggio"), "escapades", "Weekend fuori porta tra i borghi della Toscana #viaggio")
        XCTAssertEqual(key("Schnelles Abendessen #rezept #kochen"), "cuisine", "Schnelles Abendessen #rezept #kochen")
        XCTAssertEqual(key("Broetchen backen wie vom Bäcker"), "cuisine", "Broetchen backen wie vom Bäcker")
        XCTAssertEqual(key("Brötchen backen wie vom Bäcker"), "cuisine", "Brötchen backen wie vom Bäcker")
        XCTAssertEqual(key("Wandern in den Alpen, Hüttenwanderung #urlaub"), "escapades", "Wandern in den Alpen, Hüttenwanderung #urlaub")
        XCTAssertEqual(key("Makkelijk recept voor stamppot #koken"), "cuisine", "Makkelijk recept voor stamppot #koken")
        XCTAssertEqual(key("Mijn hond op het strand #hond #honden"), "animaux", "Mijn hond op het strand #hond #honden")
        XCTAssertEqual(key("KOLAY TARİFLER: mercimek çorbası #yemektarifleri"), "cuisine", "KOLAY TARİFLER: mercimek çorbası #yemektarifleri")
        XCTAssertEqual(key("Kapadokya'da balon turu #seyahat #gezi"), "escapades", "Kapadokya'da balon turu #seyahat #gezi")
        XCTAssertEqual(key("طريقة عمل الكنافة #وصفات"), "cuisine", "طريقة عمل الكنافة #وصفات")
        XCTAssertEqual(key("#الوصفات #حلويات"), "cuisine", "#الوصفات #حلويات")
        XCTAssertEqual(key("رحلتي إلى دبي #سفر #سياحة"), "escapades", "رحلتي إلى دبي #سفر #سياحة")
        XCTAssertEqual(key("akl sahel w bnin #tabkh #wasfat"), "cuisine", "akl sahel w bnin #tabkh #wasfat")
        XCTAssertEqual(key("Простой рецепт борща #рецепты"), "cuisine", "Простой рецепт борща #рецепты")
        XCTAssertEqual(key("Мой котик спит весь день #котики"), "animaux", "Мой котик спит весь день #котики")
        XCTAssertEqual(key("簡単レシピ！鶏むね肉の照り焼き #レシピ #料理"), "cuisine", "簡単レシピ！鶏むね肉の照り焼き #レシピ #料理")
        XCTAssertEqual(key("京都旅行で紅葉狩りしてきた #旅行"), "escapades", "京都旅行で紅葉狩りしてきた #旅行")
        XCTAssertEqual(key("#東京グルメ #カフェ巡り"), "tables", "#東京グルメ #カフェ巡り")
        XCTAssertEqual(key("渋谷のラーメン屋に行ってみた"), "tables", "渋谷のラーメン屋に行ってみた")
        XCTAssertEqual(key("#ryouri #bento"), "cuisine", "#ryouri #bento")
        XCTAssertEqual(key("초간단 김치찌개 레시피 #레시피 #요리"), "cuisine", "초간단 김치찌개 레시피 #레시피 #요리")
        XCTAssertEqual(key("성수동 카페 추천 #카페투어 #맛집"), "tables", "성수동 카페 추천 #카페투어 #맛집")
        XCTAssertEqual(key("우리 강아지 너무 귀여워요 #강아지 #멍스타그램"), "animaux", "우리 강아지 너무 귀여워요 #강아지 #멍스타그램")
        XCTAssertEqual(key("家常菜：番茄炒蛋 #食谱"), "cuisine", "家常菜：番茄炒蛋 #食谱")
        XCTAssertEqual(key("成都旅游攻略，三天两夜 #旅游"), "escapades", "成都旅游攻略，三天两夜 #旅游")
        XCTAssertEqual(key("我家猫咪太可爱了 #猫"), "animaux", "我家猫咪太可爱了 #猫")
        XCTAssertEqual(key("आसान रेसिपी: आलू पराठा #रेसिपी"), "cuisine", "आसान रेसिपी: आलू पराठा #रेसिपी")
        XCTAssertEqual(key("Ghar ka khana: dal tadka recipe"), "cuisine", "Ghar ka khana: dal tadka recipe")
        XCTAssertEqual(key("शादी की तैयारी #shaadi #indianwedding"), "evenements", "शादी की तैयारी #shaadi #indianwedding")
        XCTAssertEqual(key("Resep nasi goreng gampang #resep #masak"), "cuisine", "Resep nasi goreng gampang #resep #masak")
        XCTAssertEqual(key("Liburan ke Labuan Bajo #wisata #jalanjalan"), "escapades", "Liburan ke Labuan Bajo #wisata #jalanjalan")
        XCTAssertEqual(key("Przepis na pierogi ruskie #przepisy"), "cuisine", "Przepis na pierogi ruskie #przepisy")
        XCTAssertEqual(key("Trening nóg na siłowni #siłownia"), "mouvement", "Trening nóg na siłowni #siłownia")
        XCTAssertEqual(key("Enkelt recept på kanelbullar #bakning"), "cuisine", "Enkelt recept på kanelbullar #bakning")
        XCTAssertEqual(key("Min katt sover hela dagen #katt"), "animaux", "Min katt sover hela dagen #katt")
        XCTAssertEqual(key("Gameplay sur PS5, nouvelle saison #gaming #fortnite"), "gaming", "Gameplay sur PS5, nouvelle saison #gaming #fortnite")
        XCTAssertEqual(key("Ce sketch est trop drôle #humour"), "humour", "Ce sketch est trop drôle #humour")
        XCTAssertEqual(key("Routine du soir avec mon bébé de 6 mois #maman"), "famille", "Routine du soir avec mon bébé de 6 mois #maman")
        XCTAssertEqual(key("Vidange et plaquettes de frein, tuto #mecanique"), "auto", "Vidange et plaquettes de frein, tuto #mecanique")
        XCTAssertEqual(key("Le nouvel iPhone 17 Pro en test #tech"), "tech", "Le nouvel iPhone 17 Pro en test #tech")
        XCTAssertEqual(key("Investir en bourse avec un ETF #investissement"), "argent", "Investir en bourse avec un ETF #investissement")
        XCTAssertEqual(key("Comment gérer une crise d'angoisse #santementale"), "sante", "Comment gérer une crise d'angoisse #santementale")
        XCTAssertEqual(key("Mon potager en permaculture #jardinage"), "nature", "Mon potager en permaculture #jardinage")
        XCTAssertEqual(key("Nouveau clip officiel, nouvel album #musique"), "musique", "Nouveau clip officiel, nouvel album #musique")
        XCTAssertEqual(key("Les meilleurs films à voir sur Netflix #film"), "cinema", "Les meilleurs films à voir sur Netflix #film")
        XCTAssertEqual(key("Tuto chorégraphie facile #dance"), "danse", "Tuto chorégraphie facile #dance")
        XCTAssertEqual(key("Dessin à l'aquarelle, speedpaint #art"), "art", "Dessin à l'aquarelle, speedpaint #art")
        XCTAssertEqual(key("Ce qu'il faut savoir sur la réforme des retraites #politique"), "actu", "Ce qu'il faut savoir sur la réforme des retraites #politique")
        XCTAssertEqual(key("Tirage tarot de la pleine lune #astrologie"), "spiritualite", "Tirage tarot de la pleine lune #astrologie")
        XCTAssertEqual(key("Essayage robe de mariée #mariage"), "evenements", "Essayage robe de mariée #mariage")
        XCTAssertEqual(key("Speedrun Zelda, world record attempt #gamer"), "gaming", "Speedrun Zelda, world record attempt #gamer")
        XCTAssertEqual(key("Mon chat fait des bêtises"), "animaux", "Mon chat fait des bêtises")
        XCTAssertEqual(key("Le meilleur film de Nolan, bande annonce"), "cinema", "Le meilleur film de Nolan, bande annonce")
        XCTAssertNotEqual(key("Et voilà le résultat"), "cuisine", "Et voilà le résultat")
        XCTAssertNotEqual(key("Kom vi tar mat nu"), "mouvement", "Kom vi tar mat nu")
        XCTAssertNil(key("Ini apa, saya tidak tahu"), "Ini apa, saya tidak tahu")
        XCTAssertNil(key("Gracias por todo, besos"), "Gracias por todo, besos")
        XCTAssertNil(key("がんばってね"), "がんばってね")
        XCTAssertNil(key("ça marche, car il est tard"), "ça marche, car il est tard")
        XCTAssertNil(key("Le premier jour"), "Le premier jour")
    }

    func testCommonWordsNeverDecide() {
        for t in ["et voilà, c'est fini", "I can do it, so what",
            "Que bonito es esto", "Ma che bello, come sempre", "Das ist so gut, oder?",
            "Dit is een test van mij", "Bu ne ya, çok iyi", "Ini apa sih, aku tidak tahu",
            "Jag har mer tid nu", "To jest nie tak", "Это просто день", "هذا في البيت",
            "ये क्या है यार", "これはテストです", "이것은 테스트입니다", "我们今天真的很开心",
            "#fyp #foryou #viral #pourtoi #parati", "Nouvelle vidéo demain !"] { XCTAssertNil(key(t), t) }
    }

    func testOnDemandAndOwnPlaylists() {
        XCTAssertNil(sorter.suggest("regarde ce chien", among: all))
        let m = sorter.suggest("regarde ce chien #dog", among: all)
        XCTAssertEqual(m?.key, "animaux")
        XCTAssertEqual(m?.virtual, true)
        let gaming = seeded + [Playlists.Candidate(id: "g", key: "gaming", name: "Gaming")]
        XCTAssertEqual(sorter.suggest("#gaming #ps5", among: gaming)?.id, "g")
        XCTAssertEqual(sorter.suggest("#recette #gaming", among: all)?.id, "cuisine")
        XCTAssertEqual(sorter.suggest("Le meilleur film de Nolan, bande annonce", among: seeded)?.id, "culture")
        let own = all + [Playlists.Candidate(id: "b", key: "", name: "Bali 2026"), Playlists.Candidate(id: "t", key: "", name: "東京")]
        XCTAssertEqual(sorter.suggest("Nos spots #bali", among: own)?.id, "b")
        XCTAssertEqual(sorter.suggest("東京の夜景", among: own)?.id, "t")
    }

    func testRules() {
        let posters = PlaylistRules(description: "Affiches à accrocher", include: ["des idées de posters", "concerne la décoration murale"],
                                    exclude: ["peintures originales", "cadres vides"])
        XCTAssertEqual(posters.includeHit("Mes 5 posters minimalistes préférés #poster #deco"), "des idées de posters")
        XCTAssertEqual(posters.includeHit("Idée de décoration murale pour un salon"), "concerne la décoration murale")
        XCTAssertNil(posters.includeHit("Recette de pâtes au citron"))
        XCTAssertTrue(posters.excludes("Ma collection de peintures originales à l'huile"))
        XCTAssertTrue(posters.excludes("Des cadres vides dorés en galerie"))
        XCTAssertFalse(posters.excludes("Poster vintage à encadrer"))
    }
}
