package app.nutkin.share

import app.nutkin.core.tr
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import app.nutkin.core.PlaceChoice
import app.nutkin.core.PlaceStatus
import app.nutkin.ui.places.toPlaceUi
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.ui.components.*
import app.nutkin.ui.isLinkLike
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

private const val CONFIRM_MS = 1_500L
/** Assez long pour voir la trouvaille arriver dans sa playlist. */
private const val SAVED_MS = 2_300L

@Composable
fun ShareSheet(vm: ShareViewModel, onClose: () -> Unit, onPaywall: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    LaunchedEffect(state.phase) {
        if (state.phase == Phase.Saved || state.phase == Phase.Duplicate) { delay(if (state.phase == Phase.Saved) SAVED_MS else CONFIRM_MS); onClose() }
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(shown, enter = fadeIn()) {
            Box(Modifier.fillMaxSize().background(NK.scrim).clickable(remember { MutableInteractionSource() }, null, onClick = onClose))
        }
        AnimatedVisibility(
            shown, Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(spring(Spring.DampingRatioLowBouncy, Spring.StiffnessMediumLow)) { it } + fadeIn(),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(NkShapes.sheetTop)
                    .background(NK.paper)
                    .clickable(remember { MutableInteractionSource() }, null) {}
                    .padding(top = 10.dp, bottom = bottomInset()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.width(36.dp).height(4.dp).clip(NkShapes.pill).background(NK.line))
                AnimatedContent(state.phase, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "share-phase") { phase ->
                    when (phase) {
                        Phase.Ready -> ReadyContent(state, vm, onClose)
                        Phase.Saved -> Confirm(tr("Rangé", "Saved"), state.collection?.let { tr("dans ${it.emoji} ${it.name}", "in ${it.emoji} ${it.name}") } ?: tr("dans ta bibliothèque", "in your library"), state)
                        Phase.Duplicate -> Confirm(tr("Déjà rangé", "Already saved"), state.collection?.let { tr("Il est déjà dans ${it.emoji} ${it.name}", "It's already in ${it.emoji} ${it.name}") } ?: tr("Tu l'avais déjà gardé", "You'd already kept it"), state)
                        Phase.Limit -> LimitContent(onPaywall, onClose)
                        Phase.NoLink -> NoLinkContent(onClose)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadyContent(state: ShareState, vm: ShareViewModel, onClose: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.86f).dp
    Column(Modifier.fillMaxWidth().heightIn(max = maxH).padding(top = 8.dp)) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp).enter(0, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            LogoMark(28.dp)
            Spacer(Modifier.width(10.dp))
            Text(tr("Ranger dans Nutkin", "Save to Nutkin"), Modifier.weight(1f), style = NkText.bodyStrong, color = NK.ink)
            NkIconButton("close", tr("Fermer", "Close"), onClose, style = IconButtonStyle.Gray)
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.platform.isLinkLike) LinkPreview(state, vm, Modifier.padding(horizontal = 20.dp).enter(60, 14.dp))
            else PreviewCard(state, Modifier.padding(horizontal = 20.dp).enter(60, 14.dp))

            if (state.fetch != Fetch.Loading && state.title.isBlank()) {
                NkField(state.title, vm::onTitleChange, tr("Ajoute un titre", "Add a title"), icon = "edit", modifier = Modifier.padding(horizontal = 20.dp))
            }

            AiNotices(Modifier.padding(horizontal = 20.dp))

            if (app.nutkin.core.Features.PLACES) PlacesSection(state, vm, onAdd = { adding = true })

            Column(Modifier.enter(120, 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Label(tr("Dans quelle playlist ?", "Which playlist?"), Modifier.padding(horizontal = 20.dp))
                val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                // La collection proposée (la dernière utilisée) doit être visible sans défiler.
                LaunchedEffect(state.collectionId, state.collections.size) {
                    val i = state.collections.indexOfFirst { it.id == state.collectionId }
                    if (i > 0) listState.animateScrollToItem(i)
                }
                LazyRow(state = listState, contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.collections, key = { it.id }) { c ->
                        NkChip(c.name, c.id == state.collectionId, { vm.onCollection(c.id) }, emoji = c.emoji)
                    }
                    item { NkChip(tr("Nouvelle", "New"), creating, { creating = !creating }, emoji = "＋") }
                }
                AnimatedVisibility(state.autoReason != null, enter = fadeIn() + slideInVertically { -it / 2 }) {
                    AutoReason(state.autoReason.orEmpty(), Modifier.padding(horizontal = 20.dp, vertical = 2.dp))
                }
                AnimatedVisibility(creating, enter = fadeIn() + slideInVertically { -it / 2 }) {
                    var name by remember { mutableStateOf("") }
                    var emoji by remember { mutableStateOf("") }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NkField(
                            name, { name = it }, tr("Nom de la playlist", "Playlist name"), label = tr("Nom de la nouvelle playlist", "New playlist name"),
                            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 6.dp),
                            trailing = {
                                NkButton(tr("Créer", "Create"), { vm.createPlaylist(name, emoji.ifBlank { null }); creating = false }, size = ButtonSize.Md, enabled = name.isNotBlank())
                            },
                        )
                        Label(if (emoji.isBlank()) tr("Un emoji ? (sinon je t'en propose un)", "An emoji? (otherwise I'll suggest one)") else tr("Emoji : $emoji", "Emoji: $emoji"), Modifier.padding(horizontal = 20.dp))
                        app.nutkin.ui.EmojiChooser(emoji, { emoji = it }, Modifier.padding(start = 20.dp))
                    }
                }
            }
        }
        val n = state.selectedPlaces.size
        Box(Modifier.fillMaxWidth().height(1.dp).background(NK.line))
        NkButton(
            if (n > 1) tr("Ranger avec $n lieux", "Save with $n places") else tr("Ranger", "Save"), vm::onRanger, full = true, enabled = !state.saving,
            modifier = Modifier.padding(horizontal = 20.dp).padding(top = 12.dp).enter(180, 12.dp),
        )
    }
    if (adding) AddPlaceSheet(onPick = { vm.onAddPlace(it); adding = false }, onDismiss = { adding = false })
}

