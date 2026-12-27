package app.nutkin.ui.screens

import app.nutkin.core.tr
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.billing.BillingManager
import app.nutkin.data.FREE_LIMIT
import app.nutkin.data.SaveRepository
import app.nutkin.ui.*
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class SettingsViewModel(private val repo: SaveRepository, private val billing: BillingManager, private val prefs: app.nutkin.data.Prefs) : ViewModel() {
    var name by mutableStateOf(prefs.firstName)
        private set
    fun rename(v: String) { name = v.trim().take(24); prefs.firstName = name }
    val isPro = repo.isPro
    val count = repo.observeCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    /** Trouvailles (sans les exemples), lieux, playlists : les chiffres du profil. */
    val stats: StateFlow<Triple<Int, Int, Int>?> = combine(repo.observeAll(), repo.observeCollections()) { s, c ->
        val real = s.filterNot { it.isExample }
        Triple(real.size, real.filter { it.hasPlace }.map { it.placeName.lowercase() }.distinct().size, c.count { it.position != app.nutkin.core.DefaultCollections.INBOX_POSITION })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val saves = repo.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val collections = repo.observeCollections().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val places = repo.observePlaces().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val firstCollection = repo.observeCollections().map { it.firstOrNull() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val message = MutableStateFlow<String?>(null)

    fun restore() {
        viewModelScope.launch {
            message.value = when {
                billing.restore() -> tr("Achats restaurés. Nutkin Pro est actif.", "Purchases restored. Nutkin Pro is active.")
                !billing.isConfigured -> tr("Les achats ne sont pas encore branchés dans cette version.", "Purchases aren't connected in this version yet.")
                else -> tr("Aucun achat à restaurer pour ce compte Google Play.", "No purchase to restore for this Google Play account.")
            }
        }
    }

    fun export(context: Context, uri: Uri) {
        viewModelScope.launch {
            message.value = runCatching {
                val json = repo.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
                tr("Export prêt.", "Export ready.")
            }.getOrElse { tr("L'export a échoué. Réessaie.", "The export failed. Try again.") }
        }
    }

    fun setDev(on: Boolean) { prefs.devMode = on }
    fun setLimit(on: Boolean) { prefs.limitEnabled = on }
    fun addExamples() { viewModelScope.launch { runCatching { app.nutkin.ui.Examples.addDemo(repo) } } }
    fun removeExamples() { viewModelScope.launch { runCatching { app.nutkin.ui.Examples.remove(repo) } } }
    fun deleteAll(done: () -> Unit) { viewModelScope.launch { repo.deleteEverything(); app.nutkin.data.Analytics.reset(); done() } }
}

@Composable
fun SettingsScreen(onPaywall: () -> Unit, onWiped: () -> Unit, onImport: () -> Unit = {}, onDemo: () -> Unit = {}) {
    val vm = appViewModel { SettingsViewModel(it.repository, it.billing, it.prefs) }
    val isPro by vm.isPro.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmWipe by remember { mutableStateOf(false) }
    var showHow by remember { mutableStateOf(false) }
    var sharingAll by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var devMode by remember { mutableStateOf(context.container.prefs.devMode) }
    var limitOn by remember { mutableStateOf(context.container.prefs.limitEnabled) }
    var versionTaps by remember { mutableStateOf(0) }
    val stats by vm.stats.collectAsStateWithLifecycle()
    val firstCollection by vm.firstCollection.collectAsStateWithLifecycle()
    val ui = context.uiPrefs
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) vm.export(context, uri) }

    val scroll = rememberScrollState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var syncY by remember { mutableStateOf(0) }
    Column(
        Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp).padding(top = topInset(), bottom = navBarClearance()),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ProfileHeader(vm.name, isPro, { renaming = true }, Modifier.enter(0))

        StatsRow(stats, Modifier.enter(50))

        val game by context.container.game.state.collectAsStateWithLifecycle()
        val saves by vm.saves.collectAsStateWithLifecycle()
        val collections by vm.collections.collectAsStateWithLifecycle()
        val places by vm.places.collectAsStateWithLifecycle()
        val index = remember(collections) { collections.index() }
        val points = remember(places, saves) { worldPoints(saves, places.map { it.place.saveId to (it.place.lat to it.place.lon) }) }
        val countries by produceState(emptyList<String>(), points) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.nutkin.core.Atlas.default?.unlocked(points)?.sorted().orEmpty() }
        }
        Group(tr("Ta série", "Your streak"), Modifier.enter(70)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                StreakHeader(game)
                BadgeGrid(saves, index, stats?.second ?: 0, game)
                StreakReminderRow()
            }
        }
        WorldCard(countries, null, Modifier.enter(75))
        if (saves.isNotEmpty()) Group(tr("Ton mois", "Your month"), Modifier.enter(78)) {
            MonthRecapCard(saves, index, stats?.second ?: 0, { text ->
                app.nutkin.data.Analytics.feature("recap_share")
                runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null)) }
            })
        }

        if (!isPro) ProCard(count, onPaywall, Modifier.enter(80))
        else NkCard(Modifier.fillMaxWidth().enter(80), tone = NK.accentSoft) {
            Text(tr("Merci de soutenir Nutkin. Tout est débloqué, sans limite.", "Thanks for supporting Nutkin. Everything is unlocked, no limits."), style = NkText.bodyStrong, color = NK.ink)
        }

        Group(tr("Apparence", "Appearance"), Modifier.enter(100)) { ThemePicker(ui.themeMode, { ui.themeMode = it }) }
        Group(tr("Langue", "Language"), Modifier.enter(105)) { LanguagePicker(ui.language, { ui.language = it }) }
        Group(tr("Bien démarrer", "Getting started"), Modifier.enter(120)) {
            SettingRow(tr("Importer mes enregistrés", "Import my saved posts"), tr("TikTok, Instagram, YouTube, Pinterest : tout rangé d'un coup", "TikTok, Instagram, YouTube, Pinterest: all sorted in one go"), emoji = "📦", onClick = onImport)
            SettingRow(tr("Comment ranger", "How to save"), tr("Revoir le geste Partager, Nutkin", "See the Share, Nutkin move again"), emoji = "👆", onClick = { showHow = true })
            SettingRow(tr("Revoir les astuces", "Show tips again"), tr("La carte des premiers pas et les conseils dans l'app", "The getting-started card and the tips in the app"), emoji = "💡", onClick = {
                ui.replayTips(); vm.message.value = tr("Les astuces reviendront au bon endroit.", "Tips will come back in the right places.")
            })
            SettingRow(tr("Invite un ami", "Invite a friend"), tr("Partage Nutkin à quelqu'un qui garde tout en favoris", "Share Nutkin with someone who bookmarks everything"), emoji = "💌", last = true, onClick = { inviteFriend(context) })
        }
        if (devMode) Group(tr("Mode démo", "Demo mode"), Modifier.enter(0)) {
            SettingRow(tr("Ajouter des exemples", "Add examples"), tr("412 trouvailles rangées dans tes playlists, avec photos et lieux", "412 finds sorted into your playlists, with photos and places"), emoji = "➕", onClick = {
                vm.addExamples(); vm.message.value = tr("Ajout des exemples… ça prend quelques secondes.", "Adding examples… this takes a few seconds.")
            })
            SettingRow(tr("Retirer les exemples", "Remove examples"), tr("Tes vraies trouvailles ne bougent pas", "Your real finds stay untouched"), emoji = "➖", onClick = {
                vm.removeExamples(); vm.message.value = tr("Exemples retirés.", "Examples removed.")
            })
            SettingRow(tr("Démo : tout ranger d'un coup", "Demo: sort everything at once"), tr("Pour filmer : Connecter, Démarrer, c'est rangé", "For filming: Connect, Start, done"), emoji = "🎬", onClick = onDemo)
            SettingRow(
                tr("Limite des 30 vidéos : ${if (limitOn) "activée" else "désactivée"}", "30-video limit: ${if (limitOn) "on" else "off"}"),
                if (limitOn) tr("Touche pour la désactiver : plus d'écran d'offre dans le partage ni l'import", "Tap to turn it off: no more offer screen in sharing or import")
                else tr("Touche pour la réactiver", "Tap to turn it back on"),
                emoji = if (limitOn) "🔒" else "🔓",
                onClick = { limitOn = !limitOn; vm.setLimit(limitOn) },
            )
            SettingRow(tr("Quitter le mode démo", "Leave demo mode"), tr("Cache cette section", "Hides this section"), emoji = "🙈", last = true, onClick = { devMode = false; vm.setDev(false) })
        }
        Group(tr("Abonnement", "Subscription"), Modifier.enter(140)) { SettingRow(tr("Restaurer mes achats", "Restore purchases"), tr("Retrouve ton abonnement Google Play", "Get your Google Play subscription back"), emoji = "🧾", last = true, onClick = vm::restore) }
        AiGroup(Modifier.enter(160), onSignIn = { scope.launch { scroll.animateScrollTo(syncY) } })
        SyncGroup(Modifier.enter(170).onGloballyPositioned { syncY = it.positionInParent().y.toInt() })
        BackupGroup(Modifier.enter(175))
        PrivacyGroup(Modifier.enter(190))
        Group(tr("Tes données", "Your data"), Modifier.enter(200)) {
            SettingRow(tr("Partager ma bibliothèque", "Share my library"), tr("Envoyer la liste, un lien public, Markdown ou CSV", "Send the list, a public link, Markdown or CSV"), emoji = "📤", onClick = { sharingAll = true })
            SettingRow(tr("Exporter en JSON", "Export as JSON"), tr("Tous tes liens, notes, lieux et playlists", "All your links, notes, places and playlists"), emoji = "💾", onClick = { exporter.launch("nutkin-export.json") })
            SettingRow(tr("Supprimer mes données", "Delete my data"), tr("Efface tout ce que Nutkin garde sur ce téléphone", "Erases everything Nutkin keeps on this phone"), emoji = "🗑️", danger = true, last = true, onClick = { confirmWipe = true })
        }
        Text(
            tr("Sans pub. Passent par Internet : l'aperçu d'un lien, la recherche d'un lieu, le tri par l'IA s'il est activé, et les statistiques si tu les acceptes.", "No ads. These go through the internet: link previews, place search, AI sorting if you turn it on, and statistics if you accept them."),
            style = NkText.small, color = NK.muted, modifier = Modifier.enter(260),
        )
        if (message != null) Text(message!!, style = NkText.body, color = NK.green)
        // 5 touches sur le numéro de version : le mode démo (exemples, démo à filmer, limite gratuite) apparaît
        Text(
            tr("Nutkin ${app.nutkin.BuildConfig.VERSION_NAME} · Lieux © OpenStreetMap", "Nutkin ${app.nutkin.BuildConfig.VERSION_NAME} · Places © OpenStreetMap"), style = NkText.caption, color = NK.faint,
            modifier = Modifier.clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {
                if (!context.container.prefs.fromStore) versionTaps++
                if (versionTaps >= 5) {
                    versionTaps = 0; devMode = !devMode; vm.setDev(devMode)
                    vm.message.value = if (devMode) tr("Mode démo activé.", "Demo mode on.") else tr("Mode démo masqué.", "Demo mode hidden.")
                }
            },
        )
    }
    if (confirmWipe) ConfirmSheet(
        tr("Tout supprimer ?", "Delete everything?"), tr("Trouvailles, playlists et lieux seront effacés de ce téléphone, et tu seras déconnecté. Ton compte et tes autres appareils ne bougent pas.", "Finds, playlists and places will be erased from this phone, and you'll be signed out. Your account and other devices are not touched."),
        tr("Tout supprimer", "Delete everything"), onConfirm = { confirmWipe = false; ui.clear(); context.container.sync.signOut(); context.container.backup.disconnect(); vm.deleteAll(onWiped) }, onDismiss = { confirmWipe = false },
    )
    if (showHow) HowToSheet(firstCollection, onAdd = null, onDismiss = { showHow = false })
    if (renaming) RenameSheet(vm.name, { vm.rename(it); renaming = false }, { renaming = false })
    if (sharingAll) PlaylistShareSheet(0L, onDismiss = { sharingAll = false })
}

