package app.nutkin.ui.screens

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.nutkin.core.Recipe
import app.nutkin.core.Transcript
import app.nutkin.core.tr
import app.nutkin.data.CollectionWithCount
import app.nutkin.data.SaveEntity
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/** La musique de la vidéo, à retrouver sur Spotify. */
@Composable
fun MusicCard(music: String) {
    val context = LocalContext.current
    NkCard(Modifier.fillMaxWidth(), onClick = { openLink(context, "https://open.spotify.com/search/" + Uri.encode(music.replace("—", " "))) }, padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StickerTile("🎵", 52.dp, tone = NK.paper)
            Column(Modifier.weight(1f)) {
                Label(tr("Musique", "Music"))
                Text(music, style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(tr("Écouter", "Listen"), style = NkText.label, color = NK.accent)
        }
    }
}

/** Les playlists en plus de la principale : la même vidéo peut être à plusieurs endroits. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlsoInRow(save: SaveEntity, collections: List<CollectionWithCount>, onSet: (Long, Boolean) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val extras = collections.filter { it.uid in save.alsoUids && it.id != save.collectionId }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        extras.forEach { c -> NkChip(c.name, true, { picking = true }, emoji = c.emoji) }
        NkChip(if (extras.isEmpty()) tr("Ajouter à une autre playlist", "Add to another playlist") else tr("Modifier", "Edit"), false, { picking = true }, emoji = "＋")
    }
    if (picking) NkSheet({ picking = false }) {
        Text(tr("Aussi dans quelles playlists ?", "Also in which playlists?"), style = NkText.title2, color = NK.ink)
        Text(tr("Elle reste dans sa playlist principale et apparaît aussi dans celles que tu coches.", "It stays in its main playlist and also shows up in the ones you tick."), style = NkText.small, color = NK.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            collections.filter { it.id != save.collectionId }.forEach { c ->
                val on = c.uid in save.alsoUids
                NkChip(c.name, on, { onSet(c.id, !on) }, emoji = c.emoji)
            }
        }
        NkButton(tr("Terminé", "Done"), { picking = false }, full = true)
    }
}

/** Mode cuisine : les ingrédients à cocher, les étapes une par une, l'écran qui reste allumé. */
@Composable
fun CookScreen(title: String, recipe: Recipe, onOpenVideo: () -> Unit, onDismiss: () -> Unit) {
    Dialog(onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        DisposableEffect(view) {
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = false }
        }
        var got by remember { mutableStateOf(emptySet<Int>()) }
        var done by remember { mutableStateOf(emptySet<Int>()) }
        Column(Modifier.fillMaxSize().background(NK.canvas).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                NkIconButton("close", tr("Fermer", "Close"), onDismiss, style = IconButtonStyle.Plain)
                Text(title, Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() }, style = NkText.title3, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (recipe.ingredients.isNotEmpty()) item { Text(tr("Ingrédients", "Ingredients"), style = NkText.title2, color = NK.ink) }
                itemsIndexed(recipe.ingredients) { i, text ->
                    CookLine(if (i in got) "✓" else "○", text, i in got, null) { got = if (i in got) got - i else got + i }
                }
                if (recipe.steps.isNotEmpty()) item { Text(tr("Étapes", "Steps"), Modifier.padding(top = 14.dp), style = NkText.title2, color = NK.ink) }
                itemsIndexed(recipe.steps) { i, step ->
                    CookLine(if (i in done) "✓" else "${i + 1}", step.text, i in done, step.seconds) { done = if (i in done) done - i else done + i }
                }
                item { Text(tr("Recette lue dans la vidéo et sa légende : vérifie les quantités.", "Recipe read from the video and its caption: check the amounts."), style = NkText.small, color = NK.muted) }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                NkButton(tr("Revoir la vidéo", "Watch the video again"), onOpenVideo, full = true, variant = ButtonVariant.Secondary, trailingIcon = "north_east")
            }
        }
    }
}

@Composable
private fun CookLine(mark: String, text: String, checked: Boolean, seconds: Int?, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).clickable(role = Role.Checkbox, onClick = onToggle)
            .semantics { stateDescription = if (checked) tr("Fait", "Done") else tr("À faire", "To do") }.padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(mark, Modifier.widthIn(min = 22.dp), style = NkText.bodyStrong, color = NK.accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text, style = NkText.body, color = if (checked) NK.faint else NK.ink, textDecoration = if (checked) TextDecoration.LineThrough else null)
            if (seconds != null) Text(tr("à ${Transcript.clock(seconds)} dans la vidéo", "at ${Transcript.clock(seconds)} in the video"), style = NkText.caption, color = NK.muted)
        }
    }
}
