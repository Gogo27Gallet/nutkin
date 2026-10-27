package app.nutkin.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import app.nutkin.ui.map.MapPin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.R
import app.nutkin.core.DefaultCollections
import app.nutkin.data.LinkSaver
import app.nutkin.data.Prefs
import app.nutkin.data.SaveEntity
import app.nutkin.data.SaveOutcome
import app.nutkin.data.SaveRepository
import app.nutkin.data.CollectionWithCount
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class OnboardingViewModel(
    private val repo: SaveRepository,
    private val saver: LinkSaver,
    private val prefs: Prefs,
) : ViewModel() {
    val latest: StateFlow<SaveEntity?> = repo.observeAll().map { it.firstOrNull() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val collections: StateFlow<List<CollectionWithCount>> = repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    var name by mutableStateOf(prefs.firstName); private set
    var goals by mutableStateOf(prefs.goals); private set
    var sources by mutableStateOf(prefs.sources); private set
    var pain by mutableStateOf(prefs.pain); private set
    /** Envies écrites à la main : (emoji, nom), chacune deviendra une playlist. */
    var customGoals by mutableStateOf(prefs.customGoals.mapNotNull(::decodeGoal)); private set

    /** Collections qui seront créées d'après les envies choisies. */
    val goalDefs get() = DefaultCollections.goals.filter { it.key in goals }.ifEmpty { DefaultCollections.goals.filter { it.key in DefaultCollections.fallbackKeys } }

    fun updateName(v: String) { name = v.take(24); prefs.firstName = name }
    fun toggleGoal(k: String) { goals = goals.toggle(k); prefs.goals = goals }
    fun toggleSource(s: String) { sources = sources.toggle(s); prefs.sources = sources }
    fun answerPain(a: String) { pain = a; prefs.pain = a }
    fun addCustomGoal(name: String, emoji: String) {
        val n = name.trim().take(32)
        if (n.isEmpty() || customGoals.any { it.second.equals(n, true) }) return
        customGoals = customGoals + (emoji.ifBlank { "✨" } to n); prefs.customGoals = customGoals.map { "${it.first}|${it.second}" }.toSet()
    }
    fun removeCustomGoal(name: String) {
        customGoals = customGoals.filterNot { it.second == name }; prefs.customGoals = customGoals.map { "${it.first}|${it.second}" }.toSet()
    }
    fun addSource(s: String) { val v = s.trim().take(32); if (v.isNotEmpty()) { sources = sources + v; prefs.sources = sources } }
    fun seed() {
        viewModelScope.launch {
            repo.seedCollections(goals)
            val existing = repo.collectionList().map { it.name.lowercase() }.toSet()
            customGoals.filter { it.second.lowercase() !in existing }.forEach { (e, n) -> repo.createCollection(n, e) }
        }
    }
    fun finish() { prefs.onboardingDone = true }

    private fun Set<String>.toggle(v: String) = if (v in this) this - v else this + v

    fun save(text: String) {
        viewModelScope.launch {
            busy.value = true; error.value = null
            error.value = when (val r = saver.save(text)) {
                LinkSaver.Result.NoLink -> "Je ne trouve pas de lien. Essaie une adresse comme nike.com."
                is LinkSaver.Result.Done -> if (r.outcome == SaveOutcome.LimitReached) "Limite atteinte." else null
            }
            busy.value = false
        }
    }
}

private fun decodeGoal(raw: String): Pair<String, String>? =
    raw.split('|', limit = 2).takeIf { it.size == 2 && it[1].isNotBlank() }?.let { it[0] to it[1] }

private object P {
    const val WELCOME = 0; const val NAME = 1; const val GOALS = 2; const val SOURCES = 3; const val PAIN = 4
    const val GREAT = 5; const val GESTURE = 6; const val AUTOSORT = 7; const val GLOBE = 8; const val FIRST = 9; const val SETUP = 10
    const val TRIAL = 11; const val PAYWALL = 12
}

@Composable
fun OnboardingScreen(onDone: () -> Unit, startPage: Int = 0) {
    val vm = appViewModel { OnboardingViewModel(it.repository, it.linkSaver, it.prefs) }
    val paywallVm = appViewModel { PaywallViewModel(it.billing) }
    var page by rememberSaveable { mutableIntStateOf(startPage) }
    var forward by remember { mutableStateOf(true) }
    val haptics = rememberHaptics()
    fun go(to: Int) { if (to == page) return; forward = to > page; page = to; haptics.step() }
    // le globe 3D du passage « Tes lieux » se prépare hors écran quelques pages avant : il s'affiche d'emblée, net
    val warmContext = LocalContext.current
    val warmDark = !NK.light
    val nativeMap = app.nutkin.ui.map.LocalMapMode.current == app.nutkin.ui.map.MapMode.Native
    LaunchedEffect(page >= P.GREAT) {
        if (page >= P.GREAT && nativeMap) {
            delay(700)
            val ui = app.nutkin.ui.UiPrefs.get(warmContext)
            app.nutkin.ui.map.MapWebHost.warmUp(warmContext, warmDark, ui.mapQuality, ui.mapLook)
        }
    }
    // Retour système : page précédente, y compris depuis l'offre (sinon on quittait l'app au milieu de l'accueil).
    BackHandler(enabled = page in 1..P.PAYWALL) { go(page - 1) }
    var finished by remember { mutableStateOf(false) }
    // « Fermer » et « achat réussi » peuvent arriver coup sur coup : on ne sort qu'une fois.
    fun finish() { if (finished) return; finished = true; vm.finish(); onDone() }

    // L'offre glisse comme une page (fondu), au lieu de remplacer l'écran d'un coup.
    AnimatedContent(page == P.PAYWALL, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(180)) }, label = "onboarding-paywall") { paywall ->
        if (paywall) PaywallScreen(paywallVm, onClose = ::finish, onUnlocked = ::finish)
        else OnboardingPages(vm, page, forward, ::go)
    }
}

