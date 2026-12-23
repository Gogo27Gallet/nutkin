package app.nutkin.ui.components

import app.nutkin.core.tr
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import app.nutkin.ui.theme.Space
import app.nutkin.ui.theme.SymbolsRounded

// ---------- profondeur : une seule ombre, très douce ----------

private val ambient = NK.ink.copy(alpha = 0.05f)
private val spot = NK.ink.copy(alpha = 0.10f)

fun Modifier.softShadow(shape: Shape = NkShapes.card, elevation: Dp = 8.dp) = shadow(elevation, shape, false, ambient, spot)
fun Modifier.floatShadow(shape: Shape = NkShapes.pill) = shadow(20.dp, shape, false, ambient, NK.ink.copy(alpha = 0.18f))

/** Anneau de focus clavier / D-pad. */
fun Modifier.focusRing(visible: Boolean, radius: Dp): Modifier = drawBehind {
    if (!visible) return@drawBehind
    val grow = 4.dp.toPx()
    drawRoundRect(
        NK.accent, Offset(-grow, -grow), Size(size.width + grow * 2, size.height + grow * 2),
        CornerRadius(radius.toPx() + grow), style = Stroke(2.dp.toPx()),
    )
}

/** Appui : l'élément se tasse avec un ressort. */
@Composable
fun Modifier.pressScale(source: MutableInteractionSource, amount: Float = 0.96f): Modifier {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) amount else 1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "press")
    return scale(s)
}

// ---------- insets ----------

@Composable
fun topInset(): Dp = maxOf(WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), Space.topFree)

@Composable
fun topBarInset(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp

@Composable
fun bottomInset(): Dp = maxOf(WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(), Space.bottomFree)

// ---------- icônes (peu, fonctionnelles) ----------

@Composable
fun NkIcon(name: String, modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = LocalContentColor.current) {
    val sp = with(LocalDensity.current) { size.toSp() }
    Text(
        name, modifier.size(size).clearAndSetSemantics { }, color = tint, maxLines = 1, softWrap = false,
        overflow = TextOverflow.Clip,
        style = TextStyle(
            fontFamily = SymbolsRounded, fontSize = sp, lineHeight = sp, textAlign = TextAlign.Center,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
        ),
    )
}

// ---------- boutons ----------

enum class ButtonVariant { Primary, Secondary, Accent, Ghost, Danger, Light, Black }
enum class ButtonSize(val height: Dp) { Lg(58.dp), Md(48.dp) }

private fun bg(v: ButtonVariant) = when (v) {
    ButtonVariant.Primary -> NK.accent
    ButtonVariant.Secondary -> NK.surface
    ButtonVariant.Accent -> NK.accent
    ButtonVariant.Ghost -> Color.Transparent
    ButtonVariant.Danger -> NK.redSoft
    ButtonVariant.Light -> NK.white
    ButtonVariant.Black -> NK.black
}

private fun fg(v: ButtonVariant) = when (v) {
    ButtonVariant.Accent, ButtonVariant.Black, ButtonVariant.Primary -> NK.white
    ButtonVariant.Light -> NK.black
    ButtonVariant.Secondary, ButtonVariant.Ghost -> NK.ink
    ButtonVariant.Danger -> NK.red
}

/** Bouton en pilule. Verbe d'action de 1 à 3 mots. */
@Composable
fun NkButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ButtonVariant = ButtonVariant.Primary,
    size: ButtonSize = ButtonSize.Lg,
    icon: String? = null,
    trailingIcon: String? = null,
    enabled: Boolean = true,
    full: Boolean = false,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val grey = !enabled && variant == ButtonVariant.Primary
    val haptics = rememberHaptics()
    val color by animateColorAsState(if (grey) Color(0xFFA6A6AB) else bg(variant), tween(200), label = "btn")
    val alpha by animateFloatAsState(if (enabled || grey) 1f else 0.35f, tween(200), label = "btn-alpha")
    Row(
        modifier
            .then(if (full) Modifier.fillMaxWidth() else Modifier)
            .height(size.height)
            .pressScale(source)
            .alpha(alpha)
            .focusRing(focused && enabled, size.height / 2)
            .clip(NkShapes.pill)
            .background(color)
            .clickable(source, null, enabled = enabled, role = Role.Button) { haptics.tick(); onClick() }
            .padding(horizontal = if (size == ButtonSize.Lg) 20.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fgc = if (grey) NK.white else fg(variant)
        if (icon != null) NkIcon(icon, size = 20.dp, tint = fgc)
        Text(text, style = if (size == ButtonSize.Lg) NkText.button else NkText.label, color = fgc, maxLines = 1)
        if (trailingIcon != null) NkIcon(trailingIcon, size = 20.dp, tint = fgc)
    }
}

enum class IconButtonStyle { Gray, White, Plain, Dark, Glass }

@Composable
fun NkIconButton(
    icon: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: IconButtonStyle = IconButtonStyle.Gray,
    tint: Color? = null,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val focused by source.collectIsFocusedAsState()
    val (bg, fg) = when (style) {
        IconButtonStyle.Gray -> NK.surface to NK.ink
        IconButtonStyle.White -> NK.paper to NK.ink
        IconButtonStyle.Plain -> Color.Transparent to NK.ink
        IconButtonStyle.Dark -> NK.ink to NK.onInk
        IconButtonStyle.Glass -> NK.ink.copy(alpha = 0.5f) to NK.white
    }
    Box(
        modifier
            .size(Space.touchMin)
            .pressScale(source, 0.9f)
            .clickable(source, null, role = Role.Button) { haptics.tick(); onClick() }
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(42.dp)
                .focusRing(focused, 21.dp)
                .then(if (style == IconButtonStyle.White) Modifier.softShadow(NkShapes.pill, 6.dp) else Modifier)
                .clip(NkShapes.pill)
                .background(bg),
            contentAlignment = Alignment.Center,
        ) { NkIcon(icon, size = 22.dp, tint = tint ?: fg) }
    }
}

