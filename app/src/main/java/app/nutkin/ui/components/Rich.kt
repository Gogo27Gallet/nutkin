package app.nutkin.ui.components

import app.nutkin.core.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/** Puce de catégorie : autocollant + libellé, sur une pilule. */
@Composable
fun StickerPill(emoji: String, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int? = null) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.height(54.dp).pressScale(source, 0.95f).clip(NkShapes.pill).background(NK.surface)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(start = 8.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Sticker(emoji, 40.dp)
        Text(label, style = NkText.bodyStrong, color = NK.ink, maxLines = 1)
        if (count != null && count > 0) Text("$count", style = NkText.label, color = NK.muted)
    }
}

/** Titre de section cliquable « Bibliothèque › ». */
@Composable
fun SectionLink(title: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Row(
        modifier.heightIn(min = 48.dp).then(if (onClick != null) Modifier.clip(NkShapes.tile).clickable(role = Role.Button, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = NkText.title2, color = NK.ink, modifier = Modifier.semantics { heading() })
        if (onClick != null) NkIcon("chevron_right", size = 26.dp, tint = NK.ink)
    }
}

/** Outil en rond (Décider, Nettoyer…) : autocollant dans un disque, libellé dessous. */
@Composable
fun ToolTile(emoji: String, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, badge: String? = null) {
    val source = remember { MutableInteractionSource() }
    Column(
        modifier.width(84.dp).pressScale(source, 0.94f).clickable(source, null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            StickerTile(emoji, 72.dp, round = true, stickerScale = 0.7f)
            if (badge != null) Text(
                badge, Modifier.align(Alignment.TopEnd).clip(NkShapes.pill).background(NK.red).padding(horizontal = 6.dp, vertical = 1.dp),
                style = NkText.caption, color = NK.white,
            )
        }
        Text(label, style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** Tuile en pointillés avec un « + » (état vide, « Nouvelle playlist »). */
@Composable
fun DashedAddTile(modifier: Modifier = Modifier, size: Dp = 60.dp, onClick: () -> Unit) {
    val line = NK.faint
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.pressScale(source, 0.95f).clip(NkShapes.card).background(NK.surface)
            .drawBehind {
                drawRoundRect(
                    line, cornerRadius = CornerRadius(18.dp.toPx()),
                    style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                )
            }
            .clickable(source, null, role = Role.Button, onClick = onClick).semantics { contentDescription = tr("Ajouter", "Add") },
        contentAlignment = Alignment.Center,
    ) { NkIcon("add", size = size * 0.45f, tint = NK.ink) }
}

/**
 * Ligne riche de bibliothèque : grande tuile autocollant, titre gras, sous-titre (comptes réels), menu « … ».
 */
@Composable
fun RichRow(
    emoji: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMenu: (() -> Unit)? = null,
    menuLabel: String = "Options",
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().pressScale(source, 0.98f).clickable(source, null, role = Role.Button, onClick = onClick)
            .padding(start = 20.dp, end = if (onMenu != null) 6.dp else 20.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (leading != null) leading() else StickerTile(emoji, 64.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = NkText.bodyStrong.copy(fontSize = NkText.title3.fontSize), color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = NkText.body, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
        if (onMenu != null) NkIconButton("more_horiz", menuLabel, onMenu, style = IconButtonStyle.Plain, tint = NK.ink)
    }
}

/** Squelette d'une ligne riche (chargement). */
@Composable
fun RichRowSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        SkeletonBlock(Modifier.size(64.dp), NkShapes.thumb)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBlock(Modifier.fillMaxWidth(0.6f).height(16.dp), NkShapes.pill)
            SkeletonBlock(Modifier.fillMaxWidth(0.4f).height(13.dp), NkShapes.pill)
        }
    }
}

/** Puce à contour (filtres, onglets de bibliothèque) ; pleine quand elle est choisie. ▾ si elle ouvre un choix. */
@Composable
fun OutlineChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: String? = null,
    emoji: String? = null,
    dropdown: Boolean = false,
    count: Int? = null,
) {
    val source = remember { MutableInteractionSource() }
    val bg by animateColorAsState(if (selected) NK.ink else NK.canvas.copy(alpha = 0f), tween(180), label = "ochip")
    val fg by animateColorAsState(if (selected) NK.onInk else NK.ink, tween(180), label = "ochip-fg")
    Box(
        modifier.heightIn(min = 48.dp).pressScale(source, 0.94f).clickable(source, null, role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(42.dp).clip(NkShapes.pill).background(bg).border(1.2.dp, if (selected) NK.ink else NK.line, NkShapes.pill)
                .padding(horizontal = if (label.isEmpty()) 12.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) NkIcon(icon, size = 20.dp, tint = fg)
            if (emoji != null) Text(emoji, style = NkText.label)
            if (label.isNotEmpty()) Text(label, style = NkText.label, color = fg, maxLines = 1)
            if (count != null) Text("$count", style = NkText.label, color = fg.copy(alpha = 0.55f))
            if (dropdown) NkIcon("expand_more", size = 18.dp, tint = fg)
        }
    }
}

/** Bouton flottant rond (en bas à droite). */
@Composable
fun Fab(icon: String, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.size(60.dp).pressScale(source, 0.9f).floatShadow().clip(NkShapes.pill).background(NK.ink)
            .clickable(source, null, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { NkIcon(icon, size = 28.dp, tint = NK.onInk) }
}

/** Badge rouge (« ! », nombre) posé sur un bouton. */
@Composable
fun RedBadge(text: String, modifier: Modifier = Modifier) {
    Box(modifier.size(22.dp).clip(NkShapes.pill).background(NK.red).border(2.dp, NK.canvas, NkShapes.pill), contentAlignment = Alignment.Center) {
        Text(text, style = NkText.caption, color = NK.white)
    }
}

/** État vide d'un onglet : autocollant, titre, texte, action facultative. */
@Composable
fun EmptyState(emoji: String, title: String, body: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Column(modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.bob(3.dp, 3_600)) { Sticker(emoji, 72.dp) }
        Text(title, style = NkText.title3, color = NK.ink, textAlign = TextAlign.Center)
        Text(body, style = NkText.body, color = NK.muted, textAlign = TextAlign.Center)
        if (action != null && onAction != null) NkButton(action, onAction, size = ButtonSize.Md, variant = ButtonVariant.Secondary, modifier = Modifier.padding(top = 6.dp))
    }
}
