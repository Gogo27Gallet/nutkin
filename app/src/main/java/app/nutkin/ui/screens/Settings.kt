package app.nutkin.ui.screens

import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import android.content.Context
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
    val firstCollection = repo.observeCollections().map { it.firstOrNull() }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val message = MutableStateFlow<String?>(null)

    fun restore() {
        viewModelScope.launch {
            message.value = when {
                billing.restore() -> "Achats restaurés. Nutkin Pro est actif."
                !billing.isConfigured -> "Les achats ne sont pas encore branchés dans cette version."
                else -> "Aucun achat à restaurer pour ce compte Google Play."
            }
        }
    }

    fun export(context: Context, uri: Uri) {
        viewModelScope.launch {
            message.value = runCatching {
                val json = repo.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray()) }
                "Export prêt."
            }.getOrElse { "L'export a échoué. Réessaie." }
        }
    }

    fun deleteAll(done: () -> Unit) { viewModelScope.launch { repo.deleteEverything(); done() } }
}

@Composable
fun SettingsScreen(onPaywall: () -> Unit, onWiped: () -> Unit) {
    val vm = appViewModel { SettingsViewModel(it.repository, it.billing, it.prefs) }
    val isPro by vm.isPro.collectAsStateWithLifecycle()
    val count by vm.count.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmWipe by remember { mutableStateOf(false) }
    var showHow by remember { mutableStateOf(false) }
    var sharingAll by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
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

        if (!isPro) ProCard(count, onPaywall, Modifier.enter(80))
        else NkCard(Modifier.fillMaxWidth().enter(80), tone = NK.accentSoft) {
            Text("Merci de soutenir Nutkin. Tout est débloqué, sans limite.", style = NkText.bodyStrong, color = NK.ink)
        }

        Group("Apparence", Modifier.enter(100)) { ThemePicker(ui.themeMode, { ui.themeMode = it }) }
        Group("Globe", Modifier.enter(110)) {
            MapLookPicker(ui.mapLook, ui.mapQuality, { ui.mapLook = it })
            MapQualityPicker(ui.mapQuality, { ui.mapQuality = it })
        }
        Group("Bien démarrer", Modifier.enter(120)) {
            SettingRow("Comment ranger", "Revoir le geste Partager, Nutkin", emoji = "👆", onClick = { showHow = true })
            SettingRow("Revoir les astuces", "La carte des premiers pas et les conseils dans l'app", emoji = "💡", onClick = {
                ui.replayTips(); vm.message.value = "Les astuces reviendront au bon endroit."
            })
            SettingRow("Invite un ami", "Partage Nutkin à quelqu'un qui garde tout en favoris", emoji = "💌", last = true, onClick = { inviteFriend(context) })
        }
        Group("Abonnement", Modifier.enter(140)) { SettingRow("Restaurer mes achats", "Retrouve ton abonnement Google Play", emoji = "🧾", last = true, onClick = vm::restore) }
        AiGroup(Modifier.enter(160), onSignIn = { scope.launch { scroll.animateScrollTo(syncY) } })
        SyncGroup(Modifier.enter(170).onGloballyPositioned { syncY = it.positionInParent().y.toInt() })
        Group("Tes données", Modifier.enter(200)) {
            SettingRow("Partager ma bibliothèque", "Envoyer la liste, un lien public, Markdown ou CSV", emoji = "📤", onClick = { sharingAll = true })
            SettingRow("Exporter en JSON", "Tous tes liens, notes, lieux et playlists", emoji = "💾", onClick = { exporter.launch("nutkin-export.json") })
            SettingRow("Supprimer mes données", "Efface tout ce que Nutkin garde sur ce téléphone", emoji = "🗑️", danger = true, last = true, onClick = { confirmWipe = true })
        }
        Text(
            "Sans compte, sans pub. Tout reste sur ton téléphone. Seuls l'aperçu du lien partagé et la recherche d'un lieu passent par Internet.",
            style = NkText.small, color = NK.muted, modifier = Modifier.enter(260),
        )
        if (message != null) Text(message!!, style = NkText.body, color = NK.green)
        Text("Nutkin ${app.nutkin.BuildConfig.VERSION_NAME} · Lieux © OpenStreetMap", style = NkText.caption, color = NK.faint)
    }
    if (confirmWipe) ConfirmSheet(
        "Tout supprimer ?", "Trouvailles, playlists et lieux seront effacés de ce téléphone. Impossible de revenir en arrière.",
        "Tout supprimer", onConfirm = { confirmWipe = false; ui.clear(); vm.deleteAll(onWiped) }, onDismiss = { confirmWipe = false },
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
                        .semantics { this.selected = selected; contentDescription = "Apparence : ${m.label}" }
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
                app.nutkin.ui.theme.ThemeMode.System -> "Nutkin suit le réglage de ton téléphone, de jour comme de nuit."
                app.nutkin.ui.theme.ThemeMode.Light -> "Toujours clair, même quand ton téléphone passe en sombre."
                app.nutkin.ui.theme.ThemeMode.Dark -> "Toujours sombre : les photos ressortent, l'écran repose les yeux."
            },
            style = NkText.small, color = NK.muted, modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Mini maquette d'écran : fond, une carte, deux lignes. « Système » : moitié claire, moitié sombre. */