/**
 * Système / Clair / Sombre : trois tuiles, chacune avec un aperçu miniature du thème. Le changement est immédiat.
 */
@Composable
private fun ThemePicker(current: app.nutkin.ui.theme.ThemeMode, onPick: (app.nutkin.ui.theme.ThemeMode) -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            app.nutkin.ui.theme.ThemeMode.entries.forEach { m ->
                val selected = m == current
                val border by androidx.compose.animation.animateColorAsState(if (selected) NK.accent else androidx.compose.ui.graphics.Color.Transparent, label = "theme-border")
                val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).pressScale(source, 0.96f).clip(NkShapes.tile).background(NK.paper)
                        .border(2.dp, border, NkShapes.tile)
                        .clickable(source, null, role = Role.RadioButton) { haptics.tick(); onPick(m) }
                        .semantics { this.selected = selected; contentDescription = tr("Apparence : ${m.label}", "Appearance: ${m.label}") }
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemeSwatch(m, Modifier.fillMaxWidth().height(54.dp))
                    Text(m.label, style = NkText.label, color = if (selected) NK.ink else NK.muted)
                }
            }
        }
        Text(
            when (current) {
                app.nutkin.ui.theme.ThemeMode.System -> tr("Nutkin suit le réglage de ton téléphone, de jour comme de nuit.", "Nutkin follows your phone's setting, day and night.")
                app.nutkin.ui.theme.ThemeMode.Light -> tr("Toujours clair, même quand ton téléphone passe en sombre.", "Always light, even when your phone goes dark.")
                app.nutkin.ui.theme.ThemeMode.Dark -> tr("Toujours sombre : les photos ressortent, l'écran repose les yeux.", "Always dark: photos pop, and it's easy on the eyes.")
            },
            style = NkText.small, color = NK.muted, modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Mini maquette d'écran : fond, une carte, deux lignes. « Système » : moitié claire, moitié sombre. */
@Composable
private fun ThemeSwatch(mode: app.nutkin.ui.theme.ThemeMode, modifier: Modifier) {
    val lightBg = androidx.compose.ui.graphics.Color(0xFFFFFFFF); val lightCard = androidx.compose.ui.graphics.Color(0xFFEAEAEC)
    val darkBg = androidx.compose.ui.graphics.Color(0xFF000000); val darkCard = androidx.compose.ui.graphics.Color(0xFF2C2C2E)
    val line = NK.line
    androidx.compose.foundation.Canvas(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))) {
        fun half(x0: Float, x1: Float, bg: androidx.compose.ui.graphics.Color, card: androidx.compose.ui.graphics.Color) {
            drawRect(bg, androidx.compose.ui.geometry.Offset(x0, 0f), androidx.compose.ui.geometry.Size(x1 - x0, size.height))
        }
        val w = size.width; val h = size.height
        when (mode) {
            app.nutkin.ui.theme.ThemeMode.Light -> half(0f, w, lightBg, lightCard)
            app.nutkin.ui.theme.ThemeMode.Dark -> half(0f, w, darkBg, darkCard)
            app.nutkin.ui.theme.ThemeMode.System -> { half(0f, w / 2, lightBg, lightCard); half(w / 2, w, darkBg, darkCard) }
        }
        // contenu : une vignette et deux lignes, dans la couleur de chaque moitié
        val cardOf = { x: Float -> if (mode == app.nutkin.ui.theme.ThemeMode.Dark || (mode == app.nutkin.ui.theme.ThemeMode.System && x >= w / 2)) darkCard else lightCard }
        val r = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
        val pad = 7.dp.toPx()
        drawRoundRect(cardOf(pad), androidx.compose.ui.geometry.Offset(pad, pad), androidx.compose.ui.geometry.Size(h - pad * 2, h - pad * 2), r)
        val lx = h
        listOf(0.34f to 0.9f, 0.58f to 0.6f).forEach { (y, len) ->
            var x = lx
            val end = lx + (w - lx - pad) * len
            // ligne coupée en deux couleurs si elle traverse la moitié
            while (x < end) {
                val next = if (mode == app.nutkin.ui.theme.ThemeMode.System && x < w / 2) minOf(end, w / 2) else end
                drawRoundRect(cardOf(x), androidx.compose.ui.geometry.Offset(x, h * y), androidx.compose.ui.geometry.Size(next - x, 5.dp.toPx()), r)
                x = next
            }
        }
        drawRoundRect(line, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
    }
}

