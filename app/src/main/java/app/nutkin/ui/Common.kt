package app.nutkin.ui

import app.nutkin.core.tr
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.nutkin.AppContainer
import app.nutkin.NutkinApp
import app.nutkin.core.DefaultCollections
import app.nutkin.core.Platform
import app.nutkin.core.PlatformDetector
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import app.nutkin.ui.theme.Space
import coil.compose.AsyncImage
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Context.container: AppContainer get() = (applicationContext as NutkinApp).container

@Composable
inline fun <reified T : ViewModel> appViewModel(key: String? = null, crossinline create: (AppContainer) -> T): T {
    val c = LocalContext.current.container
    return viewModel(key = key, factory = viewModelFactory { initializer { create(c) } })
}

private val frInt = NumberFormat.getIntegerInstance(Locale.FRANCE)
private val enInt = NumberFormat.getIntegerInstance(Locale.US)

/** « 1 234 trouvailles » en français, « 1,234 finds » en anglais. */
fun videos(n: Int): String = "${frNumber(n)} ${app.nutkin.core.plural(n, "trouvaille", "trouvailles", "find", "finds")}"
/** Nombre dans l'écriture de la langue de l'interface (espace insécable en français, virgule en anglais). */
fun frNumber(n: Int): String = (if (app.nutkin.core.Lang.fr) frInt else enInt).format(n)

fun SaveEntity.platformEnum() = Platform.fromName(platform)

fun SaveEntity.displayTitle(): String = title.ifBlank {
    caption.lineSequence().firstOrNull().orEmpty().trim().take(120).ifBlank {
        if (platformEnum() == Platform.Web) PlatformDetector.hostOf(url) ?: tr("Lien web", "Web link") else platformEnum().kindLabel
    }
}

fun SaveEntity.thumbModel(): Any? = thumbnailPath?.takeIf { File(it).exists() }?.let { File(it) } ?: thumbnailUrl

fun SaveEntity.dateLabel(): String = SimpleDateFormat(if (app.nutkin.core.Lang.fr) "d MMMM yyyy" else "MMMM d, yyyy", app.nutkin.core.Lang.locale).format(Date(createdAt))

fun openLink(context: Context, url: String) {
    val site = listOf("tiktok.", "instagram.", "youtu", "spotify.", "google.com/maps", "netlify.app").firstOrNull { it in url }?.trimEnd('.') ?: "other"
    app.nutkin.data.Analytics.log("open_external", "site" to site)
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun shareLink(context: Context, url: String, title: String) {
    app.nutkin.data.Analytics.feature("share_link")
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url).putExtra(Intent.EXTRA_SUBJECT, title)
    runCatching { context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/**
 * Vignette : la copie locale si on l'a (elle survit à un post supprimé), sinon l'image distante, sinon un fond gris
 * avec l'emoji de la collection. Liens web : icône de site posée sur une tuile, ou initiale du domaine.
 */
@Composable
fun Thumbnail(save: SaveEntity, modifier: Modifier = Modifier, emoji: String? = null, emojiSize: Dp = 34.dp, tone: androidx.compose.ui.graphics.Color = NK.surface) {
    Box(modifier.background(tone), contentAlignment = Alignment.Center) {
        val model = save.thumbModel()
        val example = Examples.photoRes(save)
        val linkLike = save.platformEnum().isLinkLike
        val fallback: @Composable () -> Unit = {
            if (linkLike) WebTile(save.domain(), Modifier.fillMaxSize(), initialSize = emojiSize)
            else Text(emoji ?: "📍", fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { emojiSize.toSp() })
        }
        if (example != null) {
            DemoPhoto(example, Modifier.fillMaxSize())
        } else if (model != null) {
            PreviewImage(model, Modifier.fillMaxSize(), iconHint = linkLike && looksLikeIcon(save.thumbnailUrl), domain = if (linkLike) save.domain() else null, fallback = fallback)
        } else fallback()
    }
}

/** Pastille de sélection (mode sélection multiple) : rond vide, ou plein avec une coche. */
@Composable
fun SelectionDot(selected: Boolean, modifier: Modifier = Modifier) {
    val s by androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0f, androidx.compose.animation.core.spring(0.5f, androidx.compose.animation.core.Spring.StiffnessMedium), label = "sel")
    Box(
        modifier.size(28.dp).clip(NkShapes.pill).background(NK.black.copy(alpha = 0.35f))
            .border(2.dp, NK.white, NkShapes.pill),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().graphicsLayer { scaleX = s; scaleY = s; alpha = s }.clip(NkShapes.pill).background(NK.accent), contentAlignment = Alignment.Center) {
            if (selected) NkIcon("check", size = 18.dp, tint = NK.white)
        }
    }
}

