package app.nutkin.ui.screens

import app.nutkin.core.tr
import android.Manifest
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.core.GeoResult
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.map.MapController
import app.nutkin.ui.map.MapPin
import app.nutkin.ui.map.MapStatus
import app.nutkin.ui.map.MapStyles
import app.nutkin.ui.map.MapSurface
import app.nutkin.core.PlaceCategory
import app.nutkin.ui.places.PlaceUi
import app.nutkin.ui.places.fold
import app.nutkin.ui.places.placesUi
import app.nutkin.ui.places.toPlaceUi
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class MapData(
    val places: List<PlaceUi> = emptyList(),
    val saves: Map<Long, SaveEntity> = emptyMap(),
    val collections: List<CollectionWithCount> = emptyList(),
    val total: Int? = null,
)

class MapViewModel(private val repo: SaveRepository) : ViewModel() {
    val data: StateFlow<MapData> = combine(repo.observeAll(), repo.observeCollections(), repo.placesUi()) { saves, cols, places ->
        MapData(places.filter { it.located }, saves.associateBy { it.id }, cols, saves.size)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), MapData())

    fun addExamples() { viewModelScope.launch { if (repo.count() == 0) Examples.add(repo) } }

    // recherche « ailleurs dans le monde » (Nominatim, une requête après une courte pause)
    val world = MutableStateFlow<List<GeoResult>>(emptyList())
    val searching = MutableStateFlow(false)
    private var job: Job? = null
    fun searchWorld(q: String) {
        job?.cancel()
        if (q.trim().length < 3) { world.value = emptyList(); return }
        job = viewModelScope.launch {
            delay(500)
            searching.value = true
            world.value = runCatching { repo.geocoder.search(q, limit = 4) }.getOrDefault(emptyList())
            searching.value = false
        }
    }
}

/** Filtre de la carte : une playlist (« Tout afficher ▾ ») et/ou une catégorie. */
data class MapFilter(val collectionId: Long? = null, val category: PlaceCategory? = null)

fun List<PlaceUi>.filtered(f: MapFilter, alsoIn: Set<Long> = emptySet()) =
    filter { (f.collectionId == null || it.collectionId == f.collectionId || it.saveId in alsoIn) && (f.category == null || it.category == f.category) }

/** Les trouvailles rangées à la main « en plus » dans cette playlist. */
fun MapData.alsoIn(collectionId: Long?): Set<Long> {
    val uid = collections.firstOrNull { it.id == collectionId }?.uid?.takeIf { it.isNotEmpty() } ?: return emptySet()
    return saves.values.filter { uid in it.alsoUids }.mapTo(HashSet()) { it.id }
}

/** Épingle du lieu ; photo = la vignette de sa trouvaille (servie à la carte par ThumbPathHandler, emoji tant qu'elle manque). */
fun PlaceUi.toPin() = MapPin(key, lat!!, lon!!, category.emoji, name, category.label, photo = app.nutkin.ui.map.ThumbPathHandler.PREFIX + saveId)

/**
 * L'onglet Carte : une vraie carte (MapLibre), plein écran, avec les commandes posées dessus comme une appli de cartes :
 * boussole, vue inclinée, ma position, recentrer sur mes lieux, filtres, recherche, et la fiche du lieu touché.
 */