@Composable
private fun OnboardingPages(vm: OnboardingViewModel, page: Int, forward: Boolean, go: (Int) -> Unit) {
    Column(Modifier.fillMaxSize().background(NK.canvas)) {
        if (page != P.WELCOME) ProgressTop(page / P.TRIAL.toFloat(), { go(page - 1) }, Modifier.padding(top = topBarInset() - 8.dp).padding(horizontal = 8.dp))
        AnimatedContent(
            page, Modifier.weight(1f),
            transitionSpec = {
                // la page qui arrive glisse sur un ressort ; celle qui part recule un peu et s'efface (effet de profondeur)
                val dir = if (forward) 1 else -1
                val slide = spring<IntOffset>(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)
                // pas de mise à l'échelle de la page qui part : elle peut contenir le globe ou la démo animée,
                // la redessiner rétrécie à chaque image faisait saccader le passage (globe → premier lien)
                (slideInHorizontally(slide) { it / 3 * dir } + fadeIn(tween(260, delayMillis = 60))) togetherWith
                    (slideOutHorizontally(tween(240)) { -it / 6 * dir } + fadeOut(tween(160)))
            },
            label = "onboarding",
        ) { p ->
            // page posée (transition finie) et toujours la page courante : seules ses animations en boucle tournent
            val settled = transition.currentState == transition.targetState && transition.targetState == androidx.compose.animation.EnterExitState.Visible
            when (p) {
                P.WELCOME -> Welcome { go(P.NAME) }
                P.NAME -> NamePage(vm) { go(P.GOALS) }
                P.GOALS -> Question(
                    vm.name.ifBlank { null }?.let { "Qu'est-ce que tu aimes garder, $it ?" } ?: "Qu'est-ce que tu aimes garder ?",
                    "Choisis tout ce qui te parle. Je crée tes playlists avec ça.",
                    canContinue = vm.goals.isNotEmpty() || vm.customGoals.isNotEmpty(), onNext = { go(P.SOURCES) },
                ) {
                    DefaultCollections.goals.forEachIndexed { i, d ->
                        OptionCard(d.goal, d.key in vm.goals, { vm.toggleGoal(d.key) }, Modifier.enter(250 + i * 70, 18.dp), emoji = d.emoji, subtitle = d.hint, image = Demo.photoFor(d.key))
                    }
                    vm.customGoals.forEach { (e, n) ->
                        OptionCard(n, true, { vm.removeCustomGoal(n) }, Modifier.enter(0, 12.dp), emoji = e, subtitle = "Ta playlist à toi")
                    }
                    AddOwn(
                        "Ajouter le tien", "Ex. : Mangas, Déco, Vins nature", Modifier.enter(250 + DefaultCollections.goals.size * 70, 18.dp),
                        withEmoji = true,
                    ) { text, emoji -> vm.addCustomGoal(text, emoji) }
                }
                P.SOURCES -> SourcesPage(vm) { go(P.PAIN) }
                P.PAIN -> Question("Qu'est-ce qui te complique la vie ?", "Une seule réponse, la plus fréquente.", canContinue = vm.pain != null, onNext = { go(P.GREAT) }) {
                    pains.forEachIndexed { i, (e, t) -> OptionCard(t, vm.pain == t, { vm.answerPain(t) }, Modifier.enter(250 + i * 80, 18.dp), emoji = e) }
                    val own = vm.pain?.takeIf { p -> pains.none { it.second == p } }
                    if (own != null) OptionCard(own, true, {}, Modifier.enter(0, 12.dp), emoji = "✏️")
                    AddOwn(if (own == null) "Autre chose" else "Changer ma réponse", "Dis-le avec tes mots", Modifier.enter(250 + pains.size * 80, 18.dp)) { text, _ ->
                        vm.answerPain(text.trim().take(80))
                    }
                }
                P.GREAT -> Great { go(P.GESTURE) }
                P.GESTURE -> Gesture(vm) { go(P.AUTOSORT) }
                P.AUTOSORT -> AutoSort(vm) { go(P.GLOBE) }
                P.GLOBE -> GlobePage(active = settled) { go(P.FIRST) }
                P.FIRST -> FirstSave(vm, active = settled) { go(P.SETUP) }
                P.SETUP -> Setup(vm) { go(P.TRIAL) }
                else -> TrialNotice(vm.name) { go(P.PAYWALL) }
            }
        }
    }
}

