package app.nutkin.ui.screens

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

    init {
        // Les exemples s'effacent d'eux-mêmes dès qu'une vraie trouvaille arrive : ils ne prennent jamais la place des tiennes.
        viewModelScope.launch {
            repo.observeAll().collect { list ->
                if (list.any { it.isExample } && list.any { !it.isExample }) { Examples.remove(repo); examplesCleared.value = true }
            }
        }
    }

    fun addExamples() {
        if (addingExamples.value) return
        addingExamples.value = true
        viewModelScope.launch { runCatching { Examples.add(repo) }; addingExamples.value = false }
    }
    fun removeExamples() { viewModelScope.launch { Examples.remove(repo) } }
    fun createCollection(name: String, emoji: String) { viewModelScope.launch { repo.createCollection(name, emoji) } }
    fun editCollection(id: Long, name: String, emoji: String) { viewModelScope.launch { repo.editCollection(id, name, emoji) } }
    fun deleteCollection(id: Long) { viewModelScope.launch { repo.deleteCollection(id) } }
}

/** Outils de l'accueil (ronds) : chacun ouvre un écran dédié. */
enum class HomeTool(val label: String, val emoji: String) {
    Decide("Décider", "🎲"), Clean("Nettoyer", "🧹"), Trips("Itinéraires", "🗺️"), Todo("À faire", "✅"), Random("Au hasard", "🔀"),
}

private enum class LibTab(val label: String) { Lists("Playlists"), Places("Lieux"), Favorites("Favoris"), Recent("Récents") }
private enum class ListOrder(val label: String) { Default("Ordre de la bibliothèque"), Fullest("Les plus remplies"), Az("De A à Z") }

/** « 12 trouvailles · 5 lieux » */
fun countsLine(saves: Int, places: Int): String =
    if (saves == 0) "Vide pour l'instant" else videos(saves) + if (places > 0) " · ${frNumber(places)} ${if (places > 1) "lieux" else "lieu"}" else ""

