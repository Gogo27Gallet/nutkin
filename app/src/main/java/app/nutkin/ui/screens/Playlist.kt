package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.core.Platform
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.places.PlaceUi
import app.nutkin.ui.places.SaveFlags
import app.nutkin.ui.places.fold
import app.nutkin.ui.places.placesUi
import app.nutkin.ui.places.rememberSaveFlags
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class CollectionDetailViewModel(private val repo: SaveRepository, private val id: Long) : ViewModel() {
    /** id 0 : toutes les trouvailles. */
    val collection = repo.observeCollection(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val saves = (if (id == 0L) repo.observeAll() else repo.observeInCollection(id)).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val collections = repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val places = repo.placesUi().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    fun edit(name: String, emoji: String, rules: app.nutkin.core.PlaylistRules) { viewModelScope.launch { repo.editCollection(id, name, emoji, rules) } }
    fun delete(done: () -> Unit) { viewModelScope.launch { repo.deleteCollection(id); done() } }
}

enum class PlaylistTab(private val fr: String, private val en: String) {
    All("Tout", "All"), Favorites("Favoris", "Favorites"), Todo("À faire", "To do"), Done("Fait", "Done");

    val label: String get() = tr(fr, en)
}

/** Filtres de la playlist (puces à menu). */
data class PlaylistFilter(
    val query: String = "",
    val platform: Platform? = null,
    val city: String? = null,
    val date: DateRange? = null,
    val favorites: Boolean = false,
) {
    val active get() = query.isNotBlank() || platform != null || city != null || date != null || favorites
}

/** Applique onglet + filtres, en mémoire (une playlist tient en mémoire). */
fun List<SaveEntity>.applyPlaylist(
    tab: PlaylistTab, f: PlaylistFilter, flags: SaveFlags, places: Map<Long, List<PlaceUi>>, now: Long = System.currentTimeMillis(),
): List<SaveEntity> {
    val q = fold(f.query.trim())
    return filter { s ->
        when (tab) {
            PlaylistTab.All -> true
            PlaylistTab.Favorites -> flags.favorite(s)
            PlaylistTab.Todo -> !flags.done(s)
            PlaylistTab.Done -> flags.done(s)
        } &&
            (f.platform == null || s.platformEnum() == f.platform) &&
            (f.city == null || places[s.id].orEmpty().any { it.city == f.city }) &&
            (f.date == null || s.createdAt >= f.date.since(now)) &&
            (!f.favorites || flags.favorite(s)) &&
            (q.isEmpty() || listOf(s.title, s.caption, s.note, s.author, s.placeName, s.placeAddress).any { fold(it).contains(q) } ||
                places[s.id].orEmpty().any { fold(it.name + " " + it.city).contains(q) })
    }
}

private enum class Picker { Platform, City, Date, More }

/**
 * Une playlist : grand titre serif, actions (Ajouter, Décider, Nettoyer, Sélectionner, Partager), onglets
 * Tout / Favoris / À faire / Fait, recherche, filtres à menu, grille ou liste de cartes riches.
 */
@Composable
fun CollectionDetailScreen(
    id: Long,
    onBack: () -> Unit,
    onOpen: (Long) -> Unit,
    onTool: (HomeTool, Long) -> Unit = { _, _ -> },
    onAdd: () -> Unit = {},
    startTab: PlaylistTab = PlaylistTab.All,
) {
    val vm = appViewModel(key = "col-$id") { CollectionDetailViewModel(it.repository, id) }
    val collection by vm.collection.collectAsStateWithLifecycle()
    val saves by vm.saves.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val flags = rememberSaveFlags()
    val actions = rememberSaveActions()
    val selection = rememberSelection()
    val haptics = rememberHaptics()
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf(false) }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var filter by remember { mutableStateOf(PlaylistFilter()) }
    var grid by rememberSaveable { mutableStateOf(true) }
    var picker by remember { mutableStateOf<Picker?>(null) }
    val full = saves.orEmpty().visible()
    val index = collections.index()
    val allPlaces by vm.places.collectAsStateWithLifecycle()
    val placeList = remember(full, allPlaces) { val ids = full.mapTo(HashSet()) { it.id }; allPlaces.filter { it.saveId in ids } }
    val places = remember(placeList) { placeList.groupBy { it.saveId } }
    val cities = remember(placeList) { placeList.map { it.city }.filter { it.isNotBlank() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key } }
    val list = full.applyPlaylist(tab, filter, flags, places)
    val ui = LocalContext.current.uiPrefs
    val slug = collection?.slug.orEmpty()
    val words = app.nutkin.core.Playlists.keywords[slug].orEmpty()
    val name = if (id == 0L) tr("Toutes mes trouvailles", "All my finds") else collection?.name.orEmpty()
    val emoji = if (id == 0L) "🔖" else collection?.emoji ?: "📁"
    val doneCount = full.count { flags.done(it) }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(if (grid) 2 else 1),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = topBarInset(), bottom = bottomInset() + if (selection.active) 104.dp else 96.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(if (grid) 20.dp else 10.dp),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (selection.active) SelectionTopBar(selection, list.map { it.id }, Modifier.offset(x = (-8).dp))
                    else Row(Modifier.fillMaxWidth().offset(x = (-8).dp), verticalAlignment = Alignment.CenterVertically) {
                        NkIconButton("arrow_back", tr("Retour", "Back"), onBack, style = IconButtonStyle.Plain)
                        Spacer(Modifier.weight(1f))
                        Text(
                            tr("Sélectionner", "Select"), Modifier.heightIn(min = 48.dp).clip(NkShapes.pill)
                                .clickable(role = Role.Button) { list.firstOrNull()?.let { selection.start(it.id) } }
                                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp),
                            style = NkText.bodyStrong, color = NK.ink,
                        )
                        Box(Modifier.offset(x = 16.dp)) { NkIconButton("more_horiz", tr("Options de la playlist", "Playlist options"), { menu = true }, style = IconButtonStyle.Plain) }
                    }
                    // titre serif, sous-titre chiffré, autocollant
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            RevealText(name, NkText.serifTitle, NK.ink, Modifier.semantics { heading() })
                            Text(
                                listOfNotNull(
                                    countsLine(full.size, placeList.size),
                                    cities.size.takeIf { it > 1 }?.let { tr("$it villes", "$it cities") },
                                    doneCount.takeIf { it > 0 }?.let { if (it > 1) tr("$it faites", "$it done") else tr("1 faite", "1 done") },
                                ).joinToString(" · "),
                                style = NkText.body, color = NK.muted, modifier = Modifier.enter(150, 8.dp),
                            )
                            // ajout automatique : état et nombre de conditions ; touche pour les régler
                            if (id != 0L && collection != null) {
                                val r = remember(collection?.rules) { app.nutkin.core.PlaylistRules.decode(collection?.rules) }
                                val n = r.include.size + r.exclude.size
                                Text(
                                    if (!r.autoAdd) tr("Ajout automatique coupé", "Auto-add off") else tr("⚡ Ajout automatique", "⚡ Auto-add") + if (n > 0) tr(" · $n condition${if (n > 1) "s" else ""}", " · $n condition${if (n > 1) "s" else ""}") else "",
                                    Modifier.padding(top = 4.dp).clip(NkShapes.pill).background(if (r.autoAdd) NK.accentSoft else NK.surface)
                                        .clickable(role = Role.Button, onClickLabel = tr("Régler l'ajout automatique", "Set up auto-add")) { editing = true }
                                        .padding(horizontal = 10.dp, vertical = 5.dp).enter(200, 8.dp),
                                    style = NkText.caption, color = if (r.autoAdd) NK.accent else NK.muted,
                                )
                            }
                        }
                        Sticker(emoji, 84.dp, Modifier.rotate(8f).bob(3.dp, 4_200).enter(100))
                    }
                    // actions
                    Box(Modifier.bleed(20.dp)) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            item { OutlineChip(tr("Ajouter", "Add"), false, onAdd, icon = "add") }
                            item { OutlineChip(tr("Décider", "Decide"), false, { onTool(HomeTool.Decide, id) }, icon = "casino") }
                            item { OutlineChip(tr("Nettoyer", "Tidy up"), false, { onTool(HomeTool.Clean, id) }, icon = "cleaning_services") }
                            item { OutlineChip(tr("Sélectionner", "Select"), selection.active, { if (selection.active) selection.clear() else list.firstOrNull()?.let { selection.start(it.id) } }, icon = "check_circle") }
                            item { OutlineChip(tr("Partager", "Share"), false, { sharing = true }, icon = "ios_share") }
                            if (placeList.any { it.located }) item { OutlineChip(tr("Voyage", "Trip"), false, { onTool(HomeTool.Trips, id) }, icon = "luggage") }
                        }
                    }
                    PlaylistTabs(tab, { haptics.tick(); tab = it }, counts = PlaylistTab.entries.associateWith { t -> full.applyPlaylist(t, PlaylistFilter(), flags, places).size })
                    NkField(
                        filter.query, { filter = filter.copy(query = it) },
                        if (id == 0L) tr("Rechercher partout…", "Search everything…") else tr("Rechercher dans ${name.lowercase()}…", "Search in ${name}…"), icon = "search", label = tr("Rechercher dans la playlist", "Search the playlist"),
                        trailing = if (filter.query.isNotEmpty()) ({ NkIconButton("close", tr("Effacer", "Clear"), { filter = filter.copy(query = "") }, style = IconButtonStyle.Plain) }) else null,
                    )
                    Box(Modifier.bleed(20.dp)) {
                        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            item { OutlineChip("", filter.active, { picker = Picker.More }, icon = "tune") }
                            item { OutlineChip(filter.platform?.label ?: tr("Plateforme", "Platform"), filter.platform != null, { picker = Picker.Platform }, dropdown = true) }
                            if (cities.isNotEmpty()) item { OutlineChip(filter.city ?: tr("Lieu", "Place"), filter.city != null, { picker = Picker.City }, dropdown = true) }
                            item { OutlineChip(filter.date?.label ?: "Date", filter.date != null, { picker = Picker.Date }, dropdown = true) }
                            item { OutlineChip(tr("Favoris", "Favorites"), filter.favorites, { filter = filter.copy(favorites = !filter.favorites) }, icon = "star") }
                            item { OutlineChip("", false, { grid = !grid }, icon = if (grid) "view_agenda" else "grid_view") }
                        }
                    }
                    if (filter.active) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (list.isEmpty()) tr("Aucun résultat", "No results") else videos(list.size), Modifier.weight(1f), style = NkText.small, color = NK.muted)
                        Text(
                            tr("Tout effacer", "Clear all"), Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button) { filter = PlaylistFilter() }
                                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 10.dp),
                            style = NkText.label, color = NK.accent,
                        )
                    }
                }
            }
            if (id != 0L && words.isNotEmpty() && !ui.coachAutoSortSeen && collection != null && tab == PlaylistTab.All && !filter.active) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "coach") {
                    val tag = Demo.forGoal(slug).tag
                    CoachMark(
                        tr("Rangé d'après $tag", "Sorted by $tag"),
                        tr("Quand la légende d'une vidéo contient $tag ou « ${words.first()} », Nutkin te propose « ${collection!!.name} » au moment du partage. Tu as toujours le dernier mot.", "When a video's caption contains $tag or “${words.first()}”, Nutkin suggests “${collection!!.name}” when you share. You always have the last word."),
                        { ui.coachAutoSortSeen = true }, Modifier.animateItem(), emoji = "✨",
                        visual = { AutoSortChips(tag, collection!!.emoji, collection!!.name) },
                    )
                }
            }
            if (saves == null) items(4) { if (grid) SkeletonCard() else SkeletonRow() }
            if (saves != null && full.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EmptyState(
                            emoji, tr("Rien ici pour l'instant", "Nothing here yet"),
                            if (id == 0L) tr("Partage une vidéo vers Nutkin : elle arrive ici.", "Share a video to Nutkin: it lands here.")
                            else tr("Depuis TikTok, Insta ou YouTube : Partager, Nutkin, puis « ${collection?.name.orEmpty()} ».", "From TikTok, Insta or YouTube: Share, Nutkin, then “${collection?.name.orEmpty()}”."),
                        )
                        Box(Modifier.padding(top = 4.dp).enter(240)) {
                            if (collection != null) ShareDemo(height = 340.dp, emoji = collection!!.emoji, collection = collection!!.name, goalKey = slug.ifBlank { null })
                            else ShareDemo(height = 340.dp)
                        }
                    }
                }
            } else if (saves != null && list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                when {
                    filter.active -> EmptyState("🔎", tr("Rien avec ces filtres", "Nothing with these filters"), tr("Essaie un mot plus court ou enlève un filtre.", "Try a shorter word or remove a filter."), action = tr("Enlever les filtres", "Remove filters")) { filter = PlaylistFilter() }
                    tab == PlaylistTab.Favorites -> EmptyState("⭐", tr("Pas encore de favoris", "No favorites yet"), tr("Touche l'étoile d'une carte pour la retrouver ici.", "Tap the star on a card to find it here."))
                    tab == PlaylistTab.Done -> EmptyState("🏁", tr("Rien de fait pour l'instant", "Nothing done yet"), tr("Quand tu as testé une recette ou visité un lieu, marque-le « Fait ».", "Once you've tried a recipe or visited a place, mark it “Done”."))
                    else -> EmptyState("🎉", tr("Tout est fait", "All done"), tr("Bravo : il ne reste rien à faire dans cette playlist.", "Nice: nothing left to do in this playlist."))
                }
            }
            items(list, key = { it.id }) { s ->
                val ps = places[s.id].orEmpty()
                val onClick = { if (selection.active) selection.toggle(s.id) else onOpen(s.id) }
                val onLong = { if (selection.active) actions.open(s) else selection.start(s.id) }
                if (grid) RichSaveCard(
                    s, index, ps, flags.favorite(s), flags.done(s), { haptics.tick(); flags.toggleFavorite(s) }, onClick, onLong,
                    Modifier.animateItem(), delayMs = list.indexOf(s).coerceAtMost(8) * 50, selected = selection.isSelected(s.id),
                )
                else RichSaveRow(
                    s, index, ps, flags.favorite(s), flags.done(s), { haptics.tick(); flags.toggleFavorite(s) }, { haptics.success(); flags.toggleDone(s) },
                    onClick, onLong, Modifier.animateItem(), selected = selection.isSelected(s.id),
                )
            }
        }
        if (!selection.active) Fab("add", tr("Ajouter un lien", "Add a link"), onAdd, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = bottomInset() + 12.dp))
        SelectionActions(selection, full, bottom = bottomInset() + 8.dp)
    }
    SaveActionsHost(actions, undoBottom = bottomInset() + 12.dp)
    when (picker) {
        Picker.Platform -> NkSheet({ picker = null }) {
            Text(tr("Plateforme", "Platform"), style = NkText.title2, color = NK.ink)
            SheetAction(tr("Toutes", "All"), { filter = filter.copy(platform = null); picker = null }, "🌐")
            full.groupingBy { it.platformEnum() }.eachCount().entries.sortedByDescending { it.value }.forEach { (p, n) ->
                SheetAction("${p.label} · $n", { filter = filter.copy(platform = p); picker = null }, platformEmoji(p))
            }
        }
        Picker.City -> NkSheet({ picker = null }) {
            Text(tr("Lieu", "Place"), style = NkText.title2, color = NK.ink)
            SheetAction(tr("Partout", "Everywhere"), { filter = filter.copy(city = null); picker = null }, "🌍")
            cities.forEach { c -> SheetAction(c, { filter = filter.copy(city = c); picker = null }, "📍") }
        }
        Picker.Date -> NkSheet({ picker = null }) {
            Text(tr("Rangé quand ?", "Saved when?"), style = NkText.title2, color = NK.ink)
            SheetAction(tr("N'importe quand", "Anytime"), { filter = filter.copy(date = null); picker = null }, "🗓️")
            DateRange.entries.forEach { d -> SheetAction(d.label, { filter = filter.copy(date = d); picker = null }, "🕘") }
        }
        Picker.More -> NkSheet({ picker = null }) {
            Text(tr("Filtres", "Filters"), style = NkText.title2, color = NK.ink)
            SheetAction(if (grid) tr("Afficher en liste", "Show as list") else tr("Afficher en grille", "Show as grid"), { grid = !grid; picker = null }, if (grid) "📃" else "🔲")
            SheetAction(tr("Seulement les favoris", "Favorites only"), { filter = filter.copy(favorites = true); picker = null }, "⭐")
            if (filter.active) SheetAction(tr("Enlever tous les filtres", "Remove all filters"), { filter = PlaylistFilter(); picker = null }, "🧽")
        }
        null -> Unit
    }
    if (menu) NkSheet({ menu = false }) {
        SheetAction(tr("Partager la playlist", "Share the playlist"), { menu = false; sharing = true }, "📤")
        SheetAction(tr("Sélectionner des trouvailles", "Select finds"), { menu = false; full.firstOrNull()?.let { selection.start(it.id) } }, "☑️")
        if (id != 0L) {
            SheetAction(tr("Renommer ou changer l'emoji", "Rename or change emoji"), { menu = false; editing = true }, "✏️")
            SheetAction(tr("Supprimer la playlist", "Delete the playlist"), { menu = false; deleting = true }, "🗑️", danger = true)
        }
    }
    if (sharing) PlaylistShareSheet(id, onDismiss = { sharing = false })
    if (editing) CollectionEditorSheet(
        tr("Modifier", "Edit"), collection?.name.orEmpty(), collection?.emoji ?: "📁", tr("Enregistrer", "Save"), { n, e, r -> vm.edit(n, e, r); editing = false }, { editing = false },
        rules = app.nutkin.core.PlaylistRules.decode(collection?.rules),
    )
    if (deleting) ConfirmSheet(
        tr("Supprimer cette playlist ?", "Delete this playlist?"), tr("Tes trouvailles ne sont pas supprimées : elles passent dans « En vrac ».", "Your finds aren't deleted: they move to “Unsorted”."), tr("Supprimer", "Delete"),
        onConfirm = { deleting = false; vm.delete(onBack) }, onDismiss = { deleting = false },
    )
}

