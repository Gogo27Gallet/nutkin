package app.nutkin.ui.screens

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
                LinkSaver.Result.NoLink -> message.value = "Je ne trouve pas de lien. Essaie une adresse comme nike.com."
                is LinkSaver.Result.Done -> when (val o = r.outcome) {
                    is SaveOutcome.Saved -> onSaved(o.id)
                    is SaveOutcome.Duplicate -> {
                        // déjà rangé : on dit où avant d'ouvrir la fiche
                        val where = repo.get(o.id)?.collectionId?.let { id -> repo.collectionList().firstOrNull { it.id == id } }
                        message.value = where?.let { "Déjà rangé dans ${it.emoji} ${it.name}." } ?: "Déjà rangé."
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
        Text(if (many) "Ranger ${links.size} liens" else "Ajouter un lien", style = NkText.title2, color = NK.ink)
        Text(
            if (many) "Je les range un par un, chacun dans la playlist qui lui va. Tu pourras les déplacer ensuite."
            else "Astuce : colle une liste de liens (une note, un message) pour tout ranger d'un coup.",
            style = NkText.small, color = NK.muted,
        )
        val r = result
        if (r != null) {
            BatchSummary(r, onLimit = onLimit, onDone = onDismiss)
            return@NkSheet
        }
        NkField(
            link, { link = it }, "nike.com ou https://…", icon = "link", label = "Lien", singleLine = !many && !link.contains('\n'), minLines = 1,
            trailing = { NkIconButton("content_paste", "Coller", { clipboardText(context)?.let { link = it } }, style = IconButtonStyle.White) },
        )
        if (message != null) Text(message!!, style = NkText.small, color = if (message!!.startsWith("Déjà")) NK.accent else NK.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        val p = progress
        if (busy && many && p != null) BatchProgressBar(p)
        NkButton(
            when { busy && many -> "Je range… ${p?.done ?: 0} sur ${links.size}"; busy -> "Je range…"; many -> "Ranger les ${links.size} liens"; else -> "Ranger" },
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
                Text(if (n == 0) "Rien de nouveau" else if (n > 1) "$n liens rangés" else "1 lien rangé", style = NkText.title3, color = NK.ink)
            }
        }
        listOfNotNull(
            r.duplicateCount.takeIf { it > 0 }?.let { "♻️" to (if (it > 1) "$it étaient déjà rangés" else "1 était déjà rangé") },
            r.limited.takeIf { it > 0 }?.let { "🔒" to (if (it > 1) "$it attendent : tes 30 places gratuites sont prises" else "1 attend : tes 30 places gratuites sont prises") },
            r.failed.takeIf { it > 0 }?.let { "⚠️" to (if (it > 1) "$it n'ont pas pu être lus" else "1 n'a pas pu être lu") },
        ).forEach { (e, t) ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e, style = NkText.body); Text(t, style = NkText.body, color = NK.muted)
            }
        }
        if (r.limited > 0) NkButton("Voir l'offre", onLimit, full = true)
        NkButton("Terminé", onDone, full = true, variant = if (r.limited > 0) ButtonVariant.Ghost else ButtonVariant.Primary)
    }
}

fun clipboardText(context: android.content.Context): String? =
    (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).primaryClip
        ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
