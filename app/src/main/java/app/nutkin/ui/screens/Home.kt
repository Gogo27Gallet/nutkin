package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.Prefs
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.Overlay
import app.nutkin.ui.Overlays
import app.nutkin.ui.places.PlaceUi
import app.nutkin.ui.places.rememberSaveFlags
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class HomeViewModel(private val repo: SaveRepository, prefs: Prefs) : ViewModel() {
    val name = prefs.firstName
    val state: StateFlow<LibraryState> = libraryFlow(repo).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryState())
    /** Vrai juste après le retrait automatique des exemples (première vraie trouvaille). */
    val examplesCleared = MutableStateFlow(false)
    val addingExamples = MutableStateFlow(false)


    fun addExamples() {
        if (addingExamples.value) return
        addingExamples.value = true
        viewModelScope.launch { runCatching { Examples.add(repo) }; addingExamples.value = false }
    }
    fun removeExamples() { viewModelScope.launch { Examples.remove(repo) } }
    fun createCollection(name: String, emoji: String, rules: app.nutkin.core.PlaylistRules) { viewModelScope.launch { repo.createCollection(name, emoji, rules) } }
    fun editCollection(id: Long, name: String, emoji: String, rules: app.nutkin.core.PlaylistRules) { viewModelScope.launch { repo.editCollection(id, name, emoji, rules) } }
    fun deleteCollection(id: Long) { viewModelScope.launch { repo.deleteCollection(id) } }
}

/** Outils de l'accueil (ronds) : chacun ouvre un écran dédié. */
enum class HomeTool(private val fr: String, private val en: String, val emoji: String) {
    Decide("Décider", "Decide", "🎲"), Clean("Nettoyer", "Tidy up", "🧹"), Trips("Itinéraires", "Trips", "🗺️"), Todo("À faire", "To do", "✅"),
    Random("Au hasard", "Surprise me", "🔀");

    val label: String get() = tr(fr, en)
}

private enum class LibTab(private val fr: String, private val en: String) {
    Lists("Listes", "Lists"), Places("Lieux", "Places"), Favorites("Favoris", "Favorites"), Recent("Récents", "Recent");

    val label: String get() = tr(fr, en)
}
private enum class ListOrder(private val fr: String, private val en: String) {
    Recent("Derniers ajouts en premier", "Latest additions first"), Default("Ordre de la bibliothèque", "Library order"),
    Fullest("Les plus remplies", "Fullest first"), Az("De A à Z", "A to Z");

    val label: String get() = tr(fr, en)
}

/** « 12 trouvailles · 5 lieux » */
fun countsLine(saves: Int, places: Int): String =
    if (saves == 0) tr("Vide pour l'instant", "Empty for now") else videos(saves) + if (places > 0) " · ${frNumber(places)} ${app.nutkin.core.plural(places, "lieu", "lieux", "place", "places")}" else ""