@Composable
fun MapScreen(focusId: Long?, onOpen: (Long) -> Unit) {
    val vm = appViewModel { MapViewModel(it.repository) }
    val data by vm.data.collectAsStateWithLifecycle()
    val ui = LocalContext.current.uiPrefs
    LaunchedEffect(Unit) { ui.mapVisited = true }
    val controller = remember { MapController() }
    var filter by remember { mutableStateOf(MapFilter()) }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val all = remember(data.places) { data.places.filterNot { it.saveId in UndoDeletes.hidden } }
    val visible = remember(all, filter, data) { all.filtered(filter, data.alsoIn(filter.collectionId)) }
    val selected = visible.firstOrNull { it.key == selectedKey }

    fun select(key: String?, fly: Boolean = true) {
        selectedKey = key
        val p = all.firstOrNull { it.key == key } ?: return
        app.nutkin.data.Analytics.feature("map_pin")
        if (fly) controller.flyTo(p.lat!!, p.lon!!, 14.0)
    }

    // première arrivée : cadrer tous les lieux ; arrivée depuis une fiche : viser le lieu
    var framed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(all.isNotEmpty(), focusId) {
        if (all.isEmpty()) return@LaunchedEffect
        val target = focusId?.let { id -> all.firstOrNull { it.saveId == id } }
        if (target != null) { selectedKey = target.key; controller.flyTo(target.lat!!, target.lon!!, 14.0) }
        else if (!framed) {
            // lieux éparpillés sur la planète : le globe tourne doucement, tourné vers eux ; sinon on cadre
            val lats = all.map { it.lat!! }; val lons = all.map { it.lon!! }
            val wide = (lats.max() - lats.min()) > 25 || (lons.max() - lons.min()) > 35
            if (wide) controller.lookAt(lats.average(), lons.average()) else controller.fit(all.map { it.lat!! to it.lon!! }, animate = false)
        }
        framed = true
    }

    // une playlist filtrée devient un itinéraire : ses lieux reliés dans l'ordre où ils ont été gardés
    LaunchedEffect(filter.collectionId, visible) {
        val route = if (filter.collectionId == null) emptyList() else visible
            .sortedWith(compareBy({ data.saves[it.saveId]?.createdAt ?: 0L }, { it.key }))
            .map { it.lat!! to it.lon!! }
            .fold(mutableListOf<Pair<Double, Double>>()) { acc, p -> if (acc.lastOrNull() != p) acc += p; acc }
        controller.setRoute(route)
    }

    // le monde à débloquer : les pays où l'on a gardé une adresse s'allument
    val points = remember(data) { worldPoints(data.saves.values.toList(), all.map { it.saveId to (it.lat to it.lon) }) }
    val countries by produceState(emptyList<String>(), points) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.nutkin.core.Atlas.default?.unlocked(points)?.sorted().orEmpty() }
    }
    LaunchedEffect(countries) {
        val atlas = app.nutkin.core.Atlas.default ?: return@LaunchedEffect
        controller.setCountries(countries.flatMap { atlas.rings(it) }.map { r -> r.map { it.lat to it.lon } })
    }

    MapScreenContent(
        data = data, countries = countries, visible = visible, all = all, filter = filter, onFilter = { filter = it; selectedKey = null },
        selected = selected, onSelect = { select(it) }, controller = controller, onOpen = onOpen,
        onExamples = vm::addExamples, vm = vm,
        onBrowse = { p -> selectedKey = p.key; controller.panTo(p.lat!!, p.lon!!) },
    )
}