private val pains = listOf("🔎" to "Retrouver une vidéo", "📍" to "Me souvenir où c'était", "🌀" to "Tout est éparpillé", "🗑️" to "Je perds tout quand le post disparaît")
private val sourceChoices = listOf("TikTok", "Instagram", "YouTube", "Pinterest", "Captures d'écran", "Notes", "Messages", "Favoris du navigateur")

// ---------- gabarit ----------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Page(
    button: String,
    onNext: () -> Unit,
    enabled: Boolean = true,
    secondary: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // le clavier pousse la page (bouton compris) : le champ en cours reste visible au-dessus
    val keyboard = WindowInsets.isImeVisible
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = if (keyboard) 12.dp else bottomInset(), top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            NkButton(button, onNext, full = true, enabled = enabled)
            secondary?.invoke()
        }
    }
}

@Composable
private fun Heading(title: String, subtitle: String? = null) {
    RevealText(title, NkText.title1, NK.ink, delayMs = 80)
    if (subtitle != null) Text(subtitle, Modifier.enter(300, 10.dp), style = NkText.bodyLg, color = NK.muted)
}

@Composable
private fun Question(title: String, subtitle: String, canContinue: Boolean, onNext: () -> Unit, options: @Composable ColumnScope.() -> Unit) {
    Page("Continuer", onNext, enabled = canContinue) {
        Heading(title, subtitle)
        Spacer(Modifier.height(4.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), content = options)
    }
}

