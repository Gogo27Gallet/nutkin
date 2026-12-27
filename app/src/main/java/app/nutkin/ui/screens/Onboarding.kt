package app.nutkin.ui.screens

import app.nutkin.ui.theme.ThemeMode
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.height
import app.nutkin.ui.components.rememberHaptics
import app.nutkin.ui.components.softShadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.ui.graphics.Brush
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

    /** Première victoire : la vraie vidéo collée, telle que Nutkin l'a rangée. */
    data class Win(val save: SaveEntity, val playlist: String, val emoji: String, val places: List<String>)
    var win by mutableStateOf<Win?>(null); private set

    fun tryLink(text: String) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true; error.value = null
            repo.seedCollections(goals)
            val r = runCatching { saver.save(text) }.getOrNull()
            val id = ((r as? LinkSaver.Result.Done)?.outcome as? SaveOutcome.Saved)?.id ?: ((r as? LinkSaver.Result.Done)?.outcome as? SaveOutcome.Duplicate)?.id
            val saved = id?.let { repo.get(it) }
            if (saved == null) error.value = tr("Je ne trouve pas de lien. Copie celui d'une vidéo TikTok, Insta ou YouTube.", "I can't find a link. Copy one from a TikTok, Insta or YouTube video.")
            else {
                val col = repo.collectionList().firstOrNull { it.id == saved.collectionId }
                val places = repo.observePlacesOf(saved.id).first().map { it.name }
                win = Win(saved, col?.name.orEmpty(), col?.emoji ?: "🎬", places.ifEmpty { listOfNotNull(saved.placeName.ifBlank { null }) })
                app.nutkin.data.Analytics.feature("first_win")
            }
            busy.value = false
        }
    }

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

/**
 * 9 pages, chacune apporte quelque chose de neuf (plus de « Génial ! », de questions sans effet, de démo répétée ni
 * d'annonce de l'essai avant l'offre qui le redit) : qui tu es, ce que tu gardes, le geste, le tri auto, la carte,
 * ta bibliothèque se prépare, l'offre. Juste après : l'import de tous tes enregistrés.
 */
private object P {
    const val WELCOME = 0; const val NAME = 1; const val ABOUT = 2; const val SYNC = 3; const val GOALS = 4; const val GESTURE = 5
    const val GLOBE = 6; const val ALLOW = 7; const val SETUP = 8; const val PAYWALL = 9
    /** Dernière page avant l'offre (barre de progression). */
    const val LAST = SETUP
}

@Composable
fun OnboardingScreen(onDone: () -> Unit, startPage: Int = 0) {
    val vm = appViewModel { OnboardingViewModel(it.repository, it.linkSaver, it.prefs) }
    val paywallVm = appViewModel { PaywallViewModel(it.billing) }
    var page by rememberSaveable { mutableIntStateOf(startPage) }
    var forward by remember { mutableStateOf(true) }
    fun go(to: Int) { if (to == page) return; forward = to > page; page = to; EnterGate.screenOpened() }
    // Google connecté dès le premier écran : la page sauvegarde n'a plus rien à demander
    var connectedAtStart by rememberSaveable { mutableStateOf(false) }
    fun back() { go(if (page == P.GOALS && connectedAtStart) P.ABOUT else page - 1) }
    // le globe 3D du passage « Tes lieux » se prépare hors écran quelques pages avant : il s'affiche d'emblée, net
    val warmContext = LocalContext.current
    val warmDark = !NK.light
    val nativeMap = app.nutkin.ui.map.LocalMapMode.current == app.nutkin.ui.map.MapMode.Native
    LaunchedEffect(page >= P.GOALS) {
        if (page >= P.GOALS && nativeMap) {
            delay(700)
            val ui = app.nutkin.ui.UiPrefs.get(warmContext)
            app.nutkin.ui.map.MapWebHost.warmUp(warmContext, warmDark)
        }
    }
    // Retour système : page précédente, y compris depuis l'offre (sinon on quittait l'app au milieu de l'accueil).
    BackHandler(enabled = page in 1..P.PAYWALL) { back() }
    var finished by remember { mutableStateOf(false) }
    // « Fermer » et « achat réussi » peuvent arriver coup sur coup : on ne sort qu'une fois.
    fun finish() {
        if (finished) return
        finished = true
        app.nutkin.data.Analytics.log("onboarding_done", "goals" to vm.goals.toList().sorted(), "custom_goals" to vm.customGoals.size)
        vm.finish(); onDone()
    }
    // où l'on s'arrête, et le temps passé sur chaque étape
    LaunchedEffect(page) {
        val step = listOf("welcome", "name", "about", "backup", "goals", "gesture", "globe", "allow", "setup", "paywall").getOrElse(page) { "$page" }
        app.nutkin.data.Analytics.log("onboarding_step", "step" to step)
        app.nutkin.data.Analytics.screen("onboarding_$step")
    }

    // L'offre glisse comme une page (fondu), au lieu de remplacer l'écran d'un coup.
    AnimatedContent(page == P.PAYWALL, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(180)) }, label = "onboarding-paywall") { paywall ->
        if (paywall) PaywallScreen(paywallVm, onClose = ::finish, onUnlocked = ::finish, from = "onboarding")
        else OnboardingPages(vm, page, forward, ::go, ::back, connectedAtStart, { connectedAtStart = true }, ::finish)
    }
}