/** Le contenu de l'onglet, séparé pour les captures (surface de repli + mêmes commandes). */
@Composable
fun MapScreenContent(
    data: MapData,
    visible: List<PlaceUi>,
    all: List<PlaceUi>,
    filter: MapFilter,
    onFilter: (MapFilter) -> Unit,
    selected: PlaceUi?,
    onSelect: (String?) -> Unit,
    controller: MapController,
    onOpen: (Long) -> Unit,
    onExamples: () -> Unit,
    vm: MapViewModel? = null,
    /** Carrousel : on glisse d'un lieu au suivant, la carte suit (sans changer d'échelle). */
    onBrowse: (PlaceUi) -> Unit = { onSelect(it.key) },
    countries: List<String> = emptyList(),
) {
    var world by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val ui = context.uiPrefs
    val dark = !NK.light
    var searching by remember { mutableStateOf(false) }
    var playlists by remember { mutableStateOf(false) }
    var credits by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()

    val locate = rememberLocate(controller)

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        // le clavier (recherche) ne redimensionne pas la carte : elle garde la plus grande hauteur vue
        var mapHeight by remember { mutableIntStateOf(0) }
        val density0 = androidx.compose.ui.platform.LocalDensity.current
        Box(Modifier.fillMaxSize().onSizeChanged { if (it.height > mapHeight) mapHeight = it.height }) {
            val pins = remember(visible) { visible.map { it.toPin() } }
            MapSurface(
                pins = pins, selectedKey = selected?.key,
                onSelect = { haptics.tick(); onSelect(it) }, controller = controller, dark = dark,
                // logo et crédits de la carte : à droite du bouton « i », au-dessus de la barre de navigation
                ornamentsBottomDp = (navBarClearance() - 14.dp).value + 12f, ornamentsLeftDp = 76f,
                modifier = if (mapHeight > 0) Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(with(density0) { mapHeight.toDp() })
                else Modifier.fillMaxSize(),
            )
        }
        androidx.activity.compose.BackHandler(enabled = selected != null) { onSelect(null) }
        // voile en haut : la barre d'état reste lisible sur la carte
        Box(Modifier.fillMaxWidth().height(topInset() + 36.dp).background(Brush.verticalGradient(listOf(NK.canvas.copy(alpha = 0.85f), Color.Transparent))))

        if (world) NkSheet({ world = false }) {
            WorldCard(countries, null)
            val locale = java.util.Locale(app.nutkin.core.Lang.code)
            Text(countries.joinToString("  ·  ") { java.util.Locale("", it).getDisplayCountry(locale) }, style = NkText.body, color = NK.muted)
        }

        // en haut : la recherche (avec le nombre de lieux) et la boussole, puis les filtres
        Column(Modifier.fillMaxWidth().padding(top = topInset() - 4.dp).enter(0, 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchPill(
                    { searching = true }, Modifier.weight(1f),
                    count = if (all.isEmpty()) null else "${frNumber(visible.size)} ${app.nutkin.core.plural(visible.size, "lieu", "lieux", "place", "places")}",
                )
                Compass(controller.bearing) { haptics.tick(); controller.resetNorth() }
            }
            if (all.isNotEmpty() && selected == null) FilterRow(all, data.collections, filter, onFilter, onPlaylists = { playlists = true })
            if (countries.isNotEmpty() && selected == null) Text(
                "🌍 " + tr("${countries.size} pays sur ${app.nutkin.core.Atlas.WORLD_TOTAL}", "${countries.size} of ${app.nutkin.core.Atlas.WORLD_TOTAL} countries"),
                Modifier.padding(start = 16.dp).clip(NkShapes.pill).background(NK.paper).clickable(role = Role.Button) { haptics.tick(); world = true }.padding(horizontal = 14.dp, vertical = 9.dp),
                style = NkText.label, color = NK.ink,
            )
        }
        AnimatedVisibility(
            controller.status == MapStatus.Offline, Modifier.align(Alignment.TopCenter).padding(top = topInset() + 128.dp),
            enter = fadeIn() + slideInVertically { -it }, exit = fadeOut(),
        ) {
            Row(
                Modifier.clip(NkShapes.pill).background(NK.paper).border(1.dp, NK.line, NkShapes.pill)
                    .clickable(role = Role.Button, onClickLabel = tr("Réessayer", "Try again")) { controller.reload() }.padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                NkIcon("cloud_off", size = 18.dp, tint = NK.muted)
                Text(tr("Globe simplifié", "Simplified globe"), style = NkText.label, color = NK.ink)
                Text(tr("Réessayer", "Try again"), style = NkText.label, color = NK.accent)
            }
        }

        if (!ui.coachMapSeen && all.isNotEmpty() && selected == null) CoachMark(
            tr("Ta carte", "Your map"), tr("Pince pour zoomer jusqu'à la rue. Touche une épingle pour l'itinéraire ou la vidéo ; une bulle regroupe plusieurs lieux.", "Pinch to zoom down to the street. Tap a pin for directions or the video; a bubble groups several places."),
            { ui.coachMapSeen = true }, Modifier.align(Alignment.TopCenter).padding(top = topInset() + 128.dp).padding(horizontal = 16.dp), emoji = "🧭",
        )

        // en bas : commandes, filtres, recherche — ou la fiche du lieu choisi
        val density = androidx.compose.ui.platform.LocalDensity.current
        val clearance = navBarClearance()
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = navBarClearance() - 14.dp)
                .onSizeChanged { with(density) { controller.setPadding((it.height.toDp() + clearance).value) } },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.Bottom) {
                MapRoundButton("info", tr("Sources de la carte", "Map sources"), { credits = true }, small = true)
                Spacer(Modifier.weight(1f))
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (all.isNotEmpty()) MapRoundButton("zoom_out_map", tr("Recentrer sur mes lieux", "Fit my places"), { haptics.tick(); onSelect(null); controller.fit(visible.ifEmpty { all }.map { it.lat!! to it.lon!! }) })
                    MapRoundButton("my_location", tr("Ma position", "My location"), locate)
                }
            }
            AnimatedContent(selected != null, transitionSpec = { (slideInVertically { it / 3 } + fadeIn()) togetherWith fadeOut() }, label = "map-bottom") { open ->
                if (open && selected != null) {
                    PlaceCarousel(selected, visible, data, onBrowse = { haptics.tick(); onBrowse(it) }, onSelect = onSelect, onOpen = onOpen)
                } else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (all.isEmpty()) EmptyMapCard(data.total == 0, onExamples, Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }

    if (searching) MapSearchSheet(
        all, data.collections, vm,
        onPick = { p -> searching = false; onFilter(MapFilter()); onSelect(p.key); controller.flyTo(p.lat!!, p.lon!!, 15.0) },
        onShowAll = { list -> searching = false; onSelect(null); controller.fit(list.map { it.lat!! to it.lon!! }) },
        onWorld = { g -> searching = false; onSelect(null); controller.flyTo(g.lat, g.lon, 13.0) },
        onDismiss = { searching = false },
    )
    if (playlists) NkSheet({ playlists = false }) {
        Text(tr("Afficher", "Show"), style = NkText.title2, color = NK.ink)
        SheetAction(tr("Tous mes lieux · ${all.size}", "All my places · ${all.size}"), { onFilter(filter.copy(collectionId = null)); playlists = false }, "🗺️")
        data.collections.forEach { c ->
            val extra = data.alsoIn(c.id)
            val n = all.count { it.collectionId == c.id || it.saveId in extra }
            if (n > 0) SheetAction("${c.name} · $n", { onFilter(filter.copy(collectionId = c.id)); playlists = false }, c.emoji)
        }
    }
    if (credits) NkSheet({ credits = false }) {
        Text(tr("Sources de la carte", "Map sources"), style = NkText.title2, color = NK.ink)
        Text(MapStyles.attribution(), style = NkText.body, color = NK.ink2)
        Text(tr("Routes et noms sous licence ODbL. Moteur MapLibre GL JS (licence BSD). Le globe de départ (Blue Marble de la NASA, domaine public) est embarqué dans l'app et marche sans réseau.", "Roads and labels under the ODbL license. MapLibre GL JS engine (BSD license). The starting globe (NASA Blue Marble, public domain) is built into the app and works offline."), style = NkText.small, color = NK.muted)
        NkButton(tr("Esri (imagerie)", "Esri (imagery)"), { openLink(context, MapStyles.ESRI_TERMS) }, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, trailingIcon = "north_east")
        NkButton("OpenStreetMap", { openLink(context, MapStyles.OSM_COPYRIGHT) }, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, trailingIcon = "north_east")
        NkButton("OpenFreeMap", { openLink(context, MapStyles.OPENFREEMAP) }, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, trailingIcon = "north_east")
        NkButton("NASA Blue Marble", { openLink(context, MapStyles.NASA) }, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, trailingIcon = "north_east")
        NkButton("MapLibre", { openLink(context, MapStyles.MAPLIBRE) }, full = true, variant = ButtonVariant.Secondary, size = ButtonSize.Md, trailingIcon = "north_east")
    }
}

