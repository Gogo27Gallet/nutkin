package app.nutkin.ui.screens

import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.core.Platform
import app.nutkin.core.tr
import app.nutkin.data.Importer
import app.nutkin.ui.components.*
import app.nutkin.ui.container
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import coil.compose.AsyncImage

/** Les quatre réseaux : couleur, glyphe, page où demander ses données, et ce qu'il faut cocher. */
private data class Source(val platform: Platform, val name: String, val color: Brush, val glyph: String, val url: String, val how: String)

private val sources get() = listOf(
    Source(
        Platform.TikTok, "TikTok", Brush.linearGradient(listOf(Color(0xFF25F4EE), Color(0xFF111111), Color(0xFFFE2C55))), "♪",
        "https://www.tiktok.com/setting/download-your-data",
        tr("Profil → ☰ → Paramètres → Compte → Télécharger tes données. Format JSON.", "Profile → ☰ → Settings → Account → Download your data. JSON format."),
    ),
    Source(
        Platform.Instagram, "Instagram", Brush.linearGradient(listOf(Color(0xFFFEDA75), Color(0xFFFA7E1E), Color(0xFFD62976), Color(0xFF962FBF), Color(0xFF4F5BD5))), "◎",
        "https://accountscenter.instagram.com/info_and_permissions/dyi/",
        tr("Télécharger tes informations → Certaines informations → « Enregistré ». Format JSON.", "Download your information → Some of your information → “Saved”. JSON format."),
    ),
    Source(
        Platform.YouTube, "YouTube", Brush.linearGradient(listOf(Color(0xFFFF0000), Color(0xFFCC0000))), "▶",
        "https://takeout.google.com/settings/takeout/custom/youtube",
        tr("Google Takeout → YouTube → « playlists » (dont À regarder plus tard).", "Google Takeout → YouTube → “playlists” (including Watch later)."),
    ),
    Source(
        Platform.Pinterest, "Pinterest", Brush.linearGradient(listOf(Color(0xFFE60023), Color(0xFFB8001C))), "P",
        "https://www.pinterest.com/settings/privacy",
        tr("Paramètres → Confidentialité et données → Demander tes données.", "Settings → Privacy and data → Request your data."),
    ),
)

@Composable
private fun PlatformGlyph(s: Source, size: androidx.compose.ui.unit.Dp = 44.dp) {
    Box(Modifier.size(size).clip(NkShapes.tile).background(s.color), contentAlignment = Alignment.Center) {
        Text(s.glyph, color = Color.White, fontSize = (size.value * 0.48f).sp, fontWeight = FontWeight.Black)
    }
}

/**
 * Importer tous ses enregistrés. Avant : où demander ses données, puis « Choisir mes fichiers ». Pendant : un
 * compteur qui file, les vignettes qui arrivent, les playlists qui se remplissent. À la fin, la seule question :
 * garder (voir la bibliothèque) ou annuler l'import.
 */
@Composable
fun ImportScreen(onBack: () -> Unit, onLibrary: () -> Unit, onPaywall: () -> Unit) {
    val context = LocalContext.current
    val importer = context.container.importer
    val state by importer.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        importer.addFiles(uris)
    }
    val pick = { picker.launch(arrayOf("application/zip", "application/json", "text/*", "application/octet-stream", "application/x-zip-compressed")) }

    // l'écran reste allumé pendant le rangement : on regarde la bibliothèque se remplir
    val view = LocalView.current
    val running = state.phase == Importer.Phase.RUNNING || state.phase == Importer.Phase.READING
    DisposableEffect(running) {
        val w = (view.context as? android.app.Activity)?.window
        if (running) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Column(Modifier.fillMaxSize().background(NK.paper).padding(top = topInset())) {
        NkTopBar(tr("Importer", "Import"), onBack)
        AnimatedContent(
            when (state.phase) {
                Importer.Phase.IDLE -> 0
                Importer.Phase.READING -> 1
                Importer.Phase.RUNNING -> 2
                Importer.Phase.DONE -> 3
            },
            transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(200)) },
            label = "import-phase",
            modifier = Modifier.weight(1f),
        ) { phase ->
            when (phase) {
                0 -> ImportStart(state, pick)
                1 -> Reading()
                2 -> ImportRunning(state)
                else -> ImportDone(
                    state,
                    onKeep = { importer.finish(); onLibrary() },
                    onCancel = { importer.cancel(); onBack() },
                    onPaywall = onPaywall,
                    onMore = pick,
                )
            }
        }
    }
}