@Composable
private fun OnboardingPages(
    vm: OnboardingViewModel, page: Int, forward: Boolean, go: (Int) -> Unit, back: () -> Unit,
    connectedAtStart: Boolean, onConnected: () -> Unit, onRestored: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(NK.canvas)) {
        if (page != P.WELCOME) ProgressTop(page / P.LAST.toFloat(), back, Modifier.padding(top = topBarInset() - 8.dp).padding(horizontal = 8.dp))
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
                P.WELCOME -> Welcome(vm, { go(P.NAME) }, { onConnected(); go(P.NAME) }, onRestored)
                P.NAME -> NamePage(vm) { go(P.ABOUT) }
                P.ABOUT -> AboutPage { go(if (connectedAtStart) P.GOALS else P.SYNC) }
                P.SYNC -> SyncPage { go(P.GOALS) }
                P.GOALS -> Question(
                    vm.name.ifBlank { null }?.let { tr("Qu'est-ce que tu aimes garder, $it ?", "What do you like to save, $it?") } ?: tr("Qu'est-ce que tu aimes garder ?", "What do you like to save?"),
                    tr("Choisis tout ce qui te parle. Je crée tes playlists avec ça.", "Pick everything that speaks to you. I'll build your playlists from it."),
                    canContinue = vm.goals.isNotEmpty() || vm.customGoals.isNotEmpty(), onNext = { go(P.GESTURE) },
                ) {
                    DefaultCollections.goals.forEachIndexed { i, d ->
                        OptionCard(d.goal, d.key in vm.goals, { vm.toggleGoal(d.key) }, Modifier.enter(250 + i * 70, 18.dp), emoji = d.emoji, subtitle = d.hint)
                    }
                    vm.customGoals.forEach { (e, n) ->
                        OptionCard(n, true, { vm.removeCustomGoal(n) }, Modifier.enter(0, 12.dp), emoji = e, subtitle = tr("Ta playlist à toi", "Your own playlist"))
                    }
                    AddOwn(
                        tr("Ajouter le tien", "Add your own"), tr("Ex. : Mangas, Déco, Vins nature", "E.g. Manga, Decor, Natural wines"), Modifier.enter(250 + DefaultCollections.goals.size * 70, 18.dp),
                        withEmoji = true,
                    ) { text, emoji -> vm.addCustomGoal(text, emoji) }
                }
                P.GESTURE -> Gesture(vm) { go(P.GLOBE) }
                P.GLOBE -> GlobePage(active = settled) { go(P.ALLOW) }
                P.ALLOW -> AllowPage { go(P.SETUP) }
                else -> Setup(vm) { go(P.PAYWALL) }
            }
        }
    }
}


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