/**
 * « Ajouter le tien » : une carte (ou une puce, [compact]) qui s'ouvre en champ. Valider ajoute la réponse et referme,
 * prêt pour une autre. [withEmoji] : choix de l'emoji de la future playlist (un emoji tapé dans le nom l'emporte).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun AddOwn(
    label: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    withEmoji: Boolean = false,
    onAdd: (text: String, emoji: String) -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf("") }
    var emoji by rememberSaveable { mutableStateOf("✨") }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val haptics = rememberHaptics()
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    val imeBottom = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    // à chaque ouverture et pendant que le clavier monte : le champ (et ses emojis) remonte au-dessus du clavier
    LaunchedEffect(open, imeBottom) { if (open) { delay(60); runCatching { bring.bringIntoView() } } }
    fun submit() {
        val typed = firstEmoji(text)
        val name = (if (typed != null) text.replace(typed, "") else text).trim()
        if (name.isEmpty()) { haptics.tick(); open = false; return }
        // emoji tapé dans le nom, sinon celui choisi, sinon deviné d'après le nom (« Mangas » → 📚)
        val chosen = typed ?: emoji.takeIf { it != "✨" } ?: app.nutkin.core.EmojiGuess.forName(name) ?: emoji
        haptics.success(); onAdd(name, chosen)
        text = ""; emoji = "✨"; open = false
    }
    AnimatedContent(open, modifier.fillMaxWidth(), label = "add-own") { editing ->
        if (!editing) {
            if (compact) Row {
                Row(
                    Modifier.height(40.dp).clip(NkShapes.pill).background(NK.surface).clickable { haptics.tick(); open = true }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NkIcon("add", size = 18.dp, tint = NK.ink)
                    Text(label, style = NkText.label, color = NK.ink)
                }
            } else Row(
                Modifier.fillMaxWidth().heightIn(min = 60.dp).clip(NkShapes.card).background(NK.surface).clickable { haptics.tick(); open = true }.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(40.dp).clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) { NkIcon("add", size = 22.dp, tint = NK.onInk) }
                Text(label, style = NkText.bodyStrong, color = NK.ink)
            }
        } else Column(Modifier.bringIntoViewRequester(bring), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
            NkField(
                text, { text = it.take(40) }, placeholder, Modifier.focusRequester(focus), label = label,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                trailing = {
                    Box(
                        Modifier.size(36.dp).clip(NkShapes.pill).background(if (text.isBlank()) NK.surface else NK.ink).clickable { submit() },
                        contentAlignment = Alignment.Center,
                    ) { NkIcon(if (text.isBlank()) "close" else "check", size = 20.dp, tint = if (text.isBlank()) NK.ink else NK.onInk) }
                },
            )
            if (withEmoji) EmojiChooser(emoji, { if (it != emoji) haptics.tick(); emoji = it })
        }
    }
}

// ---------- pages ----------

@Composable
private fun Welcome(onNext: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(top = topInset())) {
        // les polaroïds au milieu de l'espace libre, pas collés en haut
        Spacer(Modifier.weight(1f))
        WelcomeStack(Modifier.padding(horizontal = 20.dp))
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RevealText("Partage. Nutkin range.", NkText.hero, NK.ink, center = true, delayMs = 250, stepMs = 120)
            Text(
                "Garde ce que tu vois sur TikTok, Instagram et YouTube. Retrouve-le en un instant, et même sur une carte.",
                style = NkText.bodyLg, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(900, 12.dp),
            )
        }
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 24.dp, bottom = bottomInset()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NkButton("Commencer", onNext, full = true, modifier = Modifier.enter(1_100, 16.dp))
            Text("Sans compte · 100 % sur ton téléphone · sans pub", style = NkText.small, color = NK.muted, modifier = Modifier.enter(1_250, 8.dp))
        }
    }
}

@Composable
private fun NamePage(vm: OnboardingViewModel, onNext: () -> Unit) {
    val focus = LocalFocusManager.current
    Page(if (vm.name.isBlank()) "Passer" else "Continuer", { focus.clearFocus(); onNext() }) {
        Heading("Comment je t'appelle ?", "Ton prénom reste sur ton téléphone. Il sert juste à te parler comme il faut.")
        Spacer(Modifier.height(8.dp))
        NkField(
            vm.name, vm::updateName, "Ton prénom", label = "Prénom", modifier = Modifier.enter(350, 14.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focus.clearFocus(); onNext() }),
        )
        if (vm.name.isNotBlank()) Text("Enchanté, ${vm.name.trim()}.", Modifier.enter(0, 8.dp), style = NkText.bodyStrong, color = NK.ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesPage(vm: OnboardingViewModel, onNext: () -> Unit) {
    val haptics = rememberHaptics()
    Page("Continuer", onNext, enabled = vm.sources.isNotEmpty()) {
        Heading("Où gardes-tu tes trouvailles aujourd'hui ?", "Choisis tout ce qui correspond.")
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            sourceChoices.forEachIndexed { i, s -> NkChip(s, s in vm.sources, { haptics.tick(); vm.toggleSource(s) }, Modifier.enter(300 + i * 50, 14.dp)) }
            vm.sources.filter { it !in sourceChoices }.sorted().forEach { s -> NkChip(s, true, { haptics.tick(); vm.toggleSource(s) }, Modifier.enter(0, 10.dp)) }
        }
        AddOwn("Ailleurs ?", "Ex. : WhatsApp, Google Keep, carnet", Modifier.enter(300 + sourceChoices.size * 50, 14.dp), compact = true) { text, _ -> vm.addSource(text) }
        if (vm.sources.size >= 3) Text("Plusieurs cachettes : Nutkin va tout rassembler.", Modifier.enter(0, 8.dp), style = NkText.bodyStrong, color = NK.ink)
    }
}

@Composable
private fun Gesture(vm: OnboardingViewModel, onNext: () -> Unit) {
    val first = vm.goalDefs.first()
    Page("Continuer", onNext) {
        Heading("Un geste, et c'est rangé", "Dans n'importe quelle app : Partager, Nutkin, ta playlist.")
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).enter(380, 28.dp), contentAlignment = Alignment.Center) {
            ShareDemo(height = 390.dp, emoji = first.emoji, collection = first.name, goalKey = first.key)
        }
    }
}

@Composable
private fun Great(onNext: () -> Unit) {
    Page("Montre-moi comment", onNext) {
        RevealText("Génial !", NkText.title1, NK.ink, delayMs = 80)
        Text("Nutkin range les vidéos de TikTok, Instagram et YouTube, en un geste.", Modifier.enter(300, 10.dp), style = NkText.bodyLg, color = NK.muted)
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { PlatformPhone(Modifier.enter(400, 24.dp), height = 380.dp) }
    }
}

@Composable
private fun AutoSort(vm: OnboardingViewModel, onNext: () -> Unit) {
    val first = vm.goalDefs.first()
    Page("Continuer", onNext) {
        Heading("Il range tout seul", "Un #recette dans la légende, un lieu cité : Nutkin comprend et classe pour toi.")
        Spacer(Modifier.height(12.dp))
        AutoSortDemo(emoji = first.emoji, playlist = first.name, modifier = Modifier.enter(380, 20.dp), goalKey = first.key)
    }
}

private class GlobeExample(val pin: GlobePin, val photo: Int, val title: String, val place: String)

private val globeExamples = listOf(
    GlobeExample(GlobePin(1, 38.71, -9.14, "🧳"), R.drawable.nk_photo_lisbon, "Lisbonne en 3 jours", "Lisbonne, Portugal"),
    GlobeExample(GlobePin(2, 48.86, 2.38, "🍷"), R.drawable.nk_photo_table, "Le bistrot qu'on garde pour nous", "Paris 11e"),
    GlobeExample(GlobePin(3, 41.9, 12.5, "🍝"), R.drawable.nk_photo_pasta, "Les vraies pâtes au citron", "Rome, Italie"),
    GlobeExample(GlobePin(4, 35.66, 139.7, "☕"), R.drawable.nk_photo_coffee, "Le café caché de Shibuya", "Tokyo, Japon"),
    GlobeExample(GlobePin(5, 36.27, -121.8, "🚐"), R.drawable.nk_photo_roadtrip, "Road trip sur la côte", "Big Sur, Californie"),
    GlobeExample(GlobePin(6, 44.84, -0.57, "🏃"), R.drawable.nk_photo_run, "Boucle de 5 km sur les quais", "Bordeaux"),
)

/**
 * Le globe d'exemple fait seul le tour des trouvailles (il vise chaque épingle et montre sa fiche),
 * jusqu'à ce qu'on le touche : il est alors à toi, comme dans l'app.
 */
