package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.core.Platform
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.Prefs
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.places.placesUi
import app.nutkin.ui.DateRange
import app.nutkin.ui.SortOrder
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class LibraryState(
    val saves: List<SaveEntity> = emptyList(),
    val collections: List<CollectionWithCount> = emptyList(),
    val loaded: Boolean = false,
    /** Tous les lieux (plusieurs par vidéo possibles). */
    val placeList: List<app.nutkin.ui.places.PlaceUi> = emptyList(),
) {
    // calculés une fois par état (et hors du fil principal, voir [libraryFlow]), pas à chaque lecture pendant l'affichage
    val index: CollectionIndex by lazy { collections.index() }
    val places by lazy { saves.filter { it.hasPlace } }
}

fun libraryFlow(repo: SaveRepository) =
    combine(repo.observeAll(), repo.observeCollections(), repo.placesUi()) { s, c, p -> LibraryState(s, c, true, p).also { it.index; it.places } }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)

/** « Comment ranger » : la démo du geste, et le plan B (coller un lien). Aussi rejouable depuis Profil. */
@Composable
fun HowToSheet(first: CollectionWithCount?, onAdd: (() -> Unit)?, onDismiss: () -> Unit) {
    // la démo attend que la feuille ait fini de monter : sinon elle recompose toute la maquette pendant l'ouverture
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(450); ready = true }
    NkSheet(onDismiss) {
        Text(tr("Comment ranger", "How to save"), style = NkText.title2, color = NK.ink)
        Text(tr("Depuis n'importe quelle app : Partager, Nutkin, ta playlist. La feuille se ferme seule, tu restes dans ta vidéo.", "From any app: Share, Nutkin, your playlist. The sheet closes by itself, you stay in your video."), style = NkText.body, color = NK.muted)
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
            if (first != null) ShareDemo(height = 380.dp, emoji = first.emoji, collection = first.name, goalKey = first.slug.ifBlank { null }, paused = !ready)
            else ShareDemo(height = 380.dp, paused = !ready)
        }
        if (onAdd != null) NkButton(tr("Coller un lien à la place", "Paste a link instead"), onAdd, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, icon = "content_paste")
    }
}

// ---------- Recherche (onglet) ----------

class SearchViewModel(private val repo: SaveRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val filters = MutableStateFlow(SearchFilters())
    val library: StateFlow<LibraryState> = libraryFlow(repo).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryState())

    /** Compat : la puce de playlist (Parcourir, suggestions). */
    fun setCollection(id: Long?) = filters.update { it.copy(collectionId = id) }
    fun clearAll() { query.value = ""; filters.value = SearchFilters() }

    @OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
    val results: StateFlow<List<SaveEntity>?> = searchResults(repo, query, filters, library)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
}

/**
 * Le texte libre passe par la recherche plein texte (FTS, rapide, au début des mots) ; opérateurs et puces
 * filtrent ensuite en mémoire, puis le tri s'applique. [scope] : ne garder qu'une playlist (recherche dans une playlist).
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
fun searchResults(
    repo: SaveRepository,
    query: Flow<String>,
    filters: Flow<SearchFilters>,
    library: Flow<LibraryState>,
    scope: Long? = null,
): Flow<List<SaveEntity>> {
    var searching = false
    // une recherche commencée compte une fois, et le texte tapé n'est pas relevé
    val typed = query.onEach { q -> if (q.isNotBlank() != searching) { searching = q.isNotBlank(); if (searching) app.nutkin.data.Analytics.feature("search") } }
    val parsed = typed.debounce(120).map { SearchQuery.parse(it) }.distinctUntilChanged()
    return combine(parsed, filters, library) { pq, f, lib ->
        val list = if (pq.text.isBlank()) lib.saves else searchLibrary(pq.text, lib)
        val scoped = if (scope == null || scope == 0L) list else list.filter { SearchQuery.inCollection(it, scope, lib.index) }
        SearchQuery.apply(scoped, pq, f, lib.index)
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)
}

/** Recherche tolérante dans tout ce qu'on sait d'une trouvaille, du titre aux paroles de la vidéo. */
private fun searchLibrary(text: String, lib: LibraryState): List<SaveEntity> {
    val places = lib.placeList.groupBy { it.saveId }
    return app.nutkin.core.FuzzySearch.rank(text, lib.saves) { s ->
        val names = lib.collections.filter { SearchQuery.inCollection(s, it.id, lib.index) }.joinToString(" ") { it.name }
        val where = places[s.id].orEmpty().joinToString(" ") { "${it.name} ${it.city} ${it.country} ${it.address}" }
        fun field(t: String, weight: Float) = app.nutkin.core.FuzzySearch.Field(t, weight)
        listOf(
            field(s.title, 1f), field("${s.placeName} $where", 0.95f), field(names, 0.8f), field(s.note, 0.8f), field(s.author, 0.8f),
            field(s.music, 0.75f), field(s.caption, 0.7f), field("${s.platform} ${s.placeAddress}", 0.5f), field(app.nutkin.core.Transcript.plain(s.transcript), 0.45f),
        )
    }
}

