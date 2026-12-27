@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.core.GeoResult
import app.nutkin.core.Place
import app.nutkin.core.Platform
import app.nutkin.core.PlatformDetector
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.MetaStatus
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.places.PlaceUi
import app.nutkin.ui.places.placesUi
import app.nutkin.ui.places.toUi
import app.nutkin.ui.places.rememberSaveFlags
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class DetailViewModel(private val repo: SaveRepository, private val id: Long, private val fetcher: app.nutkin.core.MetadataFetcher) : ViewModel() {
    /** Message après « Analyser à nouveau » ; « … » pendant la lecture. */
    val analysis = MutableStateFlow<String?>(null)

    fun reanalyze() {
        if (analysis.value == "…") return
        analysis.value = "…"
        viewModelScope.launch {
            val added = repo.reanalyze(id, fetcher)
            analysis.value = when {
                added == null -> tr("La vidéo n'a pas répondu, réessaie plus tard.", "The video didn't answer, try again later.")
                added == 0 -> tr("C'est à jour : pas de nouveau lieu trouvé.", "Up to date: no new place found.")
                else -> tr("Lieux ajoutés : $added", "Places added: $added")
            }
        }
    }

    fun setAlso(cid: Long, on: Boolean) { viewModelScope.launch { repo.setAlso(id, cid, on) } }

    val save: StateFlow<SaveEntity?> = repo.observe(id).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val collections: StateFlow<List<CollectionWithCount>> = repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val all = repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Les lieux de cette trouvaille (plusieurs possibles), dans l'ordre de la vidéo. */
    val places: StateFlow<List<PlaceUi>> = combine(save, repo.observePlacesOf(id)) { s, ps -> ps.map { it.toUi(s) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Autres trouvailles dans la même ville (ou le même pays), les plus récentes d'abord. */
    val nearby: StateFlow<List<Pair<SaveEntity, PlaceUi>>> = combine(all, places, repo.placesUi()) { list, mine, every ->
        val cities = mine.map { it.city }.filter { it.isNotBlank() }.toSet()
        if (cities.isEmpty()) emptyList()
        else {
            val byId = list.associateBy { it.id }
            every.filter { it.saveId != id && it.city in cities }.distinctBy { it.saveId }
                .mapNotNull { p -> byId[p.saveId]?.takeIf { it.id !in UndoDeletes.hidden }?.let { it to p } }.take(8)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val placeResults = MutableStateFlow<List<GeoResult>>(emptyList())
    val searching = MutableStateFlow(false)
    private var searchJob: Job? = null

    fun saveText(title: String, note: String) { viewModelScope.launch { repo.updateText(id, title, note) } }
    fun setCollection(cid: Long) { viewModelScope.launch { repo.setCollection(id, cid) } }
    fun createAndAssign(name: String, emoji: String) { viewModelScope.launch { repo.setCollection(id, repo.createCollection(name, emoji)) } }
    fun removeExamples() { viewModelScope.launch { Examples.remove(repo) } }
    fun removePlace(p: PlaceUi) { viewModelScope.launch { p.placeId?.let { repo.removePlace(it) } } }
    fun addPlace(r: GeoResult) { viewModelScope.launch { repo.addPlace(id, Place(r.name, r.address, r.lat, r.lon)) } }

    fun searchPlace(q: String) {
        searchJob?.cancel()
        if (q.length < 3) { placeResults.value = emptyList(); return }
        searchJob = viewModelScope.launch {
            delay(450) // Nominatim demande de ne pas envoyer de requêtes en rafale
            searching.value = true
            placeResults.value = repo.geocoder.search(q)
            searching.value = false
        }
    }
}

@Composable
fun DetailScreen(id: Long, onBack: () -> Unit, onMap: (Long) -> Unit, onOpenSave: (Long) -> Unit = {}) {
    val vm = appViewModel(key = "detail-$id") { DetailViewModel(it.repository, id, it.fetcher) }
    val save by vm.save.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val places by vm.places.collectAsStateWithLifecycle()
    val nearby by vm.nearby.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val flags = rememberSaveFlags()
    val haptics = rememberHaptics()
    val actions = rememberSaveActions()
    var pickPlace by remember { mutableStateOf(false) }
    var pickCollection by remember { mutableStateOf(false) }
    var cooking by remember { mutableStateOf(false) }
    val analysis by vm.analysis.collectAsStateWithLifecycle()
    val deleteSave = rememberDeleter()
    val s = save ?: return
    val platform = s.platformEnum()
    val linkLike = platform.isLinkLike
    val col = collections.firstOrNull { it.id == s.collectionId }
    val favorite = flags.favorite(s)
    val done = flags.done(s)

    val lines = remember(s.transcript) { app.nutkin.core.Transcript.parse(s.transcript) }
    val recipe = remember(s.title, s.caption, s.transcript) { app.nutkin.core.RecipeParser.parse(s.title, s.caption, s.transcript) }
    LaunchedEffect(s.id) { app.nutkin.data.Analytics.log("save_opened", "platform" to s.platform) }
    var title by remember(s.id) { mutableStateOf(s.title) }
    var note by remember(s.id) { mutableStateOf(s.note) }
    LaunchedEffect(title, note) { if (title != s.title || note != s.note) { delay(500); vm.saveText(title, note) } }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 120.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(if (linkLike) 1.45f else 0.95f).clipToBounds()) { Thumbnail(s, if (LocalSharedScope.current != null) Modifier.fillMaxSize().hero(s.id) else Modifier.fillMaxSize().heroEntrance(), col?.emoji, 72.dp) }
            Column(
                Modifier.offset(y = (-28).dp).clip(NkShapes.sheetTop).background(NK.canvas).padding(horizontal = 20.dp).padding(top = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (linkLike && !s.isExample) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(platform.label, Modifier.clip(NkShapes.pill).background(NK.surfaceDeep).padding(horizontal = 8.dp, vertical = 3.dp), style = NkText.caption, color = NK.ink)
                        Text(listOf(s.sourceLine(), s.dateLabel()).joinToString(" · "), style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else Text(
                        listOfNotNull(platform.label, s.author.takeIf { it.isNotBlank() }, s.dateLabel()).joinToString(" · "),
                        style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    BasicTextField(
                        title, { title = it }, textStyle = NkText.title1.copy(color = NK.ink), cursorBrush = SolidColor(NK.accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = tr("Titre", "Title") },
                        decorationBox = { inner -> Box { if (title.isEmpty()) Text(tr("Ajoute un titre", "Add a title"), style = NkText.title1, color = NK.faint); inner() } },
                    )
                    if (linkLike && s.caption.isNotBlank() && s.caption != s.title) {
                        var expanded by remember(s.id) { mutableStateOf(false) }
                        Text(
                            s.caption, style = NkText.body, color = NK.ink2, maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.clickable(onClickLabel = if (expanded) tr("Réduire", "Show less") else tr("Lire la suite", "Read more")) { expanded = !expanded }.animateContentSize(),
                        )
                    }
                    else if (s.metaStatus == MetaStatus.PENDING) Text(tr("Aperçu en attente de réseau : il se complétera tout seul.", "Preview waiting for network: it will fill in by itself."), style = NkText.small, color = NK.muted)
                    else if (s.metaStatus == MetaStatus.FAILED && s.thumbnailUrl == null) Text(
                        if (platform == Platform.Web) tr("Aperçu indisponible, le lien est bien rangé.", "Preview unavailable, the link is saved.") else tr("${platform.label} ne donne pas d'aperçu pour ce lien. Le lien est bien gardé.", "${platform.label} gives no preview for this link. The link is kept."),
                        style = NkText.small, color = NK.muted,
                    )
                }

                // favori et « fait »
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToggleChip(if (favorite) tr("Favori", "Favorite") else tr("Ajouter aux favoris", "Add to favorites"), if (favorite) "★" else "☆", favorite, Modifier.weight(1f)) { haptics.tick(); flags.toggleFavorite(s) }
                    ToggleChip(if (done) tr("Fait", "Done") else tr("À faire", "To do"), if (done) "✅" else "⏳", done, Modifier.weight(1f), green = true) { haptics.success(); flags.toggleDone(s) }
                }

                // playlist
                NkCard(Modifier.fillMaxWidth(), onClick = { pickCollection = true }, padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StickerTile(col?.emoji ?: "📥", 52.dp, tone = NK.paper)
                        Column(Modifier.weight(1f)) {
                            Label("Playlist")
                            Text(col?.name ?: tr("En vrac", "Unsorted"), style = NkText.bodyStrong, color = NK.ink)
                        }
                        Text(tr("Changer", "Change"), style = NkText.label, color = NK.accent)
                    }
                }

                AlsoInRow(s, collections) { cid, on -> haptics.tick(); vm.setAlso(cid, on) }

                recipe?.let { r ->
                    NkButton(
                        tr("Cuisiner · ${r.ingredients.size} ingrédients, ${r.steps.size} étapes", "Cook · ${r.ingredients.size} ingredients, ${r.steps.size} steps"),
                        { app.nutkin.data.Analytics.feature("cook"); cooking = true }, full = true, variant = ButtonVariant.Accent,
                    )
                }
                if (s.music.isNotBlank()) MusicCard(s.music)

                // lieux
                if (app.nutkin.core.Features.PLACES) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (places.size > 1) tr("Lieux · ${places.size}", "Places · ${places.size}") else tr("Lieu", "Place"), style = NkText.title3, color = NK.ink, modifier = Modifier.weight(1f).semantics { heading() })
                        if (places.any { it.located }) Text(
                            tr("Voir sur la carte", "See on the map"), Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button) { onMap(s.id) }
                                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
                            style = NkText.label, color = NK.accent,
                        )
                    }
                    places.forEachIndexed { i, p ->
                        PlaceDetailCard(p, Modifier.enter(80 + i * 60, 12.dp), at = app.nutkin.core.Transcript.timeOf(p.name, lines), onRemove = { vm.removePlace(p) })
                    }
                    val located = places.filter { it.located }
                    if (located.size > 1) NkButton(
                        tr("Itinéraire avec les ${located.size} lieux", "Directions through all ${located.size} places"), { MapsIntents.routeMany(context, located.map { it.lat!! to it.lon!! }) },
                        full = true, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "route",
                    )
                    AddPlaceRow(if (places.isEmpty()) tr("Ajouter un lieu", "Add a place") else tr("Ajouter un autre lieu", "Add another place"), if (places.isEmpty()) tr("Pour la retrouver sur la carte", "To find it on the map") else tr("Un resto, une adresse, une ville", "A restaurant, an address, a city")) { pickPlace = true }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Label("Note")
                    NkField(note, { note = it }, tr("Ce que tu veux retenir : ingrédients, adresse, idée…", "What you want to remember: ingredients, address, idea…"), singleLine = false, minLines = 3, label = "Note")
                }
                if (!linkLike && s.caption.isNotBlank() && s.caption != s.title) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Label(tr("Légende", "Caption"))
                        Text(s.caption, style = NkText.body, color = NK.ink2)
                    }
                }
                if (nearby.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Dans le coin · ${nearby.first().second.city}", "Nearby · ${nearby.first().second.city}"), style = NkText.title3, color = NK.ink, modifier = Modifier.semantics { heading() })
                    Box(Modifier.bleed(20.dp)) {
                        androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            rowItems(nearby, key = { it.first.id }) { (o, p) ->
                                Column(Modifier.width(132.dp).clip(NkShapes.card).clickable(role = Role.Button) { onOpenSave(o.id) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(Modifier.fillMaxWidth().aspectRatio(0.8f).clip(NkShapes.card)) {
                                        Thumbnail(o, Modifier.fillMaxSize(), p.category.emoji, 30.dp)
                                        PlaceChip(listOf(p), Modifier.align(Alignment.BottomStart).padding(6.dp), onDark = true)
                                    }
                                    Text(o.displayTitle(), style = NkText.label, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (!s.isExample && platform in setOf(Platform.TikTok, Platform.Instagram, Platform.YouTube)) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    NkButton(
                        if (analysis == "…") tr("Analyse en cours…", "Analyzing…") else tr("Analyser à nouveau la vidéo", "Analyze the video again"),
                        { vm.reanalyze() }, full = true, size = ButtonSize.Md, variant = ButtonVariant.Secondary,
                    )
                    analysis?.takeIf { it != "…" }?.let { Text(it, style = NkText.small, color = NK.muted) }
                }
                if (!s.isExample) KeptCopyCard(s) { openLink(context, s.url) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!s.isExample) NkButton(tr("Partager", "Share"), { shareLink(context, s.url, s.displayTitle()) }, variant = ButtonVariant.Secondary, size = ButtonSize.Md, modifier = Modifier.weight(1f))
                    NkButton(tr("Supprimer", "Delete"), { deleteSave(s); onBack() }, variant = ButtonVariant.Danger, size = ButtonSize.Md, modifier = Modifier.weight(1f))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = topBarInset()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            NkIconButton("arrow_back", tr("Retour", "Back"), onBack, style = IconButtonStyle.Glass)
            Spacer(Modifier.weight(1f))
            StarButton(favorite, { haptics.tick(); flags.toggleFavorite(s) })
            NkIconButton("more_horiz", tr("Plus d'actions", "More actions"), { actions.open(s) }, style = IconButtonStyle.Glass)
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(NK.canvas.copy(alpha = 0.96f))
                .padding(horizontal = 20.dp).padding(top = 12.dp, bottom = bottomInset()),
        ) {
            if (s.isExample) NkButton(tr("Retirer les exemples", "Remove the examples"), { vm.removeExamples(); onBack() }, full = true, variant = ButtonVariant.Secondary)
            else NkButton(if (platform == Platform.Web) tr("Ouvrir le site", "Open the website") else platform.openLabel, { openLink(context, s.url) }, full = true, trailingIcon = "north_east")
        }
    }
    SaveActionsHost(actions, onDeleted = onBack, undoBottom = bottomInset() + 84.dp)
    if (pickCollection) PickCollectionSheet(
        s.collectionId, collections, { vm.setCollection(it); pickCollection = false },
        { n, e -> pickCollection = false; vm.createAndAssign(n, e) }, { pickCollection = false },
    )
    if (cooking) recipe?.let { r -> CookScreen(s.displayTitle(), r, { openLink(context, s.url) }) { cooking = false } }
    if (pickPlace) PlaceSearchSheet(vm, onDismiss = { pickPlace = false })
}

/** Bascule pleine largeur (Favori, Fait). */
@Composable
private fun ToggleChip(label: String, glyph: String, on: Boolean, modifier: Modifier = Modifier, green: Boolean = false, onClick: () -> Unit) {
    val bg by androidx.compose.animation.animateColorAsState(if (!on) NK.surface else if (green) NK.greenSoft else NK.ink, label = "toggle")
    val fg = if (!on) NK.ink else if (green) NK.ink else NK.onInk
    Row(
        modifier.heightIn(min = 52.dp).clip(NkShapes.pill).background(bg).clickable(role = Role.Switch, onClick = onClick)
            .semantics { stateDescription = if (on) tr("Activé", "On") else tr("Désactivé", "Off") }.padding(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(glyph, style = NkText.bodyStrong, color = if (glyph == "★") androidx.compose.ui.graphics.Color(0xFFFFC53D) else fg)
        Text(label, style = NkText.label, color = fg, maxLines = 1)
    }
}

/**
 * Fiche d'un lieu : autocollant de catégorie, nom, catégorie et ville, adresse, horaires, puis les actions
 * (Itinéraire, Site, Appeler, retirer). Un lieu pas encore localisé le dit.
 */
@Composable
fun PlaceDetailCard(p: PlaceUi, modifier: Modifier = Modifier, at: Int? = null, onRemove: (() -> Unit)? = null) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            StickerTile(p.category.emoji, 52.dp, tone = NK.paper)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.name, style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(p.details, style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p.address.isNotBlank()) Text(p.address, style = NkText.small, color = NK.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!p.openingHours.isNullOrBlank()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    NkIcon("schedule", size = 14.dp, tint = NK.muted)
                    Text(p.openingHours, style = NkText.small, color = NK.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (at != null) app.nutkin.core.Transcript.clock(at).let { Text(tr("🕒 à $it dans la vidéo", "🕒 at $it in the video"), style = NkText.small, color = NK.accent) }
                if (!p.located) Text(tr("Pas encore placé sur la carte", "Not on the map yet"), style = NkText.small, color = NK.muted)
            }
            if (onRemove != null) NkIconButton("close", tr("Retirer ${p.name}", "Remove ${p.name}"), onRemove, style = IconButtonStyle.Plain, tint = NK.muted, modifier = Modifier.offset(x = 8.dp, y = (-8).dp))
        }
        @OptIn(ExperimentalLayoutApi::class)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p.located) NkButton(tr("Itinéraire", "Directions"), { MapsIntents.route(context, p.lat!!, p.lon!!, p.name) }, size = ButtonSize.Md, icon = "directions")
            NkButton(tr("Avis et notes", "Reviews"), { MapsIntents.reviews(context, p.name, p.city.ifBlank { p.address }) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "rate_review")
            if (!p.website.isNullOrBlank()) NkButton(tr("Site", "Website"), { openLink(context, p.website) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "language")
            if (!p.phone.isNullOrBlank()) NkButton(tr("Appeler", "Call"), { MapsIntents.dial(context, p.phone) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "call")
            if (p.located) NkButton(tr("Partager", "Share"), { MapsIntents.share(context, p.lat!!, p.lon!!, p.name) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "ios_share")
        }
    }
}

@Composable
private fun AddPlaceRow(title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(NkShapes.card).clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        DashedAddTile(Modifier.size(52.dp), size = 52.dp, onClick = onClick)
        Column(Modifier.weight(1f)) {
            Text(title, style = NkText.bodyStrong, color = NK.ink)
            Text(sub, style = NkText.small, color = NK.muted)
        }
    }
}

/**
 * « Gardé dans Nutkin » : la vignette (copie locale), la légende et ta note restent même si la publication
 * disparaît ou si tu es hors ligne. « Ouvrir l'original » tente la source.
 */
@Composable
private fun KeptCopyCard(s: SaveEntity, onOpen: () -> Unit) {
    val local = s.thumbnailPath?.let { java.io.File(it).exists() } == true
    Row(
        Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        EmojiTile("💾", 40.dp, NK.paper)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(tr("Gardé dans Nutkin", "Kept in Nutkin"), style = NkText.bodyStrong, color = NK.ink)
            Text(
                if (local) tr("La vignette, le texte et ta note restent ici, même si l'original disparaît ou sans réseau.", "The thumbnail, the text and your note stay here, even if the original disappears or you're offline.")
                else tr("Le titre, le texte et ta note restent ici, même si l'original disparaît.", "The title, the text and your note stay here, even if the original disappears."),
                style = NkText.small, color = NK.muted,
            )
        }
        Text(
            tr("Ouvrir l'original", "Open the original"), Modifier.heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen)
                .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 8.dp),
            style = NkText.label, color = NK.accent,
        )
    }
}

