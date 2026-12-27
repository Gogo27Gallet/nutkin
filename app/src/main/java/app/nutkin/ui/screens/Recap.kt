package app.nutkin.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.core.Atlas
import app.nutkin.core.Game
import app.nutkin.core.tr
import app.nutkin.data.SaveEntity
import app.nutkin.ui.CollectionIndex
import app.nutkin.ui.Thumbnail
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/** Ce que raconte le bilan d'une semaine (même contenu que WeekStory sur iPhone). */
data class WeekStory(
    val saves: List<SaveEntity>,
    val places: Int,
    val done: Int,
    val countries: List<String>,
    val topEmoji: String?,
    val topName: String?,
)

fun weekStory(key: Long, saves: List<SaveEntity>, placePoints: Map<Long, List<Pair<Double, Double>>>, collections: CollectionIndex, atlas: Atlas?): WeekStory {
    val week = saves.filter { Game.week(it.createdAt) == key }.sortedByDescending { it.createdAt }
    val points = week.flatMap { placePoints[it.id].orEmpty() }
    val top = week.groupBy { it.collectionId }.entries.sortedWith(compareByDescending<Map.Entry<Long?, List<SaveEntity>>> { it.value.size }.thenBy { collections[it.key]?.name.orEmpty() }).firstOrNull()?.key
    return WeekStory(
        week, points.size, saves.count { it.done && Game.week(it.updatedAt) == key },
        atlas?.unlocked(points)?.sorted().orEmpty(), collections[top]?.emoji, collections[top]?.name,
    )
}

private const val SLIDE_MS = 4_500