@Composable
fun HomeScreen(
    onOpen: (Long) -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
    onCollection: (Long) -> Unit,
    onAll: () -> Unit,
    onMap: (Long?) -> Unit,
    onTool: (HomeTool) -> Unit = {},
    onImport: () -> Unit = {},
) {
    val vm = appViewModel { HomeViewModel(it.repository, it.prefs) }
    val prefs = LocalContext.current.container.prefs
    val importState by LocalContext.current.container.importer.state.collectAsStateWithLifecycle()
    var importHidden by remember { mutableStateOf(prefs.importCardHidden) }
    val state by vm.state.collectAsStateWithLifecycle()
    val examplesCleared by vm.examplesCleared.collectAsStateWithLifecycle()
    val ui = LocalContext.current.uiPrefs
    // La carte se prépare en arrière-plan pendant qu'on est dans la bibliothèque : l'onglet Carte s'ouvre alors tout de suite.
    val warmContext = LocalContext.current
    val warmDark = !NK.light
    val nativeMap = app.nutkin.ui.map.LocalMapMode.current == app.nutkin.ui.map.MapMode.Native
    LaunchedEffect(Unit) {
        if (nativeMap && app.nutkin.core.Features.PLACES) {
            kotlinx.coroutines.delay(350)   // juste après la première image de l'accueil : la carte est prête avant qu'on y aille
            app.nutkin.ui.map.MapWebHost.warmUp(warmContext, warmDark)
        }
    }
    val flags = rememberSaveFlags()
    val actions = rememberSaveActions()
    val haptics = rememberHaptics()
    var tab by rememberSaveable { mutableStateOf(LibTab.Lists) }
    var order by rememberSaveable { mutableStateOf(ListOrder.Recent) }
    var ordering by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }
    var showHow by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<CollectionWithCount?>(null) }
    var editing by remember { mutableStateOf<CollectionWithCount?>(null) }
    var deleting by remember { mutableStateOf<CollectionWithCount?>(null) }
    var sharing by remember { mutableStateOf<Long?>(null) }
    val index = state.index
    val saves = state.saves.visible()
    val real = saves.filterNot { it.isExample }
    val hasExamples = saves.size != real.size
    val places: List<PlaceUi> = state.placeList.filterNot { it.saveId in UndoDeletes.hidden }
    val placesBySave = remember(places) { places.groupBy { it.collectionId } }
    val firstName = LocalContext.current.container.prefs.firstName.trim()
    val favorites = saves.filter { flags.favorite(it) }
    val todo = saves.count { !flags.done(it) }

    // étapes fêtées : une fois chacune, jamais pour des exemples
    var milestone by remember { mutableStateOf<Milestone?>(null) }
    val onMapCount = real.count { it.onMap }
    LaunchedEffect(state.loaded, real.size, onMapCount) {
        if (!state.loaded || milestone != null) return@LaunchedEffect
        Milestones.next(real.size, onMapCount, ui.celebrated)?.let { (m, keys) -> ui.celebrated = ui.celebrated + keys; milestone = m }
    }

    val steps = listOf(
        StartStep(tr("Créer ta réserve", "Set up your stash"), tr("Fait.", "Done."), true, null),
        StartStep(tr("Découvrir Nutkin", "Discover Nutkin"), tr("Fait : tu connais le geste.", "Done: you know the move."), true, null),
        StartStep(tr("Partage ta première vidéo", "Share your first video"), tr("Partager, puis Nutkin, depuis TikTok, Insta ou YouTube", "Share, then Nutkin, from TikTok, Insta or YouTube"), real.isNotEmpty()) { showHow = true },
        StartStep(tr("Essaie la carte", "Try the map"), tr("Tes lieux sur une vraie carte, jusqu'à la rue", "Your places on a real map, down to the street"), ui.mapVisited) { onMap(null) },
        StartStep(tr("Crée une playlist", "Create a playlist"), tr("Un voyage, un menu, un projet", "A trip, a menu, a project"), state.collections.any(::isUserPlaylist)) { creating = true },
    )
    val showChecklist = state.loaded && !ui.checklistDismissed
    val game by LocalContext.current.container.game.state.collectAsStateWithLifecycle()
    val gameStore = LocalContext.current.container.game
    // le coffre du jour : la même trouvaille toute la journée, qu'il soit ouvert ou non
    // la couverture de chaque playlist : ses propres images (y compris les trouvailles rangées « aussi » dedans)
    val covers = remember(saves, state.collections) {
        state.collections.associate { c -> c.id to coverSaves(saves.filter { it.collectionId == c.id || c.uid in it.alsoUids }) }
    }
    val rediscover = remember(saves, ui.rediscoverPick) { pickRediscovery(saves, ui) }
    LaunchedEffect(rediscover?.id) {
        val r = rediscover ?: return@LaunchedEffect
        val today = (System.currentTimeMillis() / DAY_MS).toString()
        if (!ui.rediscoverPick.startsWith("$today:")) ui.rediscoverPick = "$today:${r.id}"
    }
    val recapKey = app.nutkin.core.Game.recapKey()
    val story = remember(saves, index, places, recapKey) {
        recapKey?.let { key ->
            val points = places.filter { it.located }.groupBy({ it.saveId }, { it.lat!! to it.lon!! })
            weekStory(key, real, points, index, app.nutkin.core.Atlas.default)
        }?.takeIf { it.saves.size >= 2 }
    }
    var streakOpen by remember { mutableStateOf(false) }
    // « 5 adresses trouvées ! » : une vidéo récente à plusieurs lieux, fêtée une seule fois
    LaunchedEffect(places, real.size) {
        if (!state.loaded || Overlays.current != null) return@LaunchedEffect
        val fresh = real.filter { System.currentTimeMillis() - it.createdAt < 2 * DAY_MS && it.id.toString() !in ui.revealed }
        for (s in fresh) {
            val mine = places.filter { it.saveId == s.id }
            val located = mine.filter { it.located }
            if (located.size < 2 || mine.any { it.locating }) continue
            ui.revealed = (ui.revealed + s.id.toString()).takeLast(100)
            Overlays.current = Overlay.Reveal(located.map { RevealPin(it.name, it.lat!!, it.lon!!) }, index[s.collectionId]?.emoji ?: "📍", s.id)
            break
        }
    }
    val lists = when (order) {
        // la playlist qui vient de recevoir quelque chose en haut ; les vides ensuite, dans l'ordre de la bibliothèque
        ListOrder.Recent -> {
            val last = saves.groupBy { it.collectionId }.mapValues { (_, l) -> l.maxOf { it.createdAt } }
            state.collections.sortedByDescending { last[it.id] ?: Long.MIN_VALUE }
        }
        ListOrder.Default -> state.collections
        ListOrder.Fullest -> state.collections.sortedByDescending { it.count }
        ListOrder.Az -> state.collections.sortedBy { it.name.lowercase() }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topInset(), bottom = navBarClearance() + 64.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // en-tête : un grand titre, les comptes, la recherche
            item {
                Row(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp).enter(0, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            firstName.ifBlank { null }?.let { tr("Salut $it", "Hi $it") } ?: tr("Tes trouvailles", "Your finds"),
                            Modifier.semantics { heading() }, style = NkText.title1, color = NK.ink,
                        )
                        Text(
                            if (real.isEmpty()) tr("Ta réserve t'attend", "Your stash is waiting") else countsLine(real.size, real.count { it.hasPlace }),
                            style = NkText.body, color = NK.muted,
                        )
                    }
                    FlameChip(game.currentStreak(), { streakOpen = true }, Modifier.padding(end = 8.dp))
                    Box(
                        Modifier.size(48.dp).clip(NkShapes.pill).background(NK.surface).clickable(role = Role.Button, onClick = onSearch)
                            .semantics { contentDescription = tr("Chercher", "Search") },
                        contentAlignment = Alignment.Center,
                    ) { NkIcon("search", size = 24.dp, tint = NK.ink) }
                }
            }

            // cartes du moment : exemples, premiers pas, trouvaille qui resurgit, semaine
            if (examplesCleared && !hasExamples) item(key = "cleared") {
                NoticeCard(tr("Les exemples sont partis : place à tes vraies trouvailles.", "The examples are gone: make room for your real finds."), { vm.examplesCleared.value = false }, Modifier.padding(horizontal = 20.dp).animateItem())
            }
            val importBusy = importState.phase != app.nutkin.data.Importer.Phase.IDLE
            val chest = rediscover?.takeIf { real.isNotEmpty() }
            val challengeOpen = app.nutkin.core.Game.isWeekend() && !game.challengeDone() && real.any { it.hasPlace && !it.done }
            val hero = when {
                !state.loaded -> null
                importBusy -> "import"
                story != null && game.recapReady() -> "story"
                chest != null && game.chestReady() -> "chest"
                challengeOpen || (game.challengeDone() && app.nutkin.core.Game.isWeekend()) -> "challenge"
                chest != null -> "chest"
                real.isEmpty() && !importHidden -> "import"
                else -> null
            }
            if (hero != null) item(key = "hero-$hero") {
                val m = Modifier.padding(horizontal = 20.dp).animateItem().enter(140, 16.dp)
                when (hero) {
                    "import" -> ImportHomeCard(importState, onImport, { importHidden = true; prefs.importCardHidden = true }, m)
                    "story" -> StoryCard({ Overlays.current = Overlay.Recap(story!!) }, m)
                    "chest" -> ChestCard(
                        chest!!, index[chest.collectionId]?.emoji ?: "🌰", opened = !game.chestReady(),
                        onOpenChest = {
                            gameStore.update { it.openChest() }
                            ui.rediscovered = (ui.rediscovered.filterNot { it == chest.id.toString() } + chest.id.toString()).takeLast(200)
                            app.nutkin.data.Analytics.feature("chest")
                        },
                        onSee = { onOpen(chest.id) }, modifier = m,
                    )
                    else -> ChallengeCard(game.challengeDone(), { onTool(HomeTool.Todo) }, m)
                }
            }
            // départ déjà lancé : une fine barre, pas un bloc de plus
            val doneSteps = steps.count { it.done }
            if (showChecklist && doneSteps < steps.size) item(key = "start") {
                val next = steps.first { !it.done }
                StartProgress(doneSteps, steps.size, next.title, { next.onClick?.invoke() }, { ui.checklistDismissed = true }, Modifier.padding(horizontal = 20.dp).animateItem().enter(180, 14.dp))
            }

            // envies : les outils en pilules orangées
            if (saves.isNotEmpty()) item {
                LazyRow(Modifier.enter(140, 12.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(HomeTool.entries) { t ->
                        MoodPill(
                            t.emoji, t.label, { haptics.tick(); onTool(t) },
                            badge = if (t == HomeTool.Todo && todo > 0) frNumber(todo).take(3) else null,
                        )
                    }
                }
            }

            // les dernières, en polaroïds
            item {
                SectionTitle(tr("Les dernières", "Latest"), Modifier.padding(horizontal = 20.dp).enter(180, 12.dp), action = if (saves.isNotEmpty()) tr("Tout voir", "See all") else null, onAction = onAll)
            }
            item {
                if (!state.loaded) Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(3) { SkeletonCard(Modifier.width(150.dp), aspect = 0.74f) }
                }
                else if (saves.isEmpty()) EmptyRecent({ onAdd() }, { showHow = true }, vm::addExamples, Modifier.padding(horizontal = 20.dp).enter(240, 14.dp))
                else LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(saves.take(10), key = { _, it -> it.id }) { i, s ->
                        Polaroid(i, Modifier.width(148.dp).animateItem()) {
                            SaveCard(s, index, { onOpen(s.id) }, Modifier.fillMaxWidth(), onLongClick = { actions.open(s) }, aspect = 0.8f, delayMs = 240 + i * 60)
                        }
                    }
                }
            }

            // bibliothèque
            item { SectionLink(tr("Bibliothèque", "Library"), Modifier.padding(horizontal = 20.dp).enter(300, 12.dp), onClick = onAll) }
            item {
                LazyRow(Modifier.enter(340, 12.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { OutlineChip("", order != ListOrder.Recent, { ordering = true }, icon = "tune") }
                    items(LibTab.entries.filter { app.nutkin.core.Features.PLACES || it != LibTab.Places }) { t ->
                        OutlineChip(
                            t.label, tab == t, { tab = t },
                            count = when (t) { LibTab.Places -> places.size; LibTab.Favorites -> favorites.size; else -> null }?.takeIf { it > 0 },
                        )
                    }
                }
            }
            if (!state.loaded) items(4) { RichRowSkeleton() }
            else when (tab) {
                LibTab.Lists -> {
                    item {
                        RichRow(
                            "🔖", tr("Toutes mes trouvailles", "All my finds"), if (saves.isEmpty()) tr("Tes trouvailles arriveront ici", "Your finds will land here") else countsLine(saves.size, places.size),
                            onAll, Modifier.enter(380, 14.dp), onMenu = { sharing = 0L }, menuLabel = tr("Partager la bibliothèque", "Share the library"),
                        )
                    }
                    items(lists, key = { "c${it.id}" }) { c ->
                        RichRow(
                            c.emoji, c.name, countsLine(c.count, placesBySave[c.id]?.size ?: 0), { onCollection(c.id) },
                            Modifier.animateItem().enter(420 + lists.indexOf(c).coerceAtMost(8) * 50, 14.dp), onMenu = { menuFor = c },
                            menuLabel = tr("Options de ${c.name}", "Options for ${c.name}"),
                            leading = covers[c.id]?.takeIf { it.isNotEmpty() }?.let { pics -> { PlaylistCover(pics, c.emoji, 64.dp) } },
                        )
                    }
                    item {
                        RichRow(
                            "", tr("Nouvelle playlist", "New playlist"), tr("Un voyage, un menu, un projet", "A trip, a menu, a project"), { creating = true }, Modifier.enter(600, 14.dp),
                            leading = { DashedAddTile(Modifier.size(64.dp)) { creating = true } },
                        )
                    }
                }
                LibTab.Places -> {
                    if (places.isEmpty()) item {
                        EmptyState("📍", tr("Aucun lieu pour l'instant", "No places yet"), tr("Quand une vidéo cite des lieux, ils apparaissent ici et sur la carte, un par un.", "When a video mentions places, they show up here and on the map, one by one."))
                    }
                    items(places, key = { "p${it.key}" }) { p ->
                        RichRow(
                            p.category.emoji, p.name,
                            listOfNotNull(p.meta, index[p.collectionId]?.name).joinToString(" · "),
                            { if (p.located) onMap(p.saveId) else onOpen(p.saveId) },
                            Modifier.animateItem(),
                            trailing = { if (p.located) NkIcon("map", size = 20.dp, tint = NK.faint) },
                        )
                    }
                }
                LibTab.Favorites -> {
                    if (favorites.isEmpty()) item {
                        EmptyState("⭐", tr("Pas encore de favoris", "No favorites yet"), tr("Touche l'étoile d'une trouvaille pour la garder sous la main ici.", "Tap the star on a find to keep it handy here."))
                    }
                    items(favorites, key = { "f${it.id}" }) { s ->
                        SaveRow(s, index, { onOpen(s.id) }, Modifier.padding(horizontal = 20.dp).animateItem(), onLongClick = { actions.open(s) })
                    }
                }
                LibTab.Recent -> {
                    if (saves.isEmpty()) item { EmptyState("🕘", tr("Rien de récent", "Nothing recent"), tr("Ce que tu ranges arrive ici, le plus récent en haut.", "What you save lands here, newest on top.")) }
                    items(saves.take(20), key = { "r${it.id}" }) { s ->
                        SaveRow(s, index, { onOpen(s.id) }, Modifier.padding(horizontal = 20.dp).animateItem(), onLongClick = { actions.open(s) })
                    }
                }
            }
        }
    }
    MilestoneToast(
        milestone, { milestone = null },
        Modifier.padding(horizontal = 16.dp).padding(bottom = navBarClearance() - 12.dp),
        onAction = { milestone = null; onMap(null) },
    )
    SaveActionsHost(actions)
    if (ordering) NkSheet({ ordering = false }) {
        Text(tr("Ordre des listes", "List order"), style = NkText.title2, color = NK.ink)
        ListOrder.entries.forEach { o -> SheetAction(o.label + if (o == order) " ✓" else "", { order = o; ordering = false }) }
    }
    if (creating) CollectionEditorSheet(tr("Nouvelle playlist", "New playlist"), "", "🎬", tr("Créer", "Create"), { n, e, r -> vm.createCollection(n, e, r); creating = false }, { creating = false })
    menuFor?.let { c ->
        NkSheet({ menuFor = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                StickerTile(c.emoji, 52.dp)
                Column {
                    Text(c.name, style = NkText.title3, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(countsLine(c.count, placesBySave[c.id]?.size ?: 0), style = NkText.small, color = NK.muted)
                }
            }
            SheetAction(tr("Renommer", "Rename"), { editing = c; menuFor = null }, "✏️")
            SheetAction(tr("Changer l'emoji", "Change emoji"), { editing = c; menuFor = null }, "😀")
            SheetAction(tr("Ajout automatique et conditions", "Auto-add and conditions"), { editing = c; menuFor = null }, "⚡")
            SheetAction(tr("Partager", "Share"), { sharing = c.id; menuFor = null }, "📤")
            SheetAction(tr("Supprimer", "Delete"), { deleting = c; menuFor = null }, "🗑️", danger = true)
        }
    }
    editing?.let { c ->
        CollectionEditorSheet(
            tr("Modifier", "Edit"), c.name, c.emoji, tr("Enregistrer", "Save"), { n, e, r -> vm.editCollection(c.id, n, e, r); editing = null }, { editing = null },
            rules = app.nutkin.core.PlaylistRules.decode(c.rules),
        )
    }
    deleting?.let { c ->
        ConfirmSheet(tr("Supprimer « ${c.name} » ?", "Delete “${c.name}”?"), tr("Tes trouvailles ne sont pas supprimées : elles passent dans « En vrac ».", "Your finds aren't deleted: they move to “Unsorted”."), tr("Supprimer", "Delete"), { vm.deleteCollection(c.id); deleting = null }, { deleting = null })
    }
    if (streakOpen) StreakSheet { streakOpen = false }
    if (showHow) HowToSheet(state.collections.firstOrNull(), onAdd = { showHow = false; onAdd() }, onDismiss = { showHow = false })
    sharing?.let { id -> PlaylistShareSheet(id, onDismiss = { sharing = null }) }
}