/** Demande la position seulement quand on touche le bouton ; sans permission, rien ne casse. */
@Composable
private fun rememberLocate(controller: MapController): () -> Unit {
    val context = LocalContext.current
    fun granted() = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
    fun go() {
        val lm = context.getSystemService(LocationManager::class.java) ?: return
        @Suppress("MissingPermission")
        val best: Location? = runCatching {
            lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        }.getOrNull()
        if (best != null) { controller.showMe(best.latitude, best.longitude); return }
        val provider = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) } ?: return
        @Suppress("MissingPermission")
        runCatching {
            androidx.core.location.LocationManagerCompat.getCurrentLocation(lm, provider, null as androidx.core.os.CancellationSignal?, ContextCompat.getMainExecutor(context)) { loc ->
                if (loc != null) controller.showMe(loc.latitude, loc.longitude)
            }
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res -> if (res.values.any { it }) go() }
    return remember(controller) {
        {
            if (granted()) go()
            else runCatching { launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }
        }
    }
}

@Composable
private fun Compass(bearing: Float, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(52.dp).pressScale(source, 0.9f).floatShadow().clip(NkShapes.pill).background(NK.paper)
            .border(1.dp, NK.line, NkShapes.pill)
            .clickable(source, null, role = Role.Button, onClick = onClick).semantics { contentDescription = tr("Remettre le nord en haut", "Point north up") },
        contentAlignment = Alignment.Center,
    ) {
        // aiguille : rouge vers le nord, encre vers le sud
        androidx.compose.foundation.Canvas(Modifier.size(26.dp).rotate(-bearing)) {
            val w = size.width; val h = size.height
            val north = androidx.compose.ui.graphics.Path().apply { moveTo(w / 2, 0f); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close() }
            val south = androidx.compose.ui.graphics.Path().apply { moveTo(w / 2, h); lineTo(w * 0.72f, h / 2); lineTo(w * 0.28f, h / 2); close() }
            drawPath(north, NK.red)
            drawPath(south, NK.ink)
            drawCircle(NK.paper, w * 0.08f)
        }
    }
}