/** « Choisie d'après l'IA · 87 % » avec une étincelle ; sinon « Choisie d'après #recette ». */
@Composable
fun AutoReason(reason: String, modifier: Modifier = Modifier) {
    val ai = reason.startsWith("l'IA") || reason.startsWith("l’IA") || reason.startsWith("AI ·")
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ai) Box(Modifier.size(22.dp).clip(NkShapes.pill).background(NK.accentSoft), contentAlignment = Alignment.Center) {
            NkIcon("auto_awesome", size = 14.dp, tint = NK.accent)
        }
        Text(if (ai) tr("Choisie d'après $reason", "Picked by $reason") else tr("Choisie d'après $reason", "Picked from $reason"), style = NkText.small, color = NK.accent)
    }
}

/** Astuce IA (une fois, fermable) et quota du jour atteint (une fois par jour). */
@Composable
private fun AiNotices(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val c = (context.applicationContext as app.nutkin.NutkinApp).container
    val ui = app.nutkin.ui.UiPrefs.get(context)
    if (!c.repository.aiAvailable) return
    val today = (System.currentTimeMillis() / 86_400_000L).toString()
    var quota by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // le quota se découvre pendant l'analyse : on regarde quelques secondes
        repeat(10) { if (c.repository.aiQuotaHit && ui.aiQuotaShownDay != today) { quota = true; ui.aiQuotaShownDay = today; return@LaunchedEffect }; delay(600) }
    }
    when {
        quota -> AiNotice("⏳", tr("Quota d'analyses atteint pour aujourd'hui", "Daily analysis limit reached"), tr("Le tri se fait sans l'IA jusqu'à demain.", "Sorting works without AI until tomorrow."), modifier) { quota = false }
        !c.prefs.aiEnabled && !ui.aiHintSeen -> AiNotice("✨", tr("Active l'IA dans Profil pour un tri plus juste", "Turn on AI in Me for sharper sorting"), null, modifier) { ui.aiHintSeen = true }
    }
}

