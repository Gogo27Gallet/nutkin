package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.MetaStatus
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.places.PlaceUi
import app.nutkin.ui.places.fold
import app.nutkin.ui.places.placesUi
import app.nutkin.ui.places.rememberSaveFlags
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.random.Random

/** Données communes des outils : trouvailles d'une playlist (0 = toutes), playlists. */
class ToolsViewModel(repo: SaveRepository, private val collectionId: Long) : ViewModel() {
    val saves: StateFlow<List<SaveEntity>?> = (if (collectionId == 0L) repo.observeAll() else repo.observeInCollection(collectionId))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val collections: StateFlow<List<CollectionWithCount>> = repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val places: StateFlow<List<PlaceUi>> = repo.placesUi().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
}

private fun List<PlaceUi>.of(saves: List<SaveEntity>): List<PlaceUi> { val ids = saves.mapTo(HashSet()) { it.id }; return filter { it.saveId in ids } }

@Composable
private fun ToolHeader(title: String, subtitle: String, emoji: String, onBack: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = topBarInset()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.offset(x = (-8).dp)) { NkIconButton("arrow_back", tr("Retour", "Back"), onBack, style = IconButtonStyle.Plain) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                RevealText(title, NkText.serifTitle, NK.ink, Modifier.semantics { heading() })
                Text(subtitle, style = NkText.body, color = NK.muted)
            }
            Sticker(emoji, 72.dp, Modifier.graphicsLayer { rotationZ = -8f })
        }
    }
}

private fun scopeName(id: Long, collections: List<CollectionWithCount>) =
    if (id == 0L) tr("toute ta bibliothèque", "your whole library") else collections.firstOrNull { it.id == id }?.let { tr("« ${it.name} »", "“${it.name}”") } ?: tr("cette playlist", "this playlist")

// ---------- Décider ----------

/**
 * « Décider » : Nutkin tire au sort une trouvaille (à faire) de la playlist, avec un petit mélange de cartes.
 * Il se contente de trouver la vidéo : « Ouvrir la fiche » mène à sa page (nom, ouvrir dans TikTok…), « Autre » relance,
 * « C'est fait » la coche et relance.
 */