private fun inviteFriend(context: Context) {
    val text = tr("Je range les vidéos que je garde (TikTok, Insta, YouTube) avec Nutkin : une playlist en un geste, et une carte de tous les lieux. Sans compte, sans pub. https://nutkin-login.netlify.app", "I save the videos I want to keep (TikTok, Insta, YouTube) with Nutkin: a playlist in one move, and a map of every place. No account, no ads. https://nutkin-login.netlify.app")
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(android.content.Intent.createChooser(send, tr("Inviter avec…", "Invite with…")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Trois chiffres qui montent, dans une seule carte : ce que tu as déjà construit. */
@Composable
private fun StatsRow(stats: Triple<Int, Int, Int>?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(NkShapes.card).background(NK.surface).padding(vertical = 16.dp)) {
        listOf(
            Triple(stats?.first, tr("trouvaille", "find"), tr("trouvailles", "finds")),
            Triple(stats?.second, tr("lieu", "place"), tr("lieux", "places")),
            Triple(stats?.third, "playlist", "playlists"),
        ).forEachIndexed { i, (n, one, many) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(NK.line))
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { if (n != null) contentDescription = "$n ${app.nutkin.core.plural(n, one, many, one, many)}" },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (n == null) SkeletonBlock(Modifier.size(40.dp, 30.dp), NkShapes.tile)
                else CountUp(n, NkText.title1, NK.ink, durationMs = 1_000)
                Text(app.nutkin.core.plural(n ?: 0, one, many, one, many), style = NkText.small, color = NK.muted, maxLines = 1)
            }
        }
    }
}

