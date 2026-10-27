package app.nutkin.ui.screens

import app.nutkin.core.tr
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
                LinkSaver.Result.NoLink -> tr("Je ne trouve pas de lien. Essaie une adresse comme nike.com.", "I can't find a link. Try an address like nike.com.")
                is LinkSaver.Result.Done -> if (r.outcome == SaveOutcome.LimitReached) tr("Limite atteinte.", "Limit reached.") else null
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
                    vm.name.ifBlank { null }?.let { tr("Qu'est-ce que tu aimes garder, $it ?", "What do you like to save, $it?") } ?: tr("Qu'est-ce que tu aimes garder ?", "What do you like to save?"),
                    tr("Choisis tout ce qui te parle. Je crée tes playlists avec ça.", "Pick everything that speaks to you. I'll build your playlists from it."),
                    canContinue = vm.goals.isNotEmpty() || vm.customGoals.isNotEmpty(), onNext = { go(P.SOURCES) },
                ) {
                    DefaultCollections.goals.forEachIndexed { i, d ->
                        OptionCard(d.goal, d.key in vm.goals, { vm.toggleGoal(d.key) }, Modifier.enter(250 + i * 70, 18.dp), emoji = d.emoji, subtitle = d.hint, image = Demo.photoFor(d.key))
                    }
                    vm.customGoals.forEach { (e, n) ->
                        OptionCard(n, true, { vm.removeCustomGoal(n) }, Modifier.enter(0, 12.dp), emoji = e, subtitle = tr("Ta playlist à toi", "Your own playlist"))
                    }
                    AddOwn(
                        tr("Ajouter le tien", "Add your own"), tr("Ex. : Mangas, Déco, Vins nature", "E.g. Manga, Decor, Natural wines"), Modifier.enter(250 + DefaultCollections.goals.size * 70, 18.dp),
                        withEmoji = true,
                    ) { text, emoji -> vm.addCustomGoal(text, emoji) }
                }
                P.SOURCES -> SourcesPage(vm) { go(P.PAIN) }
                P.PAIN -> Question(tr("Qu'est-ce qui te complique la vie ?", "What makes it hard?"), tr("Une seule réponse, la plus fréquente.", "One answer, the one that happens most."), canContinue = vm.pain != null, onNext = { go(P.GREAT) }) {
                    pains.forEachIndexed { i, (e, t) -> OptionCard(t, vm.pain == t, { vm.answerPain(t) }, Modifier.enter(250 + i * 80, 18.dp), emoji = e) }
                    val own = vm.pain?.takeIf { p -> pains.none { it.second == p } }
                    if (own != null) OptionCard(own, true, {}, Modifier.enter(0, 12.dp), emoji = "✏️")
                    AddOwn(if (own == null) tr("Autre chose", "Something else") else tr("Changer ma réponse", "Change my answer"), tr("Dis-le avec tes mots", "Say it in your own words"), Modifier.enter(250 + pains.size * 80, 18.dp)) { text, _ ->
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

private val pains get() = listOf("🔎" to tr("Retrouver une vidéo", "Finding a video again"), "📍" to tr("Me souvenir où c'était", "Remembering where it was"), "🌀" to tr("Tout est éparpillé", "Everything is scattered"), "🗑️" to tr("Je perds tout quand le post disparaît", "I lose it all when the post disappears"))
private val sourceChoices get() = listOf("TikTok", "Instagram", "YouTube", "Pinterest", tr("Captures d'écran", "Screenshots"), "Notes", "Messages", tr("Favoris du navigateur", "Browser bookmarks"))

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
    Page(tr("Continuer", "Continue"), onNext, enabled = canContinue) {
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
            RevealText(tr("Partage. Nutkin range.", "Share it. Nutkin sorts it."), NkText.hero, NK.ink, center = true, delayMs = 250, stepMs = 120)
            Text(
                tr("Garde ce que tu vois sur TikTok, Instagram et YouTube. Retrouve-le en un instant, et même sur une carte.", "Keep what you find on TikTok, Instagram and YouTube. Find it again in a second, even on a map."),
                style = NkText.bodyLg, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(900, 12.dp),
            )
        }
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 24.dp, bottom = bottomInset()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NkButton(tr("Commencer", "Get started"), onNext, full = true, modifier = Modifier.enter(1_100, 16.dp))
            Text(tr("Sans compte · 100 % sur ton téléphone · sans pub", "No account · 100% on your phone · no ads"), style = NkText.small, color = NK.muted, modifier = Modifier.enter(1_250, 8.dp))
        }
    }
}