typealias CollectionIndex = Map<Long, CollectionWithCount>

fun List<CollectionWithCount>.index(): CollectionIndex = associateBy { it.id }

/** Carte de trouvaille : grande vignette, titre, collection. Un appui long ouvre les actions. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SaveCard(
    save: SaveEntity,
    collections: CollectionIndex,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    aspect: Float = 0.82f,
    delayMs: Int = 0,
    selected: Boolean? = null,
    longClickLabel: String = "Actions",
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val col = collections[save.collectionId]
    val linkLike = save.platformEnum().isLinkLike
    val inset by androidx.compose.animation.core.animateFloatAsState(if (selected == true) 0.93f else 1f, androidx.compose.animation.core.spring(0.6f, androidx.compose.animation.core.Spring.StiffnessMedium), label = "card-sel")
    Column(
        modifier
            .enter(delayMs, 26.dp)
            .pressScale(source, 0.97f)
            .combinedClickable(
                source, null, role = Role.Button, onClick = onClick, onLongClickLabel = longClickLabel,
                onLongClick = onLongClick?.let { l -> { haptics.success(); l() } },
            )
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).graphicsLayer { scaleX = inset; scaleY = inset }.hero(save.id).clip(NkShapes.card)
            .then(if (selected == true) Modifier.border(3.dp, NK.accent, NkShapes.card) else Modifier)) {
            Thumbnail(save, Modifier.fillMaxSize(), col?.emoji, 40.dp)
            if (selected != null) SelectionDot(selected, Modifier.align(Alignment.BottomEnd).padding(10.dp))
            Text(
                save.platformEnum().label,
                Modifier.align(Alignment.TopStart).padding(10.dp).clip(NkShapes.pill)
                    .background(NK.black.copy(alpha = 0.6f)).padding(horizontal = 9.dp, vertical = 4.dp),
                style = NkText.caption, color = NK.white,
            )
            if (save.hasPlace) Text(
                "📍",
                Modifier.align(Alignment.TopEnd).padding(10.dp).clip(NkShapes.pill).background(NK.black.copy(alpha = 0.6f)).padding(horizontal = 7.dp, vertical = 3.dp),
                style = NkText.small,
            )
        }
        Column(Modifier.padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (linkLike && !save.isExample) Text(save.sourceLine(), style = NkText.caption, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(save.displayTitle(), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(col?.let { "${it.emoji} ${it.name}" }, save.placeName.takeIf { it.isNotBlank() }).joinToString(" · "),
                style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SaveRow(
    save: SaveEntity,
    collections: CollectionIndex,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    delayMs: Int = 0,
    highlight: String = "",
    selected: Boolean? = null,
    longClickLabel: String = "Actions",
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val col = collections[save.collectionId]
    val linkLike = save.platformEnum().isLinkLike
    Row(
        modifier
            .fillMaxWidth()
            .enter(delayMs, 16.dp)
            .pressScale(source, 0.98f)
            .clip(NkShapes.card)
            .then(if (selected == true) Modifier.background(NK.accentSoft) else Modifier)
            .combinedClickable(
                source, null, role = Role.Button, onClick = onClick, onLongClickLabel = longClickLabel,
                onLongClick = onLongClick?.let { l -> { haptics.success(); l() } },
            )
            .then(if (selected != null) Modifier.semantics { this.selected = selected } else Modifier)
            .padding(vertical = 6.dp, horizontal = if (selected != null) 8.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            Thumbnail(save, Modifier.size(width = 64.dp, height = 80.dp).clip(NkShapes.thumb), col?.emoji, 24.dp)
            if (selected != null) SelectionDot(selected, Modifier.align(Alignment.BottomEnd).padding(4.dp).size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(highlight(save.displayTitle(), highlight, NK.accent), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    if (linkLike && !save.isExample) save.sourceLine() else save.platformEnum().label,
                    col?.let { "${it.emoji} ${it.name}" },
                ).joinToString(" · "),
                style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (save.hasPlace) Text(highlight("📍 ${save.placeName}", highlight, NK.accent), style = NkText.small, color = NK.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Couverture de collection : mosaïque 2 × 2 des dernières vignettes, ou l'emoji sur fond gris si elle est vide. */