/** En-tête : grande initiale sur un rond orange, prénom en serif (touche pour le changer), offre en pastille. */
@Composable
private fun ProfileHeader(name: String, isPro: Boolean, onRename: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).clickable(role = Role.Button, onClickLabel = tr("Changer mon prénom", "Change my first name"), onClick = onRename).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(76.dp).clip(NkShapes.pill)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(NK.accent, androidx.compose.ui.graphics.Color(0xFFB8430A)))),
            contentAlignment = Alignment.Center,
        ) { Text(name.take(1).uppercase().ifBlank { "N" }, style = NkText.hero, color = NK.white) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name.ifBlank { tr("Toi", "You") }, style = NkText.title1, color = NK.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(
                if (isPro) "✦ Nutkin Pro" else tr("Offre gratuite", "Free plan"),
                Modifier.clip(NkShapes.pill).background(if (isPro) NK.accent else NK.surface).padding(horizontal = 10.dp, vertical = 4.dp),
                style = NkText.caption, color = if (isPro) NK.white else NK.ink2,
            )
        }
        NkIcon("chevron_right", size = 22.dp, tint = NK.faint)
    }
}

/** Carte orange de l'offre : le compteur gratuit en barre et le bouton vers Pro. */
@Composable
private fun ProCard(count: Int, onPaywall: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().clip(NkShapes.sheet)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(NK.accent, androidx.compose.ui.graphics.Color(0xFFB8430A))))
            .clickable(role = Role.Button, onClick = onPaywall).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(tr("Garde tout, sans limite", "Keep everything, no limits"), style = NkText.title2, color = NK.white)
        Text(tr("${frNumber(count)} sur $FREE_LIMIT trouvailles gratuites", "${frNumber(count)} of $FREE_LIMIT free finds"), style = NkText.body, color = NK.white.copy(alpha = 0.88f))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(NkShapes.pill).background(NK.white.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((count / FREE_LIMIT.toFloat()).coerceIn(0.03f, 1f)).clip(NkShapes.pill).background(NK.white))
        }
        NkButton(tr("Découvrir Pro", "Discover Pro"), onPaywall, variant = ButtonVariant.Light, size = ButtonSize.Md, trailingIcon = "arrow_forward")
    }
}

