package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tri automatique en plusieurs langues, catégories à la demande et garde-fous contre les faux positifs. */
class MultilingualPlaylistsTest {

    /** Les 9 playlists de départ (ids 1..9) + les catégories à la demande en candidats virtuels. */
    private val seeded = DefaultCollections.seededKeys.mapIndexed { i, k -> Playlists.Candidate(i + 1L, k, k) }
    private val all = seeded + Playlists.virtualCandidates(DefaultCollections.seededKeys)

    private fun key(text: String, candidates: List<Playlists.Candidate> = all) = Playlists.suggest(text, candidates)?.key

    // ---------- normalisation ----------

    @Test fun fold_keeps_non_latin_scripts_and_strips_latin_accents() {
        assertEquals("creme brulee", TextFold.fold("Crème Brûlée !"))
        assertEquals("strasse broetchen", TextFold.fold("Straße Broetchen"))
        assertEquals("tarifler kahvalti", TextFold.fold("TARİFLER kahvaltı"))
        assertEquals("lodz zolw", TextFold.fold("Łódź żółw"))
        assertEquals("рецепт елка", TextFold.fold("Рецепт Ёлка"))
        assertEquals("وصفات", TextFold.fold("وَصَفَات"))
        assertEquals("レシピ", TextFold.fold("レシピ"))
        assertEquals("ゲーム", TextFold.fold("ｹﾞｰﾑ")) // demi-chasse → pleine chasse
        assertEquals("레시피", TextFold.fold("레시피"))
        assertEquals("रेसिपी", TextFold.fold("रेसिपी")) // les matras restent
        assertEquals("食谱 abc", TextFold.fold("食谱，ＡＢＣ"))
    }

    // ---------- par langue ----------

    @Test fun spanish() {
        assertEquals("cuisine", key("Tortilla de patatas fácil 😍 #recetas #cocina"))
        assertEquals("escapades", key("Las mejores calas de Mallorca #viajes #vacaciones"))
        assertEquals("animaux", key("Mi perrito haciendo travesuras #perro #mascotas"))
    }

    @Test fun portuguese() {
        assertEquals("cuisine", key("Bolo de cenoura caseiro, receita da vovó #receitas"))
        assertEquals("mouvement", key("Treino de pernas na academia #treino #musculação"))
        assertEquals("escapades", key("Roteiro de 3 dias em Lisboa #viagem #dicasdeviagem"))
    }

    @Test fun italian() {
        assertEquals("cuisine", key("Carbonara originale con guanciale #ricette #cucinaitaliana"))
        assertEquals("escapades", key("Weekend fuori porta tra i borghi della Toscana #viaggio"))
    }

    @Test fun german_with_umlauts_both_ways() {
        assertEquals("cuisine", key("Schnelles Abendessen #rezept #kochen"))
        assertEquals("cuisine", key("Broetchen backen wie vom Bäcker"))
        assertEquals("cuisine", key("Brötchen backen wie vom Bäcker"))
        assertEquals("escapades", key("Wandern in den Alpen, Hüttenwanderung #urlaub"))
    }

    @Test fun dutch() {
        assertEquals("cuisine", key("Makkelijk recept voor stamppot #koken"))
        assertEquals("animaux", key("Mijn hond op het strand #hond #honden"))
    }

    @Test fun turkish_with_dotted_capitals() {
        assertEquals("cuisine", key("KOLAY TARİFLER: mercimek çorbası #yemektarifleri"))
        assertEquals("escapades", key("Kapadokya'da balon turu #seyahat #gezi"))
    }

    @Test fun arabic_and_arabizi() {
        assertEquals("cuisine", key("طريقة عمل الكنافة #وصفات"))
        assertEquals("cuisine", key("#الوصفات #حلويات")) // « ال » retiré
        assertEquals("escapades", key("رحلتي إلى دبي #سفر #سياحة"))
        assertEquals("cuisine", key("akl sahel w bnin #tabkh #wasfat"))
    }

    @Test fun russian() {
        assertEquals("cuisine", key("Простой рецепт борща #рецепты"))
        assertEquals("animaux", key("Мой котик спит весь день #котики"))
    }

    @Test fun japanese_substrings_and_hashtags() {
        assertEquals("cuisine", key("簡単レシピ！鶏むね肉の照り焼き #レシピ #料理"))
        assertEquals("escapades", key("京都旅行で紅葉狩りしてきた #旅行"))
        assertEquals("tables", key("#東京グルメ #カフェ巡り"))
        assertEquals("tables", key("渋谷のラーメン屋に行ってみた")) // « ラーメン屋 » l'emporte sur « ラーメン »
        assertEquals("cuisine", key("#ryouri #bento"))
    }

    @Test fun korean() {
        assertEquals("cuisine", key("초간단 김치찌개 레시피 #레시피 #요리"))
        assertEquals("tables", key("성수동 카페 추천 #카페투어 #맛집"))
        assertEquals("animaux", key("우리 강아지 너무 귀여워요 #강아지 #멍스타그램"))
    }

    @Test fun chinese() {
        assertEquals("cuisine", key("家常菜：番茄炒蛋 #食谱"))
        assertEquals("escapades", key("成都旅游攻略，三天两夜 #旅游"))
        assertEquals("animaux", key("我家猫咪太可爱了 #猫"))
    }

    @Test fun hindi_and_hinglish() {
        assertEquals("cuisine", key("आसान रेसिपी: आलू पराठा #रेसिपी"))
        assertEquals("cuisine", key("Ghar ka khana: dal tadka recipe"))
        assertEquals("evenements", key("शादी की तैयारी #shaadi #indianwedding"))
    }

    @Test fun indonesian() {
        assertEquals("cuisine", key("Resep nasi goreng gampang #resep #masak"))
        assertEquals("escapades", key("Liburan ke Labuan Bajo #wisata #jalanjalan"))
    }