/** Le premier écran, le même que sur iPhone : le logo, les playlists qui se rangent autour, et Google dès maintenant. */
@Composable
private fun Welcome(vm: OnboardingViewModel, onNext: () -> Unit, onConnected: () -> Unit, onRestored: () -> Unit) {
    val container = LocalContext.current.container
    val backup = container.backup
    val state by backup.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val withToken = rememberDriveToken()
    val haptics = rememberHaptics()
    // des trouvailles sont revenues : rien à refaire. Sinon on continue, connecté.
    suspend fun after(ok: Boolean) {
        if (!ok) return
        if (container.repository.count() == 0) return onConnected()
        container.repository.ensureCollections() // une copie venue de l'ordinateur n'a pas forcément de playlists
        onRestored()
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) scope.launch { after(backup.restoreFile(uri)) } }
    Column(Modifier.fillMaxSize().padding(top = topInset())) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            EmojiHero(minOf(maxWidth, maxHeight, 300.dp))
        }
        Column(Modifier.padding(horizontal = 24.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            RevealText(tr("Partage. Nutkin range.", "Share it. Nutkin sorts it."), NkText.hero, NK.ink, center = true, delayMs = 250, stepMs = 120)
            Text(
                tr("Garde ce que tu vois sur TikTok, Instagram et YouTube. Retrouve-le en un instant, et même sur une carte.", "Keep what you find on TikTok, Instagram and YouTube. Find it again in a second, even on a map."),
                style = NkText.bodyLg, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(900, 12.dp),
            )
        }
        Column(
            Modifier.padding(horizontal = 20.dp).padding(top = 20.dp, bottom = bottomInset()).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NkButton(tr("Commencer", "Get started"), { acceptTerms(); onNext() }, full = true, modifier = Modifier.enter(1_100, 16.dp))
            var explain by remember { mutableStateOf(false) }
            GoogleWhiteButton(tr("Sauvegarder avec Google Drive", "Back up with Google Drive"), Modifier.enter(1_180, 14.dp)) { explain = true }
            Text(tr("Facultatif, sans créer de compte", "Optional, no account to create"), style = NkText.caption, color = NK.muted)
            if (explain) DriveExplainer({ explain = false }) {
                explain = false
                acceptTerms()
                withToken { token ->
                    scope.launch {
                        val name = backup.accountFirstName(token)
                        if (vm.name.isBlank() && name.isNotEmpty()) vm.updateName(name)
                        after(backup.restoreDrive(token))
                    }
                }
            }
            if (state.working) Text(tr("Je retrouve tes trouvailles…", "Getting your finds back…"), style = NkText.small, color = NK.accent)
            state.problem?.let { Text(it, style = NkText.small, color = NK.red, textAlign = TextAlign.Center) }
            Text(
                tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file"), style = NkText.small, color = NK.muted,
                modifier = Modifier.clip(NkShapes.pill).clickable(role = Role.Button) { haptics.tick(); acceptTerms(); open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }.padding(horizontal = 14.dp, vertical = 6.dp),
            )
            AcceptLine(Modifier.enter(1_300, 0.dp))
        }
    }
}

private class HeroTile(val emoji: String, val x: Float, val y: Float, val angle: Float)

private val heroTiles = listOf(
    HeroTile("🍝", -0.36f, -0.28f, -10f), HeroTile("🧳", 0.34f, -0.32f, 9f), HeroTile("🍷", -0.39f, 0.12f, 7f),
    HeroTile("🏃", 0.38f, 0.08f, -8f), HeroTile("🎵", -0.17f, 0.38f, -5f), HeroTile("💡", 0.22f, 0.36f, 11f),
)

