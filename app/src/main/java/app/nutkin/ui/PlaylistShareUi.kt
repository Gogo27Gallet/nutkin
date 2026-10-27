package app.nutkin.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.ShareCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.data.PlaylistShare
import app.nutkin.data.SaveEntity
import app.nutkin.data.sync.SyncState
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.Normalizer

/** Ce qu'on partage : nom, emoji, et les vraies trouvailles (jamais les exemples). */
data class ShareablePlaylist(val name: String, val emoji: String, val saves: List<SaveEntity>)

/** Une playlist (id 0 = toute la bibliothèque) prête à partager, sans les exemples. */
suspend fun loadShareable(context: Context, collectionId: Long): ShareablePlaylist? {
    val (c, list) = context.container.repository.playlistForShare(collectionId) ?: return null
    return ShareablePlaylist(c.name, c.emoji, list.filterNot { it.isExample })
}

object PlaylistSharing {
    fun text(p: ShareablePlaylist) = PlaylistShare.text(p.name, p.emoji, p.saves)
    fun markdown(p: ShareablePlaylist) = PlaylistShare.markdown(p.name, p.emoji, p.saves)
    fun csv(p: ShareablePlaylist) = PlaylistShare.csv(p.saves)

    /** « À cuisiner » → « a-cuisiner » : un nom de fichier lisible partout. */
    fun fileName(name: String, ext: String): String {
        val base = Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "nutkin" }
        return "$base.$ext"
    }

    /** Envoyer un texte avec le sélecteur du système (titre : le nom de la playlist). */
    fun sendText(context: Context, title: String, text: String) {
        runCatching {
            ShareCompat.IntentBuilder(context).setType("text/plain").setText(text).setSubject(title)
                .setChooserTitle("Partager « $title »").startChooser()
        }
    }

    /** Écrit l'export dans le cache (cache/shared, seul dossier exposé par le FileProvider) et l'envoie. */
    fun sendFile(context: Context, title: String, fileName: String, mime: String, content: String): Boolean = runCatching {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, fileName).apply { writeText(content, Charsets.UTF_8) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, title)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(fileName, uri)
        context.startActivity(Intent.createChooser(send, "Exporter « $title »").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        true
    }.getOrDefault(false)

    fun copy(context: Context, label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/** Partager une sélection (sélection multiple) : la même liste lisible qu'une playlist. */
fun shareSelection(context: Context, saves: List<SaveEntity>) {
    val real = saves.filterNot { it.isExample }
    if (real.isEmpty()) return
    PlaylistSharing.sendText(context, "Ma sélection", PlaylistShare.text("Ma sélection", "✨", real))
}

private fun SyncState.signedIn() = this is SyncState.Idle || this is SyncState.Syncing || (this is SyncState.Error && signedIn)

private sealed interface LinkState {
    data object Idle : LinkState
    data object Loading : LinkState
    data class Ready(val url: String) : LinkState
    data class Failed(val message: String) : LinkState
}

/**
 * « Partager la playlist » : envoyer la liste (texte), un lien public en lecture seule (si la synchro est branchée
 * et que tu es connecté), ou un export Markdown / CSV. Les exemples ne partent jamais.
 * [preview] : contenu déjà chargé (captures d'écran).
 */
@Composable
fun PlaylistShareSheet(collectionId: Long, onDismiss: () -> Unit, preview: ShareablePlaylist? = null) {
    val context = LocalContext.current
    val sync = context.container.sync
    val syncState by sync.state.collectAsStateWithLifecycle()
    var playlist by remember { mutableStateOf(preview) }
    var loaded by remember { mutableStateOf(preview != null) }
    LaunchedEffect(collectionId) {
        if (preview != null) return@LaunchedEffect
        playlist = runCatching { loadShareable(context, collectionId) }.getOrNull()
        loaded = true
    }
    var link by remember { mutableStateOf<LinkState>(LinkState.Idle) }
    var notice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    NkSheet(onDismiss) {
        // lus ici (et non au-dessus) : le contenu de la feuille se recompose seul, il doit voir l'état à jour
        val p = playlist
        val empty = loaded && (p == null || p.saves.isEmpty())
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            EmojiTile(p?.emoji ?: "📁", 52.dp, NK.surface)
            Column(Modifier.weight(1f)) {
                Text("Partager la playlist", style = NkText.small, color = NK.muted)
                Text(p?.name ?: "…", style = NkText.title2, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (p != null) Text(if (p.saves.isEmpty()) "Rien à partager" else videos(p.saves.size), style = NkText.small, color = NK.muted)
            }
        }
        if (!loaded) {
            repeat(3) { SkeletonRow() }
            return@NkSheet
        }
        if (empty) {
            NkCard(Modifier.fillMaxWidth(), tone = NK.accentSoft) {
                Text(
                    "Rien à partager pour l'instant. Les exemples restent sur ton téléphone : range une vraie trouvaille, puis reviens ici.",
                    style = NkText.body, color = NK.ink,
                )
            }
            return@NkSheet
        }
        if (p == null) return@NkSheet
        ShareOption("💬", "Envoyer la liste", "Un message lisible partout : titres, liens et lieux", Modifier.enter(40, 10.dp)) {
            PlaylistSharing.sendText(context, p.name, PlaylistSharing.text(p)); onDismiss()
        }
        if (sync.enabled && syncState.signedIn()) {
            PublicLinkOption(link, Modifier.enter(80, 10.dp), onCreate = {
                link = LinkState.Loading
                scope.launch {
                    link = try {
                        sync.shareLink(collectionId)?.let { LinkState.Ready(it) } ?: LinkState.Failed("Connecte-toi dans Moi pour créer un lien.")
                    } catch (e: app.nutkin.data.sync.SyncException) {
                        LinkState.Failed("Le lien n'a pas pu être créé (${e.message ?: "erreur du serveur"}). Réessaie.")
                    } catch (e: java.io.IOException) {
                        LinkState.Failed("Pas de réseau : réessaie quand tu es connecté.")
                    }
                }
            }, onCopy = { url -> PlaylistSharing.copy(context, p.name, url) }, onShare = { url -> PlaylistSharing.sendText(context, p.name, "${p.emoji} ${p.name}\n$url") })
        }
        ShareOption("📝", "Exporter en Markdown", "Pour Notion, Obsidian ou tes notes", Modifier.enter(120, 10.dp)) {
            if (!PlaylistSharing.sendFile(context, p.name, PlaylistSharing.fileName(p.name, "md"), "text/markdown", PlaylistSharing.markdown(p))) notice = "L'export n'a pas pu partir. Réessaie."
        }
        ShareOption("📊", "Exporter en CSV", "Un tableau : titre, lien, plateforme, lieu, note", Modifier.enter(160, 10.dp)) {
            if (!PlaylistSharing.sendFile(context, p.name, PlaylistSharing.fileName(p.name, "csv"), "text/csv", PlaylistSharing.csv(p))) notice = "L'export n'a pas pu partir. Réessaie."
        }
        notice?.let { Text(it, style = NkText.small, color = NK.red) }
        Text("Les exemples ne sont jamais partagés.", style = NkText.caption, color = NK.faint)
    }
}

@Composable
private fun ShareOption(emoji: String, title: String, subtitle: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).pressScale(source, 0.98f).clip(NkShapes.card)
            .clickable(source, null, role = Role.Button, onClick = onClick).padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        EmojiTile(emoji, 44.dp, NK.surface)
        Column(Modifier.weight(1f)) {
            Text(title, style = NkText.bodyStrong, color = NK.ink)
            Text(subtitle, style = NkText.small, color = NK.muted)
        }
        trailing?.invoke() ?: NkIcon("chevron_right", size = 20.dp, tint = NK.faint)
    }
}