// ---------- puces ----------

/** Puce : grise, noire quand elle est choisie. L'emoji d'une collection s'écrit devant. */
@Composable
fun NkChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emoji: String? = null,
    count: Int? = null,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val focused by source.collectIsFocusedAsState()
    val bgc by animateColorAsState(if (selected) NK.ink else NK.surface, tween(180), label = "chip")
    val fgc by animateColorAsState(if (selected) NK.onInk else NK.ink, tween(180), label = "chip-fg")
    Box(
        modifier
            .heightIn(min = Space.touchMin)
            .pressScale(source, 0.94f)
            .clickable(source, null, role = Role.RadioButton) { haptics.tick(); onClick() }
            .semantics { this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(40.dp).focusRing(focused, 20.dp).clip(NkShapes.pill).background(bgc).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (emoji != null) Text(emoji, style = NkText.label)
            Text(label, style = NkText.label, color = fgc, maxLines = 1)
            if (count != null) Text("$count", style = NkText.label, color = fgc.copy(alpha = 0.55f))
        }
    }
}

// ---------- cartes ----------

@Composable
fun NkCard(
    modifier: Modifier = Modifier,
    tone: Color = NK.surface,
    shape: Shape = NkShapes.card,
    onClick: (() -> Unit)? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    shadowed: Boolean = false,
    content: @Composable () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    Box(
        modifier
            .then(if (onClick != null) Modifier.pressScale(source, 0.98f) else Modifier)
            .then(if (shadowed) Modifier.softShadow(shape) else Modifier)
            .clip(shape)
            .background(tone)
            .then(if (onClick != null) Modifier.clickable(source, null, role = Role.Button) { haptics.tick(); onClick() } else Modifier)
            .padding(padding),
    ) { content() }
}