/** Bilan du dimanche, façon stories : on tape à droite pour avancer, à gauche pour revenir. [frozen] : page fixe (captures). */
@Composable
fun RecapStories(story: WeekStory, game: Game, onClose: () -> Unit, frozen: Int? = null) {
    val context = LocalContext.current
    val slides = remember(story) {
        listOfNotNull("intro", "saves", story.topName?.let { "top" }, "places".takeIf { story.places > 0 }, "end")
    }
    var index by remember { mutableIntStateOf(frozen?.coerceAtMost(slides.size - 1) ?: 0) }
    val timer = remember { Animatable(if (frozen != null) 0.6f else 0f) }
    val haptics = rememberHaptics()
    BackHandler(onBack = onClose)
    LaunchedEffect(index) {
        if (frozen != null) return@LaunchedEffect
        haptics.tick()
        timer.snapTo(0f)
        timer.animateTo(1f, tween(SLIDE_MS, easing = LinearEasing))
        if (index < slides.size - 1) index++
    }
    val colors = when (slides[index]) {
        "intro" -> listOf(Color(0xFFFF9A4D), Color(0xFFC2410C))
        "saves" -> listOf(Color(0xFF5B7CFF), Color(0xFF2233A8))
        "top" -> listOf(Color(0xFFFF6B8A), Color(0xFF9B1F55))
        "places" -> listOf(Color(0xFF27B879), Color(0xFF0C5B4A))
        else -> listOf(Color(0xFF3A2A5E), Color(0xFF17121F))
    }
    Box(
        Modifier.fillMaxSize().background(Brush.linearGradient(colors)).pointerInput(slides.size) {
            detectTapGestures { p ->
                if (p.x < size.width / 3f) index = (index - 1).coerceAtLeast(0)
                else if (index < slides.size - 1) index++ else onClose()
            }
        },
    ) {
        AnimatedContent(index, transitionSpec = { (fadeIn(tween(350)) + scaleIn(tween(450), 0.9f)) togetherWith fadeOut(tween(200)) }, label = "story") { i ->
            Column(
                Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                when (slides[i]) {
                    "intro" -> {
                        Text("🌰", fontSize = 130.sp, modifier = Modifier.bob(8.dp, 2_400))
                        Big(tr("Ta semaine", "Your week"))
                        Sub(tr("Touche pour avancer", "Tap to move on"))
                    }
                    "saves" -> {
                        CountBig(story.saves.size)
                        Sub(app.nutkin.core.plural(story.saves.size, "trouvaille gardée", "trouvailles gardées", "find saved", "finds saved"))
                        Fan(story.saves.take(5), story.topEmoji)
                        if (story.done > 0) Sub(tr("dont ${story.done} déjà testées ✅", "${story.done} already tried ✅"))
                    }
                    "top" -> {
                        Text(story.topEmoji ?: "🎬", fontSize = 130.sp, modifier = Modifier.bob(8.dp, 2_400))
                        Sub(tr("Ta playlist de la semaine", "Your playlist of the week"))
                        Big(story.topName.orEmpty())
                    }
                    "places" -> {
                        CountBig(story.places)
                        Sub(app.nutkin.core.plural(story.places, "adresse sur ta carte", "adresses sur ta carte", "place on your map", "places on your map"))
                        if (story.countries.isNotEmpty()) {
                            Text(story.countries.take(8).joinToString(" ") { Atlas.flag(it) }, fontSize = 40.sp, textAlign = TextAlign.Center)
                            Sub(app.nutkin.core.plural(story.countries.size, "pays cette semaine", "pays cette semaine", "country this week", "countries this week"))
                        }
                    }
                    else -> {
                        Text(game.level.emoji, fontSize = 120.sp, modifier = Modifier.bob(8.dp, 2_400))
                        Big("🔥 ${game.currentStreak()}  ·  ${game.acorns} 🌰")
                        Sub(tr("${game.level.name} · à dimanche prochain !", "${game.level.name} · see you next Sunday!"))
                        Spacer(Modifier.height(10.dp))
                        NkButton(tr("Partager mon bilan", "Share my recap"), {
                            app.nutkin.data.Analytics.feature("recap_share")
                            val text = tr(
                                "Ma semaine sur Nutkin : ${story.saves.size} trouvailles, ${story.places} adresses, série de ${game.currentStreak()} jours 🔥 https://nutkin.app",
                                "My week on Nutkin: ${story.saves.size} finds, ${story.places} places, ${game.currentStreak()}-day streak 🔥 https://nutkin.app",
                            )
                            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
                            runCatching { context.startActivity(android.content.Intent.createChooser(send, null)) }
                        }, full = true, variant = ButtonVariant.Light, icon = "ios_share")
                        NkButton(tr("Terminer", "Done"), onClose, full = true, variant = ButtonVariant.Black, size = ButtonSize.Md)
                    }
                }
            }
        }
        Column(Modifier.padding(top = topInset() + 8.dp, start = 14.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                slides.indices.forEach { i ->
                    Box(Modifier.weight(1f).height(4.dp).clip(NkShapes.pill).background(Color.White.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(if (i < index) 1f else if (i == index) timer.value else 0f).background(Color.White))
                    }
                }
            }
            Box(Modifier.align(Alignment.End).size(44.dp).pointerInput(Unit) { detectTapGestures { onClose() } }.semantics { contentDescription = tr("Fermer", "Close") }, contentAlignment = Alignment.Center) {
                NkIcon("close", size = 24.dp, tint = Color.White)
            }
        }
    }
}

@Composable
private fun Big(text: String) = Text(text, Modifier.enter(120, 16.dp), style = NkText.title1.copy(fontSize = 36.sp, lineHeight = 42.sp), color = Color.White, textAlign = TextAlign.Center)

@Composable
private fun Sub(text: String) = Text(text, Modifier.enter(220, 12.dp), style = NkText.title3, color = Color.White.copy(alpha = 0.92f), textAlign = TextAlign.Center)

@Composable
private fun CountBig(n: Int) = CountUp(n, NkText.title1.copy(fontSize = 110.sp, lineHeight = 120.sp, fontWeight = FontWeight.ExtraBold), Color.White, durationMs = 900)

/** Les dernières images, en éventail. */
@Composable
private fun Fan(saves: List<SaveEntity>, emoji: String?) {
    val open = remember { Animatable(0f) }
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(300); open.animateTo(1f, spring(0.6f, Spring.StiffnessLow)) }
    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        saves.forEachIndexed { i, s ->
            val k = i - (saves.size - 1) / 2f
            Thumbnail(
                s,
                Modifier.size(104.dp, 140.dp).graphicsLayer { translationX = k * 58.dp.toPx() * open.value; translationY = kotlin.math.abs(k) * 10.dp.toPx(); rotationZ = k * 7f * open.value }
                    .clip(NkShapes.thumb),
                emoji,
            )
        }
    }
}