@Composable
fun AiNotice(emoji: String, title: String, body: String?, modifier: Modifier = Modifier, onDismiss: () -> Unit) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(start = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(emoji, style = NkText.bodyStrong)
        Column(Modifier.weight(1f)) {
            Text(title, style = NkText.label, color = NK.ink)
            if (body != null) Text(body, style = NkText.small, color = NK.muted)
        }
        NkIconButton("close", tr("Fermer", "Close"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
    }
}

/** Aperçu de la vidéo : vignette, titre, « TikTok · @compte ». */
@Composable
private fun PreviewCard(state: ShareState, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).border(1.dp, NK.line, NkShapes.card).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(state, 72, 92)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                state.title.isNotBlank() -> Text(state.title, style = NkText.bodyStrong, color = NK.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                state.fetch == Fetch.Loading -> Skeleton()
                else -> Text(statusLine(state.fetch), style = NkText.small, color = NK.muted)
            }
            Text(
                tr("Depuis ", "From ") + state.platform.label + if (state.author.isNotBlank()) " · ${state.author}" else "",
                style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Les lieux repérés : carte « On a trouvé N lieux » soulignée de bleu, puis une carte par lieu (photo, nom,
 * catégorie · ville, case à cocher, chevron pour les détails), et « Ajouter un lieu ».
 */
@Composable
private fun PlacesSection(state: ShareState, vm: ShareViewModel, onAdd: () -> Unit) {
    val places = state.places
    var open by remember { mutableStateOf<String?>(null) }
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AnimatedVisibility(places.isNotEmpty(), enter = fadeIn() + slideInVertically { it / 3 }) {
            FoundCard(places.count { it.selected }.takeIf { it > 0 } ?: places.size, state.placesLoading)
        }
        places.forEachIndexed { i, c ->
            key(c.key) {
                PlaceChoiceCard(
                    c, expanded = open == c.key, onExpand = { open = if (open == c.key) null else c.key },
                    onToggle = { vm.onTogglePlace(i) }, onRemove = { vm.onRemovePlace(i) },
                    modifier = Modifier.enter(80 + i * 50, 10.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NkShapes.pill).clickable(role = Role.Button, onClick = onAdd).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(32.dp).clip(NkShapes.pill).background(NK.surface), contentAlignment = Alignment.Center) { NkIcon("add_location_alt", size = 18.dp, tint = NK.ink) }
            Text(if (places.isEmpty()) tr("Ajouter un lieu", "Add a place") else tr("Ajouter un autre lieu", "Add another place"), style = NkText.label, color = NK.ink)
        }
    }
}

@Composable
fun FoundCard(n: Int, loading: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.accentSoft).border(2.dp, NK.accent, NkShapes.card).padding(16.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                append(tr("On a trouvé ", "We found "))
                pushStyle(androidx.compose.ui.text.SpanStyle(color = NK.accent))
                append(if (n > 1) tr("$n lieux", "$n places") else tr("1 lieu", "1 place"))
                pop()
                append(" !")
            },
            style = NkText.title3, color = NK.ink,
        )
        Text(
            if (loading) tr("Je les place sur la carte…", "Putting them on the map…") else tr("Voici tout ce qu'on a repéré. Décoche ce que tu ne veux pas garder.", "Here's everything we spotted. Uncheck what you don't want to keep."),
            style = NkText.small, color = NK.muted, modifier = if (loading) Modifier.breathe() else Modifier,
        )
    }
}