/** La pile au centre, les playlists qui viennent se ranger autour (le même dessin que sur iPhone). */
@Composable
internal fun EmojiHero(size: Dp) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val calm = app.nutkin.ui.components.LocalReducedMotion.current
    val wave = if (calm) 0f else rememberInfiniteTransition(label = "hero")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(3_600, easing = LinearEasing)), label = "wave").value
    Box(Modifier.size(size).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 0.74f).clip(NkShapes.pill).background(NK.accent.copy(alpha = 0.10f)))
        val pop by animateFloatAsState(if (shown) 1f else 0.6f, spring(0.55f, Spring.StiffnessLow), label = "logo")
        val corner = RoundedCornerShape(size * 0.09f)
        Image(
            painterResource(app.nutkin.R.drawable.nk_logo), null,
            Modifier.size(size * 0.4f).graphicsLayer { scaleX = pop; scaleY = pop }.softShadow(corner, 18.dp).clip(corner),
        )
        heroTiles.forEachIndexed { i, t ->
            val p by animateFloatAsState(if (shown) 1f else 0f, tween(560, delayMillis = 150 + i * 70), label = "tile")
            val tile = RoundedCornerShape(size * 0.06f)
            Box(
                Modifier.offset(x = size * t.x * p, y = size * t.y * p + (kotlin.math.sin(wave * 6.2832f + i * 1.7f) * 4f).dp)
                    .graphicsLayer { rotationZ = t.angle * p; alpha = p }
                    .size(size * 0.2f).softShadow(tile, 8.dp).clip(tile).background(if (NK.light) NK.white else NK.surface),
                contentAlignment = Alignment.Center,
            ) { Text(t.emoji, fontSize = (size.value * 0.1f).sp) }
        }
    }
}

@Composable
private fun NamePage(vm: OnboardingViewModel, onNext: () -> Unit) {
    val focus = LocalFocusManager.current
    Page(if (vm.name.isBlank()) tr("Passer", "Skip") else tr("Continuer", "Continue"), { focus.clearFocus(); onNext() }) {
        Heading(tr("Comment je t'appelle ?", "What should I call you?"), tr("Juste pour te parler comme il faut.", "Just so I can talk to you properly."))
        Spacer(Modifier.height(8.dp))
        NkField(
            vm.name, vm::updateName, tr("Ton prénom", "Your first name"), label = tr("Prénom", "First name"), modifier = Modifier.enter(350, 14.dp),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Next),
            keyboardActions = KeyboardActions(onNext = { focus.clearFocus(); onNext() }), tone = NK.surface,
        )
        if (vm.name.isNotBlank()) Text(tr("Enchanté, ${vm.name.trim()}.", "Nice to meet you, ${vm.name.trim()}."), Modifier.enter(0, 8.dp), style = NkText.bodyStrong, color = NK.ink)
        ThemeChoice(Modifier.enter(420, 14.dp))
    }
}

/** Blanc ou noir, choisi dès le départ ; modifiable ensuite dans Profil. */
@Composable
private fun ThemeChoice(modifier: Modifier = Modifier) {
    val ui = LocalContext.current.uiPrefs
    val haptics = rememberHaptics()
    Column(modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Ton appli en clair ou en sombre ?", "Light or dark?"), style = NkText.bodyStrong, color = NK.ink)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(false, true).forEach { dark ->
                val on = if (dark) ui.themeMode == ThemeMode.Dark else ui.themeMode == ThemeMode.Light
                val label = if (dark) tr("Sombre", "Dark") else tr("Clair", "Light")
                Column(
                    Modifier.weight(1f).clip(NkShapes.card).border(2.dp, if (on) NK.accent else NK.line, NkShapes.card)
                        .selectable(selected = on, role = Role.RadioButton) { haptics.tick(); ui.themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light }
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemePreview(dark)
                    Text(label, style = NkText.label, color = if (on) NK.accent else NK.ink)
                }
            }
        }
    }
}

/** Une petite maquette de l'app dans ce thème. */
@Composable
private fun ThemePreview(dark: Boolean) {
    val back = if (dark) Color(0xFF000000) else Color(0xFFFFFFFF)
    val card = if (dark) Color(0xFF1C1C1E) else Color(0xFFF1F1F3)
    val ink = if (dark) Color(0xFFF5F5F7) else Color(0xFF111111)
    Column(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(12.dp)).background(back).border(1.dp, NK.line, RoundedCornerShape(12.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth(0.55f).height(8.dp).clip(NkShapes.pill).background(ink))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(2) { Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(8.dp)).background(card)) }
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(NK.accent))
    }
}