@Composable
fun DecideScreen(collectionId: Long, onBack: () -> Unit, onOpen: (Long) -> Unit, seed: Long? = null) {
    val vm = appViewModel(key = "tools-$collectionId") { ToolsViewModel(it.repository, collectionId) }
    val saves by vm.saves.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val flags = rememberSaveFlags()
    val haptics = rememberHaptics()
    val reduced = LocalReducedMotion.current
    var onlyTodo by remember { mutableStateOf(true) }
    val all = saves.orEmpty().visible()
    val pool = all.filter { !onlyTodo || !flags.done(it) }
    val index = collections.index()
    val allPlaces by vm.places.collectAsStateWithLifecycle()
    val places = remember(all, allPlaces) { allPlaces.of(all).groupBy { it.saveId } }
    val random = remember { Random(seed ?: System.nanoTime()) }
    var shown by remember { mutableStateOf<SaveEntity?>(null) }
    var spinning by remember { mutableStateOf(false) }
    var roll by remember { mutableIntStateOf(0) }
    var celebrate by remember { mutableIntStateOf(0) }
    val wobble = remember { Animatable(0f) }

    LaunchedEffect(roll, pool.size) {
        if (pool.isEmpty()) { shown = null; return@LaunchedEffect }
        if (roll == 0 && shown != null && shown!!.id in pool.map { it.id }) return@LaunchedEffect
        val pick = pool[random.nextInt(pool.size)]
        if (!reduced && pool.size > 1) {
            spinning = true
            // le mélange ralentit, comme une roue qui s'arrête
            var wait = 45L
            repeat(12) { i ->
                shown = pool[(random.nextInt(pool.size) + i) % pool.size]
                haptics.tick()
                launch { wobble.snapTo(if (i % 2 == 0) -1f else 1f); wobble.animateTo(0f, spring(0.4f, Spring.StiffnessMedium)) }
                delay(wait); wait = (wait * 1.22f).toLong()
            }
        }
        shown = pick
        spinning = false
        haptics.success()
        celebrate++
    }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ToolHeader(tr("Décider", "Decide"), tr("Au hasard parmi ${videos(pool.size)} de ${scopeName(collectionId, collections)}", "Random pick from ${videos(pool.size)} in ${scopeName(collectionId, collections)}"), "🎲", onBack)
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineChip(tr("À faire seulement", "To do only"), onlyTodo, { onlyTodo = !onlyTodo; roll++ }, icon = "task_alt")
                OutlineChip(tr("Tout", "All"), !onlyTodo, { onlyTodo = false; roll++ })
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 36.dp), contentAlignment = Alignment.Center) {
                val s = shown
                if (saves != null && pool.isEmpty()) EmptyState(
                    "🎉", if (all.isEmpty()) tr("Rien à tirer au sort", "Nothing to pick from") else tr("Tout est fait", "All done"),
                    if (all.isEmpty()) tr("Range quelques trouvailles ici, puis reviens décider.", "Save a few finds here, then come back to decide.") else tr("Il ne reste rien à faire ici. Montre tout pour retenter ta chance.", "Nothing left to do here. Show everything to try your luck again."),
                    action = if (all.isNotEmpty()) tr("Tirer parmi tout", "Pick from everything") else null, onAction = { onlyTodo = false; roll++ },
                )
                else if (s != null) {
                    // pile de cartes derrière, la carte tirée devant
                    repeat(2) { k ->
                        Box(
                            Modifier.fillMaxWidth(0.86f).aspectRatio(0.72f).graphicsLayer {
                                rotationZ = if (k == 0) -7f else 6f; translationY = 10.dp.toPx() * (k + 1); alpha = 0.6f
                            }.clip(NkShapes.sheet).background(NK.surfaceDeep),
                        )
                    }
                    Column(
                        Modifier.fillMaxWidth().graphicsLayer { rotationZ = wobble.value * 6f; translationX = wobble.value * 14.dp.toPx() }
                            .softShadow(NkShapes.sheet, 18.dp).clip(NkShapes.sheet).background(NK.paper)
                            .clickable(enabled = !spinning, role = Role.Button, onClickLabel = tr("Ouvrir", "Open")) { onOpen(s.id) }
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(0.95f)) {
                            Thumbnail(s, Modifier.fillMaxSize(), index[s.collectionId]?.emoji, 64.dp)
                            if (!spinning) places[s.id]?.let { PlaceChip(it, Modifier.align(Alignment.BottomStart).padding(10.dp), onDark = true) }
                        }
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s.displayTitle(), style = NkText.title3, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(s.platformEnum().label, index[s.collectionId]?.let { "${it.emoji} ${it.name}" }).joinToString(" · "),
                                style = NkText.small, color = NK.muted, maxLines = 1,
                            )
                        }
                    }
                }
                ConfettiBurst(celebrate.takeIf { it > 0 }, Modifier.matchParentSize(), origin = Offset(0.5f, 0.3f), count = 36)
            }
            val s = shown
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = bottomInset()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NkButton(tr("Ouvrir la fiche", "Open details"), { s?.let { onOpen(it.id) } }, full = true, enabled = s != null && !spinning, icon = "north_east")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    NkButton(tr("Autre", "Another"), { roll++ }, variant = ButtonVariant.Secondary, size = ButtonSize.Md, icon = "shuffle", enabled = !spinning && pool.size > 1, modifier = Modifier.weight(1f))
                    NkButton(tr("C'est fait", "Done it"), { s?.let { flags.setDone(it, true) }; roll++ }, variant = ButtonVariant.Secondary, size = ButtonSize.Md, icon = "check", enabled = s != null && !spinning, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

// ---------- Nettoyer ----------

/** Pourquoi une trouvaille est proposée au ménage. */
data class CleanItem(val save: SaveEntity, val reason: String, val emoji: String)

/**
 * Ce qui mérite d'abord un coup d'œil : exemples, doublons (même titre ou même lien à peu de chose près), liens morts,
 * trouvailles anciennes jamais faites. Ensuite toutes les autres trouvailles pas encore passées en revue : la pile n'est
 * vide que quand on a tout trié (ce qu'on garde ne revient plus).
 */
fun cleanCandidates(saves: List<SaveEntity>, kept: Set<String>, done: (SaveEntity) -> Boolean, now: Long = System.currentTimeMillis()): List<CleanItem> {
    val out = LinkedHashMap<Long, CleanItem>()
    saves.filter { it.isExample }.forEach { out[it.id] = CleanItem(it, tr("Exemple", "Example"), "🧪") }
    val byTitle = saves.filter { it.displayTitle().length >= 6 }.groupBy { fold(it.displayTitle()).filter(Char::isLetterOrDigit) }
    byTitle.values.filter { it.size > 1 }.forEach { g -> g.sortedBy { it.createdAt }.drop(1).forEach { out.putIfAbsent(it.id, CleanItem(it, tr("Doublon possible", "Possible duplicate"), "👯")) } }
    saves.filter { it.metaStatus == MetaStatus.FAILED && it.thumbnailUrl == null && it.title.isBlank() }.forEach { out.putIfAbsent(it.id, CleanItem(it, tr("Aperçu introuvable", "Preview not found"), "🕳️")) }
    saves.filter { now - it.createdAt > 90 * DAY_MS && !done(it) }.forEach { out.putIfAbsent(it.id, CleanItem(it, tr("Rangé ${ageLabel(it.createdAt, now)}", "Saved ${ageLabel(it.createdAt, now)}"), "🕸️")) }
    saves.sortedBy { it.createdAt }.forEach { out.putIfAbsent(it.id, CleanItem(it, tr("Toujours utile ?", "Still useful?"), "🤔")) }
    return out.values.filterNot { it.save.id.toString() in kept }
}

/**
 * « Nettoyer » : une pile de cartes à trier. Glisse à droite pour garder, à gauche pour supprimer (avec « Annuler »).
 */
@Composable
fun CleanScreen(collectionId: Long, onBack: () -> Unit, onOpen: (Long) -> Unit) {
    val vm = appViewModel(key = "tools-$collectionId") { ToolsViewModel(it.repository, collectionId) }
    val saves by vm.saves.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val ui = context.uiPrefs
    val repo = context.container.repository
    val flags = rememberSaveFlags()
    val haptics = rememberHaptics()
    val index = collections.index()
    val items = cleanCandidates(saves.orEmpty().visible(), ui.cleanKept.toSet(), flags::done)
    var total by remember { mutableIntStateOf(0) }
    LaunchedEffect(saves != null) { if (saves != null && total == 0) total = items.size }
    var sorted by remember { mutableIntStateOf(0) }

    fun keep(c: CleanItem) { haptics.tick(); ui.cleanKept = ui.cleanKept + c.save.id.toString(); sorted++; context.container.game.earn(app.nutkin.core.Game.Action.SORTED) }
    fun drop(c: CleanItem) { haptics.success(); UndoDeletes.delete(repo, c.save); sorted++; context.container.game.earn(app.nutkin.core.Game.Action.SORTED) }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            ToolHeader(
                tr("Nettoyer", "Tidy up"),
                if (items.isEmpty()) tr("Rien à trier dans ${scopeName(collectionId, collections)}", "Nothing to tidy in ${scopeName(collectionId, collections)}") else tr("${items.size} à trier · doublons et vieilles idées d'abord", "${items.size} to sort · duplicates and old ideas first"),
                "🧹", onBack,
            )
            if (total > 0 && items.isNotEmpty()) {
                val p = (sorted.toFloat() / total).coerceIn(0f, 1f)
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f).height(6.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(p).clip(NkShapes.pill).background(NK.green))
                    }
                    Text("${minOf(sorted + 1, total)} / $total", style = NkText.label, color = NK.muted)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp), contentAlignment = Alignment.Center) {
                if (saves != null && items.isEmpty()) EmptyState("✨", tr("Tout est propre", "All clean"), tr("Tu as tout passé en revue. Reviens quand tu auras rangé de nouvelles trouvailles.", "You've been through everything. Come back once you've saved some new finds."), action = tr("Retour", "Back"), onAction = onBack)
                items.take(3).reversed().forEachIndexed { i, c ->
                    val depth = minOf(items.size, 3) - 1 - i
                    key(c.save.id) {
                        SwipeCard(
                            c, index, depth, onKeep = { keep(c) }, onDrop = { drop(c) }, onOpen = { onOpen(c.save.id) },
                        )
                    }
                }
            }
            val top = items.firstOrNull()
            Row(Modifier.padding(horizontal = 20.dp).padding(bottom = bottomInset() + 60.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NkButton(tr("Supprimer", "Delete"), { top?.let(::drop) }, variant = ButtonVariant.Danger, icon = "delete", enabled = top != null, modifier = Modifier.weight(1f))
                NkButton(tr("Garder", "Keep"), { top?.let(::keep) }, icon = "check", enabled = top != null, modifier = Modifier.weight(1f))
            }
        }
        UndoHost(bottomInset() + 4.dp)
    }
}