/** Carte d'un lieu proposé. En cours de localisation : petit reflet sur la ligne du dessous. */
@Composable
fun PlaceChoiceCard(
    c: PlaceChoice, expanded: Boolean, onExpand: () -> Unit, onToggle: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val d = c.candidate.details
    Column(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface)
            .border(1.dp, if (c.selected) NK.line else androidx.compose.ui.graphics.Color.Transparent, NkShapes.card)
            .graphicsLayer { alpha = if (c.selected) 1f else 0.6f },
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (expanded) tr("Replier", "Collapse") else tr("Détails", "Details"), onClick = onExpand).padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(60.dp).clip(NkShapes.tile).background(NK.paper), contentAlignment = Alignment.Center) {
                // photo qui ne charge pas (lien mort, hors ligne) : l'emoji du genre, jamais un carré vide
                val photo = c.photoUrl
                if (photo != null) app.nutkin.ui.PreviewImage(photo, Modifier.fillMaxSize(), fallback = { Sticker(c.emoji, 44.dp) })
                else Sticker(c.emoji, 44.dp)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(c.name, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.status == PlaceStatus.LOADING) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(c.emoji, style = NkText.small)
                    Box(Modifier.width(110.dp).height(12.dp).clip(NkShapes.pill).background(NK.surfaceDeep).shimmer())
                } else Text(
                    c.emoji + " " + c.subtitle + if (c.status == PlaceStatus.FAILED && !c.located) tr(" · pas encore sur la carte", " · not on the map yet") else "",
                    style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Checkbox(c.selected, onToggle, c.name)
            NkIcon(if (expanded) "keyboard_arrow_down" else "expand_more", size = 22.dp, tint = NK.muted, modifier = Modifier.graphicsLayer { rotationZ = if (expanded) 180f else 0f })
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val address = d?.address?.ifBlank { null } ?: c.candidate.address.ifBlank { null }
                if (address != null) DetailLine("location_on", address)
                d?.openingHours?.ifBlank { null }?.let { DetailLine("schedule", it) }
                d?.cuisine?.ifBlank { null }?.let { DetailLine("restaurant", it.replace(';', ',').replace('_', ' ')) }
                d?.phone?.ifBlank { null }?.let { DetailLine("call", it) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NkButton(tr("Avis et notes", "Reviews"), { app.nutkin.ui.MapsIntents.reviews(context, c.name, address ?: c.candidate.context?.name.orEmpty()) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "rate_review")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    d?.website?.ifBlank { null }?.let { w -> NkButton(tr("Site", "Website"), { app.nutkin.ui.openLink(context, w) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "language") }
                    if (c.located) NkButton(tr("Voir", "View"), { app.nutkin.ui.MapsIntents.open(context, c.candidate.lat!!, c.candidate.lon!!, c.name) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "map")
                    NkButton(tr("Retirer", "Remove"), onRemove, size = ButtonSize.Md, variant = ButtonVariant.Ghost, icon = "delete")
                }
                if (address == null && d == null) Text(tr("Pas plus de détails pour l'instant : Nutkin complétera plus tard.", "No more details for now: Nutkin will fill them in later."), style = NkText.small, color = NK.muted)
            }
        }
    }
}