@Composable
private fun ExampleNote() {
    Row(
        Modifier.padding(top = 4.dp).clip(NkShapes.card).background(NK.accentSoft).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        NkIcon("info", size = 20.dp, tint = NK.accent)
        Text(tr("C'est un exemple : cette vidéo n'existe pas. Il disparaît dès ta première vraie trouvaille.", "This is an example: this video doesn't exist. It goes away with your first real find."), style = NkText.small, color = NK.ink)
    }
}

/** Arrivée de la vignette du détail : légère mise au point (zoom qui se pose), coupée si les animations sont réduites. */
@Composable
private fun Modifier.heroEntrance(): Modifier {
    if (LocalReducedMotion.current) return this
    val a = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { a.animateTo(1f, androidx.compose.animation.core.spring(0.9f, androidx.compose.animation.core.Spring.StiffnessLow)) }
    return graphicsLayer { val k = 1.08f - 0.08f * a.value; scaleX = k; scaleY = k; alpha = 0.4f + 0.6f * a.value }
}

@Composable
private fun PlaceSearchSheet(vm: DetailViewModel, onDismiss: () -> Unit) {
    val results by vm.placeResults.collectAsStateWithLifecycle()
    val searching by vm.searching.collectAsStateWithLifecycle()
    var q by remember { mutableStateOf("") }
    NkSheet(onDismiss) {
        Text(tr("Où c'était ?", "Where was it?"), style = NkText.title2, color = NK.ink)
        NkField(q, { q = it; vm.searchPlace(it) }, tr("Nom d'un lieu, d'une adresse, d'une ville", "Name of a place, an address, a city"), icon = "search", label = tr("Lieu", "Place"), tone = NK.surface)
        if (searching) Text(tr("Je cherche…", "Searching…"), style = NkText.small, color = NK.muted, modifier = Modifier.breathe())
        else if (q.length >= 3 && results.isEmpty()) Text(tr("Aucun résultat. Essaie avec la ville.", "No results. Try with the city."), style = NkText.small, color = NK.muted)
        results.forEach { r ->
            Row(
                Modifier.fillMaxWidth().clip(NkShapes.card).clickable { vm.addPlace(r); onDismiss() }.padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                EmojiTile("📍", 40.dp, NK.surface)
                Column(Modifier.weight(1f)) {
                    Text(r.name, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(r.address, style = NkText.small, color = NK.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Text(tr("Cartes © les contributeurs d'OpenStreetMap", "Maps © OpenStreetMap contributors"), style = NkText.caption, color = NK.faint)
    }
}


/** « #recette → 🍝 À cuisiner » : le tri automatique en une ligne. */
@Composable
fun AutoSortChips(tag: String, emoji: String, name: String, modifier: Modifier = Modifier) {
    Row(modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tag, Modifier.clip(NkShapes.pill).background(NK.ink).padding(horizontal = 12.dp, vertical = 6.dp), style = NkText.label, color = NK.onInk)
        NkIcon("arrow_forward", size = 18.dp, tint = NK.muted)
        Text("$emoji $name", Modifier.clip(NkShapes.pill).background(NK.surface).padding(horizontal = 12.dp, vertical = 6.dp), style = NkText.label, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
