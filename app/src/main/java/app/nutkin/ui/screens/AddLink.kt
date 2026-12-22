package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.core.LinkExtractor
import app.nutkin.data.LinkSaver
import app.nutkin.data.SaveOutcome
import app.nutkin.data.SaveRepository
import app.nutkin.ui.appViewModel
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Bilan d'un collage de plusieurs liens. */
data class BatchResult(val saved: Int = 0, val duplicates: List<Long> = emptyList(), val limited: Int = 0, val failed: Int = 0) {
    val duplicateCount get() = duplicates.size
}

/** Progression : « 3 sur 7 ». */
data class BatchProgress(val done: Int, val total: Int)

/** Tous les liens d'un texte collé (une liste, une note, un message), sans doublon, dans l'ordre. */
fun extractLinks(text: String): List<String> =
    text.split(Regex("\\s+")).mapNotNull { LinkExtractor.firstUrl(it, lenient = true) }.distinct()

class AddLinkViewModel(private val saver: LinkSaver, private val repo: SaveRepository) : ViewModel() {
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow<BatchProgress?>(null)
    val result = MutableStateFlow<BatchResult?>(null)

    fun save(text: String, onSaved: (Long) -> Unit, onLimit: () -> Unit) {
        viewModelScope.launch {
            busy.value = true; message.value = null
            when (val r = saver.save(text)) {
                LinkSaver.Result.NoLink -> message.value = tr("Je ne trouve pas de lien. Essaie une adresse comme nike.com.", "I can't find a link. Try an address like nike.com.")
                is LinkSaver.Result.Done -> when (val o = r.outcome) {
                    is SaveOutcome.Saved -> { app.nutkin.data.Analytics.feature("add_link"); onSaved(o.id) }
                    is SaveOutcome.Duplicate -> {
                        // déjà rangé : on dit où avant d'ouvrir la fiche
                        val where = repo.get(o.id)?.collectionId?.let { id -> repo.collectionList().firstOrNull { it.id == id } }
                        message.value = where?.let { tr("Déjà rangé dans ${it.emoji} ${it.name}.", "Already saved in ${it.emoji} ${it.name}.") } ?: tr("Déjà rangé.", "Already saved.")
                        kotlinx.coroutines.delay(900)
                        onSaved(o.id)
                    }
                    SaveOutcome.LimitReached -> onLimit()
                }
            }
            busy.value = false
        }
    }

    /** Range chaque lien l'un après l'autre (même chaîne que la feuille de partage). S'arrête à la limite gratuite. */
    fun saveAll(links: List<String>) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true; message.value = null; result.value = null
            var acc = BatchResult()
            links.forEachIndexed { i, link ->
                progress.value = BatchProgress(i, links.size)
                if (acc.limited > 0) { acc = acc.copy(limited = acc.limited + 1); return@forEachIndexed }
                acc = when (val r = runCatching { saver.save(link) }.getOrNull()) {
                    is LinkSaver.Result.Done -> when (val o = r.outcome) {
                        is SaveOutcome.Saved -> acc.copy(saved = acc.saved + 1)
                        is SaveOutcome.Duplicate -> acc.copy(duplicates = acc.duplicates + o.id)
                        SaveOutcome.LimitReached -> acc.copy(limited = acc.limited + 1)
                    }
                    else -> acc.copy(failed = acc.failed + 1)
                }
            }
            app.nutkin.data.Analytics.feature("add_links")
            progress.value = BatchProgress(links.size, links.size)
            result.value = acc
            busy.value = false
        }
    }
}

