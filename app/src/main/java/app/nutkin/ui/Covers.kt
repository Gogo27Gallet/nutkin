@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package app.nutkin.ui

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.data.SaveEntity
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes

/** Portées de la navigation : l'image d'une trouvaille grandit jusqu'à sa fiche. */
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

@Composable
fun Modifier.hero(saveId: Long): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val visible = LocalNavScope.current ?: return this
    return with(shared) { sharedElement(rememberSharedContentState("save-$saveId"), visible) }
}

/** Les trouvailles d'une playlist qui ont une image, les plus récentes d'abord (4 au plus). */
fun coverSaves(saves: List<SaveEntity>): List<SaveEntity> =
    saves.asSequence().filter { Examples.photoRes(it) != null || it.thumbnailPath != null || it.thumbnailUrl != null }
        .sortedByDescending { it.createdAt }.take(4).toList()

/** Couverture faite des images de la playlist, l'emoji en pastille. */
@Composable
fun PlaylistCover(pics: List<SaveEntity>, emoji: String, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(NkShapes.thumb).background(NK.surface)) {
            val gap = 1.5.dp
            @Composable fun Pic(s: SaveEntity, m: Modifier) = Thumbnail(s, m, emoji, size / 5)
            when (pics.size) {
                1 -> Pic(pics[0], Modifier.fillMaxSize())
                2 -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Pic(pics[0], Modifier.weight(1f).fillMaxHeight()); Pic(pics[1], Modifier.weight(1f).fillMaxHeight())
                }
                3 -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    Pic(pics[0], Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) {
                        Pic(pics[1], Modifier.weight(1f).fillMaxWidth()); Pic(pics[2], Modifier.weight(1f).fillMaxWidth())
                    }
                }
                else -> Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                    pics.take(4).chunked(2).forEach { row ->
                        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            row.forEach { Pic(it, Modifier.weight(1f).fillMaxHeight()) }
                        }
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd).offset(x = 5.dp, y = 5.dp).size(size * 0.42f).clip(NkShapes.pill).background(NK.paper).border(1.dp, NK.line, NkShapes.pill),
            contentAlignment = Alignment.Center,
        ) { Text(emoji, fontSize = (size.value * 0.2f).sp) }
    }
}