/** Dès le début, et facultatif : où garder une copie, ou retrouver celle d'un autre appareil. « Continuer » passe. */
@Composable
private fun SyncPage(onNext: () -> Unit) {
    val backup = LocalContext.current.container.backup
    val state by backup.state.collectAsStateWithLifecycle()
    val withToken = rememberDriveToken()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) backup.useFile(uri) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) backup.useFile(uri) }
    Page(tr("Continuer", "Continue"), onNext) {
        CloudHero(Modifier.enter(150, 14.dp))
        Heading(tr("Retrouve tout, partout", "Find everything, everywhere"), tr("Facultatif : garde une copie dans ton Drive et retrouve tout sur un autre appareil.", "Optional: keep a copy in your Drive and get everything back on another device."))
        Spacer(Modifier.height(2.dp))
        var explain by remember { mutableStateOf(false) }
        if (explain) DriveExplainer({ explain = false }) { explain = false; withToken { token -> backup.connectDrive(token) } }
        if (state.mode == app.nutkin.data.Backup.Mode.OFF) {
            ChoiceRow("", "Google Drive", tr("Automatique, dans un dossier caché de ton Drive", "Automatic, in a hidden folder of your Drive"), Modifier.enter(300, 14.dp), leading = { GoogleG(24.dp) }) { explain = true }
            ChoiceRow("📁", tr("Dans un fichier", "In a file"), tr("Sur un autre Drive, s'il apparaît dans le choix", "On another Drive, if it shows up in the picker"), Modifier.enter(370, 14.dp)) {
                create.launch("Nutkin.json")
            }
            ChoiceRow("🔄", tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file"), tr("Tout revient sur ce téléphone", "Everything comes back to this phone"), Modifier.enter(440, 14.dp)) {
                open.launch(arrayOf("application/json", "application/octet-stream", "text/plain"))
            }
        } else {
            val place = if (state.mode == app.nutkin.data.Backup.Mode.DRIVE) "Google Drive" else state.fileName
            Text(tr("✓ Sauvegarde activée : $place", "✓ Backup on: $place"), style = NkText.bodyStrong, color = NK.green)
        }
        if (state.working) Text(tr("Synchronisation…", "Syncing…"), style = NkText.small, color = NK.accent)
        state.problem?.let { Text(it, style = NkText.small, color = NK.red) }
    }
}

/** 📱 ↔ ☁️ ↔ 💻 : ce que la sauvegarde relie. */
@Composable
private fun CloudHero(modifier: Modifier) {
    val card = NK.surface
    Row(
        modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        HeroSquare("📱", 62.dp, card)
        Text("⇄", style = NkText.bodyStrong, color = NK.accent)
        HeroSquare("☁️", 84.dp, NK.accent)
        Text("⇄", style = NkText.bodyStrong, color = NK.accent)
        HeroSquare("💻", 62.dp, card)
    }
}

@Composable
private fun HeroSquare(emoji: String, size: Dp, color: Color) {
    val shape = RoundedCornerShape(size * 0.3f)
    Box(Modifier.size(size).softShadow(shape, 8.dp).clip(shape).background(color), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = (size.value * 0.45f).sp)
    }
}

@Composable
private fun ChoiceRow(emoji: String, title: String, subtitle: String, modifier: Modifier, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        modifier.fillMaxWidth().then(if (NK.light) Modifier.softShadow(NkShapes.card, 6.dp) else Modifier).clip(NkShapes.card)
            .background(NK.surface).clickable(role = Role.Button) { haptics.tick(); onClick() }.padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) leading() else Text(emoji, fontSize = 22.sp)
        Column(Modifier.weight(1f)) {
            Text(title, style = NkText.bodyStrong, color = NK.ink)
            Text(subtitle, style = NkText.small, color = NK.muted)
        }
    }
}