@Composable
internal fun ImportStart(state: Importer.State, pick: () -> Unit) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.enter(0, 10.dp), horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
            sources.forEach { PlatformGlyph(it, 52.dp) }
        }
        Text(tr("Tous tes enregistrés, rangés d'un coup", "All your saved posts, sorted in one go"), style = NkText.title1, color = NK.ink, modifier = Modifier.semantics { heading() }.enter(60, 10.dp))
        Text(
            tr(
                "TikTok, Instagram, YouTube et Pinterest te donnent tes données en un fichier. Demande-le, choisis-le ici : je range tout tout seul, chaque vidéo dans la bonne playlist. Aucune question avant la fin.",
                "TikTok, Instagram, YouTube and Pinterest hand you your data as a file. Request it, pick it here: I sort everything myself, each video in the right playlist. No questions until the end.",
            ),
            style = NkText.body, color = NK.muted, modifier = Modifier.enter(100, 10.dp),
        )
        if (state.locked > 0) {
            Text(tr("${state.locked} enregistrés attendent Nutkin Pro pour être rangés.", "${state.locked} saved posts are waiting for Nutkin Pro."), style = NkText.small, color = NK.accent)
        }
        state.error?.let { err ->
            Text(
                if (err == Importer.ERR_ALREADY) tr("Tout ce fichier est déjà dans Nutkin.", "Everything in this file is already in Nutkin.")
                else tr("Je n'ai trouvé aucun enregistré dans ce fichier. Choisis le .zip reçu par mail (ou le fichier JSON).", "I found no saved posts in this file. Pick the .zip you got by email (or the JSON file)."),
                style = NkText.small, color = NK.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Text("1 · " + tr("Demande tes fichiers", "Request your files"), style = NkText.label, color = NK.ink, modifier = Modifier.padding(top = 6.dp))
        sources.forEachIndexed { i, s ->
            Row(
                Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface)
                    .clickable { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) } }
                    .padding(14.dp).enter(140 + i * 50, 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PlatformGlyph(s)
                Column(Modifier.weight(1f)) {
                    Text(s.name, style = NkText.bodyStrong, color = NK.ink)
                    Text(s.how, style = NkText.small, color = NK.muted)
                }
                NkIcon("open_in_new", size = 20.dp, tint = NK.muted)
            }
        }
        Text(
            tr("Le fichier arrive par mail, en quelques minutes ou jusqu'à 2 jours selon le réseau.", "The file arrives by email, within minutes or up to 2 days depending on the app."),
            style = NkText.small, color = NK.muted,
        )
        Text("2 · " + tr("Donne-les à Nutkin", "Give them to Nutkin"), style = NkText.label, color = NK.ink, modifier = Modifier.padding(top = 6.dp))
        NkButton(tr("Choisir mes fichiers", "Pick my files"), pick, full = true, icon = "folder", variant = ButtonVariant.Accent)
        Text(
            tr(
                "Le .zip tel quel, plusieurs à la fois si tu veux. Ou depuis Fichiers : Partager → Nutkin. Les 100 plus récents sont offerts.",
                "The .zip as is, several at once if you like. Or from Files: Share → Nutkin. Your 100 most recent are free.",
            ),
            style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Reading() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = NK.accent, strokeWidth = 4.dp, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(18.dp))
        Text(tr("J'ouvre tes fichiers…", "Opening your files…"), style = NkText.title3, color = NK.ink)
        Text(tr("Je cherche tes enregistrés", "Looking for your saved posts"), style = NkText.small, color = NK.muted)
    }
}

@Composable
internal fun ImportRunning(state: Importer.State) {
    val context = LocalContext.current
    val collections by context.container.repository.observeCollections().collectAsStateWithLifecycle(emptyList())
    val shown by animateIntAsState(state.processed, tween(500), label = "count")
    val target = (state.total - state.locked).coerceAtLeast(1)
    val f by animateFloatAsState(state.fraction, spring(0.9f, Spring.StiffnessVeryLow), label = "bar")
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            Text("$shown", style = NkText.stat.copy(fontSize = 72.sp, lineHeight = 74.sp), color = NK.ink)
            Text(tr("sur $target rangés", "of $target sorted"), style = NkText.body, color = NK.muted)
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0.02f, 1f)).clip(NkShapes.pill)
                    .background(Brush.horizontalGradient(listOf(NK.accent, NK.green))),
            )
        }
        // les vignettes qui arrivent, la plus récente à gauche
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().height(132.dp)) {
            items(state.recent, key = { it.id }) { r ->
                Box(
                    Modifier.animateItem().width(96.dp).fillMaxHeight().clip(NkShapes.thumb).background(NK.surface),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    if (r.thumb != null) AsyncImage(r.thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else sources.firstOrNull { it.platform == r.platform }?.let { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlatformGlyph(it, 36.dp) } }
                    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).padding(6.dp)) {
                        Text(r.title.ifBlank { r.platform.name }, style = NkText.caption, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // les playlists qui se remplissent
        Text(tr("Tes playlists se remplissent", "Your playlists are filling up"), style = NkText.label, color = NK.ink)
        CollectionCounts(state, collections)
        Text(
            tr("Tu peux quitter l'app : l'import reprend où il en était.", "You can leave the app: the import picks up where it left off."),
            style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CollectionCounts(state: Importer.State, collections: List<app.nutkin.data.CollectionWithCount>) {
    val rows = state.perCollection.entries.sortedByDescending { it.value }
    val inboxName = tr("En vrac", "Unsorted")
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (id, n) ->
            val c = collections.firstOrNull { it.id == id }
            val max = rows.first().value.coerceAtLeast(1)
            val w by animateFloatAsState(n / max.toFloat(), spring(0.8f, Spring.StiffnessLow), label = "col")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(c?.emoji ?: "📥", fontSize = 22.sp)
                Column(Modifier.weight(1f)) {
                    Text(c?.name ?: inboxName, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(w.coerceIn(0.03f, 1f)).clip(NkShapes.pill).background(NK.accent))
                    }
                }
                AnimatedContent(n, transitionSpec = { (slideInHorizontally { -it / 2 } + fadeIn()) togetherWith fadeOut() }, label = "n") { v ->
                    Text("$v", style = NkText.bodyStrong, color = NK.ink)
                }
            }
        }
    }
}