@Composable
private fun ThemeSwatch(mode: app.nutkin.ui.theme.ThemeMode, modifier: Modifier) {
    val lightBg = androidx.compose.ui.graphics.Color(0xFFFBF7F0); val lightCard = androidx.compose.ui.graphics.Color(0xFFE9E0D2)
    val darkBg = androidx.compose.ui.graphics.Color(0xFF13100D); val darkCard = androidx.compose.ui.graphics.Color(0xFF2D261F)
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
    val text = "Je range les vidéos que je garde (TikTok, Insta, YouTube) avec Nutkin : une playlist en un geste, et une carte de tous les lieux. Sans compte, sans pub. https://nutkin.app"
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(android.content.Intent.createChooser(send, "Inviter avec…").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Trois chiffres qui montent, dans une seule carte : ce que tu as déjà construit. */
@Composable
private fun StatsRow(stats: Triple<Int, Int, Int>?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).clip(NkShapes.card).background(NK.surface).padding(vertical = 16.dp)) {
        listOf(
            Triple(stats?.first, "trouvaille", "trouvailles"),
            Triple(stats?.second, "lieu", "lieux"),
            Triple(stats?.third, "playlist", "playlists"),
        ).forEachIndexed { i, (n, one, many) ->
            if (i > 0) Box(Modifier.width(1.dp).fillMaxHeight().background(NK.line))
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { if (n != null) contentDescription = "$n ${if (n > 1) many else one}" },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (n == null) SkeletonBlock(Modifier.size(40.dp, 30.dp), NkShapes.tile)
                else CountUp(n, NkText.title1, NK.ink, durationMs = 1_000)
                Text(if ((n ?: 0) > 1) many else one, style = NkText.small, color = NK.muted, maxLines = 1)
            }
        }
    }
}

/** En-tête : grande initiale sur un rond orange, prénom en serif (touche pour le changer), offre en pastille. */
@Composable
private fun ProfileHeader(name: String, isPro: Boolean, onRename: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).clickable(role = Role.Button, onClickLabel = "Changer mon prénom", onClick = onRename).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(76.dp).clip(NkShapes.pill)
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(NK.accent, androidx.compose.ui.graphics.Color(0xFFB8430A)))),
            contentAlignment = Alignment.Center,
        ) { Text(name.take(1).uppercase().ifBlank { "N" }, style = NkText.hero, color = NK.white) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name.ifBlank { "Toi" }, style = NkText.title1, color = NK.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(
                if (isPro) "✦ Nutkin Pro" else "Offre gratuite",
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
        Text("Garde tout, sans limite", style = NkText.title2, color = NK.white)
        Text("${frNumber(count)} sur $FREE_LIMIT trouvailles gratuites", style = NkText.body, color = NK.white.copy(alpha = 0.88f))
        Box(Modifier.fillMaxWidth().height(8.dp).clip(NkShapes.pill).background(NK.white.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((count / FREE_LIMIT.toFloat()).coerceIn(0.03f, 1f)).clip(NkShapes.pill).background(NK.white))
        }
        NkButton("Découvrir Pro", onPaywall, variant = ButtonVariant.Light, size = ButtonSize.Md, trailingIcon = "arrow_forward")
    }
}