/** Comme sur iPhone : les notifications, demandées maintenant plutôt que plus tard. */
@Composable
private fun AllowPage(onNext: () -> Unit) {
    val context = LocalContext.current
    var nudges by remember { mutableStateOf(app.nutkin.data.WeekendIdeas.enabled(context)) }
    fun turnOnNudges() { app.nutkin.data.WeekendIdeas.set(context, true); nudges = true }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) turnOnNudges() }
    Page(tr("Continuer", "Continue"), onNext) {
        Heading(tr("Une dernière chose", "One last thing"), tr("Facultatif. Tu peux changer d'avis à tout moment dans Moi.", "Optional. You can change your mind any time in Me."))
        Column(
            Modifier.enter(300, 14.dp).fillMaxWidth().then(if (NK.light) Modifier.softShadow(NkShapes.card, 6.dp) else Modifier)
                .clip(NkShapes.card).background(NK.surface).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("🔔 " + tr("Notifications", "Notifications"), style = NkText.bodyStrong, color = NK.ink)
            Text(tr("Vendredi des adresses à tester, samedi de quoi regarder.", "Places to try on Friday, something to watch on Saturday."), style = NkText.small, color = NK.muted)
            if (nudges) Text(tr("✓ Activées", "✓ On"), style = NkText.bodyStrong, color = NK.green)
            else {
                val haptics = rememberHaptics()
                Text(
                    tr("Autoriser", "Allow"),
                    Modifier.softShadow(NkShapes.pill, 6.dp).clip(NkShapes.pill).background(if (NK.light) NK.white else NK.paper)
                        .clickable(role = Role.Button) {
                            haptics.tick()
                            val missing = android.os.Build.VERSION.SDK_INT >= 33 &&
                                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
                            if (missing) askNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) else turnOnNudges()
                        }.padding(horizontal = 18.dp, vertical = 11.dp),
                    style = NkText.button, color = NK.accent,
                )
            }
        }
    }
}

@Composable
private fun Gesture(vm: OnboardingViewModel, onNext: () -> Unit) {
    var trying by rememberSaveable { mutableStateOf(false) }
    if (trying || vm.win != null) { TryVideo(vm, onNext); return }
    val first = vm.goalDefs.first()
    Page(
        tr("Essayer avec une vraie vidéo", "Try it with a real video"), { trying = true },
        secondary = { NkButton(tr("Plus tard", "Later"), onNext, full = true, variant = ButtonVariant.Ghost, size = ButtonSize.Md) },
    ) {
        Heading(tr("Partage, c'est rangé", "Share, and it's sorted"), tr("Dans n'importe quelle app : Partager, Nutkin. La playlist est proposée toute seule, tu la touches et c'est rangé.", "In any app: Share, Nutkin. The playlist is suggested for you, tap it and it's saved."))
        Box(Modifier.fillMaxWidth().padding(top = 4.dp).enter(380, 28.dp), contentAlignment = Alignment.Center) {
            ShareDemo(height = 360.dp, emoji = first.emoji, collection = first.name, goalKey = first.key)
        }
    }
}