@Composable
internal fun ImportDone(state: Importer.State, onKeep: () -> Unit, onCancel: () -> Unit, onPaywall: () -> Unit, onMore: () -> Unit) {
    val context = LocalContext.current
    val collections by context.container.repository.observeCollections().collectAsStateWithLifecycle(emptyList())
    val lists = state.perCollection.size
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.size(72.dp).clip(NkShapes.pill).background(if (state.saved > 0) NK.green else NK.surfaceDeep), contentAlignment = Alignment.Center) {
                    if (state.saved > 0) DrawCheck(size = 40.dp, color = NK.white) else Text("🤔", fontSize = 32.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    when (state.saved) {
                        0 -> tr("Rien de nouveau", "Nothing new")
                        1 -> tr("1 trouvaille rangée", "1 find sorted")
                        else -> tr("${state.saved} trouvailles rangées", "${state.saved} finds sorted")
                    },
                    style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
                )
                if (lists > 0) Text(
                    if (lists > 1) tr("dans $lists playlists, sans que tu lèves le petit doigt", "into $lists playlists, without lifting a finger")
                    else tr("dans 1 playlist", "into 1 playlist"),
                    style = NkText.body, color = NK.muted, textAlign = TextAlign.Center,
                )
            }
            CollectionCounts(state, collections)
            val notes = listOfNotNull(
                state.duplicates.takeIf { it > 0 }?.let { tr("$it étaient déjà dans Nutkin", "$it were already in Nutkin") },
                state.failed.takeIf { it > 0 }?.let { tr("$it n'existent plus (supprimés par leur auteur)", "$it no longer exist (deleted by their creator)") },
            )
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = NkText.small, color = NK.muted)
            if (state.locked > 0) {
                Column(
                    Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("Encore ${state.locked} enregistrés à ranger", "${state.locked} more saved posts to sort"), style = NkText.title3, color = NK.ink)
                    Text(
                        tr("Tes 100 plus récents sont offerts. Avec Nutkin Pro, je range la suite tout de suite, au même endroit.", "Your 100 most recent are free. With Nutkin Pro, I'll sort the rest right away, the same way."),
                        style = NkText.small, color = NK.muted,
                    )
                    NkButton(tr("Tout ranger avec Pro", "Sort everything with Pro"), onPaywall, full = true, variant = ButtonVariant.Accent)
                }
            }
            Spacer(Modifier.height(4.dp))
            NkButton(tr("Voir ma bibliothèque", "See my library"), onKeep, full = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                NkButton(tr("Importer d'autres fichiers", "Import more files"), onMore, size = ButtonSize.Md, variant = ButtonVariant.Ghost)
                if (state.saved > 0) NkButton(tr("Annuler l'import", "Undo import"), onCancel, size = ButtonSize.Md, variant = ButtonVariant.Danger)
            }
        }
        if (state.saved > 0) ConfettiBurst(state.saved, Modifier.matchParentSize(), origin = androidx.compose.ui.geometry.Offset(0.5f, 0.12f), count = 60)
    }
}

/** Carte de l'accueil : proposée tant qu'on n'a pas importé (ou qu'un import tourne). */
@Composable
fun ImportHomeCard(state: Importer.State, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val running = state.phase == Importer.Phase.RUNNING || state.phase == Importer.Phase.READING
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).clickable(onClick = onOpen).padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-14).dp)) { sources.forEach { PlatformGlyph(it, 30.dp) } }
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    running -> tr("Import : ${state.processed} sur ${(state.total - state.locked).coerceAtLeast(0)}", "Import: ${state.processed} of ${(state.total - state.locked).coerceAtLeast(0)}")
                    state.phase == Importer.Phase.DONE -> tr("Import terminé 🎉", "Import done 🎉")
                    else -> tr("Importe tous tes enregistrés", "Import all your saved posts")
                },
                style = NkText.bodyStrong, color = NK.ink,
            )
            Text(
                if (running || state.phase == Importer.Phase.DONE) tr("Touche pour voir", "Tap to see")
                else tr("TikTok, Insta, YouTube, Pinterest : rangés d'un coup", "TikTok, Insta, YouTube, Pinterest: sorted in one go"),
                style = NkText.small, color = NK.muted,
            )
        }
        if (!running && state.phase != Importer.Phase.DONE) NkIconButton("close", tr("Masquer", "Hide"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
        else NkIcon("chevron_right", size = 20.dp, tint = NK.faint, modifier = Modifier.padding(end = 12.dp))
    }
}