/** État vide du « enregistré récemment » : tuile en pointillés avec un « + », texte, deux pistes. */
@Composable
private fun EmptyRecent(onAdd: () -> Unit, onHow: () -> Unit, onExamples: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        DashedAddTile(Modifier.size(width = 112.dp, height = 150.dp), size = 64.dp, onClick = onAdd)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("Rien de rangé pour l'instant", "Nothing saved yet"), style = NkText.title3, color = NK.ink)
            Text(tr("Ce que tu partages vers Nutkin apparaît ici.", "What you share to Nutkin shows up here."), style = NkText.body, color = NK.muted)
            PillLink(tr("Montre-moi comment", "Show me how"), onHow, Modifier.padding(top = 6.dp), outlined = true)
            PillLink(tr("Voir avec des exemples", "Try with examples"), onExamples, tone = NK.accentSoft)
        }
    }
}

/** Petite pilule d'action : 48 dp de zone tactile, 40 dp visibles. */
@Composable
private fun PillLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, tone: androidx.compose.ui.graphics.Color = NK.surface, outlined: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    Box(modifier.heightIn(min = 48.dp).pressScale(source, 0.95f).clickable(source, null, role = Role.Button, onClick = onClick), contentAlignment = Alignment.CenterStart) {
        Text(
            text,
            Modifier.clip(NkShapes.pill).then(
                if (outlined) Modifier.border(1.2.dp, NK.line, NkShapes.pill) else Modifier.background(tone),
            ).padding(horizontal = 16.dp, vertical = 10.dp),
            style = NkText.label, color = NK.ink,
        )
    }
}

