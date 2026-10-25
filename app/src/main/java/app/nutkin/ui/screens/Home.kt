package app.nutkin.ui.screens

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
    Decide("Décider", "🎲"), Clean("Nettoyer", "🧹"), Trips("Voyages", "🧳"), Todo("À faire", "✅"), Random("Au hasard", "🔀"),
}

private enum class LibTab(val label: String) { Lists("Listes"), Places("Lieux"), Favorites("Favoris"), Recent("Récents") }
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
            // en-tête : logo, nom, « + »
            item {
                Row(Modifier.padding(start = 20.dp, end = 8.dp).enter(0, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LogoMark(36.dp, tone = NK.ink, ink = NK.onInk)
                    Spacer(Modifier.width(10.dp))
                    Text("Nutkin", Modifier.weight(1f).semantics { heading() }, style = NkText.title1, color = NK.ink)
                    NkIconButton("add", "Ajouter un lien", onAdd, style = IconButtonStyle.Plain)
                }
            }
            item { FakeSearch(onSearch, Modifier.padding(horizontal = 20.dp).enter(60, 12.dp)) }
            if (state.collections.isNotEmpty()) item {
                LazyRow(Modifier.enter(120, 12.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.collections.filter { it.count > 0 }.ifEmpty { state.collections }, key = { it.id }) { c ->
                        StickerPill(c.emoji, c.name, { onCollection(c.id) })
                    }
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

            // enregistré récemment
            item {
                Row(Modifier.padding(horizontal = 20.dp).enter(180, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionLink("Enregistré récemment", Modifier.weight(1f), onClick = if (saves.isNotEmpty()) onAll else null)
                    if (state.loaded && saves.isEmpty()) Box {
                        Text(
                            "Commencer", Modifier.heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically).clip(NkShapes.pill)
                                .clickable(role = Role.Button) { onAdd() }.background(NK.ink).padding(horizontal = 18.dp, vertical = 11.dp),
                            style = NkText.label, color = NK.onInk,
                        )
                        RedBadge("!", Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = 0.dp))
                    }
                }
            }
            item {
                if (!state.loaded) Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    repeat(3) { SkeletonCard(Modifier.width(150.dp), aspect = 0.74f) }
                }
                else if (saves.isEmpty()) EmptyRecent({ onAdd() }, { showHow = true }, vm::addExamples, Modifier.padding(horizontal = 20.dp).enter(240, 14.dp))
                else LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(saves.take(10), key = { it.id }) { s ->
                        SaveCard(s, index, { onOpen(s.id) }, Modifier.width(150.dp).animateItem(), onLongClick = { actions.open(s) }, aspect = 0.74f, delayMs = 240 + saves.indexOf(s) * 60)
                    }
                }
            }

            // outils
            item { Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(NK.line)) }
            item {
                LazyRow(Modifier.enter(260, 12.dp), contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(HomeTool.entries) { t ->
                        ToolTile(
                            t.emoji, t.label, { haptics.tick(); onTool(t) },
                            badge = if (t == HomeTool.Todo && todo > 0 && saves.isNotEmpty()) frNumber(todo).take(3) else null,
                        )
                    }
                }
            }
            item { Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(NK.line)) }

            // bibliothèque
            item { SectionLink("Bibliothèque", Modifier.padding(horizontal = 20.dp).enter(300, 12.dp), onClick = onAll) }
            item {
                LazyRow(Modifier.enter(340, 12.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { OutlineChip("", order != ListOrder.Default, { ordering = true }, icon = "tune") }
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
                            "🔖", "Tout ce que j'ai rangé", if (saves.isEmpty()) "Ton contenu enregistré apparaît ici" else countsLine(saves.size, places.size),
                            onAll, Modifier.enter(380, 14.dp), onMenu = { sharing = 0L }, menuLabel = "Partager la bibliothèque",
                        )
                    }
                    items(lists, key = { "c${it.id}" }) { c ->
                        RichRow(
                            c.emoji, c.name, countsLine(c.count, placesBySave[c.id]?.size ?: 0), { onCollection(c.id) },
                            Modifier.animateItem().enter(420 + lists.indexOf(c).coerceAtMost(8) * 50, 14.dp), onMenu = { menuFor = c },
                            menuLabel = "Options de ${c.name}",
                        )
                    }
                    item {
                        RichRow(
                            "", "Nouvelle playlist", "Un voyage, un menu, un projet", { creating = true }, Modifier.enter(600, 14.dp),
                            leading = { DashedAddTile(Modifier.size(64.dp)) { creating = true } },
                        )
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
        Fab("add", "Ajouter un lien", onAdd, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = navBarClearance() - 8.dp))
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

@Composable
private fun FakeSearch(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().height(56.dp).pressScale(source, 0.98f).clip(NkShapes.pill).background(NK.surface)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NkIcon("search", size = 24.dp, tint = NK.muted)
        Text("Cherche dans tes trouvailles…", style = NkText.bodyLg, color = NK.muted)
    }
}

/** État vide du « enregistré récemment » : tuile en pointillés avec un « + », texte, deux pistes. */
@Composable
private fun EmptyRecent(onAdd: () -> Unit, onHow: () -> Unit, onExamples: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
        DashedAddTile(Modifier.size(width = 112.dp, height = 150.dp), size = 64.dp, onClick = onAdd)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Tu n'as rien enregistré", style = NkText.title3, color = NK.ink)
            Text("Ce que tu partages vers Nutkin apparaît ici.", style = NkText.body, color = NK.muted)
            PillLink("Montre-moi comment", onHow, Modifier.padding(top = 6.dp), outlined = true)
            PillLink("Voir avec des exemples", onExamples, tone = NK.blueSoft)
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