@Composable
fun HomeScreen(
    onOpen: (Long) -> Unit,
    onSearch: () -> Unit,
    onAdd: () -> Unit,
    onCollection: (Long) -> Unit,
    onAll: () -> Unit,
    onMap: (Long?) -> Unit,
    onTool: (HomeTool) -> Unit = {},
) {
    val vm = appViewModel { HomeViewModel(it.repository, it.prefs) }
    val state by vm.state.collectAsStateWithLifecycle()
    val examplesCleared by vm.examplesCleared.collectAsStateWithLifecycle()
    val ui = LocalContext.current.uiPrefs
    // La carte se prépare en arrière-plan pendant qu'on est dans la bibliothèque : l'onglet Carte s'ouvre alors tout de suite.
    val warmContext = LocalContext.current
    val warmDark = !NK.light
    val nativeMap = app.nutkin.ui.map.LocalMapMode.current == app.nutkin.ui.map.MapMode.Native
    LaunchedEffect(Unit) {
        if (nativeMap && app.nutkin.core.Features.PLACES) {
            kotlinx.coroutines.delay(1_500)
            app.nutkin.ui.map.MapWebHost.warmUp(warmContext, warmDark, ui.mapQuality, ui.mapLook)
        }
    }
    val flags = rememberSaveFlags()
    val actions = rememberSaveActions()
    val haptics = rememberHaptics()
    var tab by rememberSaveable { mutableStateOf(LibTab.Lists) }
    var order by rememberSaveable { mutableStateOf(ListOrder.Default) }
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
    val savesByCollection = remember(saves) { saves.groupBy { it.collectionId } }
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
        StartStep("Découvrir Nutkin", "Fait : tu connais le geste.", true, null),
        StartStep("Partage ta première vidéo", "Partager, puis Nutkin, depuis TikTok, Insta ou YouTube", real.isNotEmpty()) { showHow = true },
        StartStep("Essaie la carte", "Tes lieux sur une vraie carte, jusqu'à la rue", ui.mapVisited) { onMap(null) },
        StartStep("Crée une playlist", "Un voyage, un menu, un projet", state.collections.any(::isUserPlaylist)) { creating = true },
    )
    val showChecklist = state.loaded && !ui.checklistDismissed
    val rediscover = remember(saves, ui.rediscoverPick) { pickRediscovery(saves, ui) }
    LaunchedEffect(rediscover?.id) {
        val r = rediscover ?: return@LaunchedEffect
        val today = (System.currentTimeMillis() / DAY_MS).toString()
        if (!ui.rediscoverPick.startsWith("$today:")) ui.rediscoverPick = "$today:${r.id}"
    }
    val recap = remember(saves, index) { weekRecap(saves, index) }
    val lists = when (order) {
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
                            firstName.ifBlank { null }?.let { "Salut $it" } ?: "Tes trouvailles",
                            Modifier.semantics { heading() }, style = NkText.title1, color = NK.ink,
                        )
                        Text(
                            if (real.isEmpty()) "Ta réserve t'attend" else countsLine(real.size, real.count { it.hasPlace }),
                            style = NkText.body, color = NK.muted,
                        )
                    }
                    Box(
                        Modifier.size(48.dp).clip(NkShapes.pill).background(NK.surface).clickable(role = Role.Button, onClick = onSearch)
                            .semantics { contentDescription = "Chercher" },
                        contentAlignment = Alignment.Center,
                    ) { NkIcon("search", size = 24.dp, tint = NK.ink) }
                }
            }

            // cartes du moment : exemples, premiers pas, trouvaille qui resurgit, semaine
            if (hasExamples) item(key = "examples") {
                ExamplesBanner(vm::removeExamples, Modifier.padding(horizontal = 20.dp).animateItem().enter(150, 12.dp))
            }
            if (examplesCleared && !hasExamples) item(key = "cleared") {
                NoticeCard("Les exemples sont partis : place à tes vraies trouvailles.", { vm.examplesCleared.value = false }, Modifier.padding(horizontal = 20.dp).animateItem())
            }
            if (showChecklist) item(key = "checklist") {
                StartChecklistCard(steps, { ui.checklistDismissed = true }, Modifier.padding(horizontal = 20.dp).animateItem().enter(160, 14.dp))
            }
            if (rediscover != null) item(key = "rediscover") {
                RediscoverCard(
                    rediscover, index,
                    onReview = { markRediscovered(ui, rediscover.id); onOpen(rediscover.id) },
                    onMove = { markRediscovered(ui, rediscover.id); actions.open(rediscover, SaveActionsState.Mode.Collection) },
                    onDismiss = { markRediscovered(ui, rediscover.id) },
                    modifier = Modifier.padding(horizontal = 20.dp).animateItem().enter(170, 14.dp),
                )
            }
            if (recap != null && !showChecklist) item(key = "recap") {
                WeekRecapCard(recap, onAll, Modifier.padding(horizontal = 20.dp).animateItem().enter(180, 14.dp))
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
                SectionTitle("Les dernières", Modifier.padding(horizontal = 20.dp).enter(180, 12.dp), action = if (saves.isNotEmpty()) "Tout voir" else null, onAction = onAll)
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

            // la bibliothèque : onglets en segments, playlists en grille de collages
            item {
                Row(Modifier.padding(start = 20.dp, end = 12.dp).enter(300, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Segments(
                        LibTab.entries.filter { app.nutkin.core.Features.PLACES || it != LibTab.Places }, tab, { tab = it },
                        label = { t -> t.label + when (t) { LibTab.Places -> places.size; LibTab.Favorites -> favorites.size; else -> 0 }.let { if (it > 0) " $it" else "" } },
                        modifier = Modifier.weight(1f),
                    )
                    if (tab == LibTab.Lists) Box(
                        Modifier.size(44.dp).clip(NkShapes.pill).clickable(role = Role.Button) { ordering = true }.semantics { contentDescription = "Ordre des listes" },
                        contentAlignment = Alignment.Center,
                    ) { NkIcon("tune", size = 22.dp, tint = if (order != ListOrder.Default) NK.accent else NK.muted) }
                }
            }
            if (!state.loaded) items(4) { RichRowSkeleton() }
            else when (tab) {
                LibTab.Lists -> {
                    val cells: List<GridCell> = listOf(GridCell.All) + lists.map { GridCell.Playlist(it) } + GridCell.New
                    items(cells.chunked(2), key = { row -> row.joinToString { it.key } }) { row ->
                        Row(Modifier.padding(horizontal = 20.dp).animateItem(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            row.forEach { cell ->
                                val m = Modifier.weight(1f)
                                when (cell) {
                                    GridCell.All -> PlaylistCard(
                                        "Tout", "🗂️", countsLine(saves.size, places.size), saves.take(4), index, onAll, m,
                                        onMenu = { sharing = 0L }, menuLabel = "Partager la bibliothèque",
                                    )
                                    is GridCell.Playlist -> PlaylistCard(
                                        cell.c.name, cell.c.emoji, countsLine(cell.c.count, placesBySave[cell.c.id]?.size ?: 0),
                                        savesByCollection[cell.c.id].orEmpty().take(4), index, { onCollection(cell.c.id) }, m,
                                        onMenu = { menuFor = cell.c }, menuLabel = "Options de ${cell.c.name}",
                                    )
                                    GridCell.New -> NewPlaylistCard({ creating = true }, m)
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                LibTab.Places -> {
                    if (places.isEmpty()) item {
                        EmptyState("📍", "Aucun lieu pour l'instant", "Quand une vidéo cite des lieux, ils apparaissent ici et sur la carte, un par un.")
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
                        EmptyState("⭐", "Pas encore de favoris", "Touche l'étoile d'une trouvaille pour la garder sous la main ici.")
                    }
                    items(favorites, key = { "f${it.id}" }) { s ->
                        SaveRow(s, index, { onOpen(s.id) }, Modifier.padding(horizontal = 20.dp).animateItem(), onLongClick = { actions.open(s) })
                    }
                }
                LibTab.Recent -> {
                    if (saves.isEmpty()) item { EmptyState("🕘", "Rien de récent", "Ce que tu ranges arrive ici, le plus récent en haut.") }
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
        Text("Ordre des listes", style = NkText.title2, color = NK.ink)
        ListOrder.entries.forEach { o -> SheetAction(o.label + if (o == order) " ✓" else "", { order = o; ordering = false }) }
    }
    if (creating) CollectionEditorSheet("Nouvelle playlist", "", "🎬", "Créer", { n, e -> vm.createCollection(n, e); creating = false }, { creating = false })
    menuFor?.let { c ->
        NkSheet({ menuFor = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                StickerTile(c.emoji, 52.dp)
                Column {
                    Text(c.name, style = NkText.title3, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(countsLine(c.count, placesBySave[c.id]?.size ?: 0), style = NkText.small, color = NK.muted)
                }
            }
            SheetAction("Renommer", { editing = c; menuFor = null }, "✏️")
            SheetAction("Changer l'emoji", { editing = c; menuFor = null }, "😀")
            SheetAction("Partager", { sharing = c.id; menuFor = null }, "📤")
            SheetAction("Supprimer", { deleting = c; menuFor = null }, "🗑️", danger = true)
        }
    }
    editing?.let { c -> CollectionEditorSheet("Modifier", c.name, c.emoji, "Enregistrer", { n, e -> vm.editCollection(c.id, n, e); editing = null }, { editing = null }) }
    deleting?.let { c ->
        ConfirmSheet("Supprimer « ${c.name} » ?", "Tes trouvailles ne sont pas supprimées : elles passent dans « En vrac ».", "Supprimer", { vm.deleteCollection(c.id); deleting = null }, { deleting = null })
    }
    if (showHow) HowToSheet(state.collections.firstOrNull(), onAdd = { showHow = false; onAdd() }, onDismiss = { showHow = false })
    sharing?.let { id -> PlaylistShareSheet(id, onDismiss = { sharing = null }) }
}

/** État vide du « enregistré récemment » : tuile en pointillés avec un « + », texte, deux pistes. */
@Composable
private fun EmptyRecent(onAdd: () -> Unit, onHow: () -> Unit, onExamples: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        DashedAddTile(Modifier.size(width = 112.dp, height = 150.dp), size = 64.dp, onClick = onAdd)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Rien de rangé pour l'instant", style = NkText.title3, color = NK.ink)
            Text("Ce que tu partages vers Nutkin apparaît ici.", style = NkText.body, color = NK.muted)
            PillLink("Montre-moi comment", onHow, Modifier.padding(top = 6.dp), outlined = true)
            PillLink("Voir avec des exemples", onExamples, tone = NK.accentSoft)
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

/** Case de la grille des playlists : « Tout », une playlist, ou « Nouvelle playlist ». */
private sealed class GridCell(val key: String) {
    data object All : GridCell("all")
    data class Playlist(val c: CollectionWithCount) : GridCell("c${c.id}")
    data object New : GridCell("new")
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

/** Onglets en segments : une piste crème, le segment choisi en blanc. */
@Composable
private fun <T> Segments(entries: List<T>, selected: T, onSelect: (T) -> Unit, label: (T) -> String, modifier: Modifier = Modifier) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).clip(NkShapes.pill).background(NK.surface).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        entries.forEach { e ->
            val on = e == selected
            val bgc by androidx.compose.animation.animateColorAsState(if (on) NK.paper else androidx.compose.ui.graphics.Color.Transparent, label = "seg")
            Text(
                label(e),
                Modifier.heightIn(min = 40.dp).clip(NkShapes.pill).background(bgc).clickable(role = Role.Tab) { onSelect(e) }
                    .semantics { this.selected = on }.wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 14.dp),
                style = NkText.label, color = if (on) NK.ink else NK.muted, maxLines = 1,
            )
        }
    }
}

/** Playlist en carte : collage de ses dernières vidéos (ou son emoji en grand), nom, comptes, menu. */
@Composable
private fun PlaylistCard(
    name: String, emoji: String, counts: String, thumbs: List<SaveEntity>, index: CollectionIndex, onClick: () -> Unit,
    modifier: Modifier = Modifier, onMenu: () -> Unit, menuLabel: String,
) {
    val source = remember { MutableInteractionSource() }
    Column(modifier.pressScale(source, 0.97f).clickable(source, null, role = Role.Button, onClick = onClick), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(NkShapes.card).background(NK.surface)) {
            when {
                thumbs.size >= 4 -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    thumbs.take(4).chunked(2).forEach { pair ->
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            pair.forEach { t -> Thumbnail(t, Modifier.weight(1f).fillMaxHeight(), emoji = index[t.collectionId]?.emoji, emojiSize = 22.dp) }
                        }
                    }
                }
                thumbs.isNotEmpty() -> Thumbnail(thumbs.first(), Modifier.fillMaxSize(), emoji = emoji)
                else -> Box(Modifier.fillMaxSize().background(NK.accentSoft), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 44.sp) }
            }
            if (thumbs.isNotEmpty()) Box(
                Modifier.align(Alignment.BottomStart).padding(8.dp).size(32.dp).clip(NkShapes.pill).background(NK.paper),
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 17.sp) }
        }
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f)) {
                Text(name, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(counts, style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                Modifier.size(36.dp).clip(NkShapes.pill).clickable(role = Role.Button, onClick = onMenu).semantics { contentDescription = menuLabel },
                contentAlignment = Alignment.Center,
            ) { NkIcon("more_horiz", size = 20.dp, tint = NK.muted) }
        }
    }
}

@Composable
private fun NewPlaylistCard(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DashedAddTile(Modifier.fillMaxWidth().aspectRatio(1f), size = 64.dp, onClick = onClick)
        Text("Nouvelle playlist", style = NkText.bodyStrong, color = NK.ink)
        Text("Un voyage, un menu, un projet", style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