@Composable
private fun MapRoundButton(icon: String, label: String, onClick: () -> Unit, small: Boolean = false) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(if (small) 48.dp else 52.dp).pressScale(source, 0.9f).floatShadow().clip(NkShapes.pill)
            .background(if (small) NK.paper.copy(alpha = 0.85f) else NK.paper).border(1.dp, NK.line, NkShapes.pill)
            .clickable(source, null, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { NkIcon(icon, size = if (small) 20.dp else 24.dp, tint = if (small) NK.muted else NK.ink) }
}

/** « Tout afficher ▾ » (playlists) puis une puce par catégorie présente, avec son nombre. */
@Composable
private fun FilterRow(all: List<PlaceUi>, collections: List<CollectionWithCount>, filter: MapFilter, onFilter: (MapFilter) -> Unit, onPlaylists: () -> Unit) {
    val cats = remember(all) { all.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value } }
    val col = collections.firstOrNull { it.id == filter.collectionId }
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { MapChip(col?.name ?: tr("Toutes mes playlists", "All my playlists"), col?.emoji, col != null, onPlaylists, dropdown = true) }
        items(cats, key = { it.key.name }) { (c, n) ->
            MapChip(c.label, c.emoji, filter.category == c, { onFilter(filter.copy(category = if (filter.category == c) null else c)) }, count = n)
        }
    }
}