/** Changer son prénom. */
@Composable
private fun RenameSheet(current: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var v by remember { mutableStateOf(current) }
    NkSheet(onDismiss) {
        Text("Ton prénom", style = NkText.title2, color = NK.ink)
        NkField(v, { v = it.take(24) }, "Ton prénom", label = "Prénom")
        NkButton("Enregistrer", { onSave(v) }, full = true)
    }
}

/** Visible seulement si un serveur Supabase est configuré ; sinon Nutkin reste 100 % local. */
/**
 * « Style : Relief / Plan / Satellite », trois cases avec un petit aperçu. Le style se règle ici, pas sur la carte ;
 * il s'applique à la carte au prochain affichage, et tout de suite si elle est déjà créée.
 */
@Composable
fun MapLookPicker(value: app.nutkin.ui.map.MapLook, quality: app.nutkin.ui.map.MapQuality, onChange: (app.nutkin.ui.map.MapLook) -> Unit) {
    val haptics = rememberHaptics()
    Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Style", style = NkText.label, color = NK.ink, modifier = Modifier.padding(horizontal = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            app.nutkin.ui.map.MapLook.entries.forEach { m ->
                val selected = m == value
                val border by androidx.compose.animation.animateColorAsState(if (selected) NK.accent else androidx.compose.ui.graphics.Color.Transparent, label = "look-border")
                val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Column(
                    Modifier.weight(1f).pressScale(source, 0.96f).clip(NkShapes.tile).background(NK.paper)
                        .border(2.dp, border, NkShapes.tile)
                        .clickable(source, null, role = Role.RadioButton) { haptics.tick(); onChange(m) }
                        .semantics { this.selected = selected; contentDescription = "Style de carte : ${m.label}" }
                        .padding(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MapLookSwatch(m, Modifier.fillMaxWidth().height(54.dp))
                    Text(m.label, style = NkText.label, color = if (selected) NK.ink else NK.muted)
                }
            }
        }
        Text(
            when {
                value == app.nutkin.ui.map.MapLook.Relief && quality == app.nutkin.ui.map.MapQuality.Lite -> "Le relief demande plus de ton téléphone : en carte légère, tu vois le plan."
                value == app.nutkin.ui.map.MapLook.Relief -> "Le terrain en ombres : montagnes, vallées, côtes."
                value == app.nutkin.ui.map.MapLook.Plan -> "Une carte stylisée, claire ou sombre comme l'appli."
                else -> "Les photos aériennes, avec les noms des lieux par-dessus."
            },
            style = NkText.small, color = NK.muted, modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

/** Aperçu dessiné d'un style : terre et mer, avec l'ombrage pour Relief, des routes pour Plan, des parcelles pour Satellite. */
@Composable
private fun MapLookSwatch(look: app.nutkin.ui.map.MapLook, modifier: Modifier) {
    val line = NK.line
    androidx.compose.foundation.Canvas(modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))) {
        val w = size.width; val h = size.height
        val sea = when (look) {
            app.nutkin.ui.map.MapLook.Relief -> androidx.compose.ui.graphics.Color(0xFF1A2F57)
            app.nutkin.ui.map.MapLook.Plan -> androidx.compose.ui.graphics.Color(0xFF15284C)
            app.nutkin.ui.map.MapLook.Satellite -> androidx.compose.ui.graphics.Color(0xFF0C2A3C)
        }
        drawRect(sea)
        // une « côte » : terre en bas à gauche
        val land = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h * 0.35f); cubicTo(w * 0.3f, h * 0.2f, w * 0.45f, h * 0.7f, w * 0.75f, h * 0.55f)
            cubicTo(w * 0.88f, h * 0.48f, w * 0.95f, h * 0.7f, w, h * 0.78f); lineTo(w, h); lineTo(0f, h); close()
        }
        when (look) {
            app.nutkin.ui.map.MapLook.Relief -> {
                drawPath(land, androidx.compose.ui.graphics.Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFF8C7B64), androidx.compose.ui.graphics.Color(0xFF3C4A3A)), androidx.compose.ui.geometry.Offset(0f, h * 0.3f), androidx.compose.ui.geometry.Offset(w, h)))
                // crêtes : traits clairs et ombres
                listOf(0.22f to 0.62f, 0.4f to 0.78f, 0.62f to 0.7f).forEach { (x, y) ->
                    val p = androidx.compose.ui.graphics.Path().apply { moveTo(w * (x - 0.1f), h * (y + 0.2f)); lineTo(w * x, h * (y - 0.12f)); lineTo(w * (x + 0.1f), h * (y + 0.2f)); close() }
                    drawPath(p, androidx.compose.ui.graphics.Color(0x55FFFFFF))
                    val shade = androidx.compose.ui.graphics.Path().apply { moveTo(w * x, h * (y - 0.12f)); lineTo(w * (x + 0.1f), h * (y + 0.2f)); lineTo(w * x, h * (y + 0.2f)); close() }
                    drawPath(shade, androidx.compose.ui.graphics.Color(0x66000000))
                }
            }
            app.nutkin.ui.map.MapLook.Plan -> {
                drawPath(land, androidx.compose.ui.graphics.Color(0xFF2C3D5B))
                listOf(0.55f, 0.75f).forEach { y -> drawLine(androidx.compose.ui.graphics.Color(0x558CA0C6), androidx.compose.ui.geometry.Offset(w * 0.05f, h * y), androidx.compose.ui.geometry.Offset(w * 0.9f, h * (y + 0.05f)), 1.5.dp.toPx()) }
                drawLine(androidx.compose.ui.graphics.Color(0x558CA0C6), androidx.compose.ui.geometry.Offset(w * 0.4f, h * 0.5f), androidx.compose.ui.geometry.Offset(w * 0.5f, h), 1.5.dp.toPx())
            }
            app.nutkin.ui.map.MapLook.Satellite -> {
                drawPath(land, androidx.compose.ui.graphics.Color(0xFF3F5A33))
                listOf(0.1f to 0.62f, 0.35f to 0.72f, 0.6f to 0.66f).forEach { (x, y) ->
                    drawRect(androidx.compose.ui.graphics.Color(0xAA6F7F45), androidx.compose.ui.geometry.Offset(w * x, h * y), androidx.compose.ui.geometry.Size(w * 0.2f, h * 0.18f))
                }
                drawRect(androidx.compose.ui.graphics.Color(0xAA8A7A5A), androidx.compose.ui.geometry.Offset(w * 0.62f, h * 0.84f), androidx.compose.ui.geometry.Size(w * 0.22f, h * 0.12f))
            }
        }
        drawRoundRect(line, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()), cornerRadius = androidx.compose.ui.geometry.CornerRadius(10.dp.toPx()))
    }
}