/** Changer son prénom. */
@Composable
private fun RenameSheet(
    current: String, onSave: (String) -> Unit, onDismiss: () -> Unit,
    title: String = tr("Ton prénom", "Your first name"), placeholder: String = title, label: String = tr("Prénom", "First name"),
) {
    var v by remember { mutableStateOf(current) }
    NkSheet(onDismiss) {
        Text(title, style = NkText.title2, color = NK.ink)
        NkField(v, { v = it.take(24) }, placeholder, label = label)
        NkButton(tr("Enregistrer", "Save"), { onSave(v) }, full = true)
    }
}

/** Visible seulement si un serveur Supabase est configuré ; sinon Nutkin reste 100 % local. */
/** Automatique (langue du téléphone) / Français / English. Chaque langue écrite dans sa propre langue, pour qu'on la reconnaisse. */
@Composable
private fun LanguagePicker(value: String?, onChange: (String?) -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(null to "Auto", "fr" to "Français", "en" to "English").forEach { (code, label) ->
                NkChip(label, code == value, { haptics.tick(); onChange(code) }, Modifier.weight(1f))
            }
        }
        Text(
            if (value == null) tr("Comme ton téléphone : français s'il est en français, anglais sinon.", "Same as your phone: French if it's set to French, English otherwise.")
            else tr("Toujours en français, quelle que soit la langue du téléphone.", "Always in English, whatever your phone's language."),
            style = NkText.small, color = NK.muted,
        )
    }
}

/** « Intelligence artificielle (bêta) » : seulement si le serveur est configuré ; connexion requise. */
@Composable
private fun AiGroup(modifier: Modifier, onSignIn: () -> Unit) {
    val c = LocalContext.current.container
    if (!c.repository.aiAvailable) return
    val state by c.sync.state.collectAsStateWithLifecycle()
    val signedIn = !c.repository.aiNeedsAccount || when (val st = state) {
        is app.nutkin.data.sync.SyncState.Idle, is app.nutkin.data.sync.SyncState.Syncing -> true
        is app.nutkin.data.sync.SyncState.Error -> st.signedIn
        else -> false
    }
    var on by remember { mutableStateOf(c.prefs.aiEnabled) }
    AiSettingsCard(signedIn, on, { on = it; c.prefs.aiEnabled = it }, onSignIn, modifier)
}

/** Carte des réglages IA (sans état : captures). */
@Composable
fun AiSettingsCard(signedIn: Boolean, enabled: Boolean, onToggle: (Boolean) -> Unit, onSignIn: () -> Unit, modifier: Modifier = Modifier) {
    Group(tr("Intelligence artificielle (bêta)", "Artificial intelligence (beta)"), modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("✨", style = NkText.title3)
                Column(Modifier.weight(1f)) {
                    Text(tr("Tri et lieux par l'IA", "AI sorting and places"), style = NkText.bodyStrong, color = NK.ink)
                    Text(if (signedIn) (if (enabled) tr("Activé", "On") else tr("Désactivé", "Off")) else tr("Connecte-toi pour activer", "Sign in to turn on"), style = NkText.small, color = if (signedIn) NK.muted else NK.accent)
                }
                androidx.compose.material3.Switch(
                    checked = enabled && signedIn, onCheckedChange = onToggle, enabled = signedIn,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = NK.white, checkedTrackColor = NK.accent, uncheckedThumbColor = NK.muted,
                        uncheckedTrackColor = NK.surfaceDeep, uncheckedBorderColor = NK.faint,
                    ),
                    modifier = Modifier.semantics { contentDescription = tr("Tri et lieux par l'IA", "AI sorting and places") },
                )
            }
            Text(
                tr("Quand tu ranges un lien, Nutkin envoie le texte (légende, hashtags, titre) et les noms de tes playlists à un modèle de langage pour choisir la bonne playlist et repérer les lieux. Rien d'autre n'est envoyé. Désactivé par défaut.", "When you save a link, Nutkin sends the text (caption, hashtags, title) and your playlist names to a language model to pick the right playlist and spot places. Nothing else is sent. Off by default."),
                style = NkText.small, color = NK.muted,
            )
            if (!signedIn) NkButton(tr("Se connecter", "Sign in"), onSignIn, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "person")
        }
    }
}