@Composable
private fun MapChip(label: String, emoji: String?, selected: Boolean, onClick: () -> Unit, dropdown: Boolean = false, count: Int? = null) {
    val source = remember { MutableInteractionSource() }
    Row(
        Modifier.height(44.dp).pressScale(source, 0.94f).floatShadow().clip(NkShapes.pill)
            .background(if (selected) NK.ink else NK.paper).border(1.dp, if (selected) NK.ink else NK.line, NkShapes.pill)
            .clickable(source, null, role = Role.Button, onClick = onClick).semantics { this.selected = selected }
            .padding(start = if (emoji != null) 8.dp else 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (emoji != null) Sticker(emoji, 26.dp)
        Text(label, style = NkText.label, color = if (selected) NK.onInk else NK.ink, maxLines = 1)
        if (count != null) Text("$count", style = NkText.label, color = (if (selected) NK.onInk else NK.ink).copy(alpha = 0.5f))
        if (dropdown) NkIcon("expand_more", size = 18.dp, tint = if (selected) NK.onInk else NK.ink)
    }
}

@Composable
private fun SearchPill(onClick: () -> Unit, modifier: Modifier = Modifier, count: String? = null) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().height(56.dp).pressScale(source, 0.98f).floatShadow().clip(NkShapes.pill)
            .background(NK.paper).border(1.dp, NK.line, NkShapes.pill)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        NkIcon("search", size = 24.dp, tint = NK.muted)
        Text(tr("Où veux-tu aller ?", "Where to?"), Modifier.weight(1f), style = NkText.bodyLg, color = NK.muted, maxLines = 1)
        if (count != null) Text(count, style = NkText.label, color = NK.accent, maxLines = 1)
    }
}

@Composable
private fun EmptyMapCard(noSaves: Boolean, onExamples: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().floatShadow(NkShapes.card).clip(NkShapes.card).background(NK.paper).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            StickerTile("🗺️", 48.dp)
            Column(Modifier.weight(1f)) {
                Text(tr("Aucun lieu pour l'instant", "No places yet"), style = NkText.bodyStrong, color = NK.ink)
                Text(tr("Quand une vidéo cite des lieux, Nutkin les repère et les épingle ici, un par un.", "When a video mentions places, Nutkin spots them and pins them here, one by one."), style = NkText.small, color = NK.muted)
            }
        }
        if (noSaves) NkButton(tr("Voir avec des exemples", "Try with examples"), onExamples, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "explore", full = true)
    }
}

/**
 * Fiche du lieu touché : photo (ou vignette de la vidéo), nom, catégorie, adresse, playlist, puis les actions :
 * Itinéraire, ouvrir la vidéo, voir la fiche, partager. Les autres lieux de la même vidéo sont à un tap.
 */