@Composable
internal fun GlobePage(active: Boolean = true, onNext: () -> Unit) {
    // le vrai globe 3D de la carte (MapLibre), avec les mêmes épingles ; repli sur le globe dessiné sans WebGL
    val pins = remember { globeExamples.map { MapPin("ex${it.pin.id}", it.pin.lat, it.pin.lon, it.pin.emoji, it.title, it.place) } }
    val controller = remember { app.nutkin.ui.map.MapController() }
    var selected by remember { mutableStateOf<Long?>(null) }
    var touched by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    // le globe 3D est là : un petit tic, une fois
    val globeReady = controller.status == app.nutkin.ui.map.MapStatus.Ready
    LaunchedEffect(globeReady, active) { if (globeReady && active) haptics.tick() }
    // Le tour ne tourne que sur la page posée : il s'arrête dès qu'on la quitte (et pendant la transition),
    // sinon il continuait de viser des épingles et d'animer la fiche sous la page suivante.
    LaunchedEffect(touched, active) {
        if (touched || !active) return@LaunchedEffect
        delay(1_600)
        var i = 0
        while (true) {
            val e = globeExamples[i % globeExamples.size]
            selected = e.pin.id; controller.flyTo(e.pin.lat, e.pin.lon, 4.2)
            delay(3_600); i++
        }
    }
    Page("Continuer", onNext) {
        Heading("Tes lieux, sur un globe", "Chaque vidéo avec un lieu devient une épingle. Touche-la pour retrouver la vidéo, ouvrir Google Maps, y aller.")
        // un doigt posé sur le globe arrête la visite guidée : il est à toi (vu avant la WebView, sans rien lui prendre)
        Box(
            Modifier.fillMaxWidth().height(330.dp).enter(350, 20.dp).clip(NkShapes.sheet).pointerInput(Unit) {
                awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial); touched = true }
            },
        ) {
            app.nutkin.ui.map.MapSurface(
                pins = pins, selectedKey = selected?.let { "ex$it" }, controller = controller, dark = !NK.light, modifier = Modifier.fillMaxSize(), dottedPlaceholder = false,
                onSelect = { key ->
                    touched = true; haptics.tick()
                    selected = key?.removePrefix("ex")?.toLongOrNull()
                    globeExamples.firstOrNull { it.pin.id == selected }?.let { controller.flyTo(it.pin.lat, it.pin.lon, 4.2) }
                },
            )

        }
        val ex = globeExamples.firstOrNull { it.pin.id == selected }
        AnimatedContent(
            ex, Modifier.fillMaxWidth().heightIn(min = 92.dp),
            transitionSpec = {
                (fadeIn(tween(220)) + androidx.compose.animation.slideInVertically(spring(0.75f, Spring.StiffnessLow)) { it / 3 } + scaleIn(spring(0.7f, Spring.StiffnessLow), initialScale = 0.96f)) togetherWith
                    (fadeOut(tween(140)) + scaleOut(tween(160), targetScale = 0.98f))
            },
            label = "globe-card",
        ) { e ->
            if (e == null) Text("Glisse pour tourner, pince pour zoomer.", Modifier.fillMaxWidth().padding(top = 12.dp), style = NkText.small, color = NK.muted, textAlign = TextAlign.Center)
            else Row(
                Modifier.fillMaxWidth().softShadow(NkShapes.card, 10.dp).clip(NkShapes.card).background(NK.paper).padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                DemoPhoto(e.photo, Modifier.size(width = 54.dp, height = 70.dp).clip(NkShapes.tile), alive = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(e.title, style = NkText.bodyStrong, color = NK.ink, maxLines = 2)
                    Text("📍 ${e.place}", style = NkText.small, color = NK.accent, maxLines = 1)
                }
                Box(Modifier.size(40.dp).clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) {
                    NkIcon("near_me", size = 20.dp, tint = NK.onInk)
                }
            }
        }
    }
}