@Composable
private fun NamePage(vm: OnboardingViewModel, onNext: () -> Unit) {
    val focus = LocalFocusManager.current
    Page(if (vm.name.isBlank()) tr("Passer", "Skip") else tr("Continuer", "Continue"), { focus.clearFocus(); onNext() }) {
        Heading(tr("Comment je t'appelle ?", "What should I call you?"), tr("Ton prénom reste sur ton téléphone. Il sert juste à te parler comme il faut.", "Your first name stays on your phone. It's just so I can talk to you properly."))
        Spacer(Modifier.height(8.dp))
        NkField(
            vm.name, vm::updateName, tr("Ton prénom", "Your first name"), label = tr("Prénom", "First name"), modifier = Modifier.enter(350, 14.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focus.clearFocus(); onNext() }),
        )
        if (vm.name.isNotBlank()) Text(tr("Enchanté, ${vm.name.trim()}.", "Nice to meet you, ${vm.name.trim()}."), Modifier.enter(0, 8.dp), style = NkText.bodyStrong, color = NK.ink)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourcesPage(vm: OnboardingViewModel, onNext: () -> Unit) {
    val haptics = rememberHaptics()
    Page(tr("Continuer", "Continue"), onNext, enabled = vm.sources.isNotEmpty()) {
        Heading(tr("Où gardes-tu tes trouvailles aujourd'hui ?", "Where do you keep your finds today?"), tr("Choisis tout ce qui correspond.", "Pick everything that applies."))
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            sourceChoices.forEachIndexed { i, s -> NkChip(s, s in vm.sources, { haptics.tick(); vm.toggleSource(s) }, Modifier.enter(300 + i * 50, 14.dp)) }
            vm.sources.filter { it !in sourceChoices }.sorted().forEach { s -> NkChip(s, true, { haptics.tick(); vm.toggleSource(s) }, Modifier.enter(0, 10.dp)) }
        }
        AddOwn(tr("Ailleurs ?", "Somewhere else?"), tr("Ex. : WhatsApp, Google Keep, carnet", "E.g. WhatsApp, Google Keep, a notebook"), Modifier.enter(300 + sourceChoices.size * 50, 14.dp), compact = true) { text, _ -> vm.addSource(text) }
        if (vm.sources.size >= 3) Text(tr("Plusieurs cachettes : Nutkin va tout rassembler.", "Lots of hiding spots: Nutkin will bring them all together."), Modifier.enter(0, 8.dp), style = NkText.bodyStrong, color = NK.ink)
    }
}

@Composable
private fun Gesture(vm: OnboardingViewModel, onNext: () -> Unit) {
    val first = vm.goalDefs.first()
    Page(tr("Continuer", "Continue"), onNext) {
        Heading(tr("Un geste, et c'est rangé", "One move, and it's sorted"), tr("Dans n'importe quelle app : Partager, Nutkin, ta playlist.", "In any app: Share, Nutkin, your playlist."))
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).enter(380, 28.dp), contentAlignment = Alignment.Center) {
            ShareDemo(height = 390.dp, emoji = first.emoji, collection = first.name, goalKey = first.key)
        }
    }
}

@Composable
private fun Great(onNext: () -> Unit) {
    Page(tr("Montre-moi comment", "Show me how"), onNext) {
        RevealText(tr("Génial !", "Awesome!"), NkText.title1, NK.ink, delayMs = 80)
        Text(tr("Nutkin range les vidéos de TikTok, Instagram et YouTube, en un geste.", "Nutkin sorts videos from TikTok, Instagram and YouTube, in one move."), Modifier.enter(300, 10.dp), style = NkText.bodyLg, color = NK.muted)
        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { PlatformPhone(Modifier.enter(400, 24.dp), height = 380.dp) }
    }
}

@Composable
private fun AutoSort(vm: OnboardingViewModel, onNext: () -> Unit) {
    val first = vm.goalDefs.first()
    Page(tr("Continuer", "Continue"), onNext) {
        Heading(tr("Il range tout seul", "It sorts by itself"), tr("Un #recette dans la légende, un lieu cité : Nutkin comprend et classe pour toi.", "A #recipe in the caption, a place mentioned: Nutkin gets it and files it for you."))
        Spacer(Modifier.height(12.dp))
        AutoSortDemo(emoji = first.emoji, playlist = first.name, modifier = Modifier.enter(380, 20.dp), goalKey = first.key)
    }
}

private class GlobeExample(val pin: GlobePin, val photo: Int, val title: String, val place: String)