@Composable
private fun SyncGroup(modifier: Modifier) {
    val sync = LocalContext.current.container.sync
    if (!sync.enabled) return
    val state by sync.state.collectAsStateWithLifecycle()
    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var deleteFailed by remember { mutableStateOf(false) }
    val providers by sync.providers.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { sync.loadProviders() }
    Group(tr("Compte", "Account"), modifier) {
        when (val st = state) {
            is app.nutkin.data.sync.SyncState.SignedOut, is app.nutkin.data.sync.SyncState.Error -> if (st is app.nutkin.data.sync.SyncState.Error && st.signedIn) {
                SettingRow(tr("Réessayer", "Try again"), st.message, last = true, onClick = { sync.syncSoon(0) })
            } else Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Retrouve tes trouvailles sur tous tes appareils. Pas de mot de passe.", "Get your finds on all your devices. No password."), style = NkText.small, color = NK.muted)
                if (st is app.nutkin.data.sync.SyncState.Error) Text(st.message, style = NkText.small, color = NK.red)
                val google = "google" in providers && app.nutkin.BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()
                if (google) GoogleButton()
                if ("apple" in providers) AppleButton()
                if (google || "apple" in providers) Text(tr("ou avec un code par e-mail", "or with a code by email"), style = NkText.small, color = NK.muted, modifier = Modifier.align(Alignment.CenterHorizontally))
                NkField(email, { email = it }, tr("ton@email.com", "you@email.com"), icon = "person")
                NkButton(tr("Recevoir un code", "Get a code"), { sync.requestCode(email) }, variant = ButtonVariant.Primary, size = ButtonSize.Md, enabled = email.contains("@"))
            }
            is app.nutkin.data.sync.SyncState.CodeSent -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(tr("Code envoyé à ${st.email}. Regarde tes mails.", "Code sent to ${st.email}. Check your email."), style = NkText.small, color = NK.muted)
                NkField(code, { code = it.filter(Char::isDigit).take(8) }, tr("Code à 6 chiffres", "6-digit code"))
                NkButton(tr("Se connecter", "Sign in"), { sync.verify(code) }, variant = ButtonVariant.Primary, size = ButtonSize.Md, enabled = code.length >= 6)
                NkButton(tr("Changer d'e-mail", "Change email"), sync::cancelCode, variant = ButtonVariant.Ghost, size = ButtonSize.Md)
            }
            is app.nutkin.data.sync.SyncState.Syncing -> SettingRow(tr("Synchronisation…", "Syncing…"), st.email, onClick = {})
            is app.nutkin.data.sync.SyncState.Idle -> {
                SettingRow(tr("Synchroniser maintenant", "Sync now"), if (st.lastSyncAt > 0) tr("Connecté : ${st.email}", "Signed in: ${st.email}") else tr("Connecté : ${st.email}, pas encore synchronisé", "Signed in: ${st.email}, not synced yet"), onClick = { sync.syncSoon(0) })
                SettingRow(tr("Se déconnecter", "Sign out"), tr("Tes données restent sur ce téléphone", "Your data stays on this phone"), onClick = sync::signOut)
                SettingRow(
                    tr("Supprimer mon compte", "Delete my account"),
                    if (deleteFailed) tr("La suppression n'a pas abouti. Réessaie.", "It didn't go through. Try again.")
                    else tr("Efface le compte et ce qui est synchronisé", "Erases the account and everything synced"),
                    danger = true, last = true, onClick = { deleting = true },
                )
            }
            is app.nutkin.data.sync.SyncState.Disabled -> Unit
        }
    }
    if (deleting) ConfirmSheet(
        tr("Supprimer ton compte ?", "Delete your account?"),
        tr("Le compte et tout ce qui est synchronisé seront effacés du serveur. Ce qui est sur ce téléphone reste. Impossible de revenir en arrière. Un abonnement en cours se résilie à part, dans Google Play.",
           "The account and everything synced will be erased from the server. What is on this phone stays. This can't be undone. A running subscription is cancelled separately, in Google Play."),
        tr("Supprimer le compte", "Delete account"),
        onConfirm = { deleting = false; deleteFailed = false; sync.deleteAccount { ok -> deleteFailed = !ok } }, onDismiss = { deleting = false },
    )
}