@Composable
private fun DetailLine(icon: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        NkIcon(icon, size = 16.dp, tint = NK.muted, modifier = Modifier.padding(top = 2.dp))
        Text(text, style = NkText.small, color = NK.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** Case à cocher ronde (48 dp de zone tactile). */
@Composable
private fun Checkbox(on: Boolean, onToggle: () -> Unit, name: String) {
    Box(
        Modifier.size(48.dp).clickable(role = Role.Checkbox, onClick = onToggle).semantics {
            selected = on; contentDescription = if (on) tr("Garder $name", "Keep $name") else tr("$name écarté", "$name skipped")
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(26.dp).clip(NkShapes.pill).background(if (on) NK.accent else androidx.compose.ui.graphics.Color.Transparent)
                .border(2.dp, if (on) NK.accent else NK.faint, NkShapes.pill),
            contentAlignment = Alignment.Center,
        ) { if (on) NkIcon("check", size = 18.dp, tint = NK.white) }
    }
}

/** Ajouter un lieu à la main : recherche OpenStreetMap. */
@Composable
private fun AddPlaceSheet(onPick: (app.nutkin.core.Place) -> Unit, onDismiss: () -> Unit) {
    val repo = androidx.compose.ui.platform.LocalContext.current.let { (it.applicationContext as app.nutkin.NutkinApp).container.repository }
    var q by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<app.nutkin.core.GeoResult>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(q) {
        if (q.trim().length < 3) { results = emptyList(); return@LaunchedEffect }
        delay(450)
        busy = true
        results = runCatching { repo.geocoder.search(q) }.getOrDefault(emptyList())
        busy = false
    }
    app.nutkin.ui.NkSheet(onDismiss) {
        Text(tr("Ajouter un lieu", "Add a place"), style = NkText.title2, color = NK.ink)
        NkField(q, { q = it }, tr("Nom d'un lieu, d'une adresse, d'une ville", "Name of a place, an address, a city"), icon = "search", label = tr("Lieu", "Place"), tone = NK.surface)
        if (busy) Text(tr("Je cherche…", "Searching…"), style = NkText.small, color = NK.muted, modifier = Modifier.breathe())
        else if (q.trim().length >= 3 && results.isEmpty()) Text(tr("Aucun résultat. Essaie avec la ville.", "No results. Try with the city."), style = NkText.small, color = NK.muted)
        results.forEach { r ->
            app.nutkin.ui.screens.PlaceRow(r.toPlaceUi(), null) { onPick(app.nutkin.core.Place(r.name, r.address, r.lat, r.lon)) }
        }
        Text(tr("Recherche © les contributeurs d'OpenStreetMap", "Search © OpenStreetMap contributors"), style = NkText.caption, color = NK.faint)
    }
}

/** Aperçu d'un site ou d'une publication : carte image + site + titre + domaine, squelette pendant le chargement. */
@Composable
private fun LinkPreview(state: ShareState, vm: ShareViewModel, modifier: Modifier = Modifier) {
    val loading = state.fetch == Fetch.Loading && state.title.isBlank() && state.thumbnailUrl == null
    val nothing = state.fetch != Fetch.Loading && state.title.isBlank() && state.thumbnailUrl == null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        app.nutkin.ui.LinkPreviewCard(
            url = state.url, platform = state.platform,
            siteName = state.author, title = state.title, description = state.caption,
            image = state.thumbnailUrl, loading = loading, imageHeight = 132.dp,
        )
        if (nothing) Text(
            if (state.fetch == Fetch.Offline) tr("Pas de réseau : l'aperçu se complétera tout seul. Le lien sera bien rangé.", "No network: the preview will fill in by itself. The link is saved.")
            else tr("Aperçu indisponible : le lien sera quand même bien rangé.", "Preview unavailable: the link is saved anyway."),
            style = NkText.small, color = NK.muted,
        )
        AnimatedVisibility(app.nutkin.core.Features.PLACES && state.place != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut()) {
            state.place?.let { PlaceTag(it.name, it.located) { vm.removePlace() } }
        }
    }
}

private fun statusLine(f: Fetch) = when (f) {
    Fetch.Offline -> tr("Pas de réseau. L'aperçu se complétera tout seul.", "No network. The preview will fill in by itself.")
    Fetch.Failed -> tr("Pas d'aperçu pour ce lien. Ajoute un titre si tu veux.", "No preview for this link. Add a title if you like.")
    else -> ""
}

@Composable
private fun Skeleton() {
    Column(Modifier.breathe(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.fillMaxWidth(0.92f).height(13.dp).clip(NkShapes.pill).background(NK.surfaceDeep))
        Box(Modifier.fillMaxWidth(0.7f).height(13.dp).clip(NkShapes.pill).background(NK.surfaceDeep))
        Box(Modifier.fillMaxWidth(0.4f).height(13.dp).clip(NkShapes.pill).background(NK.surfaceDeep))
    }
}

@Composable
fun PlaceTag(name: String, located: Boolean, onRemove: (() -> Unit)? = null) {
    Row(
        Modifier.clip(NkShapes.pill).background(NK.accentSoft).padding(start = 10.dp, end = if (onRemove != null) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("📍", style = NkText.small)
        Text(name, style = NkText.label, color = NK.accent, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 7.dp).widthIn(max = 150.dp))
        if (onRemove != null) Box(Modifier.size(32.dp).clickable(onClick = onRemove), contentAlignment = Alignment.Center) {
            NkIcon("close", size = 16.dp, tint = NK.accent)
        }
    }
}

@Composable
private fun Thumb(state: ShareState, w: Int = 88, h: Int = 112) {
    Box(Modifier.size(w.dp, h.dp).clip(NkShapes.thumb).background(NK.surface), contentAlignment = Alignment.Center) {
        if (state.thumbnailUrl != null) {
            AsyncImage(state.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            NkIcon(if (state.fetch == Fetch.Offline) "cloud_off" else "link", size = 26.dp, tint = NK.faint)
        }
    }
}

@Composable
private fun Confirm(title: String, sub: String, state: ShareState) {
    val pop = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow)) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 30.dp, bottom = 22.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.phase == Phase.Saved) FlyToPlaylist(state)
        else Box(contentAlignment = Alignment.Center) {
            PulseRing(color = NK.green, size = 120.dp)
            Box(
                Modifier.size(76.dp).graphicsLayerScale(pop.value).clip(NkShapes.pill).background(NK.ink),
                contentAlignment = Alignment.Center,
            ) { DrawCheck(size = 38.dp, stroke = 4.5.dp) }
        }
        Spacer(Modifier.height(6.dp))
        Text(title, Modifier.enter(250, 12.dp), style = NkText.title1, color = NK.ink)
        Text(sub, Modifier.enter(330, 10.dp), style = NkText.body, color = NK.muted, textAlign = TextAlign.Center)
        val kept = state.selectedPlaces
        if (app.nutkin.core.Features.PLACES && kept.size > 1) Box(Modifier.enter(420, 10.dp)) { PlaceTag(tr("${kept.size} lieux sur ta carte", "${kept.size} places on your map"), true) }
        else if (app.nutkin.core.Features.PLACES && state.place != null) Box(Modifier.enter(420, 10.dp)) { PlaceTag(state.place.name, state.place.located) }
    }
}