    @Test fun polish() {
        assertEquals("cuisine", key("Przepis na pierogi ruskie #przepisy"))
        assertEquals("mouvement", key("Trening nóg na siłowni #siłownia"))
    }

    @Test fun swedish() {
        assertEquals("cuisine", key("Enkelt recept på kanelbullar #bakning"))
        assertEquals("animaux", key("Min katt sover hela dagen #katt"))
    }

    // ---------- nouvelles catégories ----------

    @Test fun new_categories_in_french_and_english() {
        assertEquals("gaming", key("Gameplay sur PS5, nouvelle saison #gaming #fortnite"))
        assertEquals("humour", key("Ce sketch est trop drôle #humour"))
        assertEquals("famille", key("Routine du soir avec mon bébé de 6 mois #maman"))
        assertEquals("auto", key("Vidange et plaquettes de frein, tuto #mecanique"))
        assertEquals("tech", key("Le nouvel iPhone 17 Pro en test #tech"))
        assertEquals("argent", key("Investir en bourse avec un ETF #investissement"))
        assertEquals("sante", key("Comment gérer une crise d'angoisse #santementale"))
        assertEquals("nature", key("Mon potager en permaculture #jardinage"))
        assertEquals("musique", key("Nouveau clip officiel, nouvel album #musique"))
        assertEquals("cinema", key("Les meilleurs films à voir sur Netflix #film"))
        assertEquals("danse", key("Tuto chorégraphie facile #dance"))
        assertEquals("art", key("Dessin à l'aquarelle, speedpaint #art"))
        assertEquals("actu", key("Ce qu'il faut savoir sur la réforme des retraites #politique"))
        assertEquals("spiritualite", key("Tirage tarot de la pleine lune #astrologie"))
        assertEquals("evenements", key("Essayage robe de mariée #mariage"))
        assertEquals("gaming", key("Speedrun Zelda, world record attempt #gamer"))
    }

    @Test fun every_category_has_vocabulary_in_many_languages() {
        for (k in Playlists.order) {
            val n = Playlists.keywords[k].orEmpty().size
            assertTrue("$k : $n mots", n >= 600)
        }
        assertTrue(Playlists.keywords.values.sumOf { it.size } > 30_000)
        assertEquals(DefaultCollections.seededKeys.size + DefaultCollections.onDemand.size, Playlists.order.size)
        assertEquals(Playlists.order.size, Playlists.order.toSet().size)
    }

    // ---------- à la demande ----------

    @Test fun virtual_category_needs_real_evidence() {
        // un mot isolé ne crée pas de playlist
        assertNull(Playlists.suggest("regarde ce chien", all))
        // une expression (« mon chien ») ou un hashtag, oui
        assertEquals("animaux", key("Mon chat fait des bêtises"))
        val m = Playlists.suggest("regarde ce chien #dog", all)!!
        assertTrue(m.virtual)
        assertEquals("animaux", m.key)
        assertTrue(m.id < 0)
    }

    @Test fun existing_playlist_wins_ties_over_creating_one() {
        val withGaming = seeded + Playlists.Candidate(42, "gaming", "Gaming")
        assertEquals(42L, Playlists.suggest("#gaming #ps5", withGaming)?.id)
        assertEquals(1L, Playlists.suggest("#recette #gaming", all)?.id) // égalité : pas de nouvelle playlist
    }

    @Test fun orphan_sub_category_falls_back_to_its_parent() {
        // sans la playlist « Films et séries », un film va dans « À voir et à écouter » (culture)
        val culture = seeded.first { it.key == "culture" }
        assertEquals(culture.id, Playlists.suggest("Le meilleur film de Nolan, bande annonce", seeded)?.id)
        // avec les candidats virtuels, c'est « Films et séries » qui gagne
        assertEquals("cinema", key("Le meilleur film de Nolan, bande annonce"))
    }

    @Test fun user_playlists_still_match_their_own_name_in_any_script() {
        val c = all + Playlists.Candidate(100, "", "Bali 2026") + Playlists.Candidate(101, "", "東京")
        assertEquals(100L, Playlists.suggest("Nos spots #bali", c)?.id)
        assertEquals(101L, Playlists.suggest("東京の夜景", c)?.id)
    }

    // ---------- faux positifs ----------

    @Test fun common_words_never_decide() {
        val generic = listOf(
            "et voilà, c'est fini", "I can do it, so what",
            "Que bonito es esto", "Ma che bello, come sempre", "Das ist so gut, oder?",
            "Dit is een test van mij", "Bu ne ya, çok iyi", "Ini apa sih, aku tidak tahu",
            "Jag har mer tid nu", "To jest nie tak", "Это просто день", "هذا في البيت",
            "ये क्या है यार", "これはテストです", "이것은 테스트입니다", "我们今天真的很开心",
            "#fyp #foryou #viral #pourtoi #parati", "Nouvelle vidéo demain !",
        )
        for (t in generic) assertNull(t, key(t))
    }

    @Test fun ambiguous_words_do_not_cross_languages() {
        assertNotEquals("cuisine", key("Et voilà le résultat")) // « et » = viande en turc
        assertNotEquals("mouvement", key("Kom vi tar mat nu")) // « mat » = nourriture en suédois, tapis en anglais
        assertNull(key("Ini apa, saya tidak tahu")) // « tahu » = tofu, mais surtout « savoir »
        assertNull(key("Gracias por todo, besos")) // espagnol courant
        assertNull(key("がんばってね")) // « がん » (cancer) dans « がんばる »
        assertNull(key("ça marche, car il est tard")) // « car » = parce que
        assertNull(key("Le premier jour")) // « premier » = Premier ministre en polonais
    }
}