/**
 * Fiches des lieux en carrousel : le lieu touché d'abord, puis ses voisins du plus proche au plus loin. Glisser d'une
 * fiche à l'autre déplace la carte ([onBrowse]) ; toucher une autre épingle fait venir sa fiche. L'ordre n'est refait
 * que si le lieu choisi n'y est pas (sinon chaque glissement le changerait).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PlaceCarousel(
    selected: PlaceUi,
    visible: List<PlaceUi>,
    data: MapData,
    onBrowse: (PlaceUi) -> Unit,
    onSelect: (String?) -> Unit,
    onOpen: (Long) -> Unit,
) {
    // ancre du carrousel : refaite seulement quand le lieu choisi n'est pas déjà dans l'ordre courant
    var anchor by remember { mutableStateOf(selected.key) }
    val order = remember(anchor, visible) { visible.firstOrNull { it.key == anchor }?.let { nearestFirst(it, visible) } ?: listOf(selected) }
    if (order.none { it.key == selected.key }) SideEffect { anchor = selected.key }
    // un nouvel ordre repart de sa première fiche (le lieu touché) : état du carrousel neuf
    key(order) { CarouselPages(order, selected, visible, data, onBrowse, onSelect, onOpen) }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun CarouselPages(
    order: List<PlaceUi>,
    selected: PlaceUi,
    visible: List<PlaceUi>,
    data: MapData,
    onBrowse: (PlaceUi) -> Unit,
    onSelect: (String?) -> Unit,
    onOpen: (Long) -> Unit,
) {
    val pager = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = order.indexOfFirst { it.key == selected.key }.coerceAtLeast(0), pageCount = { order.size },
    )
    val index = remember(data.collections) { data.collections.index() }
    val current by rememberUpdatedState(selected.key)
    // une épingle touchée qui est déjà dans le carrousel : sa fiche glisse jusqu'ici
    LaunchedEffect(selected.key) {
        val i = order.indexOfFirst { it.key == selected.key }
        if (i >= 0 && i != pager.currentPage) pager.animateScrollToPage(i)
    }
    // la fiche posée après un glissement devient le lieu choisi
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { i ->
            val p = order.getOrNull(i) ?: return@collect
            if (p.key != current) onBrowse(p)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        androidx.compose.foundation.pager.HorizontalPager(
            pager, contentPadding = PaddingValues(horizontal = 14.dp), pageSpacing = 8.dp,
            verticalAlignment = Alignment.Bottom, beyondViewportPageCount = 1,
        ) { page ->
            val p = order[page]
            PlaceSheetCard(
                p, data.saves[p.saveId], index,
                siblings = visible.filter { it.saveId == p.saveId },
                onSibling = { onSelect(it.key) },
                onClose = { onSelect(null) }, onOpen = onOpen,
            )
        }
        // posé sur la carte : une pastille lisible sur n'importe quel fond
        if (order.size > 1) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                tr("${pager.currentPage + 1} / ${order.size} · glisse pour les lieux voisins", "${pager.currentPage + 1} / ${order.size} · swipe for nearby places"),
                Modifier.clip(NkShapes.pill).background(NK.paper.copy(alpha = 0.94f)).padding(horizontal = 10.dp, vertical = 4.dp),
                style = NkText.caption, color = NK.ink2,
            )
        }
    }
}

/** [from] puis les autres lieux, du plus proche au plus loin (30 au plus : au-delà, on retouche la carte). */
private fun nearestFirst(from: PlaceUi, places: List<PlaceUi>): List<PlaceUi> {
    val others = places.filter { it.key != from.key && it.located }
        .sortedBy { app.nutkin.core.Geocoder.distanceKm(from.lat!!, from.lon!!, it.lat!!, it.lon!!) }
        .take(29)
    return listOf(from) + others
}