@Composable
private fun SwipeCard(c: CleanItem, index: CollectionIndex, depth: Int, onKeep: () -> Unit, onDrop: () -> Unit, onOpen: () -> Unit) {
    val dx = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var w by remember { mutableFloatStateOf(1f) }
    val s = c.save
    val p = (dx.value / (w * 0.35f)).coerceIn(-1f, 1f)
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.72f)
            .graphicsLayer {
                w = size.width.coerceAtLeast(1f)
                translationX = dx.value
                rotationZ = dx.value / w * 14f
                val k = 1f - depth * 0.05f
                scaleX = k; scaleY = k; translationY = depth * 14.dp.toPx()
            }
            .then(
                if (depth == 0) Modifier.pointerInput(s.id) {
                    detectDragGestures(
                        onDragEnd = {
                            scope.launch {
                                when {
                                    dx.value > w * 0.3f -> { dx.animateTo(w * 1.5f, tween(220)); onKeep() }
                                    dx.value < -w * 0.3f -> { dx.animateTo(-w * 1.5f, tween(220)); onDrop() }
                                    else -> dx.animateTo(0f, spring(0.6f))
                                }
                            }
                        },
                    ) { change, drag -> change.consume(); scope.launch { dx.snapTo(dx.value + drag.x) } }
                }.semantics {
                    customActions = listOf(
                        CustomAccessibilityAction(tr("Garder", "Keep")) { onKeep(); true },
                        CustomAccessibilityAction(tr("Supprimer", "Delete")) { onDrop(); true },
                    )
                } else Modifier,
            )
            .softShadow(NkShapes.sheet, if (depth == 0) 16.dp else 4.dp).clip(NkShapes.sheet).background(NK.paper)
            .clickable(enabled = depth == 0, role = Role.Button, onClickLabel = tr("Ouvrir", "Open"), onClick = onOpen),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Thumbnail(s, Modifier.fillMaxSize(), index[s.collectionId]?.emoji, 56.dp)
                Row(
                    Modifier.align(Alignment.TopStart).padding(12.dp).clip(NkShapes.pill).background(NK.black.copy(alpha = 0.6f)).padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) { Sticker(c.emoji, 22.dp, outline = false); Text(c.reason, style = NkText.label, color = NK.white) }
            }
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(s.displayTitle(), style = NkText.title3, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(s.platformEnum().label, index[s.collectionId]?.let { "${it.emoji} ${it.name}" }, s.dateLabel()).joinToString(" · "), style = NkText.small, color = NK.muted, maxLines = 1)
            }
        }
        // tampons « GARDER » / « SUPPRIMER » qui apparaissent avec le geste
        if (p > 0.05f) Stamp(tr("Garder", "Keep"), NK.green, Modifier.align(Alignment.TopEnd).padding(18.dp).graphicsLayer { alpha = p; rotationZ = 12f })
        if (p < -0.05f) Stamp(tr("Supprimer", "Delete"), NK.red, Modifier.align(Alignment.TopEnd).padding(18.dp).graphicsLayer { alpha = -p; rotationZ = -12f })
    }
}