/** La trouvaille s'envole vers sa playlist, qui rebondit : « +1 🌰 ». [progress] fige l'instant (captures). */
@Composable
internal fun FlyToPlaylist(state: ShareState, progress: Float? = null) {
    val haptics = app.nutkin.ui.components.rememberHaptics()
    val fly = remember { androidx.compose.animation.core.Animatable(0f) }
    val bounce = remember { androidx.compose.animation.core.Animatable(1f) }
    var landed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(350)
        haptics.tick()
        fly.animateTo(1f, androidx.compose.animation.core.tween(620, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        landed = true
        haptics.success()
        bounce.snapTo(1.35f)
        bounce.animateTo(1f, spring(Spring.DampingRatioHighBouncy, Spring.StiffnessMedium))
    }
    Box(Modifier.fillMaxWidth().height(170.dp), contentAlignment = Alignment.TopCenter) {
        app.nutkin.ui.components.StickerTile(
            state.collection?.emoji ?: "🌰", 88.dp, Modifier.padding(top = 4.dp).graphicsLayerScale(bounce.value),
        )
        val p = progress ?: fly.value
        if (p < 1f) Box(
            Modifier.padding(top = 76.dp).size(68.dp, 88.dp).graphicsLayer {
                translationY = -p * 76.dp.toPx()
                translationX = kotlin.math.sin(p * Math.PI).toFloat() * 46.dp.toPx()
                rotationZ = -8f + 26f * p
                val k = 1f - 0.78f * p
                scaleX = k; scaleY = k
                alpha = if (p > 0.85f) (1f - p) / 0.15f else 1f
                shadowElevation = 12.dp.toPx()
                shape = NkShapes.thumb
                clip = true
            }.background(NK.surface),
            contentAlignment = Alignment.Center,
        ) {
            if (state.thumbnailUrl != null) AsyncImage(state.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Text("🎬", style = NkText.title1)
        }
        app.nutkin.ui.components.FloatingReward("+1 🌰", landed, Modifier.padding(start = 130.dp, top = 30.dp))
    }
}

private fun Modifier.graphicsLayerScale(s: Float) = this.then(Modifier.graphicsLayer { scaleX = s; scaleY = s })

@Composable
private fun LimitContent(onPaywall: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LogoMark(44.dp)
        Text(tr("Tes 30 places gratuites sont prises", "Your 30 free spots are taken"), style = NkText.title2, color = NK.ink)
        Text(
            tr("Passe à Nutkin Pro pour tout garder, sans limite. Ton lien reste prêt : la feuille revient juste après l'achat.", "Go Nutkin Pro to keep everything, no limits. Your link stays ready: the sheet comes back right after you buy."),
            style = NkText.body, color = NK.muted,
        )
        NkButton(tr("Voir l'offre", "See the offer"), onPaywall, full = true)
        NkButton(tr("Fermer", "Close"), onClose, full = true, variant = ButtonVariant.Ghost, size = ButtonSize.Md)
    }
}

@Composable
private fun NoLinkContent(onClose: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Je ne vois pas de lien", "I don't see a link"), style = NkText.title2, color = NK.ink)
        Text(tr("Partage une vidéo ou une page, pas du texte seul.", "Share a video or a page, not just text."), style = NkText.body, color = NK.muted)
        NkButton(tr("Fermer", "Close"), onClose, full = true, variant = ButtonVariant.Secondary)
    }
}