@Composable
fun PlaceSheetCard(
    p: PlaceUi,
    save: SaveEntity?,
    collections: CollectionIndex,
    siblings: List<PlaceUi>,
    onSibling: (PlaceUi) -> Unit,
    onClose: () -> Unit,
    onOpen: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val col = collections[p.collectionId]
    Column(
        modifier.fillMaxWidth().floatShadow(NkShapes.sheet).clip(NkShapes.sheet).background(NK.paper).border(1.dp, NK.line, NkShapes.sheet).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(76.dp, 92.dp).clip(NkShapes.thumb)) {
                if (save != null) Thumbnail(save, Modifier.fillMaxSize(), p.category.emoji, 30.dp)
                else Box(Modifier.fillMaxSize().background(NK.surface), contentAlignment = Alignment.Center) { Sticker(p.category.emoji, 40.dp) }
                Box(Modifier.align(Alignment.BottomStart).padding(4.dp)) { Sticker(p.category.emoji, 28.dp) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.name, style = NkText.title3, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(p.details, style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.address.isNotBlank()) Text(p.address, style = NkText.small, color = NK.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (col != null || save != null) Text(
                    listOfNotNull(col?.let { "${it.emoji} ${it.name}" }, save?.displayTitle()).joinToString(" · "),
                    style = NkText.small, color = NK.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            NkIconButton("close", tr("Fermer la fiche du lieu", "Close the place card"), onClose, style = IconButtonStyle.Gray, modifier = Modifier.offset(x = 6.dp, y = (-6).dp))
        }
        if (siblings.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(siblings, key = { it.key }) { o ->
                    val on = o.key == p.key
                    Row(
                        Modifier.heightIn(min = 40.dp).clip(NkShapes.pill).background(if (on) NK.ink else NK.surface)
                            .clickable(role = Role.Button) { onSibling(o) }.padding(start = 6.dp, end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Sticker(o.category.emoji, 22.dp)
                        Text(o.name, style = NkText.label, color = if (on) NK.onInk else NK.ink, maxLines = 1)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NkButton(tr("Itinéraire", "Directions"), { MapsIntents.route(context, p.lat!!, p.lon!!, p.name) }, size = ButtonSize.Md, icon = "directions", modifier = Modifier.weight(1f))
            NkButton(tr("Avis et notes", "Reviews"), { MapsIntents.reviews(context, p.name, p.city.ifBlank { p.address }) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "rate_review", modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NkButton(tr("Voir la fiche", "See details"), { onOpen(p.saveId) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, modifier = Modifier.weight(1f))
            if (save != null && !save.isExample) NkButton(tr("Vidéo", "Video"), { openLink(context, save.url) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "play_arrow", modifier = Modifier.weight(1f))
            NkIconButton("ios_share", tr("Partager le lieu", "Share the place"), { MapsIntents.share(context, p.lat!!, p.lon!!, p.name) }, style = IconButtonStyle.Gray)
        }
    }
}

/** Recherche : tes lieux (nom, adresse, ville), puis « ailleurs dans le monde » (OpenStreetMap). */
@Composable
private fun MapSearchSheet(
    all: List<PlaceUi>,
    collections: List<CollectionWithCount>,
    vm: MapViewModel?,
    onPick: (PlaceUi) -> Unit,
    onShowAll: (List<PlaceUi>) -> Unit,
    onWorld: (GeoResult) -> Unit,
    onDismiss: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val world by (vm?.world ?: remember { MutableStateFlow(emptyList()) }).collectAsStateWithLifecycle()
    val busy by (vm?.searching ?: remember { MutableStateFlow(false) }).collectAsStateWithLifecycle()
    val idx = collections.index()
    val k = fold(q.trim())
    val mine = if (k.isEmpty()) all.take(6) else all.filter { p -> listOf(p.name, p.address, p.city, p.category.label).any { fold(it).contains(k) } }
    NkSheet(onDismiss) {
        Text(tr("Où veux-tu aller ?", "Where to?"), style = NkText.title2, color = NK.ink)
        NkField(q, { q = it; vm?.searchWorld(it) }, tr("Nom, adresse, ville…", "Name, address, city…"), icon = "search", label = tr("Chercher un lieu", "Search for a place"), tone = NK.surface)
        if (mine.isNotEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label(if (k.isEmpty()) tr("Tes lieux récents", "Your recent places") else tr("Dans tes lieux · ${mine.size}", "In your places · ${mine.size}"), Modifier.weight(1f))
                if (k.isNotEmpty() && mine.size > 1) Text(
                    tr("Tout montrer sur la carte", "Show all on the map"), Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button) { onShowAll(mine) }
                        .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
                    style = NkText.label, color = NK.accent,
                )
            }
            mine.take(8).forEach { p -> PlaceRow(p, idx[p.collectionId]?.let { "${it.emoji} ${it.name}" }) { onPick(p) } }
        } else if (k.isNotEmpty()) Text(tr("Aucun de tes lieux ne correspond.", "None of your places match."), style = NkText.small, color = NK.muted)
        if (vm != null && k.length >= 3) {
            Label(tr("Ailleurs dans le monde", "Elsewhere in the world"))
            if (busy) Text(tr("Je cherche…", "Searching…"), style = NkText.small, color = NK.muted, modifier = Modifier.breathe())
            else if (world.isEmpty()) Text(tr("Rien trouvé sur OpenStreetMap.", "Nothing found on OpenStreetMap."), style = NkText.small, color = NK.muted)
            world.forEach { g -> PlaceRow(g.toPlaceUi(), null) { onWorld(g) } }
            Text(tr("Recherche © les contributeurs d'OpenStreetMap", "Search © OpenStreetMap contributors"), style = NkText.caption, color = NK.faint)
        }
    }
}

@Composable
fun PlaceRow(p: PlaceUi, extra: String?, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        StickerTile(p.category.emoji, 44.dp)
        Column(Modifier.weight(1f)) {
            Text(p.name, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(p.meta.ifBlank { null }, extra).joinToString(" · "), style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}