@Composable
private fun Stamp(text: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    Text(
        text.uppercase(), modifier.clip(NkShapes.tile).background(NK.paper.copy(alpha = 0.9f)).border(3.dp, color, NkShapes.tile).padding(horizontal = 12.dp, vertical = 6.dp),
        style = NkText.title3, color = color,
    )
}

// ---------- Voyages ----------

/** Une ville de voyage : ses lieux (ordre de visite proposé), et les trouvailles qui en parlent. */
data class Trip(val city: String, val country: String, val places: List<PlaceUi>, val saves: Int) {
    val located get() = places.filter { it.located }
}

/** Regroupe les lieux par ville (puis pays) ; ordre de visite : le plus proche voisin depuis le premier lieu. */
fun trips(places: List<PlaceUi>): List<Trip> =
    places.filter { it.city.isNotBlank() }.groupBy { it.city }.map { (city, ps) ->
        Trip(city, ps.firstNotNullOfOrNull { it.country.ifBlank { null } }.orEmpty(), nearestOrder(ps), ps.map { it.saveId }.distinct().size)
    }.sortedWith(compareByDescending<Trip> { it.places.size }.thenBy { it.city })

private fun nearestOrder(ps: List<PlaceUi>): List<PlaceUi> {
    val (loc, rest) = ps.partition { it.located }
    if (loc.size < 3) return loc + rest
    val left = loc.toMutableList(); val out = mutableListOf(left.removeAt(0))
    while (left.isNotEmpty()) {
        val last = out.last()
        val next = left.minBy { d(last, it) }
        left.remove(next); out += next
    }
    return out + rest
}

private fun d(a: PlaceUi, b: PlaceUi): Double {
    val dl = (a.lat!! - b.lat!!); val dn = (a.lon!! - b.lon!!) * cos(Math.toRadians(a.lat))
    return dl * dl + dn * dn
}