/** Statistiques (accord retirable à tout moment), code d'affiliation, idées du week-end, pages légales. */
@Composable
private fun PrivacyGroup(modifier: Modifier) {
    val context = LocalContext.current
    val consent by app.nutkin.data.Analytics.consent.collectAsStateWithLifecycle()
    var code by remember { mutableStateOf(app.nutkin.data.Analytics.ref) }
    var entering by remember { mutableStateOf(false) }
    var nudges by remember { mutableStateOf(app.nutkin.data.WeekendIdeas.enabled(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { app.nutkin.data.WeekendIdeas.set(context, true); nudges = true }
    }
    fun toggleNudges() {
        if (nudges) { app.nutkin.data.WeekendIdeas.set(context, false); nudges = false }
        else if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            ask.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        else { app.nutkin.data.WeekendIdeas.set(context, true); nudges = true }
    }
    fun open(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Group(tr("Notifications", "Notifications")) {
            SettingRow(
                tr("Idées du week-end : ${if (nudges) "activées" else "désactivées"}", "Weekend ideas: ${if (nudges) "on" else "off"}"),
                tr("Vendredi des adresses à tester, samedi de quoi regarder", "Places to try on Friday, something to watch on Saturday"),
                emoji = "🔔", last = true, onClick = ::toggleNudges,
            )
        }
        Group(tr("Confidentialité", "Privacy")) {
            SettingRow(
                tr("Statistiques : ${if (consent == true) "activées" else "désactivées"}", "Statistics: ${if (consent == true) "on" else "off"}"),
                tr("Usage seulement, jamais tes liens ni tes lieux", "Usage only, never your links or places"),
                emoji = "📊", onClick = { app.nutkin.data.Analytics.setConsent(consent != true) },
            )
            SettingRow(
                if (code.isEmpty()) tr("J'ai un code", "I have a code") else tr("Mon code : $code", "My code: $code"),
                tr("Celui de la personne qui t'a fait découvrir Nutkin", "From whoever introduced you to Nutkin"),
                emoji = "🎟️", onClick = { entering = true },
            )
            SettingRow(tr("Mon numéro anonyme", "My anonymous number"), tr("Copie-le pour demander l'effacement de tes statistiques", "Copy it to ask us to erase your statistics"), emoji = "🔢", onClick = {
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("Nutkin", app.nutkin.data.Analytics.id))
            })
            SettingRow(tr("Conditions d'utilisation", "Terms of use"), tr("Sur le site Nutkin", "On the Nutkin website"), emoji = "📄", onClick = { open(app.nutkin.core.Legal.terms) })
            SettingRow(tr("Politique de confidentialité", "Privacy policy"), tr("Ce qui est gardé, où, et tes droits", "What is kept, where, and your rights"), emoji = "🔐", last = true, onClick = { open(app.nutkin.core.Legal.privacy) })
        }
    }
    if (entering) RenameSheet(code, { value ->
        app.nutkin.core.Telemetry.refCode(value)?.let { app.nutkin.data.Analytics.ref = it; code = it }
        entering = false
    }, { entering = false }, title = tr("Ton code", "Your code"), label = "Code")
}

@Composable
private fun Group(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title, Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface), content = content)
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, danger: Boolean = false, last: Boolean = false, emoji: String? = null, leading: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (emoji != null || leading != null) Box(
                Modifier.size(40.dp).clip(NkShapes.tile).background(if (danger) NK.redSoft else NK.paper),
                contentAlignment = Alignment.Center,
            ) { if (leading != null) leading() else Text(emoji.orEmpty(), fontSize = 19.sp) }
            Column(Modifier.weight(1f)) {
                Text(title, style = NkText.bodyStrong, color = if (danger) NK.red else NK.ink)
                Text(subtitle, style = NkText.small, color = NK.muted)
            }
            NkIcon("chevron_right", size = 20.dp, tint = NK.faint)
        }
        if (!last) Box(Modifier.padding(start = if (emoji != null || leading != null) 66.dp else 16.dp).fillMaxWidth().height(1.dp).background(NK.line))
    }
}

/** « Continuer avec Apple » : dans le navigateur, puis retour dans l'app. */
@Composable
internal fun AppleButton() {
    val context = LocalContext.current
    val sync = context.container.sync
    NkButton(tr("Continuer avec Apple", "Continue with Apple"), {
        sync.browserUrl("apple")?.let { url -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) } }
    }, full = true, variant = ButtonVariant.Black, icon = "person")
}