@Composable
private fun FirstSave(vm: OnboardingViewModel, active: Boolean = true, onNext: () -> Unit) {
    val latest by vm.latest.collectAsStateWithLifecycle()
    val collections by vm.collections.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val haptics = rememberHaptics()
    var link by remember { mutableStateOf("") }
    val done = latest != null
    LaunchedEffect(done) { if (done) haptics.success() }

    Box(Modifier.fillMaxSize()) {
        Page(if (done) "Continuer" else "Passer cette étape", onNext) {
            if (done) {
                val pop = remember { Animatable(0f) }
                LaunchedEffect(Unit) { pop.animateTo(1f, spring(0.42f, Spring.StiffnessLow)) }
                Box(Modifier.size(64.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) { DrawCheck(size = 32.dp, delayMs = 220) }
                Heading(vm.name.ifBlank { null }?.let { "$it, ta première trouvaille est rangée." } ?: "Ta première trouvaille est rangée.", "Toutes les autres suivront le même chemin.")
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    SaveCard(latest!!, collections.index(), {}, Modifier.width(210.dp).bob(4.dp, 4_200), delayMs = 300)
                }
            } else {
                Heading("Essaie avec un lien", "Facultatif. Colle une adresse, avec ou sans https : nike.com marche aussi. Ou partage une vidéo depuis TikTok, puis reviens.")
                Spacer(Modifier.height(8.dp))
                NkField(
                    link, { link = it }, "nike.com ou https://…", icon = "link", label = "Lien à ranger", modifier = Modifier.enter(350, 14.dp),
                    trailing = { NkIconButton("content_paste", "Coller", { clipboardText(context)?.let { link = it } }, style = IconButtonStyle.White) },
                )
                if (error != null) Text(error!!, Modifier.enter(0, 6.dp), style = NkText.small, color = NK.red)
                NkButton(if (busy) "Je range…" else "Ranger ce lien", { vm.save(link) }, variant = ButtonVariant.Accent, full = true, enabled = link.isNotBlank() && !busy, modifier = Modifier.enter(420, 12.dp))
                ShareDemo(Modifier.fillMaxWidth().padding(top = 12.dp).enter(560, 20.dp), height = 300.dp, emoji = vm.goalDefs.first().emoji, collection = vm.goalDefs.first().name, goalKey = vm.goalDefs.first().key, controls = false, paused = !active)
            }
        }
        ConfettiBurst(latest?.id, Modifier.fillMaxSize(), origin = Offset(0.5f, 0.16f), count = 46)
    }
}