@Composable
fun CollectionCover(saves: List<SaveEntity>, emoji: String, modifier: Modifier = Modifier) {
    Box(modifier.clip(NkShapes.card).background(NK.surface), contentAlignment = Alignment.Center) {
        if (saves.isEmpty()) {
            Text(emoji, fontSize = with(androidx.compose.ui.platform.LocalDensity.current) { 44.dp.toSp() })
        } else {
            Column(Modifier.fillMaxSize().padding(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                (0..1).forEach { r ->
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (0..1).forEach { c ->
                            val s = saves.getOrNull(r * 2 + c)
                            val big = 16.dp; val small = 6.dp
                            val shape = androidx.compose.foundation.shape.RoundedCornerShape(
                                topStart = if (r == 0 && c == 0) big else small, topEnd = if (r == 0 && c == 1) big else small,
                                bottomStart = if (r == 1 && c == 0) big else small, bottomEnd = if (r == 1 && c == 1) big else small,
                            )
                            if (s != null) Thumbnail(s, Modifier.weight(1f).fillMaxHeight().clip(shape), emoji, 18.dp)
                            else Box(Modifier.weight(1f).fillMaxHeight().clip(shape).background(NK.surfaceDeep.copy(alpha = 0.6f)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun <T> ChipRow(
    items: List<T>,
    label: (T) -> String,
    selected: (T) -> Boolean,
    onClick: (T) -> Unit,
    modifier: Modifier = Modifier,
    emoji: (T) -> String? = { null },
    count: (T) -> Int? = { null },
) {
    LazyRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp)) {
        items(items) { item -> NkChip(label(item), selected(item), { onClick(item) }, emoji = emoji(item), count = count(item)) }
    }
}

/** Place à laisser sous le contenu d'un onglet : la barre du bas (posée sur la barre système) et un peu d'air. */
@Composable
fun navBarClearance(): Dp = Space.navBarHeight + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 16.dp

// ---------- feuilles ----------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NkSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = NK.paper,
        scrimColor = NK.scrim,
        shape = NkShapes.sheetTop,
        dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 6.dp).width(36.dp).height(4.dp).clip(NkShapes.pill).background(NK.line)) },
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
fun SheetAction(label: String, onClick: () -> Unit, emoji: String? = null, danger: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(NkShapes.card).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (emoji != null) EmojiTile(emoji, 40.dp, NK.surface)
        Text(label, style = NkText.bodyStrong, color = if (danger) NK.red else NK.ink)
    }
}

@Composable
fun SaveActionsSheet(save: SaveEntity, collections: CollectionIndex, onDismiss: () -> Unit, onAddToCollection: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val col = collections[save.collectionId]
    NkSheet(onDismiss) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(save, Modifier.size(48.dp, 60.dp).clip(NkShapes.tile), col?.emoji, 20.dp)
            Column(Modifier.weight(1f)) {
                Text(save.displayTitle(), style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(save.platformEnum().label, style = NkText.small, color = NK.muted)
            }
        }
        if (!save.isExample) SheetAction(save.platformEnum().openLabel, { openLink(context, save.url); onDismiss() }, "↗️")
        SheetAction(tr("Changer de playlist", "Change playlist"), onAddToCollection, "🗂️")
        if (!save.isExample) SheetAction(tr("Partager le lien", "Share the link"), { shareLink(context, save.url, save.displayTitle()); onDismiss() }, "📤")
        SheetAction(tr("Supprimer", "Delete"), onDelete, "🗑️", danger = true)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PickCollectionSheet(current: Long?, collections: List<CollectionWithCount>, onPick: (Long) -> Unit, onCreate: (String, String) -> Unit, onDismiss: () -> Unit) {
    var creating by remember { mutableStateOf(false) }
    NkSheet(onDismiss) {
        Text(tr("Dans quelle playlist ?", "Which playlist?"), style = NkText.title2, color = NK.ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            collections.forEach { c -> NkChip(c.name, c.id == current, { onPick(c.id) }, emoji = c.emoji, count = c.count) }
            NkChip(tr("Nouvelle", "New"), false, { creating = true }, emoji = "＋")
        }
    }
    if (creating) CollectionEditorSheet(tr("Nouvelle playlist", "New playlist"), "", DefaultCollections.emojiChoices.first(), tr("Créer", "Create"), { n, e -> onCreate(n, e); creating = false }, { creating = false })
}

/**
 * Créer ou modifier une playlist : nom, emoji (deviné d'après le nom), puis « Ajout automatique » : une description
 * et des conditions à inclure / exclure que le tri (IA ou mots) respecte. [rules] : réglages actuels.
 */
@Composable
fun CollectionEditorSheet(
    title: String, name: String, emoji: String, confirm: String,
    onConfirm: (String, String, app.nutkin.core.PlaylistRules) -> Unit, onDismiss: () -> Unit,
    rules: app.nutkin.core.PlaylistRules = app.nutkin.core.PlaylistRules(),
) {
    var n by remember { mutableStateOf(name) }
    var e by remember { mutableStateOf(emoji) }
    // l'emoji suit le nom (« Idées posters » → 🖼️) tant qu'on ne l'a pas choisi soi-même ; pas pour une playlist existante
    var picked by remember { mutableStateOf(name.isNotBlank()) }
    var auto by remember { mutableStateOf(rules.autoAdd) }
    var desc by remember { mutableStateOf(rules.description) }
    val include = remember { androidx.compose.runtime.mutableStateListOf(*rules.include.toTypedArray()) }
    val exclude = remember { androidx.compose.runtime.mutableStateListOf(*rules.exclude.toTypedArray()) }
    NkSheet(onDismiss) {
        Column(Modifier.heightIn(max = 620.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = NkText.title2, color = NK.ink)
            // aperçu en direct : l'emoji choisi (ou tapé) et le nom
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                EmojiTile(e, 56.dp, NK.surface)
                Text(n.ifBlank { tr("Nom de la playlist", "Playlist name") }, style = NkText.title3, color = if (n.isBlank()) NK.faint else NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            NkField(n, { n = it; if (!picked) app.nutkin.core.EmojiGuess.forName(it)?.let { g -> e = g } }, tr("Nom de la playlist", "Playlist name"), tone = NK.surface)
            Label(if (picked) tr("Un emoji pour la reconnaître", "An emoji to recognize it") else tr("Emoji choisi d'après le nom, touche-en un autre si tu veux", "Emoji picked from the name, tap another if you like"))
            EmojiChooser(e, { e = it; picked = true })

            Box(Modifier.fillMaxWidth().height(1.dp).background(NK.line))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(tr("Ajout automatique", "Auto-add"), style = NkText.bodyStrong, color = NK.ink)
                    Text(
                        if (auto) tr("Les nouvelles trouvailles qui correspondent arrivent ici toutes seules", "New finds that match land here on their own") else tr("Rien n'arrive ici sans toi", "Nothing lands here without you"),
                        style = NkText.small, color = NK.muted,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = auto, onCheckedChange = { auto = it },
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = NK.white, checkedTrackColor = NK.accent, uncheckedThumbColor = NK.muted,
                        uncheckedTrackColor = NK.surfaceDeep, uncheckedBorderColor = NK.faint,
                    ),
                    modifier = Modifier.semantics { contentDescription = tr("Ajout automatique", "Auto-add") },
                )
            }
            androidx.compose.animation.AnimatedVisibility(auto) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    NkField(desc, { desc = it.take(200) }, tr("Décris-la en une phrase (facultatif)", "Describe it in one sentence (optional)"), tone = NK.surface, singleLine = false, label = "Description")
                    RulesBox(include, include = true, tr("Ajoute une condition, p. ex. « recettes végétariennes »", "Add a condition, e.g. “vegetarian recipes”"))
                    RulesBox(exclude, include = false, tr("Ajoute ce qu'il faut exclure, p. ex. « desserts »", "Add what to exclude, e.g. “desserts”"))
                    Text(
                        tr("Le tri lit ces conditions comme toi : le sens compte, pas seulement les mots. Une trouvaille qui tombe dans « exclure » ne vient jamais ici.", "Sorting reads these conditions like you do: meaning counts, not just words. A find that falls under “exclude” never lands here."),
                        style = NkText.small, color = NK.muted,
                    )
                }
            }
            NkButton(
                confirm,
                { onConfirm(n, e, app.nutkin.core.PlaylistRules(auto, desc.trim(), include.toList(), exclude.toList())) },
                full = true, enabled = n.isNotBlank(),
            )
        }
    }
}

/** Ancienne signature (nom, emoji) : réglages d'ajout automatique par défaut. */
@Composable
fun CollectionEditorSheet(title: String, name: String, emoji: String, confirm: String, onConfirm: (String, String) -> Unit, onDismiss: () -> Unit) =
    CollectionEditorSheet(title, name, emoji, confirm, { n, e, _ -> onConfirm(n, e) }, onDismiss)

/** Liste de conditions : coche verte (à inclure) ou croix rouge (à exclure), « × » pour retirer, champ pour ajouter. */
@Composable
private fun RulesBox(items: androidx.compose.runtime.snapshots.SnapshotStateList<String>, include: Boolean, placeholder: String) {
    var draft by remember { mutableStateOf("") }
    val haptics = rememberHaptics()
    val mark = if (include) NK.green else NK.red
    fun add() { val v = draft.trim(); if (v.isNotEmpty() && items.none { it.equals(v, true) }) { items += v.take(80); haptics.tick() }; draft = "" }
    Column(Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface)) {
        items.forEachIndexed { i, text ->
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp).clip(NkShapes.pill).background(mark), contentAlignment = Alignment.Center) {
                    NkIcon(if (include) "check" else "close", size = 15.dp, tint = NK.white)
                }
                Text(text, Modifier.weight(1f), style = NkText.body, color = NK.ink)
                NkIconButton("close", tr("Retirer « $text »", "Remove “$text”"), { items.removeAt(i) }, style = IconButtonStyle.Plain, tint = NK.muted)
            }
            Box(Modifier.padding(start = 50.dp).fillMaxWidth().height(1.dp).background(NK.line))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(24.dp).clip(NkShapes.pill).background(mark.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                NkIcon(if (include) "check" else "close", size = 15.dp, tint = NK.white)
            }
            androidx.compose.foundation.text.BasicTextField(
                draft, { draft = it.take(80) }, Modifier.weight(1f).semantics { contentDescription = placeholder },
                textStyle = NkText.body.copy(color = NK.ink), singleLine = true,
                cursorBrush = androidx.compose.ui.graphics.SolidColor(NK.accent),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { add() }),
                decorationBox = { inner -> Box { if (draft.isEmpty()) Text(placeholder, style = NkText.body, color = NK.faint, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() } },
            )
            NkIconButton("add", tr("Ajouter", "Add"), { add() }, style = IconButtonStyle.Plain, tint = if (draft.isBlank()) NK.faint else NK.accent)
        }
    }
}