/** Tuile d'emoji : l'identité d'une collection. */
@Composable
fun EmojiTile(emoji: String, size: Dp = 44.dp, tone: Color = NK.paper, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(RoundedCornerShapeFor(size)).background(tone), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = with(LocalDensity.current) { (size * 0.5f).toSp() }, modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun RoundedCornerShapeFor(size: Dp): Shape = androidx.compose.foundation.shape.RoundedCornerShape(size * 0.3f)

/**
 * Option de questionnaire : carte grise, emoji à gauche. Choisie, elle prend un contour bleu qui se dessine
 * et une coche qui jaillit.
 */
@Composable
fun OptionCard(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emoji: String? = null,
    subtitle: String? = null,
    @androidx.annotation.DrawableRes image: Int? = null,
) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    val borderColor by animateColorAsState(if (selected) NK.accent else Color.Transparent, tween(180), label = "opt-border")
    val tone by animateColorAsState(if (selected) NK.accentSoft.copy(alpha = 0.55f) else if (NK.light) NK.white else NK.surface, tween(180), label = "opt-tone")
    val check by animateFloatAsState(if (selected) 1f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "opt-check")
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .pressScale(source, 0.98f)
            .then(if (NK.light) Modifier.softShadow(NkShapes.card, 6.dp) else Modifier)
            .clip(NkShapes.card)
            .background(tone)
            .border(2.dp, borderColor, NkShapes.card)
            .clickable(source, null, role = Role.Checkbox) { haptics.tick(); onClick() }
            .semantics { this.selected = selected }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (image != null) {
            // vraie photo d'exemple, l'emoji de la collection en pastille ; elle s'anime un peu quand on la choisit
            val zoom by animateFloatAsState(if (selected) 1.12f else 1f, spring(Spring.DampingRatioLowBouncy, Spring.StiffnessLow), label = "opt-zoom")
            Box(Modifier.size(52.dp)) {
                Box(Modifier.fillMaxSize().clip(NkShapes.tile)) { DemoPhoto(image, Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom }) }
                if (emoji != null) Box(
                    Modifier.align(Alignment.BottomEnd).offset(4.dp, 4.dp).size(24.dp).clip(NkShapes.pill).background(if (NK.light) NK.white else NK.paper),
                    contentAlignment = Alignment.Center,
                ) { Text(emoji, fontSize = 13.sp, modifier = Modifier.clearAndSetSemantics { }) }
            }
        } else if (emoji != null) EmojiTile(emoji, tone = if (NK.light) NK.surface else NK.paper)
        Column(Modifier.weight(1f)) {
            Text(title, style = NkText.bodyStrong, color = NK.ink)
            if (subtitle != null) Text(subtitle, style = NkText.small, color = NK.muted)
        }
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            if (!selected) Box(Modifier.size(22.dp).border(1.5.dp, NK.muted.copy(alpha = 0.6f), NkShapes.pill))
            Box(Modifier.size(26.dp).graphicsLayer { scaleX = check; scaleY = check; alpha = check }.clip(NkShapes.pill).background(NK.accent), contentAlignment = Alignment.Center) {
                NkIcon("check", size = 16.dp, tint = NK.white)
            }
        }
    }
}

// ---------- champ ----------

@Composable
fun NkField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    icon: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    trailing: @Composable (() -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    label: String = placeholder,
    tone: Color = NK.surface,
) {
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val shape = if (singleLine) NkShapes.pill else NkShapes.card
    val border by animateColorAsState(if (focused) NK.ink else Color.Transparent, tween(150), label = "field")
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.semantics { contentDescription = label },
        singleLine = singleLine,
        minLines = minLines,
        interactionSource = source,
        textStyle = NkText.bodyLg.copy(color = NK.ink),
        cursorBrush = SolidColor(NK.accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { inner ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(shape)
                    .background(tone)
                    .border(1.5.dp, border, shape)
                    .padding(start = 18.dp, end = if (trailing != null) 4.dp else 18.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) NkIcon(icon, size = 22.dp, tint = NK.muted)
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, style = NkText.bodyLg, color = NK.faint, maxLines = if (singleLine) 1 else Int.MAX_VALUE)
                    inner()
                }
                trailing?.invoke()
            }
        },
    )
}

// ---------- barres ----------

@Composable
fun NkTopBar(title: String, onBack: (() -> Unit)?, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().height(60.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(56.dp)) { if (onBack != null) NkIconButton("arrow_back", tr("Retour", "Back"), onBack, style = IconButtonStyle.Plain) }
        Text(title, Modifier.weight(1f), style = NkText.bodyStrong, color = NK.ink, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.width(56.dp), horizontalArrangement = Arrangement.End, content = actions)
    }
}

/** Barre d'onboarding : retour + fine barre de progression qui glisse. */
@Composable
fun ProgressTop(progress: Float, onBack: () -> Unit, modifier: Modifier = Modifier, showBack: Boolean = true) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), spring(0.82f, Spring.StiffnessVeryLow), label = "progress")
    Row(modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp)) { if (showBack) NkIconButton("arrow_back", tr("Retour", "Back"), onBack, style = IconButtonStyle.White) }
        Box(Modifier.weight(1f).height(4.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(p).clip(NkShapes.pill).background(NK.accent))
        }
        Spacer(Modifier.width(48.dp))
    }
}

data class NavItem(val route: String, val label: String, val icon: String)