/** La première victoire en moins d'une minute : coller un lien et voir ce que Nutkin en tire. */
@Composable
private fun TryVideo(vm: OnboardingViewModel, onNext: () -> Unit) {
    val busy by vm.busy.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    var link by rememberSaveable { mutableStateOf("") }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptics = rememberHaptics()
    val win = vm.win
    LaunchedEffect(win != null) { if (win != null) haptics.success() }
    Box {
        Page(
            when {
                win != null -> tr("Continuer", "Continue")
                busy -> tr("Je regarde ta vidéo…", "Looking at your video…")
                link.isBlank() -> tr("Coller le lien", "Paste the link")
                else -> tr("Ranger", "Save it")
            },
            {
                if (win != null) onNext()
                else if (link.isBlank()) { link = clipboard.getText()?.text.orEmpty().trim(); if (link.isNotEmpty()) vm.tryLink(link) }
                else vm.tryLink(link)
            },
            enabled = !busy,
            secondary = if (win != null) null else { { NkButton(tr("Passer", "Skip"), onNext, full = true, variant = ButtonVariant.Ghost, size = ButtonSize.Md) } },
        ) {
            if (win == null) {
                Heading(tr("Colle une vidéo", "Paste a video"), tr("Dans TikTok, Insta ou YouTube : Partager, puis Copier le lien. Reviens et colle-le ici.", "In TikTok, Insta or YouTube: Share, then Copy link. Come back and paste it here."))
                NkField(link, { link = it }, "https://…", label = tr("Lien de la vidéo", "Video link"), icon = "link", tone = NK.surface, modifier = Modifier.enter(300, 14.dp))
                if (busy) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { SkeletonRow(); SkeletonRow() }
                if (error != null) Text(error!!, style = NkText.small, color = NK.red)
            } else {
                Heading(tr("C'est rangé !", "Saved!"), tr("Voilà ce que ça donne, et ça prend deux secondes depuis n'importe quelle app.", "That's how it looks, and it takes two seconds from any app."))
                Column(Modifier.fillMaxWidth().enter(150, 24.dp).clip(NkShapes.card).background(NK.surface).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Thumbnail(win.save, Modifier.fillMaxWidth().height(190.dp).clip(NkShapes.thumb), win.emoji, 48.dp)
                    Text(win.save.title.ifBlank { win.save.url }, style = NkText.bodyStrong, color = NK.ink, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(tr("Dans ${win.emoji} ${win.playlist}", "In ${win.emoji} ${win.playlist}"), Modifier.enter(400, 10.dp), style = NkText.label, color = NK.accent)
                    win.places.take(5).forEachIndexed { i, name -> Text("📍 $name", Modifier.enter(550 + i * 180, 12.dp), style = NkText.body, color = NK.ink) }
                    Text("+1 🌰", Modifier.enter(800, 12.dp), style = NkText.title3, color = NK.accent)
                }
            }
        }
        if (win != null) ConfettiBurst(win.save.id, Modifier.matchParentSize(), count = 60)
    }
}


private class GlobeExample(val pin: GlobePin, val title: String, val place: String)

private val globeExamples get() = listOf(
    GlobeExample(GlobePin(1, 38.71, -9.14, "🧳"), tr("Lisbonne en 3 jours", "Lisbon in 3 days"), tr("Lisbonne, Portugal", "Lisbon, Portugal")),
    GlobeExample(GlobePin(2, 48.86, 2.38, "🍷"), tr("Le bistrot qu'on garde pour nous", "The bistro we keep to ourselves"), tr("Paris 11e", "Paris 11th")),
    GlobeExample(GlobePin(3, 41.9, 12.5, "🍝"), tr("Les vraies pâtes au citron", "Real lemon pasta"), tr("Rome, Italie", "Rome, Italy")),
    GlobeExample(GlobePin(4, 35.66, 139.7, "☕"), tr("Le café caché de Shibuya", "The hidden café in Shibuya"), tr("Tokyo, Japon", "Tokyo, Japan")),
    GlobeExample(GlobePin(5, 36.27, -121.8, "🚐"), tr("Road trip sur la côte", "Coastal road trip"), tr("Big Sur, Californie", "Big Sur, California")),
    GlobeExample(GlobePin(6, 44.84, -0.57, "🏃"), tr("Boucle de 5 km sur les quais", "5K loop along the river"), "Bordeaux"),
)

/**
 * Le globe d'exemple, en grand et plein écran, derrière le titre : il fait seul le tour des trouvailles (il vise chaque
 * épingle et montre sa fiche) jusqu'à ce qu'on le touche, puis il est à toi : tourner, incliner, zoomer, comme dans l'app.
 */
@Composable
internal fun GlobePage(active: Boolean = true, onNext: () -> Unit) {
    val pins = remember { globeExamples.map { MapPin("ex${it.pin.id}", it.pin.lat, it.pin.lon, it.pin.emoji, it.title, it.place) } }
    val controller = remember { app.nutkin.ui.map.MapController() }
    var selected by remember { mutableStateOf<Long?>(null) }
    var touched by remember { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val globeReady = controller.status == app.nutkin.ui.map.MapStatus.Ready
    LaunchedEffect(globeReady, active) { if (globeReady && active) haptics.tick() }
    // Le tour ne tourne que sur la page posée, et s'arrête dès qu'on touche le globe.
    LaunchedEffect(touched, active) {
        if (touched || !active) return@LaunchedEffect
        delay(1_000)
        var i = 0
        while (true) {
            val e = globeExamples[i % globeExamples.size]
            selected = e.pin.id; controller.flyTo(e.pin.lat, e.pin.lon, 4.2)
            delay(3_600); i++
        }
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            // un doigt posé arrête la visite guidée (vu avant la carte, sans rien lui prendre)
            awaitEachGesture { awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial); touched = true }
        },
    ) {
        app.nutkin.ui.map.MapSurface(
            pins = pins, selectedKey = selected?.let { "ex$it" }, controller = controller, dark = !NK.light, modifier = Modifier.fillMaxSize(), dottedPlaceholder = false,
            ornamentsBottomDp = 150f, ornamentsLeftDp = 8f,
            onSelect = { key ->
                touched = true; haptics.tick()
                selected = key?.removePrefix("ex")?.toLongOrNull()
                globeExamples.firstOrNull { it.pin.id == selected }?.let { controller.flyTo(it.pin.lat, it.pin.lon, 4.2) }
            },
        )
        // comme sur iPhone : une carte de titre en haut, la fiche de l'épingle puis le bouton en bas
        val glass = NK.paper.copy(alpha = 0.92f)
        val panel = RoundedCornerShape(24.dp)
        Column(
            Modifier.align(Alignment.TopStart).padding(horizontal = 12.dp).padding(top = 8.dp).fillMaxWidth()
                .clip(panel).background(glass).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(tr("Tes lieux, sur un globe", "Your places, on a globe"), style = NkText.title1, color = NK.ink)
            Text(tr("Chaque vidéo avec un lieu devient une épingle. Tourne, incline, zoome : il est à toi.", "Every video with a place becomes a pin. Spin it, tilt it, zoom: it's yours."), style = NkText.small, color = NK.muted)
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = bottomInset(), top = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val ex = globeExamples.firstOrNull { it.pin.id == selected }
            AnimatedContent(
                ex, Modifier.fillMaxWidth(),
                transitionSpec = {
                    (fadeIn(tween(220)) + androidx.compose.animation.slideInVertically(spring(0.75f, Spring.StiffnessLow)) { it / 2 }) togetherWith fadeOut(tween(140))
                },
                label = "globe-card",
            ) { e ->
                if (e == null) Spacer(Modifier.fillMaxWidth().height(74.dp)) else Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(glass).padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(54.dp).clip(NkShapes.tile).background(NK.surface), contentAlignment = Alignment.Center) { Text(e.pin.emoji, fontSize = 27.sp) }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(e.title, style = NkText.bodyStrong, color = NK.ink, maxLines = 2)
                        Text("📍 ${e.place}", style = NkText.small, color = NK.accent, maxLines = 1)
                    }
                }
            }
            NkButton(tr("Continuer", "Continue"), onNext, full = true)
        }
    }
}