/** Bouton « + » : coller un lien (ou plusieurs) quand on n'est pas passé par le menu Partager. */
@Composable
fun AddLinkSheet(onDismiss: () -> Unit, onSaved: (Long) -> Unit, onLimit: () -> Unit) {
    val vm = appViewModel { AddLinkViewModel(it.linkSaver, it.repository) }
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val result by vm.result.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var link by remember { mutableStateOf(clipboardText(context)?.takeIf { it.contains("http") }.orEmpty()) }
    val links = remember(link) { extractLinks(link) }
    val many = links.size > 1

    app.nutkin.ui.NkSheet(onDismiss) {
        Text(if (many) tr("Ranger ${links.size} liens", "Save ${links.size} links") else tr("Ajouter un lien", "Add a link"), style = NkText.title2, color = NK.ink)
        Text(
            if (many) tr("Je les range un par un, chacun dans la playlist qui lui va. Tu pourras les déplacer ensuite.", "I'll save them one by one, each in the playlist that fits. You can move them afterwards.")
            else tr("Astuce : colle une liste de liens (une note, un message) pour tout ranger d'un coup.", "Tip: paste a list of links (a note, a message) to save them all at once."),
            style = NkText.small, color = NK.muted,
        )
        val r = result
        if (r != null) {
            BatchSummary(r, onLimit = onLimit, onDone = onDismiss)
            return@NkSheet
        }
        NkField(
            link, { link = it }, tr("nike.com ou https://…", "nike.com or https://…"), icon = "link", label = tr("Lien", "Link"), singleLine = !many && !link.contains('\n'), minLines = 1,
            trailing = { NkIconButton("content_paste", tr("Coller", "Paste"), { clipboardText(context)?.let { link = it } }, style = IconButtonStyle.White) },
        )
        if (message != null) Text(message!!, style = NkText.small, color = if (message!!.startsWith(tr("Déjà", "Already"))) NK.accent else NK.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        val p = progress
        if (busy && many && p != null) BatchProgressBar(p)
        NkButton(
            when { busy && many -> tr("Je range… ${p?.done ?: 0} sur ${links.size}", "Saving… ${p?.done ?: 0} of ${links.size}"); busy -> tr("Je range…", "Saving…"); many -> tr("Ranger les ${links.size} liens", "Save all ${links.size} links"); else -> tr("Ranger", "Save") },
            { if (many) vm.saveAll(links) else vm.save(link, onSaved, onLimit) },
            full = true, enabled = link.isNotBlank() && !busy,
        )
    }
}

@Composable
private fun BatchProgressBar(p: BatchProgress) {
    val f by animateFloatAsState(if (p.total == 0) 0f else p.done / p.total.toFloat(), spring(0.8f), label = "batch")
    Box(Modifier.fillMaxWidth().height(8.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0.02f, 1f)).clip(NkShapes.pill).background(NK.accent))
    }
}

/** « 5 rangés · 1 déjà là · 2 au-delà des 30 gratuites » + offre si la limite a coupé le lot. */
@Composable
fun BatchSummary(r: BatchResult, onLimit: () -> Unit, onDone: () -> Unit) {
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(NkShapes.pill).background(if (r.saved > 0) NK.green else NK.surfaceDeep), contentAlignment = Alignment.Center) {
                if (r.saved > 0) DrawCheck(size = 26.dp, color = NK.white) else Text("🤔", style = NkText.title3)
            }
            AnimatedContent(r.saved, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "batch-title") { n ->
                Text(if (n == 0) tr("Rien de nouveau", "Nothing new") else if (n > 1) tr("$n liens rangés", "$n links saved") else tr("1 lien rangé", "1 link saved"), style = NkText.title3, color = NK.ink)
            }
        }
        listOfNotNull(
            r.duplicateCount.takeIf { it > 0 }?.let { "♻️" to (if (it > 1) tr("$it étaient déjà rangés", "$it were already saved") else tr("1 était déjà rangé", "1 was already saved")) },
            r.limited.takeIf { it > 0 }?.let { "🔒" to (if (it > 1) tr("$it attendent : tes 30 places gratuites sont prises", "$it waiting: your 30 free spots are taken") else tr("1 attend : tes 30 places gratuites sont prises", "1 waiting: your 30 free spots are taken")) },
            r.failed.takeIf { it > 0 }?.let { "⚠️" to (if (it > 1) tr("$it n'ont pas pu être lus", "$it couldn't be read") else tr("1 n'a pas pu être lu", "1 couldn't be read")) },
        ).forEach { (e, t) ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e, style = NkText.body); Text(t, style = NkText.body, color = NK.muted)
            }
        }
        if (r.limited > 0) NkButton(tr("Voir l'offre", "See the offer"), onLimit, full = true)
        NkButton(tr("Terminé", "Done"), onDone, full = true, variant = if (r.limited > 0) ButtonVariant.Ghost else ButtonVariant.Primary)
    }
}

fun clipboardText(context: android.content.Context): String? =
    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
