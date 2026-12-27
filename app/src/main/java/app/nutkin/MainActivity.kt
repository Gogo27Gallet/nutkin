@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package app.nutkin

import android.content.Intent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.nutkin.ui.appViewModel
import app.nutkin.ui.UndoDeletes
import app.nutkin.ui.Overlay
import app.nutkin.ui.Overlays
import app.nutkin.ui.uiPrefs
import app.nutkin.ui.components.RevealOverlay
import app.nutkin.ui.components.LevelUpOverlay
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.nutkin.ui.components.NavItem
import app.nutkin.ui.components.NkNavBar
import app.nutkin.ui.container
import app.nutkin.ui.screens.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NutkinTheme

/** Demande d'ouvrir l'écran d'import (fichier partagé avec Nutkin). */
object ImportNav { val pending = kotlinx.coroutines.flow.MutableStateFlow(false) }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        app.nutkin.ui.theme.Theming.init(this)
        takeImport(intent)
        setContent { NutkinTheme { NutkinNav() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeImport(intent)
    }

    /** Un export (zip, json…) partagé ou ouvert avec Nutkin : lu tout de suite (la permission ne dure pas), puis l'écran d'import. */
    private fun takeImport(intent: Intent?) {
        val i = intent ?: return
        val c = (application as NutkinApp).container
        if (i.action == app.nutkin.data.Connectors.ACTION_OPEN_IMPORT) {
            ImportNav.pending.value = true; setIntent(Intent(this, MainActivity::class.java)); return
        }
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "nutkin" && i.data?.host == "auth") {
            c.sync.finishSignIn(i.data!!); setIntent(Intent(this, MainActivity::class.java)); return
        }
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme == "nutkin") {
            c.connectors.handleCallback(i.data!!)
            ImportNav.pending.value = true; setIntent(Intent(this, MainActivity::class.java)); return
        }
        val uris = when (i.action) {
            Intent.ACTION_SEND -> listOfNotNull(streamOf(i))
            Intent.ACTION_SEND_MULTIPLE -> streamsOf(i)
            Intent.ACTION_VIEW -> listOfNotNull(i.data)
            else -> emptyList()
        }
        if (uris.isEmpty()) return
        (application as NutkinApp).container.importer.addFiles(uris)
        ImportNav.pending.value = true
        setIntent(Intent(this, MainActivity::class.java))
    }

    @Suppress("DEPRECATION")
    private fun streamOf(i: Intent): android.net.Uri? =
        if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java) else i.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun streamsOf(i: Intent): List<android.net.Uri> =
        (if (android.os.Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java) else i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)).orEmpty()

    override fun onResume() {
        super.onResume()
        (application as NutkinApp).container.billing.refresh()
        // ce qui a été ajouté sur un autre appareil arrive en revenant dans l'app
        (application as NutkinApp).container.backup.syncSoon(0)
    }
}

private object Route {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val SEARCH = "search"
    const val MAP = "map?focus={focus}"
    const val MAP_TAB = "map"
    const val SETTINGS = "settings"
    const val COLLECTION = "collection/{id}?tab={tab}"
    const val DECIDE = "decide/{id}"
    const val CLEAN = "clean/{id}"
    const val TRIPS = "trips/{id}"
    const val DETAIL = "detail/{id}"
    const val PAYWALL = "paywall"
    const val IMPORT = "import"
    const val DEMO = "demo"
}

// getters : les intitulés suivent la langue de l'interface
private val allTabs get() = listOf(
    NavItem(Route.HOME, app.nutkin.core.tr("Trouvailles", "Finds"), app.nutkin.ui.components.LIBRARY_ICON),
    NavItem(Route.SEARCH, app.nutkin.core.tr("Chercher", "Search"), "search"),
    NavItem(Route.MAP_TAB, "Globe", "public"),
    NavItem(Route.SETTINGS, app.nutkin.core.tr("Moi", "Me"), "person"),
)

private val tabs get() = allTabs.filter { app.nutkin.core.Features.PLACES || it.route != Route.MAP_TAB }

/**
 * Changement d'onglet. La racine est l'accueil (Bibliothèque) dès qu'il est dans la pile : juste après l'onboarding,
 * la destination de départ du graphe reste « onboarding », qui n'est plus dans la pile ; dépiler jusqu'à elle ne faisait
 * rien, et chaque passage Carte → Bibliothèque empilait un nouvel accueil par-dessus la carte (retour vers la carte,
 * état restauré au mauvais endroit, double accueil). On dépile donc jusqu'à l'accueil, sinon jusqu'à la racine du graphe.
 */