/** « Carte : Auto / Légère / Complète ». Légère : moins d'effets et d'étiquettes, pour les téléphones modestes. */
@Composable
fun MapQualityPicker(value: app.nutkin.ui.map.MapQuality, onChange: (app.nutkin.ui.map.MapQuality) -> Unit) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Qualité", style = NkText.label, color = NK.ink, modifier = Modifier.padding(horizontal = 4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            app.nutkin.ui.map.MapQuality.entries.forEach { q -> NkChip(q.label, q == value, { onChange(q) }) }
        }
        Text(
            when (value) {
                app.nutkin.ui.map.MapQuality.Auto -> "Complète si ton téléphone suit, sinon légère d'elle-même."
                app.nutkin.ui.map.MapQuality.Lite -> "Sans atmosphère ni relief, moins d'étiquettes : plus fluide, moins de batterie."
                app.nutkin.ui.map.MapQuality.Full -> "Globe avec atmosphère, plus de détails. Plus gourmande."
            },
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
    Group("Intelligence artificielle (bêta)", modifier) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("✨", style = NkText.title3)
                Column(Modifier.weight(1f)) {
                    Text("Tri et lieux par l'IA", style = NkText.bodyStrong, color = NK.ink)
                    Text(if (signedIn) (if (enabled) "Activé" else "Désactivé") else "Connecte-toi pour activer", style = NkText.small, color = if (signedIn) NK.muted else NK.accent)
                }
                androidx.compose.material3.Switch(
                    checked = enabled && signedIn, onCheckedChange = onToggle, enabled = signedIn,
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = NK.white, checkedTrackColor = NK.accent, uncheckedThumbColor = NK.muted,
                        uncheckedTrackColor = NK.surfaceDeep, uncheckedBorderColor = NK.faint,
                    ),
                    modifier = Modifier.semantics { contentDescription = "Tri et lieux par l'IA" },
                )
            }
            Text(
                "Quand tu ranges un lien, Nutkin envoie le texte (légende, hashtags, titre) et les noms de tes playlists à un modèle de langage pour choisir la bonne playlist et repérer les lieux. Rien d'autre n'est envoyé. Désactivé par défaut.",
                style = NkText.small, color = NK.muted,
            )
            if (!signedIn) NkButton("Se connecter", onSignIn, size = ButtonSize.Md, variant = ButtonVariant.Secondary, icon = "person")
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
    Group("Synchronisation", modifier) {
        when (val st = state) {
            is app.nutkin.data.sync.SyncState.SignedOut, is app.nutkin.data.sync.SyncState.Error -> if (st is app.nutkin.data.sync.SyncState.Error && st.signedIn) {
                SettingRow("Réessayer", st.message, last = true, onClick = { sync.syncSoon(0) })
            } else Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Retrouve tes trouvailles sur tous tes appareils. Un code arrive par e-mail, pas de mot de passe.", style = NkText.small, color = NK.muted)
                if (st is app.nutkin.data.sync.SyncState.Error) Text(st.message, style = NkText.small, color = NK.red)
                NkField(email, { email = it }, "ton@email.com", icon = "person")
                NkButton("Recevoir un code", { sync.requestCode(email) }, variant = ButtonVariant.Primary, size = ButtonSize.Md, enabled = email.contains("@"))
            }
            is app.nutkin.data.sync.SyncState.CodeSent -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Code envoyé à ${st.email}. Regarde tes mails.", style = NkText.small, color = NK.muted)
                NkField(code, { code = it.filter(Char::isDigit).take(8) }, "Code à 6 chiffres")
                NkButton("Se connecter", { sync.verify(code) }, variant = ButtonVariant.Primary, size = ButtonSize.Md, enabled = code.length >= 6)
                NkButton("Changer d'e-mail", sync::cancelCode, variant = ButtonVariant.Ghost, size = ButtonSize.Md)
            }
            is app.nutkin.data.sync.SyncState.Syncing -> SettingRow("Synchronisation…", st.email, onClick = {})
            is app.nutkin.data.sync.SyncState.Idle -> {
                SettingRow("Synchroniser maintenant", if (st.lastSyncAt > 0) "Connecté : ${st.email}" else "Connecté : ${st.email}, pas encore synchronisé", onClick = { sync.syncSoon(0) })
                SettingRow("Se déconnecter", "Tes données restent sur ce téléphone", last = true, onClick = sync::signOut)
            }
            is app.nutkin.data.sync.SyncState.Disabled -> Unit
        }
    }
}

@Composable
private fun Group(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Label(title, Modifier.padding(start = 4.dp))
        Column(Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface), content = content)
    }
}

@Composable
private fun SettingRow(title: String, subtitle: String, danger: Boolean = false, last: Boolean = false, emoji: String? = null, onClick: () -> Unit) {
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (emoji != null) Box(
                Modifier.size(40.dp).clip(NkShapes.tile).background(if (danger) NK.redSoft else NK.paper),
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 19.sp) }
            Column(Modifier.weight(1f)) {
                Text(title, style = NkText.bodyStrong, color = if (danger) NK.red else NK.ink)
                Text(subtitle, style = NkText.small, color = NK.muted)
            }
            NkIcon("chevron_right", size = 20.dp, tint = NK.faint)
        }
        if (!last) Box(Modifier.padding(start = if (emoji != null) 66.dp else 16.dp).fillMaxWidth().height(1.dp).background(NK.line))
    }
}