/** Tes playlists se créent, puis quelques vidéos d'exemple volent s'y ranger toutes seules : c'est ce que fera l'app. */
@Composable
private fun Setup(vm: OnboardingViewModel, onNext: () -> Unit) {
    LaunchedEffect(Unit) { vm.seed() }
    val haptics = rememberHaptics()
    val defs = vm.goalDefs
    val spec = remember(defs) {
        fun photosOf(key: String) = when (key) {
            "cuisine" -> app.nutkin.ui.DemoPhotos.cuisine
            "escapades" -> app.nutkin.ui.DemoPhotos.escapades
            "tables" -> app.nutkin.ui.DemoPhotos.tables
            "mouvement" -> app.nutkin.ui.DemoPhotos.mouvement
            "inspirations" -> app.nutkin.ui.DemoPhotos.inspirations
            else -> app.nutkin.ui.DemoPhotos.style
        }
        val lists = defs.map { Pl(it.emoji, it.name, photosOf(it.key)) } + Pl(DefaultCollections.inbox.emoji, DefaultCollections.inbox.name, app.nutkin.ui.DemoPhotos.inspirations)
        SortSpec(lists, lists.indices.map { if (it == lists.lastIndex) 3 else 9 }, 4.5f)
    }
    var done by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        SortStage(
            run = 0, done = done, onDone = { done = true; haptics.success() }, spec = spec,
            title = { d -> if (d) tr("C'est prêt", "It's ready") else tr("Je range tes premières vidéos", "Sorting your first videos") },
        ) {
            NkButton(tr("Continuer", "Continue"), onNext, full = true)
        }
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