private fun NavHostController.tab(route: String) {
    val homeInStack = runCatching { getBackStackEntry(Route.HOME) }.isSuccess
    navigate(route) {
        if (homeInStack) popUpTo(Route.HOME) { saveState = true } else popUpTo(graph.id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

/** Outils (accueil, playlist) : [cid] 0 = toute la bibliothèque. « Au hasard » ouvre une trouvaille tirée au sort. */
private fun NavHostController.tool(t: HomeTool, cid: Long) {
    app.nutkin.data.Analytics.feature(t.name.lowercase())
    when (t) {
        HomeTool.Decide -> navigate("decide/$cid")
        HomeTool.Clean -> navigate("clean/$cid")
        HomeTool.Trips -> navigate("trips/$cid")
        HomeTool.Todo -> navigate("collection/$cid?tab=Todo")
        HomeTool.Random -> {
            val repo = context.container.repository
            kotlinx.coroutines.MainScope().launch {
                val all = repo.observeAll().first().filterNot { it.id in UndoDeletes.hidden }
                all.randomOrNull()?.let { navigate("detail/${it.id}") }
            }
        }
    }
}

/** Les moments de récompense, au-dessus de tout : bilan, adresses qui tombent, niveau, défi, puis Nutkin Pro au bon moment. */
@Composable
private fun Moments(nav: NavHostController, route: String, adding: Boolean) {
    val context = LocalContext.current
    val container = context.container
    val game by container.game.state.collectAsState()
    val ui = context.uiPrefs
    val count by remember { container.repository.observeCount() }.collectAsState(0)
    var nudge by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf(false) }
    var seenChallenge by remember { mutableStateOf(container.game.value.challengeWeek) }
    // jamais au milieu d'un geste : seulement sur les écrans de lecture
    val calm = !adding && (route == Route.HOME || route == Route.SETTINGS || route == "detail" || route == Route.MAP_TAB || route == "collection")
    // Pro proposé juste après une belle réussite, au plus une fois par semaine, et pas avant d'avoir essayé l'app
    fun praise(what: String) {
        val now = System.currentTimeMillis()
        if (container.prefs.isPro.value || count < 8 || now - (ui.proNudgeAt.toLongOrNull() ?: 0) < 7 * 86_400_000L) return
        ui.proNudgeAt = now.toString()
        nudge = what
    }
    LaunchedEffect(game.challengeWeek) {
        if (game.challengeWeek != null && game.challengeWeek != seenChallenge) {
            seenChallenge = game.challengeWeek
            toast = true
            kotlinx.coroutines.delay(3_200)
            toast = false
        }
    }
    // « +1 🌰 » à chaque noisette gagnée dans l'app
    var lastAcorns by remember { mutableIntStateOf(container.game.value.acorns) }
    var gained by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val haptics = app.nutkin.ui.components.rememberHaptics()
    LaunchedEffect(game.acorns) {
        val delta = game.acorns - lastAcorns
        lastAcorns = game.acorns
        if (delta > 0 && delta < 20) { gained = delta to game.acorns; haptics.tick() }
    }
    gained?.let { g ->
        Box(Modifier.fillMaxSize()) {
            app.nutkin.ui.components.FloatingReward("+${g.first} 🌰", g.second, Modifier.align(Alignment.TopCenter).padding(top = app.nutkin.ui.components.topInset() + 56.dp))
        }
    }
    when (val o = Overlays.current) {
        is Overlay.Recap -> RecapStories(o.story, game, onClose = {
            container.game.update { it.seeRecap() }
            Overlays.current = null
        })
        is Overlay.Reveal -> RevealOverlay(
            o.pins, o.emoji,
            onSee = { Overlays.current = null; nav.navigate("map?focus=${o.saveId}") },
            onClose = { Overlays.current = null; praise(app.nutkin.core.tr("${o.pins.size} adresses d'un coup !", "${o.pins.size} places in one go!")) },
        )
        null -> if (calm && game.pendingLevel != null) LevelUpOverlay(game, onDone = {
            val level = game.level.name
            container.game.update { it.acknowledgeLevel() }
            praise(app.nutkin.core.tr("Te voilà $level !", "You're now a $level!"))
        })
    }
    if (toast) Box(Modifier.fillMaxSize()) {
        app.nutkin.ui.components.ConfettiBurst(seenChallenge, Modifier.fillMaxSize(), count = 70, power = 1.3f)
        Text(
            app.nutkin.core.tr("🏆 Défi réussi ! +20 🌰", "🏆 Challenge done! +20 🌰"),
            Modifier.align(Alignment.TopCenter).padding(top = app.nutkin.ui.components.topInset() + 12.dp)
                .clip(NkShapes.pill).background(NK.ink).padding(horizontal = 20.dp, vertical = 12.dp),
            style = NkText.bodyStrong, color = NK.onInk,
        )
    }
    nudge?.let { reason ->
        app.nutkin.ui.NkSheet({ nudge = null }) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("✨", style = NkText.title1)
                Text(reason, style = NkText.title2, color = NK.ink, textAlign = TextAlign.Center)
                Text(
                    app.nutkin.core.tr("Avec Nutkin Pro, ta réserve n'a plus de limite : tout ce que tu gardes reste là.", "With Nutkin Pro your stash has no limit: everything you keep stays."),
                    style = NkText.body, color = NK.muted, textAlign = TextAlign.Center,
                )
                app.nutkin.ui.components.NkButton(app.nutkin.core.tr("Découvrir Nutkin Pro", "Discover Nutkin Pro"), { nudge = null; nav.navigate(Route.PAYWALL) }, full = true)
                app.nutkin.ui.components.NkButton(app.nutkin.core.tr("Plus tard", "Later"), { nudge = null }, full = true, variant = app.nutkin.ui.components.ButtonVariant.Ghost, size = app.nutkin.ui.components.ButtonSize.Md)
            }
        }
    }
}

