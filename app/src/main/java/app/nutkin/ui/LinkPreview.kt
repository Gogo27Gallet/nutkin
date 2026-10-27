package app.nutkin.ui

import app.nutkin.core.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.nutkin.core.Platform
import app.nutkin.core.PlatformDetector
import app.nutkin.data.SaveEntity
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter

/**
 * Aperçus « lien » : sites web et réseaux de publications (Reddit, X, Pinterest, Spotify…). On les montre comme
 * une carte d'aperçu (image, site, titre, domaine) plutôt que comme une vidéo plein cadre.
 */
val Platform.isLinkLike: Boolean
    get() = this !in setOf(Platform.TikTok, Platform.Instagram, Platform.YouTube, Platform.Vimeo, Platform.Dailymotion, Platform.Twitch, Platform.Snapchat)

/** « www.lemonde.fr/… » → « lemonde.fr ». */
fun domainOf(url: String): String = PlatformDetector.hostOf(url) ?: url.removePrefix("https://").removePrefix("http://").substringBefore('/')

fun SaveEntity.domain(): String = domainOf(url)

/** Le nom du site (pour le web, l'aperçu le range dans `author`), sinon le domaine. */
fun SaveEntity.siteName(): String {
    val p = platformEnum()
    return when {
        p == Platform.Web -> author.ifBlank { domain() }
        author.isNotBlank() -> author
        else -> p.label
    }
}

/** Ligne « source » d'une carte : « Le Monde · lemonde.fr », « r/cuisine · Reddit ». */
fun SaveEntity.sourceLine(): String {
    val p = platformEnum()
    val site = siteName()
    return if (p == Platform.Web) listOf(site, domain()).distinct().joinToString(" · ") else listOf(site, p.label).distinct().joinToString(" · ")
}

/** Une image qui ressemble à une icône de site (apple-touch-icon, favicon) d'après son adresse. */
fun looksLikeIcon(url: String?): Boolean {
    val u = url?.lowercase() ?: return false
    return listOf("favicon", "apple-touch-icon", "/icon", "icon-", "-icon", "logo", ".ico", ".svg").any { it in u }
}

/** Petite image presque carrée : c'est une icône, à poser sur une tuile au lieu de l'étirer. */
fun isIconSized(w: Float, h: Float): Boolean {
    if (w <= 0f || h <= 0f) return false
    val ratio = w / h
    return (w <= 320f && h <= 320f) || (ratio in 0.8f..1.25f && w <= 512f)
}

/** « open.spotify.com » → « S », « www.lemonde.fr » → « L » : l'initiale du nom du site, pas du sous-domaine. */
fun siteInitial(domain: String): String {
    val labels = domain.lowercase().removePrefix("www.").split('.').filter { it.isNotBlank() }
    val main = if (labels.size >= 2) labels[labels.size - 2].let { if (it.length <= 3 && labels.size >= 3 && it in setOf("co", "com", "org", "gouv", "ac")) labels[labels.size - 3] else it } else labels.firstOrNull().orEmpty()
    return main.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "↗"
}

private val webTones = listOf(0xFF2F6BFF, 0xFF1FBF5B, 0xFFE5483D, 0xFFF5B83D, 0xFF8E5BFF, 0xFF00A3A3)

/** Teinte stable par domaine (même site, même couleur). */
fun toneFor(domain: String): Color = Color(webTones[(domain.hashCode() and 0x7fffffff) % webTones.size])

/** Tuile d'un site sans image : initiale du domaine sur une surface teintée, petit globe-lien. */
@Composable
fun WebTile(domain: String, modifier: Modifier = Modifier, initialSize: Dp = 34.dp) {
    val tone = toneFor(domain)
    Box(modifier.background(tone.copy(alpha = if (NK.light) 0.12f else 0.22f)).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                siteInitial(domain),
                fontSize = with(LocalDensity.current) { initialSize.toSp() }, style = NkText.title1, color = tone,
            )
            if (initialSize >= 28.dp) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                NkIcon("public", size = 12.dp, tint = tone)
                Text(domain, style = NkText.caption, color = tone, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 120.dp))
            }
        }
    }
}