/** « Je prépare ta bibliothèque » : les vraies collections apparaissent et se cochent une à une, l'anneau se remplit. */
@Composable
private fun Setup(vm: OnboardingViewModel, onNext: () -> Unit) {
    LaunchedEffect(Unit) { vm.seed() }
    val rows = vm.goalDefs.map { Triple<String?, String, String>(it.key, it.emoji, it.name) } + Triple(null, DefaultCollections.inbox.emoji, DefaultCollections.inbox.name)
    var step by remember { mutableIntStateOf(0) }
    val haptics = rememberHaptics()
    LaunchedEffect(Unit) { while (step <= rows.size) { delay(650); step++; if (step <= rows.size) haptics.tick() } }
    val finished = step > rows.size
    LaunchedEffect(finished) { if (finished) haptics.success() }
    val pct = ((step.coerceAtMost(rows.size + 1)) * 100 / (rows.size + 1)).coerceAtMost(100)
    Box(Modifier.fillMaxSize()) {
        Page("Voir ma bibliothèque", onNext, enabled = finished) {
            RevealText(if (finished) "C'est prêt" else "Je prépare ta bibliothèque", NkText.title1, NK.ink)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                ProgressRing(pct / 100f, finished, Modifier.size(72.dp))
                CountUp(pct, NkText.stat, NK.ink, suffix = " %", durationMs = 500)
            }
            Spacer(Modifier.height(4.dp))
            rows.forEachIndexed { i, (key, e, n) ->
                val ok = i < step
                androidx.compose.animation.AnimatedVisibility(
                    ok || i == step,
                    enter = fadeIn(tween(250)) + androidx.compose.animation.slideInVertically(spring(0.7f, Spring.StiffnessLow)) { it / 2 } + scaleIn(spring(0.7f, Spring.StiffnessLow), initialScale = 0.95f),
                ) {
                    NkCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (key != null) Box(Modifier.size(44.dp).clip(NkShapes.tile)) {
                                DemoPhoto(Demo.photoFor(key), Modifier.fillMaxSize())
                                Text(e, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomEnd).padding(2.dp).clip(NkShapes.pill).background(NK.white).padding(horizontal = 2.dp))
                            } else EmojiTile(e)
                            Text(n, Modifier.weight(1f), style = NkText.bodyStrong, color = if (ok) NK.ink else NK.faint)
                            val c by androidx.compose.animation.core.animateFloatAsState(if (ok) 1f else 0f, spring(0.45f, Spring.StiffnessMedium), label = "setup-check")
                            Box(Modifier.size(26.dp).clip(NkShapes.pill).background(NK.surfaceDeep), contentAlignment = Alignment.Center) {
                                Box(Modifier.fillMaxSize().graphicsLayer { scaleX = c; scaleY = c }.clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) {
                                    if (ok) DrawCheck(size = 16.dp, stroke = 2.5.dp, delayMs = 60)
                                }
                            }
                        }
                    }
                }
            }
        }
        ConfettiBurst(finished, Modifier.fillMaxSize(), origin = Offset(0.25f, 0.2f), count = 40)
    }
}