/** Plateformes présentes dans la bibliothèque : les plus utilisées ont leur puce, le reste va dans « Autres ». */
fun platformChips(all: List<SaveEntity>, max: Int = 5): Pair<List<Platform>, Set<Platform>> {
    val counts = all.groupingBy { Platform.fromName(it.platform) }.eachCount()
    val ordered = counts.entries.sortedByDescending { it.value }.map { it.key }
    if (ordered.size <= max + 1) return ordered to emptySet()
    return ordered.take(max) to ordered.drop(max).toSet()
}

@Composable
fun SearchScreen(onOpen: (Long) -> Unit) {
    val vm = appViewModel { SearchViewModel(it.repository) }
    val query by vm.query.collectAsStateWithLifecycle()
    val filters by vm.filters.collectAsStateWithLifecycle()
    val library by vm.library.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    val ui = LocalContext.current.uiPrefs
    val actions = rememberSaveActions()
    val selection = rememberSelection()
    val delete = rememberDeleter()
    val focus = remember { FocusRequester() }
    val index = library.index
    val browsing = query.isBlank() && !filters.changed
    val all = library.saves.visible()
    // suggestions tirées de ta bibliothèque : lieux les plus fréquents, hashtags, comptes, playlists remplies
    val placeHints = remember(all) { all.filter { it.hasPlace }.groupingBy { it.placeName }.eachCount().entries.sortedByDescending { it.value }.take(4).map { it.key } }
    val tagHints = remember(all) { SearchQuery.topTags(all, 3) }
    val authorHints = remember(all) { all.map { it.author.trim() }.filter { it.startsWith("@") }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(2).map { it.key } }
    val filledCollections = library.collections.filter { it.count > 0 }
    val parsed = remember(query) { SearchQuery.parse(query) }
    val spec = SearchQuery.serialize(query, filters, library.collections)
    val pinned = ui.pinnedSearches.any { it.equals(spec.trim(), ignoreCase = true) }
    fun open(id: Long) { if (query.isNotBlank()) ui.addRecentSearch(query); onOpen(id) }
    fun suggest(text: String) { vm.query.value = text; ui.addRecentSearch(text) }
    fun applyPinned(p: String) { vm.filters.value = SearchFilters(); vm.query.value = p }

    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = topInset(), bottom = navBarClearance() + if (selection.active) 80.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (selection.active) SelectionTopBar(selection, results?.visible().orEmpty().map { it.id }, Modifier.offset(x = (-8).dp))
                else RevealText(tr("Chercher", "Search"), NkText.title1, NK.ink, Modifier.semantics { heading() })
                NkField(
                    value = query, onValueChange = { vm.query.value = it }, placeholder = tr("Titre, #tag, @compte, lieu:…", "Title, #tag, @account, place:…"), icon = "search", label = tr("Recherche", "Search"),
                    modifier = Modifier.focusRequester(focus),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { ui.addRecentSearch(query) }),
                    trailing = if (query.isNotEmpty()) ({ NkIconButton("close", tr("Effacer", "Clear"), { vm.query.value = "" }, style = IconButtonStyle.Plain) }) else null,
                )
                if (parsed.hasOperators) Understood(parsed)
            }
        }
        item { FilterChips(filters, { vm.filters.value = it }, all, library.collections) }
        if (browsing) {
            if (ui.pinnedSearches.isNotEmpty()) {
                item { SectionHeader(tr("Recherches épinglées", "Pinned searches"), Modifier.padding(horizontal = 20.dp)) }
                item { ChipRow(ui.pinnedSearches, label = { it }, selected = { false }, onClick = { applyPinned(it) }, emoji = { "📌" }) }
            }
            if (ui.recentSearches.isNotEmpty()) {
                item { SectionHeader(tr("Recherches récentes", "Recent searches"), Modifier.padding(horizontal = 20.dp), action = tr("Effacer", "Clear"), onAction = { ui.recentSearches = emptyList() }) }
                item { ChipRow(ui.recentSearches, label = { it }, selected = { false }, onClick = { vm.query.value = it }, emoji = { "🕘" }) }
            }
            if (all.isNotEmpty()) {
                item { Text(tr("Essaie", "Try"), Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = NkText.title3, color = NK.ink) }
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(placeHints) { NkChip(it, false, { suggest(tr("lieu:", "place:") + quoteIfNeeded(it)) }, emoji = "📍") }
                        items(tagHints) { NkChip(it, false, { suggest(it) }, emoji = "🏷️") }
                        items(authorHints) { NkChip(it, false, { suggest(it) }, emoji = "👤") }
                        item { NkChip(tr("Avec une note", "With a note"), false, { vm.filters.update { f -> f.copy(withNote = true) } }, emoji = "📝") }
                    }
                }
                item { SearchTips(Modifier.padding(horizontal = 20.dp)) { vm.query.value = (query.trim() + " " + it).trim() } }
            }
            if (all.isEmpty() && library.loaded) item {
                Text(
                    tr("Rien à chercher pour l'instant. Dès que tu ranges des vidéos, un mot de la légende, un lieu ou un compte suffit pour les retrouver.", "Nothing to search yet. Once you save videos, a word from the caption, a place or an account is enough to find them."),
                    Modifier.padding(horizontal = 20.dp), style = NkText.body, color = NK.muted,
                )
            }
            item { Text(tr("Parcourir", "Browse"), Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = NkText.title3, color = NK.ink) }
            item {
                Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    library.collections.chunked(2).forEachIndexed { r, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEachIndexed { i, c ->
                                val source = remember { MutableInteractionSource() }
                                Column(
                                    Modifier.weight(1f).enter(r * 80 + i * 40, 18.dp).pressScale(source, 0.97f).clip(NkShapes.card).background(NK.surface)
                                        .clickable(source, null, role = Role.Button) { vm.setCollection(c.id) }.padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(c.emoji, style = NkText.title1)
                                    Column {
                                        Text(c.name, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(if (c.count == 0) tr("Vide", "Empty") else videos(c.count), style = NkText.small, color = NK.muted)
                                    }
                                }
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            return@LazyColumn
        }
        val list = results?.visible()
        if (list == null) {
            items(4) { SkeletonRow(Modifier.padding(horizontal = 20.dp)) }
            return@LazyColumn
        }
        // nombre de résultats, épingler, tout effacer
        item {
            Row(Modifier.padding(start = 20.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (list.isEmpty()) tr("Aucun résultat", "No results") else videos(list.size) + if (list.size > 1) tr(" trouvées", " found") else tr(" trouvée", " found"),
                    Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, style = NkText.small, color = NK.muted,
                )
                SmallAction(if (pinned) tr("Épinglée", "Pinned") else tr("Épingler", "Pin"), if (pinned) "📌" else "📍") { ui.togglePinned(spec) }
                SmallAction(tr("Tout effacer", "Clear all"), null) { vm.clearAll() }
            }
        }
        if (list.isEmpty()) {
            item {
                NoResults(
                    query = query, filtered = filters.active || parsed.hasOperators,
                    hints = (placeHints.map { tr("lieu:", "place:") + quoteIfNeeded(it) } + tagHints + filledCollections.map { it.name }).filterNot { it.equals(query, true) }.distinct().take(6),
                    onHint = { h -> val c = filledCollections.firstOrNull { it.name == h }; if (c != null) { vm.query.value = ""; vm.setCollection(c.id) } else suggest(h) },
                    onClearFilters = { vm.clearAll() },
                )
            }
        } else {
            if (!ui.coachSwipeSeen) item(key = "coach") {
                CoachMark(
                    tr("Glisse pour aller plus vite", "Swipe to go faster"), tr("Vers la droite : changer de playlist. Vers la gauche : supprimer, avec « Annuler » juste après. Appui long : en choisir plusieurs.", "Right: change playlist. Left: delete, with “Undo” right after. Long press: pick several."),
                    { ui.coachSwipeSeen = true }, Modifier.padding(horizontal = 20.dp).animateItem(), emoji = "👆",
                )
            }
            items(list, key = { it.id }) { s ->
                SwipeSaveRow(
                    s, index, { if (selection.active) selection.toggle(s.id) else open(s.id) },
                    onMove = { actions.open(s, SaveActionsState.Mode.Collection) },
                    onDelete = { delete(s) },
                    modifier = Modifier.padding(horizontal = 20.dp).animateItem(),
                    onLongClick = { if (selection.active) actions.open(s) else selection.start(s.id) }, delayMs = list.indexOf(s).coerceAtMost(8) * 40, highlight = parsed.text,
                    selected = selection.isSelected(s.id), longClickLabel = if (selection.active) "Actions" else tr("Sélectionner", "Select"),
                )
            }
        }
    }
    SelectionActions(selection, all, bottom = navBarClearance() - 12.dp)
    }
    SaveActionsHost(actions)
}