@Composable
private fun PublicLinkOption(state: LinkState, modifier: Modifier, onCreate: () -> Unit, onCopy: (String) -> Unit, onShare: (String) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ShareOption(
            "🔗", "Lien public",
            "Un instantané en lecture seule : on voit la playlist telle qu'elle est maintenant",
            trailing = if (state is LinkState.Loading) ({ Text("Je crée…", style = NkText.label, color = NK.muted, modifier = Modifier.breathe()) }) else null,
            onClick = { if (state !is LinkState.Loading && state !is LinkState.Ready) onCreate() },
        )
        AnimatedVisibility(state is LinkState.Ready, enter = fadeIn() + slideInVertically(spring(0.75f, Spring.StiffnessMediumLow)) { -it / 3 }) {
            val url = (state as? LinkState.Ready)?.url ?: return@AnimatedVisibility
            var copied by remember(url) { mutableStateOf(false) }
            LaunchedEffect(copied) { if (copied) { delay(1_800); copied = false } }
            Column(
                Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(url, style = NkText.label, color = NK.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CopyButton(copied, Modifier.weight(1f)) { onCopy(url); copied = true }
                    NkButton("Partager", { onShare(url) }, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "ios_share", modifier = Modifier.weight(1f))
                }
                Text("Tes changements à venir n'y apparaîtront pas : recrée un lien pour une version à jour.", style = NkText.caption, color = NK.muted)
            }
        }
        if (state is LinkState.Failed) Text(state.message, style = NkText.small, color = NK.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** « Copier » qui se change en coche « Copié » pendant un instant. */
@Composable
fun CopyButton(copied: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.height(48.dp).pressScale(source, 0.96f).clip(NkShapes.pill).background(if (copied) NK.green else NK.ink)
            .clickable(source, null, role = Role.Button, onClickLabel = "Copier le lien", onClick = onClick)
            .semantics { liveRegion = LiveRegionMode.Polite },
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(copied, transitionSpec = { (fadeIn(tween(160)) + scaleIn(spring(0.5f, Spring.StiffnessMedium), initialScale = 0.7f)) togetherWith fadeOut(tween(120)) }, label = "copy") { done ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (done) DrawCheck(size = 20.dp, stroke = 2.8.dp, color = NK.white, delayMs = 0)
                else NkIcon("content_copy", size = 18.dp, tint = NK.onInk)
                Text(if (done) "Copié" else "Copier", style = NkText.label, color = if (done) NK.white else NK.onInk)
            }
        }
    }
}