/** « Voyages » : tes lieux rangés par ville, avec un itinéraire et « Tout ouvrir dans Google Maps ». */
@Composable
fun TripsScreen(collectionId: Long, onBack: () -> Unit, onOpen: (Long) -> Unit, onMap: (Long) -> Unit) {
    val vm = appViewModel(key = "tools-$collectionId") { ToolsViewModel(it.repository, collectionId) }
    val saves by vm.saves.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val index = collections.index()
    val all = saves.orEmpty().visible()
    val allPlaces by vm.places.collectAsStateWithLifecycle()
    val list = remember(all, allPlaces) { trips(allPlaces.of(all)) }
    var open by remember { mutableStateOf<String?>(null) }
    val countries = list.map { it.country }.filter { it.isNotBlank() }.distinct()

    LazyColumn(
        Modifier.fillMaxSize().background(NK.canvas),
        contentPadding = PaddingValues(bottom = bottomInset() + 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            ToolHeader(
                tr("Voyages", "Trips"),
                if (list.isEmpty()) tr("Tes lieux, ville par ville", "Your places, city by city") else tr("${list.size} ${if (list.size > 1) "villes" else "ville"}", "${list.size} ${if (list.size == 1) "city" else "cities"}") +
                    (if (countries.size > 1) tr(" · ${countries.size} pays", " · ${countries.size} ${if (countries.size == 1) "country" else "countries"}") else "") + tr(" · ${list.sumOf { it.places.size }} lieux", " · ${list.sumOf { it.places.size }} places"),
                "🧳", onBack,
            )
        }
        if (saves != null && list.isEmpty()) item {
            EmptyState("🗺️", tr("Pas encore de voyage", "No trips yet"), tr("Quand tes vidéos citent des lieux, Nutkin les regroupe ici par ville, prêts pour l'itinéraire.", "When your videos mention places, Nutkin groups them here by city, ready for directions."))
        }
        if (countries.size > 1) item {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(countries) { c -> NkChip(c, false, { open = list.firstOrNull { it.country == c }?.city }, emoji = "🌍", count = list.count { it.country == c }) }
            }
        }
        items(list, key = { it.city }) { t ->
            val expanded = open == t.city || list.size == 1
            Column(
                Modifier.padding(horizontal = 20.dp).fillMaxWidth().animateItem().clip(NkShapes.card).background(NK.surface).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth().clip(NkShapes.tile).clickable(role = Role.Button, onClickLabel = if (expanded) tr("Replier", "Collapse") else tr("Voir l'itinéraire", "See the route")) { open = if (expanded) null else t.city },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    StickerTile(t.places.groupingBy { it.category.emoji }.eachCount().maxBy { it.value }.key.takeIf { t.places.size > 1 } ?: "🏙️", 56.dp, tone = NK.paper)
                    Column(Modifier.weight(1f)) {
                        Text(t.city, style = NkText.title3, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            listOfNotNull(t.country.ifBlank { null }, tr("${t.places.size} ${if (t.places.size > 1) "lieux" else "lieu"}", "${t.places.size} ${if (t.places.size == 1) "place" else "places"}"), videos(t.saves)).joinToString(" · "),
                            style = NkText.small, color = NK.muted, maxLines = 1,
                        )
                    }
                    NkIcon(if (expanded) "keyboard_arrow_down" else "chevron_right", size = 22.dp, tint = NK.muted)
                }
                if (expanded) {
                    t.places.forEachIndexed { i, p ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(Modifier.size(26.dp).clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) {
                                Text("${i + 1}", style = NkText.caption, color = NK.onInk)
                            }
                            PlaceRow(p, index[p.collectionId]?.let { "${it.emoji} ${it.name}" }, Modifier.weight(1f)) { onOpen(p.saveId) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (t.located.isNotEmpty()) NkButton(
                            tr("Tout ouvrir dans Google Maps", "Open all in Google Maps"), { MapsIntents.routeMany(context, t.located.map { it.lat!! to it.lon!! }) },
                            size = ButtonSize.Md, icon = "route", modifier = Modifier.weight(1f),
                        )
                        if (t.located.isNotEmpty()) NkIconButton("map", tr("Voir ${t.city} sur la carte", "See ${t.city} on the map"), { onMap(t.located.first().saveId) }, style = IconButtonStyle.White)
                    }
                    if (t.located.size > 10) Text(tr("Google Maps garde les 10 premières étapes.", "Google Maps keeps the first 10 stops."), style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
}