private fun quoteIfNeeded(v: String) = if (v.any { it.isWhitespace() }) "\"$v\"" else v

/** Petite action texte (48 dp de zone tactile). */
@Composable
private fun SmallAction(label: String, emoji: String?, onClick: () -> Unit) {
    Row(
        Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (emoji != null) Text(emoji, style = NkText.small)
        Text(label, style = NkText.label, color = NK.accent)
    }
}

/** Ce que Nutkin a compris des opérateurs tapés (« 📍 Lisbonne · #brunch »). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Understood(q: ParsedQuery) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(tr("Je cherche", "I'm looking for"), style = NkText.small, color = NK.muted, modifier = Modifier.padding(vertical = 4.dp))
        q.understood().forEach {
            Text(it, Modifier.clip(NkShapes.pill).background(NK.accentSoft).padding(horizontal = 10.dp, vertical = 4.dp), style = NkText.small, color = NK.accent)
        }
        if (q.text.isNotBlank()) Text(tr("« ${q.text} »", "“${q.text}”"), Modifier.padding(vertical = 4.dp), style = NkText.small, color = NK.ink)
    }
}

/** Les opérateurs, en exemples qu'on touche pour les ajouter au champ. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchTips(modifier: Modifier = Modifier, onInsert: (String) -> Unit) {
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("Astuces de recherche", "Search tips"), style = NkText.bodyStrong, color = NK.ink)
        Text(tr("Combine-les avec des mots : « pâtes #recette @cuisinefacile ».", "Combine them with words: “pasta #recipe @easycooking”."), style = NkText.small, color = NK.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("#tag", tr("@compte", "@account"), tr("lieu:", "place:"), "playlist:", tr("plateforme:", "platform:"), tr("avec:note", "with:note"), tr("date:7j", "date:7d"), tr("tri:az", "sort:az")).forEach { t ->
                Text(
                    t, Modifier.heightIn(min = 40.dp).clip(NkShapes.pill).background(NK.paper).clickable(role = Role.Button) { onInsert(if (t == "#tag" || t == tr("@compte", "@account")) t.take(1) else t) }
                        .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp),
                    style = NkText.label, color = NK.ink,
                )
            }
        }
    }
}

private enum class FilterPicker { Sort, Date, Playlist }

/** Puces de filtres : tri, date, playlist, avec lieu, avec note, plateformes présentes (+ « Autres »). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterChips(filters: SearchFilters, onChange: (SearchFilters) -> Unit, all: List<SaveEntity>, collections: List<CollectionWithCount>, showPlaylist: Boolean = true) {
    var picker by remember { mutableStateOf<FilterPicker?>(null) }
    val (main, others) = remember(all) { platformChips(all) }
    val col = collections.firstOrNull { it.id == filters.collectionId }
    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { NkChip(tr("Tri : ${filters.sort.label}", "Sort: ${filters.sort.label}"), filters.sort != SortOrder.Recent, { picker = FilterPicker.Sort }, emoji = "↕️") }
        item { NkChip(filters.date?.label ?: "Date", filters.date != null, { picker = FilterPicker.Date }, emoji = "🗓️") }
        if (showPlaylist) item { NkChip(col?.name ?: "Playlist", col != null, { picker = FilterPicker.Playlist }, emoji = col?.emoji ?: "🗂️") }
        item { NkChip(tr("Avec lieu", "With a place"), filters.withPlace, { onChange(filters.copy(withPlace = !filters.withPlace)) }, emoji = "📍") }
        item { NkChip(tr("Avec note", "With a note"), filters.withNote, { onChange(filters.copy(withNote = !filters.withNote)) }, emoji = "📝") }
        items(main) { p -> NkChip(p.label, p in filters.platforms, { onChange(filters.copy(platforms = if (p in filters.platforms) filters.platforms - p else filters.platforms + p)) }) }
        if (others.isNotEmpty()) item { NkChip(tr("Autres", "Others"), filters.others.isNotEmpty(), { onChange(filters.copy(others = if (filters.others.isEmpty()) others else emptySet())) }, count = others.size) }
    }
    when (picker) {
        FilterPicker.Sort -> NkSheet({ picker = null }) {
            Text(tr("Trier", "Sort"), style = NkText.title2, color = NK.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SortOrder.entries.forEach { o -> NkChip(o.label, o == filters.sort, { onChange(filters.copy(sort = o)); picker = null }) }
            }
        }
        FilterPicker.Date -> NkSheet({ picker = null }) {
            Text(tr("Rangé quand ?", "Saved when?"), style = NkText.title2, color = NK.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NkChip(tr("N'importe quand", "Anytime"), filters.date == null, { onChange(filters.copy(date = null)); picker = null })
                DateRange.entries.forEach { d -> NkChip(d.label, d == filters.date, { onChange(filters.copy(date = d)); picker = null }) }
            }
        }
        FilterPicker.Playlist -> NkSheet({ picker = null }) {
            Text(tr("Dans quelle playlist ?", "Which playlist?"), style = NkText.title2, color = NK.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NkChip(tr("Toutes", "All"), filters.collectionId == null, { onChange(filters.copy(collectionId = null)); picker = null })
                collections.forEach { c -> NkChip(c.name, c.id == filters.collectionId, { onChange(filters.copy(collectionId = c.id)); picker = null }, emoji = c.emoji, count = c.count) }
            }
        }
        null -> Unit
    }
}

/** Aucun résultat : on dit ce qu'on a cherché, et on propose des pistes tirées de ta bibliothèque. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NoResults(query: String, filtered: Boolean, hints: List<String>, onHint: (String) -> Unit, onClearFilters: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 36.dp, start = 28.dp, end = 28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("🔎", style = NkText.hero, modifier = Modifier.enter().bob(3.dp, 3_200))
        Text(if (query.isBlank()) tr("Rien avec ces filtres", "Nothing with these filters") else tr("Rien pour « ${query.trim()} »", "Nothing for “${query.trim()}”"), style = NkText.title2, color = NK.ink, textAlign = TextAlign.Center, modifier = Modifier.enter(80).semantics { liveRegion = LiveRegionMode.Polite })
        Text(
            if (filtered) tr("Enlève un filtre, ou essaie un mot plus court : la recherche lit le début des mots.", "Remove a filter, or try a shorter word: search reads the start of words.")
            else tr("Essaie un mot plus court, un lieu, ou un mot de ta note : la recherche lit le début des mots.", "Try a shorter word, a place, or a word from your note: search reads the start of words."),
            style = NkText.body, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(140),
        )
        if (filtered) NkButton(tr("Enlever les filtres", "Remove filters"), onClearFilters, size = ButtonSize.Md, variant = ButtonVariant.Secondary, modifier = Modifier.enter(180))
        if (hints.isNotEmpty()) {
            Text(tr("Essaie plutôt", "Try instead"), style = NkText.label, color = NK.muted, modifier = Modifier.padding(top = 8.dp).enter(200))
            FlowRow(Modifier.enter(240), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                hints.forEach { NkChip(it, false, { onHint(it) }) }
            }
        }
    }
}