/** « Continuer avec Google » : un tap sur son compte Google, aucune saisie (Credential Manager). */
@Composable
internal fun GoogleButton() {
    val context = LocalContext.current
    val sync = context.container.sync
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<String?>(null) }
    NkButton(tr("Continuer avec Google", "Continue with Google"), {
        error = null
        scope.launch {
            val raw = java.util.UUID.randomUUID().toString()
            val hashed = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
            val option = com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
                .setServerClientId(app.nutkin.BuildConfig.GOOGLE_WEB_CLIENT_ID)
                .setFilterByAuthorizedAccounts(false).setAutoSelectEnabled(true).setNonce(hashed).build()
            val request = androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(option).build()
            try {
                val res = androidx.credentials.CredentialManager.create(context).getCredential(context, request)
                val c = res.credential
                if (c is androidx.credentials.CustomCredential && c.type == com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                    val g = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(c.data)
                    sync.signInWithGoogle(g.idToken, raw, g.id)
                }
            } catch (e: androidx.credentials.exceptions.GetCredentialCancellationException) {
                Unit
            } catch (e: Exception) {
                error = tr("Aucun compte Google disponible. Essaie avec ton e-mail.", "No Google account available. Try with your email.")
            }
        }
    }, full = true, variant = ButtonVariant.Black, icon = "person")
    error?.let { Text(it, style = NkText.small, color = NK.red) }
}

/** Sauvegarde et synchro dans le Drive de la personne : Google Drive, ou un fichier qu'elle choisit. */
@Composable
private fun BackupGroup(modifier: Modifier) {
    val context = LocalContext.current
    val backup = context.container.backup
    val state by backup.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var erasing by remember { mutableStateOf(false) }
    val withToken = rememberDriveToken()
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) backup.useFile(uri) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) backup.useFile(uri) }
    val drive = state.mode == app.nutkin.data.Backup.Mode.DRIVE
    Group(tr("Sauvegarde", "Backup"), modifier) {
        if (state.mode == app.nutkin.data.Backup.Mode.OFF) {
            var explain by remember { mutableStateOf(false) }
            if (explain) DriveExplainer({ explain = false }) { explain = false; withToken { t -> backup.connectDrive(t) } }
            SettingRow(
                "Google Drive", tr("Automatique, dans un dossier caché de ton Drive", "Automatic, in a hidden folder of your Drive"),
                leading = { GoogleG(22.dp) }, onClick = { explain = true },
            )
            SettingRow(
                tr("Dans un fichier", "In a file"), tr("Sur un autre Drive, s'il apparaît dans le choix", "On another Drive, if it shows up in the picker"),
                emoji = "📁", onClick = { create.launch("Nutkin.json") },
            )
            SettingRow(
                tr("J'ai déjà un fichier Nutkin", "I already have a Nutkin file"), tr("Nouveau téléphone ? Tout revient", "New phone? Everything comes back"),
                emoji = "🔄", last = true, onClick = { open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) },
            )
        } else {
            SettingRow(
                tr("Synchroniser maintenant", "Sync now"),
                (if (drive) "Google Drive" else state.fileName) + if (state.lastAt > 0) " · ${ageLabel(state.lastAt)}" else "",
                emoji = "☁️",
                onClick = { if (drive) withToken { t -> scope.launch { backup.syncNow(t) } } else scope.launch { backup.syncNow() } },
            )
            SettingRow(
                tr("Arrêter la sauvegarde", "Stop backing up"), tr("La copie reste dans ton Drive", "The copy stays in your Drive"),
                last = !drive, onClick = { backup.disconnect() },
            )
            if (drive) SettingRow(
                tr("Effacer la copie de Google Drive", "Erase the Google Drive copy"), tr("Ce qui est sur ce téléphone reste", "What is on this phone stays"),
                danger = true, last = true, onClick = { erasing = true },
            )
        }
        if (drive && state.seen.isNotBlank()) Text(
            state.seen, style = NkText.small, color = NK.muted,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
        )
        val text = if (state.working) tr("Synchronisation…", "Syncing…") else state.problem
        if (text != null) Text(text, style = NkText.small, color = if (state.working) NK.accent else NK.red, modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp))
    }
    if (erasing) ConfirmSheet(
        tr("Effacer la copie de Google Drive ?", "Erase the Google Drive copy?"),
        tr("Tes trouvailles restent sur ce téléphone. La sauvegarde s'arrête.", "Your finds stay on this phone. Backup stops."),
        tr("Effacer", "Erase"),
        onConfirm = { erasing = false; withToken { t -> backup.eraseDrive(t) } }, onDismiss = { erasing = false },
    )
}

/** Jeton Drive : directement si déjà autorisé, sinon la feuille de Google. Rend la fonction « avec jeton, fais… ». */
@Composable
internal fun rememberDriveToken(): ((String) -> Unit) -> Unit {
    val context = LocalContext.current
    val backup = context.container.backup
    var pending by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = runCatching { com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data).accessToken }.getOrNull()
        val then = pending; pending = null
        backup.stopped()
        if (token != null) then?.invoke(token)
    }
    return { then ->
        backup.connecting()
        com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context).authorize(backup.request())
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) { pending = then; launcher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }
                else { backup.stopped(); r.accessToken?.let(then) }
            }
            .addOnFailureListener {
                backup.stopped(tr("Google Drive n'est pas encore activé pour Nutkin.", "Google Drive isn't enabled for Nutkin yet."))
            }
    }
}