private val globeExamples get() = listOf(
    GlobeExample(GlobePin(1, 38.71, -9.14, "🧳"), R.drawable.nk_photo_lisbon, tr("Lisbonne en 3 jours", "Lisbon in 3 days"), tr("Lisbonne, Portugal", "Lisbon, Portugal")),
    GlobeExample(GlobePin(2, 48.86, 2.38, "🍷"), R.drawable.nk_photo_table, tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), tr("Paris 11e", "Paris 11th")),
    GlobeExample(GlobePin(3, 41.9, 12.5, "🍝"), R.drawable.nk_photo_pasta, tr("Les vraies pâtes au citron", "Real lemon pasta"), tr("Rome, Italie", "Rome, Italy")),
    GlobeExample(GlobePin(4, 35.66, 139.7, "☕"), R.drawable.nk_photo_coffee, tr("Le café caché de Shibuya", "The hidden café in Shibuya"), tr("Tokyo, Japon", "Tokyo, Japan")),
    GlobeExample(GlobePin(5, 36.27, -121.8, "🚐"), R.drawable.nk_photo_roadtrip, tr("Road trip sur la côte", "Coastal road trip"), tr("Big Sur, Californie", "Big Sur, California")),
    GlobeExample(GlobePin(6, 44.84, -0.57, "🏃"), R.drawable.nk_photo_run, tr("Boucle de 5 km sur les quais", "5K loop along the river"), "Bordeaux"),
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
    Page(tr("Continuer", "Continue"), onNext) {
        Heading(tr("Tes lieux, sur un globe", "Your places, on a globe"), tr("Chaque vidéo avec un lieu devient une épingle. Touche-la pour retrouver la vidéo, ouvrir Google Maps, y aller.", "Every video with a place becomes a pin. Tap it to find the video, open Google Maps, get there."))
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
            if (e == null) Text(tr("Glisse pour tourner, pince pour zoomer.", "Drag to spin, pinch to zoom."), Modifier.fillMaxWidth().padding(top = 12.dp), style = NkText.small, color = NK.muted, textAlign = TextAlign.Center)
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
        Page(if (done) tr("Continuer", "Continue") else tr("Passer cette étape", "Skip this step"), onNext) {
            if (done) {
                val pop = remember { Animatable(0f) }
                LaunchedEffect(Unit) { pop.animateTo(1f, spring(0.42f, Spring.StiffnessLow)) }
                Box(Modifier.size(64.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.clip(NkShapes.pill).background(NK.ink), contentAlignment = Alignment.Center) { DrawCheck(size = 32.dp, delayMs = 220) }
                Heading(vm.name.ifBlank { null }?.let { tr("$it, ta première trouvaille est rangée.", "$it, your first find is saved.") } ?: tr("Ta première trouvaille est rangée.", "Your first find is saved."), tr("Toutes les autres suivront le même chemin.", "All the others will take the same path."))
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    SaveCard(latest!!, collections.index(), {}, Modifier.width(210.dp).bob(4.dp, 4_200), delayMs = 300)
                }
            } else {
                Heading(tr("Essaie avec un lien", "Try it with a link"), tr("Facultatif. Colle une adresse, avec ou sans https : nike.com marche aussi. Ou partage une vidéo depuis TikTok, puis reviens.", "Optional. Paste an address, with or without https: nike.com works too. Or share a video from TikTok, then come back."))
                Spacer(Modifier.height(8.dp))
                NkField(
                    link, { link = it }, tr("nike.com ou https://…", "nike.com or https://…"), icon = "link", label = tr("Lien à ranger", "Link to save"), modifier = Modifier.enter(350, 14.dp),
                    trailing = { NkIconButton("content_paste", tr("Coller", "Paste"), { clipboardText(context)?.let { link = it } }, style = IconButtonStyle.White) },
                )
                if (error != null) Text(error!!, Modifier.enter(0, 6.dp), style = NkText.small, color = NK.red)
                NkButton(if (busy) tr("Je range…", "Saving…") else tr("Ranger ce lien", "Save this link"), { vm.save(link) }, variant = ButtonVariant.Accent, full = true, enabled = link.isNotBlank() && !busy, modifier = Modifier.enter(420, 12.dp))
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
        Page(tr("Voir ma bibliothèque", "See my library"), onNext, enabled = finished) {
            RevealText(if (finished) tr("C'est prêt", "It's ready") else tr("Je prépare ta bibliothèque", "Setting up your library"), NkText.title1, NK.ink)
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
    Page(tr("Voir l'offre", "See the offer"), onNext) {
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(110.dp), contentAlignment = Alignment.Center) {
            PulseRing(color = NK.ink.copy(alpha = 0.35f), size = 110.dp)
            LogoMark(72.dp, Modifier.enter(0).bob(4.dp, 4_000))
        }
        Spacer(Modifier.height(8.dp))
        RevealText(if (name.isBlank()) tr("Essaie tout, gratuitement", "Try everything, free") else tr("$name, essaie tout, gratuitement", "$name, try everything, free"), NkText.title1, NK.ink, center = true, modifier = Modifier.fillMaxWidth(), delayMs = 200)
        Text(tr("Trois jours pour tout ranger sans limite. Tu peux annuler à tout moment dans Google Play.", "Three days to save everything with no limit. Cancel anytime in Google Play."), style = NkText.bodyLg, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().enter(700, 10.dp))
        Spacer(Modifier.height(8.dp))
        listOf(tr("Rien à payer aujourd'hui", "Nothing to pay today"), tr("Toutes les fonctions débloquées", "Every feature unlocked"), tr("Annulable en deux taps", "Cancel in two taps")).forEachIndexed { i, t ->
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