@Composable
private fun NutkinNav() {
    val nav = rememberNavController()
    val container = LocalContext.current.container
    val start = if (container.prefs.onboardingDone) Route.HOME else Route.ONBOARDING
    // chaque écran ouvert rouvre la courte fenêtre des animations d'entrée (rien n'attend pendant un défilement)
    DisposableEffect(nav) {
        val l = androidx.navigation.NavController.OnDestinationChangedListener { _, _, _ -> app.nutkin.ui.components.EnterGate.screenOpened() }
        nav.addOnDestinationChangedListener(l)
        onDispose { nav.removeOnDestinationChangedListener(l) }
    }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route?.substringBefore('?') ?: start
    var adding by remember { mutableStateOf(false) }
    // temps passé par écran (le parcours d'accueil note lui-même ses étapes)
    LaunchedEffect(route) {
        if (route != Route.ONBOARDING) app.nutkin.data.Analytics.screen(route.substringBefore('/'))
    }

    // Un seul thème pour tout l'écran (réglage « Apparence » de Profil) : plus de bascule clair/sombre entre
    // l'onboarding et la bibliothèque, qui faisait clignoter la sortie de l'onboarding. Barres système : NutkinTheme.
    var leftOnboarding by remember { mutableStateOf(false) }
    val importAsked by ImportNav.pending.collectAsState()
    LaunchedEffect(importAsked) {
        if (importAsked) {
            ImportNav.pending.value = false
            // pendant l'onboarding, l'import tourne quand même ; l'écran viendra à la sortie
            if (container.prefs.onboardingDone) nav.navigate(Route.IMPORT) { launchSingleTop = true }
        }
    }

    Box(Modifier.fillMaxSize().background(NK.canvas).nestedScroll(app.nutkin.ui.components.EnterGate.connection)) {
        androidx.compose.animation.SharedTransitionLayout(Modifier.fillMaxSize()) {
        CompositionLocalProvider(app.nutkin.ui.LocalSharedScope provides this) {
        NavHost(
            nav, startDestination = start, modifier = Modifier.fillMaxSize(),
            enterTransition = { fadeIn() + slideInHorizontally { it / 12 } },
            exitTransition = { fadeOut() },
            popEnterTransition = { fadeIn() },
            popExitTransition = { fadeOut() + slideOutHorizontally { it / 12 } },
        ) {
            composable(Route.ONBOARDING) {
                OnboardingScreen(onDone = {
                    // une seule sortie, même si « Fermer » et l'achat arrivent ensemble (double appel = deux accueils empilés)
                    if (!leftOnboarding) {
                        leftOnboarding = true
                        nav.navigate(Route.HOME) { popUpTo(Route.ONBOARDING) { inclusive = true }; launchSingleTop = true }
                        // première ouverture : on propose tout de suite d'importer ses enregistrés
                        if (container.importer.state.value.phase == app.nutkin.data.Importer.Phase.IDLE) nav.navigate(Route.IMPORT)
                    }
                })
            }
            composable(Route.HOME) {
                CompositionLocalProvider(app.nutkin.ui.LocalNavScope provides this) { HomeScreen(
                    onOpen = { nav.navigate("detail/$it") }, onSearch = { nav.tab(Route.SEARCH) }, onAdd = { adding = true },
                    onCollection = { nav.navigate("collection/$it") }, onAll = { nav.navigate("collection/0") },
                    onMap = { id -> nav.navigate(if (id != null) "map?focus=$id" else Route.MAP_TAB) },
                    onTool = { t -> nav.tool(t, 0L) },
                    onImport = { nav.navigate(Route.IMPORT) { launchSingleTop = true } },
                ) }
            }
            composable(Route.DEMO) {
                DemoImportScreen(
                    onBack = { nav.popBackStack() },
                    onLibrary = { if (!nav.popBackStack(Route.HOME, false)) nav.navigate(Route.HOME) },
                    onGlobe = { nav.navigate(Route.MAP_TAB) { popUpTo(Route.HOME) { saveState = false }; launchSingleTop = true } },
                )
            }
            composable(Route.IMPORT) {
                ImportScreen(
                    onBack = { nav.popBackStack() },
                    onLibrary = { if (!nav.popBackStack(Route.HOME, false)) nav.navigate(Route.HOME) },
                    onPaywall = { nav.navigate(Route.PAYWALL) },
                )
            }
            composable(Route.SEARCH) { SearchScreen(onOpen = { nav.navigate("detail/$it") }) }
            composable(Route.MAP, listOf(navArgument("focus") { type = NavType.LongType; defaultValue = -1L })) {
                MapScreen(it.arguments?.getLong("focus")?.takeIf { f -> f > 0 }, onOpen = { id -> nav.navigate("detail/$id") })
            }
            composable(Route.COLLECTION, listOf(navArgument("id") { type = NavType.LongType }, navArgument("tab") { type = NavType.StringType; defaultValue = "All" })) {
                CompositionLocalProvider(app.nutkin.ui.LocalNavScope provides this) { CollectionDetailScreen(
                    it.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("detail/$id") },
                    onTool = { t, cid -> nav.tool(t, cid) }, onAdd = { adding = true },
                    startTab = PlaylistTab.entries.firstOrNull { t -> t.name == it.arguments?.getString("tab") } ?: PlaylistTab.All,
                ) }
            }
            composable(Route.DETAIL, listOf(navArgument("id") { type = NavType.LongType })) {
                CompositionLocalProvider(app.nutkin.ui.LocalNavScope provides this) { DetailScreen(
                    it.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onMap = { id -> nav.navigate("map?focus=$id") },
                    onOpenSave = { id -> nav.navigate("detail/$id") },
                ) }
            }
            composable(Route.DECIDE, listOf(navArgument("id") { type = NavType.LongType })) {
                DecideScreen(it.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("detail/$id") })
            }
            composable(Route.CLEAN, listOf(navArgument("id") { type = NavType.LongType })) {
                CleanScreen(it.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("detail/$id") })
            }
            composable(Route.TRIPS, listOf(navArgument("id") { type = NavType.LongType })) {
                TripsScreen(
                    it.arguments!!.getLong("id"), onBack = { nav.popBackStack() }, onOpen = { id -> nav.navigate("detail/$id") },
                    onMap = { id -> nav.navigate("map?focus=$id") },
                )
            }
            composable(Route.PAYWALL) {
                val vm = appViewModel { c -> PaywallViewModel(c.billing) }
                PaywallScreen(vm, onClose = { nav.popBackStack() }, onUnlocked = { nav.popBackStack() }, from = "app")
            }
            composable(Route.SETTINGS) {
                SettingsScreen(
                    onPaywall = { nav.navigate(Route.PAYWALL) },
                    onImport = { nav.navigate(Route.IMPORT) { launchSingleTop = true } },
                    onDemo = { nav.navigate(Route.DEMO) { launchSingleTop = true } },
                    onWiped = { leftOnboarding = false; nav.navigate(Route.ONBOARDING) { popUpTo(0) { inclusive = true } } },
                )
            }
        }
        }
        }

        if (route in tabs.map { it.route }) {
            NkNavBar(
                tabs, route, onSelect = { nav.tab(it) }, onAdd = { adding = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        Moments(nav, route, adding)

        if (adding) AddLinkSheet(
            onDismiss = { adding = false },
            onSaved = { id -> adding = false; nav.navigate("detail/$id") },
            onLimit = { adding = false; nav.navigate(Route.PAYWALL) },
        )
    }
}