/**
 * Image d'aperçu. Une vraie photo remplit le cadre ; une icône de site (petite, carrée) est posée au centre
 * d'une tuile, sans être étirée. En cas d'échec (lien mort, hors ligne sans copie), [fallback].
 */
@Composable
fun PreviewImage(model: Any, modifier: Modifier = Modifier, iconHint: Boolean = false, domain: String? = null, fallback: @Composable () -> Unit) {
    var failed by remember(model) { mutableStateOf(false) }
    var icon by remember(model) { mutableStateOf(iconHint) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (failed) { fallback(); return@Box }
        if (icon) Box(Modifier.fillMaxSize().background(domain?.let { toneFor(it).copy(alpha = if (NK.light) 0.10f else 0.2f) } ?: NK.surfaceDeep))
        AsyncImage(
            model, null,
            if (icon) Modifier.fillMaxSize(0.42f).clip(NkShapes.tile) else Modifier.fillMaxSize(),
            contentScale = if (icon) ContentScale.Fit else ContentScale.Crop,
            onState = { st ->
                when (st) {
                    is AsyncImagePainter.State.Error -> failed = true
                    is AsyncImagePainter.State.Success -> {
                        val s = st.painter.intrinsicSize
                        if (!icon && isIconSized(s.width, s.height)) icon = true
                    }
                    else -> Unit
                }
            },
        )
    }
}

/**
 * Carte d'aperçu d'un lien : image (ou tuile du domaine), nom du site + domaine avec la pastille de la plateforme,
 * titre sur deux lignes, description. [loading] : squelette qui respire en attendant l'aperçu.
 */
@Composable
fun LinkPreviewCard(
    url: String,
    platform: Platform,
    siteName: String,
    title: String,
    description: String,
    image: Any?,
    modifier: Modifier = Modifier,
    loading: Boolean = false,
    unavailable: Boolean = false,
    imageHeight: Dp = 150.dp,
) {
    val domain = domainOf(url)
    Column(modifier.clip(NkShapes.card).background(NK.surface)) {
        Box(Modifier.fillMaxWidth().height(imageHeight)) {
            when {
                loading -> Box(Modifier.fillMaxSize().background(NK.surfaceDeep).shimmer())
                image != null -> PreviewImage(image, Modifier.fillMaxSize(), looksLikeIcon(image.toString()), domain) { WebTile(domain, Modifier.fillMaxSize()) }
                else -> WebTile(domain, Modifier.fillMaxSize())
            }
            Text(
                platform.label, Modifier.align(Alignment.TopStart).padding(10.dp).clip(NkShapes.pill).background(NK.black.copy(alpha = 0.6f)).padding(horizontal = 9.dp, vertical = 4.dp),
                style = NkText.caption, color = NK.white,
            )
        }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (loading) {
                Box(Modifier.fillMaxWidth(0.45f).height(11.dp).clip(NkShapes.pill).background(NK.surfaceDeep).breathe())
                Box(Modifier.fillMaxWidth(0.9f).height(15.dp).clip(NkShapes.pill).background(NK.surfaceDeep).breathe())
                Box(Modifier.fillMaxWidth(0.6f).height(15.dp).clip(NkShapes.pill).background(NK.surfaceDeep).breathe())
                return@Column
            }
            Text(listOf(siteName.ifBlank { domain }, domain).distinct().joinToString(" · "), style = NkText.small, color = NK.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (title.isNotBlank()) Text(title, style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (description.isNotBlank() && description != title) Text(description, style = NkText.small, color = NK.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (unavailable) Text(tr("Aperçu indisponible : le lien est bien gardé.", "No preview available, but the link is saved."), style = NkText.small, color = NK.muted)
        }
    }
}