/** Anneau qui se remplit sur un ressort ; plein, il se change en coche. */
@Composable
private fun ProgressRing(progress: Float, complete: Boolean, modifier: Modifier = Modifier) {
    val p by androidx.compose.animation.core.animateFloatAsState(progress, spring(0.8f, Spring.StiffnessLow), label = "ring")
    val done by androidx.compose.animation.core.animateFloatAsState(if (complete) 1f else 0f, spring(0.45f, Spring.StiffnessLow), label = "ring-done")
    val track = NK.surfaceDeep; val ink = NK.ink
    Box(modifier, contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val sw = 7.dp.toPx()
            val inset = sw / 2
            val arcSize = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
            drawArc(ink, -90f, 360f * p, false, Offset(inset, inset), arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round))
            if (done > 0f) drawCircle(ink, (size.minDimension / 2 - sw * 1.6f) * done)
        }
        if (complete) DrawCheck(size = 30.dp, delayMs = 200)
    }
}

@Composable
private fun TrialNotice(name: String, onNext: () -> Unit) {
    Page("Voir l'offre", onNext) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
            PulseRing(color = NK.ink.copy(alpha = 0.35f), size = 110.dp)
            LogoMark(72.dp, Modifier.enter(0).bob(4.dp, 4_000))
        }
        Spacer(Modifier.height(8.dp))
        RevealText(if (name.isBlank()) "Essaie tout, gratuitement" else "$name, essaie tout, gratuitement", NkText.title1, NK.ink, center = true, modifier = Modifier.fillMaxWidth(), delayMs = 200)
        Text("Trois jours pour tout ranger sans limite. Tu peux annuler à tout moment dans Google Play.", style = NkText.bodyLg, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().enter(700, 10.dp))
        Spacer(Modifier.height(8.dp))
        listOf("Rien à payer aujourd'hui", "Toutes les fonctions débloquées", "Annulable en deux taps").forEachIndexed { i, t ->
            Row(
                Modifier.fillMaxWidth().enter(900 + i * 120, 14.dp).clip(NkShapes.card).background(NK.surface).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp).clip(NkShapes.pill).background(NK.green), contentAlignment = Alignment.Center) { DrawCheck(size = 14.dp, stroke = 2.5.dp, delayMs = 1_000 + i * 120) }
                Text(t, style = NkText.bodyStrong, color = NK.ink)
            }
        }
    }
}