/** Nom réservé : l'icône de la bibliothèque est dessinée par [LibraryIcon], pas prise dans la police d'icônes. */
const val LIBRARY_ICON = "nk_library"

/**
 * Icône de la bibliothèque : trois livres sur une étagère, le dernier penché. Contour au repos, plein quand l'onglet
 * est actif (comme les icônes « remplies » des autres onglets).
 */
@Composable
fun LibraryIcon(modifier: Modifier = Modifier, size: Dp = 24.dp, tint: Color = NK.ink, filled: Boolean = false) {
    // les trouvailles : une petite pile de cartes en éventail, celle du dessus avec un coin de photo
    androidx.compose.foundation.Canvas(modifier.size(size)) {
        val u = this.size.width / 24f
        val stroke = Stroke(width = 1.8f * u, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        val r = CornerRadius(3f * u)
        rotate(-12f, pivot = Offset(12f * u, 20f * u)) { drawRoundRect(tint.copy(alpha = 0.55f), Offset(5f * u, 4.5f * u), Size(11f * u, 14f * u), r, style = stroke) }
        val tl = Offset(8f * u, 5.5f * u); val sz = Size(11.5f * u, 15f * u)
        if (filled) {
            drawRoundRect(tint, tl, sz, r)
            drawCircle(Color.White.copy(alpha = 0.9f), 1.7f * u, Offset(12.2f * u, 10f * u))
        } else {
            drawRoundRect(tint, tl, sz, r, style = stroke)
            drawCircle(tint, 1.5f * u, Offset(12.2f * u, 10f * u))
        }
    }
}

/**
 * Barre du bas, posée sur toute la largeur : onglets à gauche et à droite, et au milieu le bouton « + » orange
 * ([onAdd]) pour ranger un lien. L'onglet actif passe à l'orange.
 */
@Composable
fun NkNavBar(items: List<NavItem>, selectedRoute: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, onAdd: (() -> Unit)? = null) {
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(modifier.fillMaxWidth().background(NK.paper)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(NK.line))
        Row(
            Modifier.fillMaxWidth().height(Space.navBarHeight).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val half = (items.size + 1) / 2
            items.forEachIndexed { i, item ->
                if (onAdd != null && i == half) AddButton(onAdd, Modifier.weight(1f))
                NavTab(item, item.route == selectedRoute, { onSelect(item.route) }, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(nav))
    }
}

@Composable
private fun NavTab(item: NavItem, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val fgc by animateColorAsState(if (selected) NK.accent else NK.muted, tween(200), label = "nav-fg")
    val lift by animateFloatAsState(if (selected) 1f else 0f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium), label = "nav-lift")
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    Column(
        modifier
            .fillMaxHeight()
            .pressScale(source, 0.92f)
            .clickable(source, null, role = Role.Tab) { haptics.tick(); onClick() }
            .semantics { this.selected = selected; contentDescription = item.label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        val iconMod = Modifier.graphicsLayer { val s = 1f + 0.08f * lift; scaleX = s; scaleY = s }
        if (item.icon == LIBRARY_ICON) LibraryIcon(iconMod, size = 25.dp, tint = fgc, filled = selected)
        else NkIcon(item.icon, iconMod, size = 25.dp, tint = fgc)
        Spacer(Modifier.height(3.dp))
        Text(item.label, style = NkText.caption.copy(fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold), color = fgc, maxLines = 1)
    }
}

@Composable
private fun AddButton(onAdd: () -> Unit, modifier: Modifier) {
    val source = remember { MutableInteractionSource() }
    val haptics = rememberHaptics()
    Box(modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(52.dp)
                .pressScale(source, 0.9f)
                .softShadow(NkShapes.pill, 8.dp)
                .clip(NkShapes.pill)
                .background(NK.accent)
                .clickable(source, null, role = Role.Button) { haptics.tick(); onAdd() }
                .semantics { contentDescription = tr("Ajouter un lien", "Add a link") },
            contentAlignment = Alignment.Center,
        ) { NkIcon("add", size = 28.dp, tint = NK.white) }
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val haptics = rememberHaptics()
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = NkText.title3, color = NK.ink)
        if (action != null && onAction != null) {
            Row(
                Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { haptics.tick(); onAction() }.padding(start = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(action, style = NkText.label, color = NK.muted)
                NkIcon("chevron_right", size = 18.dp, tint = NK.muted)
            }
        }
    }
}

@Composable
fun Label(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = NkText.label, color = NK.muted)
}
