package app.nutkin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.flow.first
import app.nutkin.core.Place
import app.nutkin.core.Platform
import app.nutkin.data.Draft
import app.nutkin.data.MetaStatus
import app.nutkin.ui.appViewModel
import app.nutkin.ui.components.*
import app.nutkin.ui.screens.*
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.longClick
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NutkinTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Rendu de vérification du design. Opt-in : SHOTS=true ./gradlew :app:testDebugUnitTest --tests '*ScreenshotTest*' */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w393dp-h852dp-xxhdpi", application = NutkinApp::class)
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private val container get() = (RuntimeEnvironment.getApplication() as NutkinApp).container

    @After fun frenchAgain() = app.nutkin.core.Lang.apply("fr")

    /** Même rendu, interface en anglais (téléphone en anglais) : « en_nom ». */
    private fun english(block: () -> Unit) { app.nutkin.core.Lang.apply("en"); block() }

    private fun persona() {
        container.prefs.firstName = "Léa"
        container.prefs.goals = setOf("cuisine", "escapades", "tables")
        container.prefs.sources = setOf("TikTok", "Instagram", "Notes")
        container.prefs.pain = "Me souvenir où c'était"
        runBlocking { container.repository.count() } // réchauffe la base avant le rendu
    }

    private fun seed() = runBlocking {
        persona()
        val repo = container.repository
        repo.seedCollections(container.prefs.goals)
        val cols = repo.collectionList()
        fun c(i: Int) = cols[i].id
        listOf(
            Triple("Pâtes crémeuses au citron en 15 minutes", c(0), Platform.TikTok),
            Triple("Lisbonne en 3 jours : mon itinéraire", c(1), Platform.Instagram),
            Triple("Le meilleur bistrot de quartier à Paris 19", c(2), Platform.TikTok),
            Triple("Tacos au poulet croustillants", c(0), Platform.YouTube),
            Triple("Les plus beaux miradouros de Lisbonne", c(1), Platform.TikTok),
            Triple("Brunch à Bordeaux : mes adresses", c(2), Platform.Instagram),
        ).forEachIndexed { i, (t, col, p) ->
            repo.save(
                Draft(
                    url = "https://example.com/$i", platform = p, title = t, collectionId = col, metaStatus = MetaStatus.DONE, author = "@createur$i",
                    place = when (i) {
                        1 -> Place("Lisbonne", "Portugal", 38.7223, -9.1393)
                        2 -> Place("Bonneville", "Paris 19e", 48.8826, 2.3817)
                        4 -> Place("Miradouro de Santa Luzia", "Lisbonne", 38.7129, -9.1303)
                        5 -> Place("Café Lomi", "Bordeaux", 44.8378, -0.5792)
                        else -> null
                    },
                ),
            )
        }
    }

    /** [looperMs] : avance aussi l'horloge du looper (délais de coroutines, debounce de la recherche). */
    private fun shot(name: String, light: Boolean = false, looperMs: Long = 0, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = light
        rule.mainClock.autoAdvance = false
        rule.setContent { NutkinTheme { Box(Modifier.fillMaxSize().background(NK.canvas)) { content() } } }
        repeat(12) { Thread.sleep(250); idle(looperMs); rule.mainClock.advanceTimeBy(1_000) }
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    /** Même écran en clair puis en sombre : « nom_clair », « nom_sombre ». */
    private fun themed(name: String, light: Boolean, looperMs: Long = 0, content: @Composable () -> Unit) =
        shot(name + if (light) "_clair" else "_sombre", light, looperMs, content)

    /** Capture de tout l'écran, feuilles (fenêtres de dialogue) comprises. */
    private fun screen(name: String, light: Boolean = false, looperMs: Long = 0, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = light
        rule.mainClock.autoAdvance = false
        rule.setContent { NutkinTheme { Box(Modifier.fillMaxSize().background(NK.canvas)) { content() } } }
        repeat(10) { Thread.sleep(250); idle(looperMs); rule.mainClock.advanceTimeBy(1_000) }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/shots/$name.png")
    }

    /** Image de test écrite sur le disque (vignette locale : Coil la lit sans réseau). */
    private fun image(name: String, w: Int, h: Int, color: Int): String {
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val paint = android.graphics.Paint().apply {
            shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), color, 0xFF0B0B0D.toInt(), android.graphics.Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        c.drawCircle(w * 0.5f, h * 0.5f, minOf(w, h) * 0.28f, android.graphics.Paint().apply { this.color = 0xFFFFFFFF.toInt(); isAntiAlias = true })
        val f = java.io.File(RuntimeEnvironment.getApplication().filesDir, "$name.png")
        f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        return f.absolutePath
    }

    /** Sites web (avec image, icône seule, rien) et publications Reddit, X, Spotify. */
    private fun seedLinks(): List<Long> = runBlocking {
        persona()
        val repo = container.repository
        repo.seedCollections(container.prefs.goals)
        val cols = repo.collectionList()
        val hero = image("hero", 1200, 630, 0xFF2F6BFF.toInt())
        val icon = image("icon", 180, 180, 0xFFE5483D.toInt())
        val items = listOf(
            Draft(url = "https://www.lemonde.fr/voyage/article/lisbonne-48h", platform = Platform.Web, title = "Lisbonne en 48 heures, quartier par quartier", caption = "De l'Alfama à Belém : nos adresses pour un week-end sans courir.", author = "Le Monde", collectionId = cols[1].id, metaStatus = MetaStatus.DONE),
            Draft(url = "https://www.marmiton.org/recettes/pates-citron", platform = Platform.Web, title = "Pâtes crémeuses au citron", caption = "Une recette prête en 15 minutes.", author = "Marmiton", collectionId = cols[0].id, metaStatus = MetaStatus.DONE),
            Draft(url = "https://petit-blog-sans-image.fr/idees", platform = Platform.Web, title = "", collectionId = cols[2].id, metaStatus = MetaStatus.DONE),
            Draft(url = "https://www.reddit.com/r/Cooking/comments/abc/best_pasta", platform = Platform.Reddit, title = "Quelle est votre meilleure recette de pâtes ?", caption = "J'ai testé 12 versions de cacio e pepe…", author = "r/Cooking", collectionId = cols[0].id, metaStatus = MetaStatus.DONE),
            Draft(url = "https://x.com/someone/status/123", platform = Platform.X, title = "Le thread ultime sur les cafés de Tokyo", author = "@tokyocoffee", collectionId = cols[2].id, metaStatus = MetaStatus.DONE),
            Draft(url = "https://open.spotify.com/playlist/37i9", platform = Platform.Spotify, title = "Road trip d'été", author = "Spotify", collectionId = cols[1].id, metaStatus = MetaStatus.DONE),
        )
        val ids = items.map { (repo.save(it) as app.nutkin.data.SaveOutcome.Saved).id }
        // vignettes locales (la copie gardée par Nutkin) : image pleine, puis icône carrée
        // (posées après coup : une vignette distante planifierait le travail de fond, absent sous Robolectric)
        repo.get(ids[0])?.let { container.db.saves().update(it.copy(thumbnailPath = hero, thumbnailUrl = "https://img.lemonde.fr/hero.jpg")) }
        repo.get(ids[1])?.let { container.db.saves().update(it.copy(thumbnailPath = icon, thumbnailUrl = "https://www.marmiton.org/apple-touch-icon.png")) }
        repo.get(ids[2])?.let { container.db.saves().update(it.copy(metaStatus = MetaStatus.FAILED)) }
        ids
    }

    private fun idle(ms: Long) {
        if (ms > 0) org.robolectric.shadows.ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        else org.robolectric.shadows.ShadowLooper.idleMainLooper()
    }

    private fun onboarding(n: Int, name: String) { persona(); shot("o${"%02d".format(n)}_$name", light = true) { OnboardingScreen({}, n) } }

    @Test fun o00() = onboarding(0, "welcome")
    @Test fun o01() = onboarding(1, "name")
    @Test fun o02() = onboarding(2, "goals")
    @Test fun o03() = onboarding(3, "gesture")
    /** Réponses écrites à la main : envie, cachette et difficulté perso. */
    private fun custom(n: Int, name: String) {
        persona()
        container.prefs.customGoals = setOf("📚|Mangas à lire")
        container.prefs.sources = setOf("TikTok", "WhatsApp")
        container.prefs.pain = "J'oublie pourquoi je l'ai gardée"
        shot("o${"%02d".format(n)}_${name}_perso", light = true) { OnboardingScreen({}, n) }
    }
    @Test fun o02p() = custom(2, "goals")
    @Test fun o04() = onboarding(4, "autosort")
    @Test fun o05() = onboarding(5, "globe")
    @Test fun o06() = onboarding(6, "setup")

    private fun demo(at: Int, name: String) { persona(); shot("demo_$name", light = true) {
        Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.Center) { ShareDemo(height = 560.dp, frozenAtMs = at) }
    } }

    @Test fun demo1() = demo(ShareDemoMoments.FEED, "1_feed")
    @Test fun demo2() = demo(ShareDemoMoments.SYSTEM_SHEET, "2_system")
    @Test fun demo3() = demo(ShareDemoMoments.NUTKIN_SHEET, "3_nutkin")
    @Test fun demo4() = demo(ShareDemoMoments.DONE, "4_done")
    @Test fun demo5() = demo(ShareDemoMoments.BACK, "5_back")

    @Test fun paywall() { persona(); shot("paywall", light = true) { PaywallScreen(appViewModel { PaywallViewModel(it.billing) }, {}, {}) } }
    private val ui get() = app.nutkin.ui.UiPrefs.get(RuntimeEnvironment.getApplication())
    private fun quiet() { ui.celebrated = listOf("1", "5", "10", "25", "map") }
    @androidx.compose.runtime.Composable private fun Home() = HomeScreen({}, {}, {}, {}, {}, {})

    /** Le logo de 96 à 24 dp, sur fond clair et sombre (le plus petit doit rester lisible). */
    @Test fun logo() = shot("logo", light = true) {
        Column(Modifier.padding(20.dp).padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                listOf(96, 48, 24).forEach { LogoMark(it.dp) }
            }
            Box(Modifier.background(NK.black).padding(10.dp)) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    listOf(96, 48, 24).forEach { LogoMark(it.dp) }
                }
            }
        }
    }

    /** Emoji d'une playlist : propositions + le tien (tapé ou collé), aperçu en direct. */
    @Test fun emoji_chooser() { persona(); shot("emoji_chooser") {
        Column(Modifier.padding(20.dp).padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            EmojiTile("🦄", 56.dp, NK.surface)
            app.nutkin.ui.EmojiChooser("🦄", {})
        }
    } }

    /** Seul le premier emoji est gardé ; les lettres sont ignorées. */
    @Test fun first_emoji_parsing() {
        org.junit.Assert.assertEquals("🎄", app.nutkin.ui.firstEmojiFull("Noël 🎄🎁"))
        org.junit.Assert.assertNull(app.nutkin.ui.firstEmojiFull("abc 123"))
        org.junit.Assert.assertEquals("👍🏽", app.nutkin.ui.firstEmojiFull("👍🏽ok"))
        org.junit.Assert.assertEquals("🇫🇷", app.nutkin.ui.firstEmojiFull("x🇫🇷"))
        org.junit.Assert.assertEquals("👩‍🍳", app.nutkin.ui.firstEmojiFull("👩‍🍳 chef"))
        org.junit.Assert.assertEquals("☕", app.nutkin.ui.firstEmojiFull("☕"))
    }

    /** Ce que tu gardes, en images (bas de l'offre). */
    @Test fun paywall_features() {
        persona()
        shot("paywall_features", light = true) {
            Column(Modifier.padding(20.dp).padding(top = 40.dp)) { WhatYouGet(syncAvailable = true) }
        }
    }

    @Test fun home() { seed(); quiet(); shot("home") { Home() } }
    @Test fun en_home() = english { seed(); quiet(); shot("en_home", light = true) { Home() } }
    @Test fun en_settings() = english { seed(); shot("en_settings", light = true) { SettingsScreen({}, {}) } }
    @Test fun en_paywall() = english { persona(); shot("en_paywall", light = true) { PaywallScreen(appViewModel { PaywallViewModel(it.billing) }, {}, {}) } }
    @Test fun en_search() = english { seed(); ui.recentSearches = listOf("lisbon", "brunch", "tacos"); shot("en_search", light = true) { SearchScreen {} } }
    @Test fun en_collection() = english { seed(); shot("en_collection", light = true) { CollectionDetailScreen(1, {}, {}) } }
    @Test fun en_detail() = english { seed(); shot("en_detail", light = true) { DetailScreen(3, {}, {}) } }
    // ---------- captures pour le site (anglais, thème clair, exemples avec photos) ----------

    /** Vraies trouvailles (pas des exemples : ni pastille « Example », ni bandeau) avec les photos des exemples en vignette locale. */
    private fun siteSeed() = runBlocking {
        persona()
        container.prefs.firstName = "Lucy"
        val repo = container.repository
        repo.seedCollections(container.prefs.goals)
        val cols = repo.collectionList()
        val res = RuntimeEnvironment.getApplication().resources
        data class V(val photo: Int, val file: String, val slug: String, val p: Platform, val title: String, val tag: String, val author: String, val place: Place)
        listOf(
            V(app.nutkin.R.drawable.nk_photo_roadtrip, "roadtrip", "escapades", Platform.YouTube, "Road trip along the Basque coast", "Five stops between Biarritz and Saint-Jean-de-Luz #roadtrip", "@littletrips", Place("Biarritz", "France", 43.4832, -1.5586)),
            V(app.nutkin.R.drawable.nk_photo_table, "table", "tables", Platform.TikTok, "The bistro we keep to ourselves", "Book ahead, it's tiny #restaurant", "@parisfoodie", Place("Paris 11th", "Paris, France", 48.8589, 2.3796)),
            V(app.nutkin.R.drawable.nk_photo_coffee, "coffee", "cuisine", Platform.TikTok, "Homemade latte art in 2 minutes", "No fancy machine #diy #coffee", "@morningcoffee", Place("Lyon", "France", 45.7640, 4.8357)),
            V(app.nutkin.R.drawable.nk_photo_lisbon, "lisbon", "escapades", Platform.Instagram, "Lisbon in 3 days: my itinerary", "Miradouros, pastéis and tram 28 #travel", "@littletrips", Place("Lisbon", "Portugal", 38.7223, -9.1393)),
            V(app.nutkin.R.drawable.nk_photo_pasta, "pasta", "cuisine", Platform.TikTok, "Creamy lemon pasta in 15 min", "The weeknight dinner when you've planned nothing #recipe #pasta", "@easycooking", Place("Rome", "Italy", 41.9028, 12.4964)),
        ).forEachIndexed { i, v ->
            val bmp = android.graphics.BitmapFactory.decodeResource(res, v.photo)
            val f = java.io.File(RuntimeEnvironment.getApplication().filesDir, "site_${v.file}.jpg")
            f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }
            val id = (repo.save(Draft(url = "https://www.${v.p.name.lowercase()}.com/${v.author.drop(1)}/video/${100 + i}", platform = v.p, title = v.title, caption = v.tag, author = v.author, collectionId = cols.first { it.slug == v.slug }.id, place = v.place, metaStatus = MetaStatus.DONE)) as app.nutkin.data.SaveOutcome.Saved).id
            repo.get(id)?.let { container.db.saves().update(it.copy(thumbnailPath = f.absolutePath)) }
        }
        quiet(); ui.checklistDismissed = true; ui.coachAutoSortSeen = true; ui.coachSwipeSeen = true
    }
    private fun siteCol(slug: String): Long = runBlocking { container.repository.collectionList().first { it.slug == slug }.id }
    @Test fun site_home() = english { siteSeed(); shot("site_home", light = true) { Home() } }
    @Test fun site_playlist() = english { siteSeed(); val id = siteCol("escapades"); shot("site_playlist", light = true) { CollectionDetailScreen(id, {}, {}) } }
    @Test fun site_detail() = english {
        siteSeed()
        val id = runBlocking { container.repository.observeAll().first().first { it.title.startsWith("Lisbon") }.id }
        shot("site_detail", light = true) { DetailScreen(id, {}, {}) }
    }
    @Test fun site_decide() = english { siteSeed(); shot("site_decide", light = true) { DecideScreen(0, {}, {}, seed = 4) } }
    @Test fun site_search() = english { siteSeed(); ui.recentSearches = listOf("lisbon", "brunch", "#travel"); shot("site_search", light = true) { SearchScreen {} } }
    @Test fun site_rules() = english {
        screen("site_rules", light = true) {
            app.nutkin.ui.CollectionEditorSheet(
                "Edit playlist", "Wall art", "🖼️", "Save", { _, _, _ -> }, {},
                rules = app.nutkin.core.PlaylistRules(
                    description = "Posters to hang at home",
                    include = listOf("poster ideas", "wall decor"),
                    exclude = listOf("empty frames", "original paintings"),
                ),
            )
        }
    }

    @Test fun en_o00() = english { persona(); shot("en_o00_welcome", light = true) { OnboardingScreen({}, 0) } }
    @Test fun en_o02() = english { persona(); shot("en_o02_goals", light = true) { OnboardingScreen({}, 2) } }
    @Test fun en_o04() = english { persona(); shot("en_o04_pain", light = true) { OnboardingScreen({}, 4) } }
    @Test fun en_o07() = english { persona(); shot("en_o07_autosort", light = true) { OnboardingScreen({}, 7) } }
    @Test fun en_o11() = english { persona(); shot("en_o11_trial", light = true) { OnboardingScreen({}, 11) } }
    /** Retour d'une personne qui a fini ses premiers pas : la semaine en chiffres. */
    @Test fun home_recap() { seed(); quiet(); ui.checklistDismissed = true; shot("home_recap") { Home() } }
    /** Sortie d'onboarding : « Pour bien démarrer » à 1/4, état vide avec « Voir avec des exemples ». */
    @Test fun home_empty() { persona(); runBlocking { container.repository.seedCollections(container.prefs.goals) }; shot("home_empty") { Home() } }
    @Test fun home_checklist_progress() {
        persona(); quiet(); ui.mapVisited = true
        runBlocking { container.repository.seedCollections(container.prefs.goals); container.repository.createCollection("Noël", "🎁") }
        shot("home_checklist_progress") { Home() }
    }
    @Test fun home_examples() {
        persona(); runBlocking { container.repository.seedCollections(container.prefs.goals); app.nutkin.ui.Examples.add(container.repository) }
        shot("home_examples") { Home() }
    }
    @Test fun home_milestone() {
        seed(); quiet()
        shot("home_milestone") {
            Home()
            MilestoneToast(Milestones.forSaves(5), {}, Modifier.padding(horizontal = 16.dp).padding(bottom = 120.dp), frozen = true)
        }
    }
    @Test fun home_large_text() {
        seed(); quiet()
        shot("home_large_text") {
            val d = androidx.compose.ui.platform.LocalDensity.current
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(d.density, 1.3f)) { Home() }
        }
    }
    @Test fun rediscover_card() {
        seed()
        val s = runBlocking { container.repository.get(2)!! }
        val cols = runBlocking { container.repository.observeCollections().first() }
        val now = s.createdAt + 23 * 86_400_000L
        shot("rediscover_card") {
            Column(Modifier.padding(20.dp).padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                RediscoverCard(s, cols.associateBy { it.id }, {}, {}, {}, now = now)
                WeekRecapCard(WeekRecap(6, 4, "🍝", "À cuisiner"), {})
                CoachMark("Rangé d'après #recette", "Quand la légende d'une vidéo contient #recette ou « recette », Nutkin te propose « À cuisiner » au moment du partage. Tu as toujours le dernier mot.", {}, emoji = "✨", visual = { AutoSortChips("#recette", "🍝", "À cuisiner") })
            }
        }
    }
    @Test fun search() { seed(); ui.recentSearches = listOf("lisbonne", "brunch", "tacos"); shot("search") { SearchScreen {} } }
    @Test fun search_results() {
        seed()
        shot("search_results", looperMs = 300) {
            val vm = appViewModel { SearchViewModel(it.repository) }
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.query.value = "lisbonne" }
            SearchScreen {}
        }
    }
    @Test fun search_no_results() {
        seed()
        shot("search_no_results", looperMs = 300) {
            val vm = appViewModel { SearchViewModel(it.repository) }
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.query.value = "sushi" }
            SearchScreen {}
        }
    }
    @Test fun search_swipe() {
        seed(); ui.coachSwipeSeen = true
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = false
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NutkinTheme {
                Box(Modifier.fillMaxSize().background(NK.canvas)) {
                    val vm = appViewModel { SearchViewModel(it.repository) }
                    androidx.compose.runtime.LaunchedEffect(Unit) { vm.query.value = "lisbonne" }
                    SearchScreen {}
                }
            }
        }
        repeat(8) { Thread.sleep(250); idle(300); rule.mainClock.advanceTimeBy(1_000) }
        rule.onNodeWithText("Lisbonne en 3 jours", substring = true).performTouchInput { down(centerRight - androidx.compose.ui.geometry.Offset(10f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-120f, 0f)); moveBy(androidx.compose.ui.geometry.Offset(-200f, 0f)) }
        rule.mainClock.advanceTimeBy(500)
        rule.onRoot().captureRoboImage("build/shots/search_swipe.png")
    }
    @Test fun undo_bar() {
        seed(); ui.coachSwipeSeen = true
        val s = runBlocking { container.repository.get(1)!! }
        shot("undo_bar", looperMs = 100) {
            androidx.compose.runtime.LaunchedEffect(Unit) { app.nutkin.ui.UndoDeletes.delete(container.repository, s) }
            SearchScreen {}
        }
        app.nutkin.ui.UndoDeletes.undo()
    }
    @Test fun collection_empty() {
        seed()
        val id = runBlocking { container.repository.createCollection("Noël", "🎁") }
        shot("collection_empty") { CollectionDetailScreen(id, {}, {}) }
    }
    @Test fun collection_detail() { seed(); shot("collection") { CollectionDetailScreen(1, {}, {}) } }
    @Test fun detail() { seed(); shot("detail") { DetailScreen(3, {}, {}) } }
    @Test fun settings() { seed(); shot("settings") { SettingsScreen({}, {}) } }
    @Test fun map() { seed(); shot("map") { MapScreen(null) {} } }
    @Test fun nav() = shot("nav") {
        Box(Modifier.fillMaxSize()) {
            NkNavBar(
                listOf(NavItem("a", "Trouvailles", app.nutkin.ui.components.LIBRARY_ICON), NavItem("b", "Chercher", "search"), NavItem("c", "Globe", "public"), NavItem("d", "Moi", "person")),
                "a", {}, Modifier.align(androidx.compose.ui.Alignment.Center).padding(16.dp),
            )
        }
    }

    @Test fun share_sheet() {
        seed()
        shot("share") {
            val c = container
            val vm = androidx.lifecycle.viewmodel.compose.viewModel {
                app.nutkin.share.ShareViewModel(c.repository, c.fetcher, c.prefs, "Brunch 📍 Café Lomi à Paris #brunch https://www.tiktok.com/@imaneskitchen/video/7477601976340041015?_t=1", null)
            }
            Box(Modifier.fillMaxSize().background(NK.video)) { app.nutkin.share.ShareSheet(vm, {}, {}) }
        }
    }

    // ---------- thèmes : chaque écran principal en clair et en sombre ----------

    @Test fun t_home_clair() { seed(); quiet(); themed("home", true) { Home() } }
    @Test fun t_home_sombre() { seed(); quiet(); themed("home", false) { Home() } }
    @Test fun t_search_clair() { seed(); themed("search", true) { SearchScreen {} } }
    @Test fun t_search_sombre() { seed(); themed("search", false) { SearchScreen {} } }
    @Test fun t_map_clair() { seed(); themed("map", true) { MapScreen(null) {} } }
    @Test fun t_map_sombre() { seed(); themed("map", false) { MapScreen(null) {} } }
    @Test fun t_detail_clair() { seed(); themed("detail", true) { DetailScreen(3, {}, {}) } }
    @Test fun t_detail_sombre() { seed(); themed("detail", false) { DetailScreen(3, {}, {}) } }
    @Test fun t_collection_clair() { seed(); themed("collection", true) { CollectionDetailScreen(1, {}, {}) } }
    @Test fun t_collection_sombre() { seed(); themed("collection", false) { CollectionDetailScreen(1, {}, {}) } }
    @Test fun t_settings_clair() { seed(); themed("settings", true) { SettingsScreen({}, {}) } }
    @Test fun t_settings_sombre() { seed(); themed("settings", false) { SettingsScreen({}, {}) } }
    @Test fun t_paywall_sombre() { persona(); themed("paywall", false) { PaywallScreen(appViewModel { PaywallViewModel(it.billing) }, {}, {}) } }
    @Test fun t_onboarding_globe_sombre() { persona(); themed("onboarding_globe", false) { OnboardingScreen({}, 8) } }
    @Test fun t_onboarding_goals_sombre() { persona(); themed("onboarding_goals", false) { OnboardingScreen({}, 2) } }
    @Test fun t_nav_clair() = themed("nav", true) {
        Box(Modifier.fillMaxSize()) {
            NkNavBar(
                listOf(NavItem("a", "Trouvailles", app.nutkin.ui.components.LIBRARY_ICON), NavItem("b", "Chercher", "search"), NavItem("c", "Globe", "public"), NavItem("d", "Moi", "person")),
                "a", {}, Modifier.align(androidx.compose.ui.Alignment.Center).padding(16.dp),
            )
        }
    }
    private fun shareShot(light: Boolean) {
        seed()
        themed("share", light) {
            val c = container
            val vm = androidx.lifecycle.viewmodel.compose.viewModel {
                app.nutkin.share.ShareViewModel(c.repository, c.fetcher, c.prefs, "Brunch 📍 Café Lomi à Paris #brunch https://www.tiktok.com/@imaneskitchen/video/7477601976340041015?_t=1", null)
            }
            Box(Modifier.fillMaxSize().background(NK.video)) { app.nutkin.share.ShareSheet(vm, {}, {}) }
        }
    }
    @Test fun t_share_clair() = shareShot(true)
    @Test fun t_share_sombre() = shareShot(false)

    // ---------- recherche riche ----------

    @Test fun search_filters() {
        seed()
        shot("search_filters", looperMs = 300) {
            val vm = appViewModel { SearchViewModel(it.repository) }
            androidx.compose.runtime.LaunchedEffect(Unit) {
                vm.query.value = "lieu:lisbonne plateforme:instagram"
                vm.filters.value = app.nutkin.ui.SearchFilters(withPlace = true, sort = app.nutkin.ui.SortOrder.Alpha)
            }
            SearchScreen {}
        }
    }
    @Test fun search_pinned() {
        seed(); ui.pinnedSearches = listOf("lieu:Lisbonne", "#brunch tri:az", "plateforme:tiktok avec:lieu")
        shot("search_pinned") { SearchScreen {} }
    }
    @Test fun search_operator_no_results() {
        seed()
        shot("search_operator_no_results", looperMs = 300) {
            val vm = appViewModel { SearchViewModel(it.repository) }
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.query.value = "@inconnu #sushi" }
            SearchScreen {}
        }
    }

    // ---------- sélection multiple ----------

    @Test fun collection_selection() {
        seed(); ui.coachAutoSortSeen = true
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = false
        rule.mainClock.autoAdvance = false
        rule.setContent { NutkinTheme { Box(Modifier.fillMaxSize().background(NK.canvas)) { CollectionDetailScreen(1, {}, {}) } } }
        repeat(6) { Thread.sleep(250); idle(0); rule.mainClock.advanceTimeBy(1_000) }
        rule.onNodeWithText("Pâtes crémeuses", substring = true).performTouchInput { longClick() }
        repeat(2) { idle(0); rule.mainClock.advanceTimeBy(500) }
        rule.onNodeWithText("Tacos", substring = true).performClick()
        repeat(4) { Thread.sleep(150); idle(0); rule.mainClock.advanceTimeBy(500) }
        com.github.takahirom.roborazzi.captureScreenRoboImage("build/shots/collection_selection.png")
    }
    @Test fun search_selection() {
        seed(); ui.coachSwipeSeen = true
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = true
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NutkinTheme {
                Box(Modifier.fillMaxSize().background(NK.canvas)) {
                    val vm = appViewModel { SearchViewModel(it.repository) }
                    androidx.compose.runtime.LaunchedEffect(Unit) { vm.query.value = "lisbonne" }
                    SearchScreen {}
                }
            }
        }
        repeat(6) { Thread.sleep(250); idle(300); rule.mainClock.advanceTimeBy(1_000) }
        rule.onNodeWithText("Lisbonne en 3 jours", substring = true).performTouchInput { longClick() }
        repeat(4) { Thread.sleep(150); idle(0); rule.mainClock.advanceTimeBy(500) }
        rule.onRoot().captureRoboImage("build/shots/search_selection_clair.png")
    }

    // ---------- ajout automatique ----------

    @Test fun playlist_rules() = screen("playlist_regles", light = true) {
        app.nutkin.ui.CollectionEditorSheet(
            "Modifier", "Poster Idées", "🖼️", "Enregistrer", { _, _, _ -> }, {},
            rules = app.nutkin.core.PlaylistRules(
                description = "Affiches à accrocher chez moi",
                include = listOf("des idées de posters", "concerne la décoration murale"),
                exclude = listOf("peintures originales", "cadres vides"),
            ),
        )
    }

    // ---------- partager une playlist ----------

    private fun shareSheet(name: String, light: Boolean) {
        seed()
        screen(name, light) { app.nutkin.ui.PlaylistShareSheet(1, {}) }
    }
    @Test fun playlist_share_sombre() = shareSheet("playlist_share_sombre", false)
    @Test fun playlist_share_clair() = shareSheet("playlist_share_clair", true)
    @Test fun playlist_share_examples_only() {
        persona(); runBlocking { container.repository.seedCollections(container.prefs.goals); app.nutkin.ui.Examples.add(container.repository) }
        screen("playlist_share_exemples") { app.nutkin.ui.PlaylistShareSheet(0, {}) }
    }
    @Test fun copy_button_states() = shot("copy_button") {
        Column(Modifier.padding(20.dp).padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            app.nutkin.ui.CopyButton(false, Modifier.fillMaxWidth()) {}
            app.nutkin.ui.CopyButton(true, Modifier.fillMaxWidth()) {}
        }
    }

    // ---------- coller plusieurs liens ----------

    @Test fun batch_summary() = shot("batch_summary") {
        Column(Modifier.padding(20.dp).padding(top = 60.dp), verticalArrangement = Arrangement.spacedBy(30.dp)) {
            BatchSummary(BatchResult(saved = 5, duplicates = listOf(1L), limited = 2), {}, {})
            BatchSummary(BatchResult(saved = 0, duplicates = listOf(1L, 2L)), {}, {})
        }
    }
    @Test fun extract_many_links() {
        val links = extractLinks("Mes idées :\nhttps://www.tiktok.com/@a/video/1 et nike.com\nhttps://youtu.be/xyz, https://www.tiktok.com/@a/video/1")
        org.junit.Assert.assertEquals(listOf("https://www.tiktok.com/@a/video/1", "https://nike.com", "https://youtu.be/xyz"), links)
    }

    // ---------- aperçus web et nouvelles plateformes ----------

    @Test fun web_cards_sombre() { seedLinks(); quiet(); shot("web_cards_sombre") { CollectionDetailScreen(0, {}, {}) } }
    @Test fun web_cards_clair() { seedLinks(); quiet(); shot("web_cards_clair", light = true) { CollectionDetailScreen(0, {}, {}) } }
    @Test fun web_rows() {
        seedLinks()
        shot("web_rows", looperMs = 300) {
            val vm = appViewModel { SearchViewModel(it.repository) }
            androidx.compose.runtime.LaunchedEffect(Unit) { vm.filters.value = app.nutkin.ui.SearchFilters(sort = app.nutkin.ui.SortOrder.Alpha) }
            SearchScreen {}
        }
    }
    @Test fun web_detail_image() { val ids = seedLinks(); shot("web_detail_image") { DetailScreen(ids[0], {}, {}) } }
    @Test fun web_detail_icon() { val ids = seedLinks(); shot("web_detail_icon", light = true) { DetailScreen(ids[1], {}, {}) } }
    @Test fun web_detail_nothing() { val ids = seedLinks(); shot("web_detail_nothing") { DetailScreen(ids[2], {}, {}) } }
    @Test fun platforms_detail_reddit() { val ids = seedLinks(); shot("platform_detail_reddit") { DetailScreen(ids[3], {}, {}) } }
    @Test fun link_preview_states() {
        persona()
        val hero = image("hero_card", 1200, 630, 0xFF1FBF5B.toInt())
        val icon = image("icon_card", 180, 180, 0xFF8E5BFF.toInt())
        shot("link_preview_states") {
            Column(Modifier.padding(20.dp).padding(top = 40.dp).verticalScrollForTest(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                app.nutkin.ui.LinkPreviewCard("https://www.lemonde.fr/a", Platform.Web, "Le Monde", "Lisbonne en 48 heures", "Nos adresses pour un week-end sans courir.", java.io.File(hero), imageHeight = 120.dp)
                app.nutkin.ui.LinkPreviewCard("https://www.marmiton.org/r", Platform.Web, "Marmiton", "Pâtes au citron", "", java.io.File(icon), imageHeight = 100.dp)
                app.nutkin.ui.LinkPreviewCard("https://blog.fr/x", Platform.Web, "", "", "", null, unavailable = true, imageHeight = 90.dp)
                app.nutkin.ui.LinkPreviewCard("https://blog.fr/x", Platform.Web, "", "", "", null, loading = true, imageHeight = 90.dp)
            }
        }
    }
    @Test fun theme_picker_clair() { seed(); ui.themeMode = app.nutkin.ui.theme.ThemeMode.System; shot("theme_picker_clair", light = true) { SettingsScreen({}, {}) } }

    // ---------- lieux multiples, bibliothèque riche, outils, carte (clair et sombre) ----------

    private fun cand(name: String, cat: app.nutkin.core.PlaceCategory, lat: Double, lon: Double, address: String, hours: String = "", web: String = "") =
        app.nutkin.core.PlaceCandidate(
            name = name, address = address, lat = lat, lon = lon, category = cat, confidence = 0.9f, source = app.nutkin.core.PlaceSource.LIST,
            details = app.nutkin.core.PlaceDetails(name = name, address = address, lat = lat, lon = lon, category = cat, openingHours = hours, website = web),
        )

    /** Une vidéo « 4 adresses à Rome » (3 lieux enregistrés), favoris et « fait », en plus de [seed]. Renvoie son id. */
    private fun seedRome(): Long = runBlocking {
        seed()
        val repo = container.repository
        val cols = repo.collectionList()
        val id = (repo.save(
            Draft(
                url = "https://example.com/rome", platform = Platform.TikTok, title = "Les meilleures adresses pour manger à Rome",
                caption = "1. Two Sizes 2. Tonnarello 3. All'Antico Vinaio #rome #food", author = "@romefood", collectionId = cols[2].id, metaStatus = MetaStatus.DONE,
                places = listOf(
                    cand("Two Sizes", app.nutkin.core.PlaceCategory.BAKERY, 41.8986, 12.4707, "Via del Governo Vecchio 88, Roma, Italia", "Tous les jours 11:00–23:00"),
                    cand("Tonnarello", app.nutkin.core.PlaceCategory.RESTAURANT, 41.8893, 12.4699, "Via della Paglia 1, Roma, Italia", "12:00–15:30, 19:00–23:30", "https://tonnarello.it"),
                    cand("All'Antico Vinaio", app.nutkin.core.PlaceCategory.FAST_FOOD, 41.8977, 12.4726, "Piazza della Maddalena 3, Roma, Italia"),
                ),
            ),
        ) as app.nutkin.data.SaveOutcome.Saved).id
        val all = repo.observeAll().first()
        all.firstOrNull { it.title.startsWith("Lisbonne") }?.let { repo.setFavorite(it.id, true) }
        repo.setFavorite(id, true)
        all.firstOrNull { it.title.startsWith("Tacos") }?.let { repo.setDone(it.id, true) }
        id
    }

    @Test fun t_home2_clair() { seedRome(); quiet(); ui.checklistDismissed = true; themed("home_riche", true) { Home() } }
    @Test fun t_home2_sombre() { seedRome(); quiet(); ui.checklistDismissed = true; themed("home_riche", false) { Home() } }
    @Test fun t_home_empty_sombre() { persona(); runBlocking { container.repository.seedCollections(container.prefs.goals) }; ui.checklistDismissed = true; themed("home_vide", false) { Home() } }
    @Test fun t_home_empty_clair() { persona(); runBlocking { container.repository.seedCollections(container.prefs.goals) }; ui.checklistDismissed = true; themed("home_vide", true) { Home() } }

    private fun playlist(tab: PlaylistTab, light: Boolean) { seedRome(); ui.coachAutoSortSeen = true; themed("playlist_${tab.name.lowercase()}", light) { CollectionDetailScreen(0, {}, {}, startTab = tab) } }
    @Test fun t_playlist_all_clair() = playlist(PlaylistTab.All, true)
    @Test fun t_playlist_all_sombre() = playlist(PlaylistTab.All, false)
    @Test fun t_playlist_fav_clair() = playlist(PlaylistTab.Favorites, true)
    @Test fun t_playlist_fav_sombre() = playlist(PlaylistTab.Favorites, false)
    @Test fun t_playlist_todo_clair() = playlist(PlaylistTab.Todo, true)
    @Test fun t_playlist_todo_sombre() = playlist(PlaylistTab.Todo, false)
    @Test fun t_playlist_done_clair() = playlist(PlaylistTab.Done, true)
    @Test fun t_playlist_done_sombre() = playlist(PlaylistTab.Done, false)
    @Test fun t_playlist_tables_sombre() { seedRome(); ui.coachAutoSortSeen = true; themed("playlist_tables", false) { CollectionDetailScreen(3, {}, {}) } }

    @Test fun t_decide_clair() { seedRome(); themed("decider", true) { DecideScreen(0, {}, {}, seed = 3) } }
    @Test fun t_decide_sombre() { seedRome(); themed("decider", false) { DecideScreen(0, {}, {}, seed = 3) } }
    @Test fun t_clean_clair() { seedRome(); runBlocking { app.nutkin.ui.Examples.add(container.repository) }; themed("nettoyer", true) { CleanScreen(0, {}, {}) } }
    @Test fun t_clean_sombre() { seedRome(); runBlocking { app.nutkin.ui.Examples.add(container.repository) }; themed("nettoyer", false) { CleanScreen(0, {}, {}) } }
    @Test fun t_trips_clair() { seedRome(); themed("voyages", true) { TripsScreen(0, {}, {}, {}) } }
    @Test fun t_trips_sombre() { seedRome(); themed("voyages", false) { TripsScreen(0, {}, {}, {}) } }

    @Test fun t_detail3_clair() { val id = seedRome(); themed("detail_3_lieux", true) { DetailScreen(id, {}, {}) } }
    @Test fun t_detail3_sombre() { val id = seedRome(); themed("detail_3_lieux", false) { DetailScreen(id, {}, {}) } }

    /** Carte (surface de repli : globe dessiné) avec la fiche d'un lieu ouverte. */
    private fun mapCard(light: Boolean) {
        seedRome()
        themed("carte_fiche", light) {
            val vm = appViewModel { MapViewModel(it.repository) }
            val data by vm.data.collectAsState()
            val controller = androidx.compose.runtime.remember { app.nutkin.ui.map.MapController() }
            val sel = data.places.firstOrNull { it.name == "Tonnarello" }
            MapScreenContent(data, data.places, data.places, MapFilter(), {}, sel, {}, controller, {}, {}, vm)
        }
    }
    @Test fun t_map_card_clair() = mapCard(true)
    @Test fun t_map_card_sombre() = mapCard(false)
    @Test fun t_map_rome_clair() { seedRome(); ui.coachMapSeen = true; themed("carte_lieux", true) { MapScreen(null) {} } }
    @Test fun t_map_rome_sombre() { seedRome(); ui.coachMapSeen = true; themed("carte_lieux", false) { MapScreen(null) {} } }

    /** Feuille de partage : 4 lieux, deux encore en cours de localisation (reflet). */
    private fun sharePlaces(light: Boolean) {
        persona()
        themed("partage_4_lieux", light) {
            val cs = listOf(
                app.nutkin.core.PlaceChoice(cand("Two Sizes", app.nutkin.core.PlaceCategory.BAKERY, 41.8986, 12.4707, "Via del Governo Vecchio 88, Roma"), true, app.nutkin.core.PlaceStatus.DONE),
                app.nutkin.core.PlaceChoice(cand("Tonnarello", app.nutkin.core.PlaceCategory.RESTAURANT, 41.8893, 12.4699, "Via della Paglia 1, Roma", "12:00–15:30, 19:00–23:30", "https://tonnarello.it"), true, app.nutkin.core.PlaceStatus.DONE),
                app.nutkin.core.PlaceChoice(app.nutkin.core.PlaceCandidate("All'Antico Vinaio", category = app.nutkin.core.PlaceCategory.FAST_FOOD), true, app.nutkin.core.PlaceStatus.LOADING),
                app.nutkin.core.PlaceChoice(app.nutkin.core.PlaceCandidate("Mariuccia", category = app.nutkin.core.PlaceCategory.RESTAURANT), false, app.nutkin.core.PlaceStatus.LOADING),
            )
            Column(Modifier.fillMaxSize().background(NK.paper).padding(20.dp).padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                app.nutkin.share.FoundCard(3, loading = true)
                cs.forEachIndexed { i, c -> app.nutkin.share.PlaceChoiceCard(c, expanded = i == 1, onExpand = {}, onToggle = {}, onRemove = {}) }
            }
        }
    }
    @Test fun t_share_places_clair() = sharePlaces(true)
    @Test fun t_share_places_sombre() = sharePlaces(false)

    private fun shareRome(light: Boolean) {
        seed()
        themed("partage_rome", light) {
            val c = container
            val vm = androidx.lifecycle.viewmodel.compose.viewModel {
                app.nutkin.share.ShareViewModel(
                    c.repository, c.fetcher, c.prefs,
                    "Où manger à Rome 🇮🇹\n1. Two Sizes\n2. Tonnarello\n3. All'Antico Vinaio\n4. Mariuccia\n#rome #food https://www.tiktok.com/@romefood/video/7477601976340041099", null,
                )
            }
            Box(Modifier.fillMaxSize().background(NK.video)) { app.nutkin.share.ShareSheet(vm, {}, {}) }
        }
    }
    @Test fun t_share_rome_clair() = shareRome(true)
    @Test fun t_share_rome_sombre() = shareRome(false)

    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    @Test fun stickers() = shot("autocollants") {
        androidx.compose.foundation.layout.FlowRow(Modifier.padding(20.dp).padding(top = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("🍝", "🧳", "🍽️", "☕", "🎲", "🧹", "✅", "🔀", "🏛️", "🏖️", "📍", "🔖").forEach { StickerTile(it, 64.dp) }
        }
    }

    /** Catégorie devinée, ville tirée de l'adresse, ordre de visite et lien d'itinéraire à étapes. */
    @Test fun places_logic() {
        org.junit.Assert.assertEquals("Roma", app.nutkin.ui.places.PlaceText.city("Via della Paglia 1, Roma, 00153, Italia"))
        org.junit.Assert.assertEquals("Italia", app.nutkin.ui.places.PlaceText.country("Via della Paglia 1, Roma, 00153, Italia"))
        val url = app.nutkin.ui.MapsIntents.routeUrl(listOf(1.0 to 2.0, 3.0 to 4.0, 5.0 to 6.0))!!
        org.junit.Assert.assertTrue(url.contains("destination=5.0,6.0") && url.contains("waypoints="))
        // pont Kotlin → JS : tout passe par JSON, une chaîne hostile reste une chaîne
        val call = app.nutkin.ui.map.jsCall("setSelected", "x\");alert(1);//")
        org.junit.Assert.assertTrue(call.startsWith("window.NutkinMap&&NutkinMap.setSelected(\"x\\\""))
        org.junit.Assert.assertFalse(call.contains("x\");"))
        org.junit.Assert.assertTrue(app.nutkin.ui.map.pinsJson(listOf(app.nutkin.ui.map.MapPin("p1", 1.0, 2.0, "🍝", "A \"b\"", "c"))).toString().contains("\"title\":\"A \\\"b\\\"\""))
        val t = trips(
            listOf(
                app.nutkin.ui.places.PlaceUi("a", 1, "A", city = "Roma", lat = 41.90, lon = 12.47),
                app.nutkin.ui.places.PlaceUi("b", 1, "B", city = "Roma", lat = 41.80, lon = 12.40),
                app.nutkin.ui.places.PlaceUi("c", 2, "C", city = "Roma", lat = 41.89, lon = 12.47),
                app.nutkin.ui.places.PlaceUi("d", 3, "D", city = "Lisboa", lat = 38.7, lon = -9.1),
            ),
        )
        org.junit.Assert.assertEquals(listOf("Roma", "Lisboa"), t.map { it.city })
        org.junit.Assert.assertEquals(listOf("A", "C", "B"), t[0].places.map { it.name })
        org.junit.Assert.assertEquals(2, t[0].saves)
    }

    /** Réglages IA (déconnecté, puis activé), raison « l'IA » avec étincelle, astuces de la feuille de partage. */
    private fun aiShot(light: Boolean) {
        persona()
        themed("ia", light) {
            Column(Modifier.fillMaxSize().padding(20.dp).padding(top = 30.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                AiSettingsCard(signedIn = false, enabled = false, onToggle = {}, onSignIn = {})
                AiSettingsCard(signedIn = true, enabled = true, onToggle = {}, onSignIn = {})
                app.nutkin.share.AutoReason("l'IA · 87 %")
                app.nutkin.share.AutoReason("#recette")
                app.nutkin.share.AiNotice("✨", "Active l'IA dans Profil pour un tri plus juste", null) {}
                app.nutkin.share.AiNotice("⏳", "Quota d'analyses atteint pour aujourd'hui", "Le tri se fait sans l'IA jusqu'à demain.") {}
            }
        }
    }
    @Test fun t_ai_clair() = aiShot(true)
    @Test fun t_ai_sombre() = aiShot(false)

    @Test fun reviews_link() {
        val u = app.nutkin.ui.MapsIntents.reviewsUrl("Tonnarello", "Roma")
        org.junit.Assert.assertEquals("https://www.google.com/maps/search/?api=1&query=Tonnarello%20Roma", u)
    }

    // ---------- import des enregistrés ----------

    private fun importState(done: Boolean): app.nutkin.data.Importer.State {
        seed()
        val cols = runBlocking { container.repository.collectionList() }
        return app.nutkin.data.Importer.State(
            phase = if (done) app.nutkin.data.Importer.Phase.DONE else app.nutkin.data.Importer.Phase.RUNNING,
            total = 412, processed = if (done) 312 else 187, saved = if (done) 287 else 171, duplicates = 14, failed = 11,
            locked = if (done) 100 else 0,
            perCollection = mapOf(cols[0].id to 96, cols[1].id to 71, cols[2].id to 58, cols.last().id to 32),
            recent = listOf("Pâtes crémeuses au citron", "Lisbonne en 3 jours", "Bistrot Paris 19", "Tacos croustillants").mapIndexed { i, t ->
                app.nutkin.data.Importer.Recent(i + 1L, t, null, listOf(Platform.TikTok, Platform.Instagram, Platform.YouTube, Platform.Pinterest)[i], cols[0].id)
            },
        )
    }

    @Test fun import_start() = shot("import_start") { Column(Modifier.padding(top = 40.dp)) { ImportStart(app.nutkin.data.Importer.State(), {}, mapOf(app.nutkin.data.Connectors.Kind.PINTEREST to app.nutkin.data.Connectors.Status.Found(214), app.nutkin.data.Connectors.Kind.TIKTOK to app.nutkin.data.Connectors.Status.Waiting(0L)), pinterestReady = true, tiktokReady = true) } }
    @Test fun import_running() { val st = importState(false); shot("import_running") { Column(Modifier.padding(top = 40.dp)) { ImportRunning(st) } } }
    @Test fun import_done() { val st = importState(true); shot("import_done") { Column(Modifier.padding(top = 40.dp)) { ImportDone(st, {}, {}, {}, {}) } } }
    @Test fun import_start_en() = english { import_start() }

    // ---------- démo à filmer ----------

    private fun shotSteps(name: String, steps: Int, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("shots") == "true" || System.getenv("SHOTS") == "true")
        NK.light = true
        rule.mainClock.autoAdvance = false
        rule.setContent { NutkinTheme { Box(Modifier.fillMaxSize().background(NK.canvas)) { content() } } }
        repeat(steps) { Thread.sleep(250); idle(0); rule.mainClock.advanceTimeBy(1_000) }
        rule.onRoot().captureRoboImage("build/shots/$name.png")
    }

    @Test fun demo_connect() = shotSteps("demo_connect", 3) { androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) { ConnectStage(DemoPhase.Connect, {}, {}) } }
    @Test fun demo_connected() = shotSteps("demo_connected", 3) { androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) { ConnectStage(DemoPhase.Connected, {}, {}) } }
    @Test fun demo_running() = shotSteps("demo_running", 5) { androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) { SortStage(1, false, {}, {}, {}, {}) } }
    @Test fun demo_done() = shotSteps("demo_done", 13) { androidx.compose.foundation.layout.Column(Modifier.padding(top = 40.dp)) { SortStage(1, true, {}, {}, {}, {}) } }
}

private fun Modifier.verticalScrollForTest(): Modifier = this