/** Envie du moment (Décider, Au hasard…) : pilule orangée, emoji + libellé. */
@Composable
private fun MoodPill(emoji: String, label: String, onClick: () -> Unit, badge: String? = null) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.height(44.dp).pressScale(source, 0.94f).clip(NkShapes.pill).background(NK.accentSoft)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(start = 12.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(emoji, fontSize = 18.sp)
        Text(label, style = NkText.label, color = NK.ink, maxLines = 1)
        if (badge != null) Text(badge, Modifier.clip(NkShapes.pill).background(NK.accent).padding(horizontal = 7.dp, vertical = 1.dp), style = NkText.caption, color = NK.white)
    }
}

/** Titre de section en serif, avec un lien texte orange à droite. */
@Composable
private fun SectionTitle(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = NkText.title2, color = NK.ink)
        if (action != null) Text(
            action, Modifier.heightIn(min = 44.dp).clip(NkShapes.pill).clickable(role = Role.Button, onClick = onAction)
                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
            style = NkText.label, color = NK.accent,
        )
    }
}

/** Cadre de polaroïd, un peu penché (un coup à gauche, un coup à droite). */
@Composable
private fun Polaroid(i: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier.graphicsLayer { rotationZ = if (i % 2 == 0) -1.6f else 1.4f }
            .softShadow(NkShapes.tile, 8.dp).clip(NkShapes.tile).background(NK.paper).padding(start = 6.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
    ) { content() }
}