@Composable
fun ConfirmSheet(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    NkSheet(onDismiss) {
        Text(title, style = NkText.title2, color = NK.ink)
        Text(body, style = NkText.body, color = NK.muted)
        NkButton(confirm, onConfirm, full = true, variant = ButtonVariant.Danger)
        NkButton(tr("Annuler", "Cancel"), onDismiss, full = true, variant = ButtonVariant.Ghost, size = ButtonSize.Md)
    }
}

/**
 * Ligne qu'on fait glisser : vers la droite pour changer de playlist, vers la gauche pour supprimer (avec « Annuler »).
 * Les deux gestes existent aussi comme actions TalkBack, et dans le menu de l'appui long.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeSaveRow(
    save: SaveEntity,
    collections: CollectionIndex,
    onClick: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    delayMs: Int = 0,
    highlight: String = "",
    selected: Boolean? = null,
    longClickLabel: String = "Actions",
) {
    val haptics = rememberHaptics()
    val state = androidx.compose.material3.rememberSwipeToDismissBoxState(positionalThreshold = { it * 0.32f })
    val move by rememberUpdatedState(onMove)
    val delete by rememberUpdatedState(onDelete)
    LaunchedEffect(state.currentValue) {
        when (state.currentValue) {
            androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd -> { haptics.tick(); state.reset(); move() }
            androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> { haptics.success(); delete(); state.reset() }
            else -> Unit
        }
    }
    androidx.compose.material3.SwipeToDismissBox(
        state,
        backgroundContent = {
            val dir = state.dismissDirection
            val toStart = dir == androidx.compose.material3.SwipeToDismissBoxValue.EndToStart
            val active = dir != androidx.compose.material3.SwipeToDismissBoxValue.Settled
            Row(
                Modifier.fillMaxSize().clip(NkShapes.card).background(if (!active) androidx.compose.ui.graphics.Color.Transparent else if (toStart) NK.redSoft else NK.accentSoft)
                    .padding(horizontal = 22.dp),
                horizontalArrangement = if (toStart) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (active) {
                    val p = state.progress.coerceIn(0f, 1f)
                    Row(
                        Modifier.graphicsLayerScale(0.8f + 0.2f * (p / 0.32f).coerceAtMost(1f)),
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        NkIcon(if (toStart) "delete" else "folder", size = 22.dp, tint = if (toStart) NK.red else NK.accent)
                        Text(if (toStart) tr("Supprimer", "Delete") else tr("Changer de playlist", "Change playlist"), style = NkText.label, color = if (toStart) NK.red else NK.accent)
                    }
                }
            }
        },
        gesturesEnabled = selected == null,
        modifier = modifier.semantics {
            customActions = listOf(
                androidx.compose.ui.semantics.CustomAccessibilityAction(tr("Changer de playlist", "Change playlist")) { onMove(); true },
                androidx.compose.ui.semantics.CustomAccessibilityAction(tr("Supprimer", "Delete")) { onDelete(); true },
            )
        },
    ) {
        Box(Modifier.background(NK.canvas)) { SaveRow(save, collections, onClick, onLongClick = onLongClick, delayMs = delayMs, highlight = highlight, selected = selected, longClickLabel = longClickLabel) }
    }
}

private fun Modifier.graphicsLayerScale(s: Float) = this.then(Modifier.graphicsLayer { scaleX = s; scaleY = s })