fun platformEmoji(p: Platform): String = when (p) {
    Platform.TikTok -> "🎵"
    Platform.Instagram -> "📸"
    Platform.YouTube -> "▶️"
    Platform.Web -> "🌐"
    else -> "🔗"
}

/** Onglets soulignés « Tout | Favoris | À faire | Fait ». */
@Composable
fun PlaylistTabs(tab: PlaylistTab, onTab: (PlaylistTab) -> Unit, modifier: Modifier = Modifier, counts: Map<PlaylistTab, Int> = emptyMap()) {
    Column(modifier.fillMaxWidth()) {
        Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            PlaylistTab.entries.forEach { t ->
                val on = t == tab
                val color by animateColorAsState(if (on) NK.ink else NK.faint, label = "tab")
                val bar by animateDpAsState(if (on) 28.dp else 0.dp, label = "tab-bar")
                Column(
                    Modifier.heightIn(min = 48.dp).clickable(role = Role.Tab) { onTab(t) }.semantics { selected = on },
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(t.label, style = NkText.title3, color = color)
                        counts[t]?.takeIf { it > 0 && t != PlaylistTab.All }?.let { Text("$it", style = NkText.small, color = color, modifier = Modifier.padding(bottom = 2.dp)) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.width(bar).height(3.dp).clip(NkShapes.pill).background(NK.ink))
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(NK.line))
    }
}

/** Puce de lieu : « 🍽️ Bonneville · Paris » (+N s'il y en a d'autres). */
@Composable
fun PlaceChip(places: List<PlaceUi>, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val p = places.firstOrNull() ?: return
    Row(
        modifier.clip(NkShapes.pill).background(if (onDark) NK.black.copy(alpha = 0.55f) else NK.surface).padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Sticker(p.category.emoji, 20.dp, outline = !onDark)
        Text(
            p.name + if (places.size > 1) " +${places.size - 1}" else "",
            style = NkText.caption.copy(fontSize = NkText.small.fontSize), color = if (onDark) NK.white else NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Carte riche (grille) : couverture, plateforme, étoile, coche « fait », titre, lieu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RichSaveCard(
    s: SaveEntity, collections: CollectionIndex, places: List<PlaceUi>, favorite: Boolean, done: Boolean,
    onFavorite: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, delayMs: Int = 0, selected: Boolean? = null,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val col = collections[s.collectionId]
    Column(
        modifier.enter(delayMs, 24.dp).pressScale(source, 0.97f)
            .combinedClickable(source, null, role = Role.Button, onClick = onClick, onLongClick = { haptics.success(); onLongClick() }, onLongClickLabel = tr("Sélectionner", "Select")),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f).clip(NkShapes.card).then(if (selected == true) Modifier.border(3.dp, NK.accent, NkShapes.card) else Modifier)) {
            Thumbnail(s, Modifier.fillMaxSize().graphicsLayer { alpha = if (done) 0.55f else 1f }, col?.emoji, 40.dp)
            Text(
                if (s.isExample) tr("Exemple", "Example") else s.platformEnum().label,
                Modifier.align(Alignment.TopStart).padding(10.dp).clip(NkShapes.pill)
                    .background(if (s.isExample) NK.accent else NK.black.copy(alpha = 0.6f)).padding(horizontal = 9.dp, vertical = 4.dp),
                style = NkText.caption, color = NK.white,
            )
            StarButton(favorite, onFavorite, Modifier.align(Alignment.TopEnd))
            if (done) Row(
                Modifier.align(Alignment.Center).clip(NkShapes.pill).background(NK.green).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) { NkIcon("check", size = 16.dp, tint = NK.white); Text(tr("Fait", "Done"), style = NkText.label, color = NK.white) }
            if (places.isNotEmpty()) PlaceChip(places, Modifier.align(Alignment.BottomStart).padding(8.dp).widthIn(max = 160.dp), onDark = true)
            if (selected != null) SelectionDot(selected, Modifier.align(Alignment.BottomEnd).padding(10.dp))
        }
        Text(s.displayTitle(), Modifier.padding(horizontal = 2.dp), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull(s.author.takeIf { it.isNotBlank() }, col?.let { "${it.emoji} ${it.name}" }).joinToString(" · "),
            Modifier.padding(horizontal = 2.dp), style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Ligne riche (liste) : vignette, titre, lieu, étoile et « fait » à portée de pouce. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RichSaveRow(
    s: SaveEntity, collections: CollectionIndex, places: List<PlaceUi>, favorite: Boolean, done: Boolean,
    onFavorite: () -> Unit, onDone: () -> Unit, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, selected: Boolean? = null,
) {
    val source = remember { MutableInteractionSource() }
    val col = collections[s.collectionId]
    Row(
        modifier.fillMaxWidth().pressScale(source, 0.98f).clip(NkShapes.card).background(if (selected == true) NK.accentSoft else NK.surface)
            .combinedClickable(source, null, role = Role.Button, onClick = onClick, onLongClick = onLongClick, onLongClickLabel = tr("Sélectionner", "Select"))
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Thumbnail(s, Modifier.size(68.dp, 84.dp).clip(NkShapes.thumb).graphicsLayer { alpha = if (done) 0.55f else 1f }, col?.emoji, 24.dp)
            if (selected != null) SelectionDot(selected, Modifier.align(Alignment.BottomEnd).padding(4.dp).size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.displayTitle(), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(s.platformEnum().label, s.author.takeIf { it.isNotBlank() }).joinToString(" · "), style = NkText.small, color = NK.muted, maxLines = 1)
            if (places.isNotEmpty()) PlaceChip(places)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            StarButton(favorite, onFavorite, plain = true)
            Box(
                Modifier.size(48.dp).clickable(role = Role.Checkbox, onClick = onDone).semantics { contentDescription = if (done) tr("Marquer à faire", "Mark as to do") else tr("Marquer comme fait", "Mark as done") },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.size(26.dp).clip(NkShapes.pill).background(if (done) NK.green else NK.canvas.copy(alpha = 0f)).border(2.dp, if (done) NK.green else NK.faint, NkShapes.pill),
                    contentAlignment = Alignment.Center,
                ) { if (done) NkIcon("check", size = 18.dp, tint = NK.white) }
            }
        }
    }
}

/** Étoile de favori : pleine et jaune quand c'est un favori. */
@Composable
fun StarButton(on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, plain: Boolean = false) {
    val tint by animateColorAsState(if (on) androidx.compose.ui.graphics.Color(0xFFFFC53D) else if (plain) NK.faint else NK.white, label = "star")
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(on) { if (on) { pop.snapTo(0.6f); pop.animateTo(1f, androidx.compose.animation.core.spring(0.4f, 400f)) } }
    Box(
        modifier.size(48.dp).clickable(role = Role.Checkbox, onClick = onClick).semantics { contentDescription = if (on) tr("Retirer des favoris", "Remove from favorites") else tr("Ajouter aux favoris", "Add to favorites"); selected = on },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(32.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(NkShapes.pill)
                .background(if (plain) NK.canvas.copy(alpha = 0f) else NK.black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) { Text(if (on) "★" else "☆", style = NkText.title3, color = tint) }
    }
}

/** Fait déborder un contenu défilant horizontal jusqu'aux bords de l'écran (malgré la marge de la grille). */
fun Modifier.bleed(h: androidx.compose.ui.unit.Dp) = this.then(
    Modifier.layout { m, c ->
        val extra = h.roundToPx() * 2
        val p = m.measure(c.copy(minWidth = (c.minWidth + extra).coerceAtLeast(0), maxWidth = if (c.hasBoundedWidth) c.maxWidth + extra else c.maxWidth))
        layout((p.width - extra).coerceAtLeast(0), p.height) { p.place(-extra / 2, 0) }
    },
)
