package app.nutkin.ui.screens

import android.content.Intent
import android.net.Uri
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.core.Platform
import app.nutkin.core.tr
import app.nutkin.data.Connectors
import app.nutkin.data.Importer
import androidx.activity.result.IntentSenderRequest
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import app.nutkin.ui.components.*
import app.nutkin.ui.container
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import coil.compose.AsyncImage

/** Les quatre réseaux : couleur, glyphe, page où demander ses données, et ce qu'il faut cocher. */
private data class Source(val platform: Platform, val name: String, val color: Brush, val logo: Int, val url: String, val how: String)

private val sources get() = listOf(
    Source(
        Platform.TikTok, "TikTok", androidx.compose.ui.graphics.SolidColor(Color(0xFF000000)), app.nutkin.R.drawable.ic_brand_tiktok,
        "https://www.tiktok.com/setting/download-your-data",
        tr("Profil → ☰ → Paramètres → Compte → Télécharger tes données. Format JSON.", "Profile → ☰ → Settings → Account → Download your data. JSON format."),
    ),
    Source(
        Platform.Instagram, "Instagram", InstaGradient, app.nutkin.R.drawable.ic_brand_instagram,
        "https://accountscenter.instagram.com/info_and_permissions/dyi/",
        tr("Télécharger tes informations → Certaines informations → « Enregistré ». Format JSON.", "Download your information → Some of your information → “Saved”. JSON format."),
    ),
    Source(
        Platform.YouTube, "YouTube", Brush.linearGradient(listOf(Color(0xFFFF0000), Color(0xFFCC0000))), app.nutkin.R.drawable.ic_brand_youtube,
        "https://takeout.google.com/settings/takeout/custom/youtube",
        tr("Google Takeout → YouTube → « playlists » (dont À regarder plus tard).", "Google Takeout → YouTube → “playlists” (including Watch later)."),
    ),
    Source(
        Platform.Pinterest, "Pinterest", Brush.linearGradient(listOf(Color(0xFFE60023), Color(0xFFB8001C))), app.nutkin.R.drawable.ic_brand_pinterest,
        "https://www.pinterest.com/settings/privacy",
        tr("Paramètres → Confidentialité et données → Demander tes données.", "Settings → Privacy and data → Request your data."),
    ),
)

@Composable
internal fun PlatformGlyph(platform: Platform, size: androidx.compose.ui.unit.Dp = 44.dp) {
    sources.firstOrNull { it.platform == platform }?.let { PlatformGlyph(it, size) }
}

@Composable
private fun PlatformGlyph(s: Source, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val painter = androidx.compose.ui.res.painterResource(s.logo)
    val icon = size * 0.56f
    @Composable
    fun mark(tint: Color, dx: androidx.compose.ui.unit.Dp = 0.dp, dy: androidx.compose.ui.unit.Dp = 0.dp) = androidx.compose.foundation.Image(
        painter, s.name, Modifier.offset(dx, dy).size(icon), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint),
    )
    Box(Modifier.size(size).clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.26f)).background(s.color), contentAlignment = Alignment.Center) {
        if (s.platform == Platform.TikTok) {
            // comme l'icône de TikTok : la note blanche avec ses deux reflets décalés, cyan et rouge, sur fond noir
            val o = size * 0.035f
            mark(Color(0xFF25F4EE), -o, -o)
            mark(Color(0xFFFE2C55), o, o)
        }
        mark(Color.White)
    }
}

/** Le dégradé d'Instagram : jaune en bas à gauche vers violet en haut à droite. */
private val InstaGradient = object : androidx.compose.ui.graphics.ShaderBrush() {
    override fun createShader(size: androidx.compose.ui.geometry.Size) = androidx.compose.ui.graphics.RadialGradientShader(
        center = androidx.compose.ui.geometry.Offset(size.width * 0.28f, size.height * 1.05f), radius = size.maxDimension * 1.25f,
        colors = listOf(Color(0xFFFFDD55), Color(0xFFFF543E), Color(0xFFC837AB), Color(0xFF6A3FD0)),
        colorStops = listOf(0f, 0.35f, 0.7f, 1f),
    )
}

/**
 * Importer tous ses enregistrés. Avant : où demander ses données, puis « Choisir mes fichiers ». Pendant : un
 * compteur qui file, les vignettes qui arrivent, les playlists qui se remplissent. À la fin, la seule question :
 * garder (voir la bibliothèque) ou annuler l'import.
 */
@Composable
fun ImportScreen(onBack: () -> Unit, onLibrary: () -> Unit, onPaywall: () -> Unit) {
    val context = LocalContext.current
    val importer = context.container.importer
    val state by importer.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        importer.addFiles(uris)
    }
    val launchPicker = { picker.launch(arrayOf("application/zip", "application/json", "text/*", "application/octet-stream", "application/x-zip-compressed")) }
    // « 640 trouvailles rangées 🎉 » à la fin, même app fermée : la permission est demandée au moment où ça a du sens
    val askThenPick = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { launchPicker() }
    val pick = {
        val need = android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        if (need) askThenPick.launch(android.Manifest.permission.POST_NOTIFICATIONS) else launchPicker()
    }
    val connectors = context.container.connectors
    val conn by connectors.status.collectAsStateWithLifecycle()
    val activity = context as? android.app.Activity

    // YouTube : la feuille de connexion Google, puis le jeton (aucun mot de passe ni secret dans l'app)
    val googleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        val token = runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(res.data).accessToken }.getOrNull()
        if (token != null) connectors.importYouTube(token) else connectors.set(Connectors.Kind.YOUTUBE, Connectors.Status.Idle)
    }
    fun connectYouTube() {
        connectors.set(Connectors.Kind.YOUTUBE, Connectors.Status.Working(tr("Connexion…", "Connecting…")))
        val req = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(Connectors.YOUTUBE_SCOPE))).build()
        Identity.getAuthorizationClient(context).authorize(req)
            .addOnSuccessListener { r ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) googleLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                else r.accessToken?.let(connectors::importYouTube)
            }
            .addOnFailureListener {
                connectors.set(Connectors.Kind.YOUTUBE, Connectors.Status.Failed(tr("Connexion Google pas encore activée pour Nutkin : passe par le fichier Takeout.", "Google sign-in isn't enabled for Nutkin yet: use the Takeout file.")))
            }
    }
    // TikTok prévient par une notification quand l'export arrive : on la demande à ce moment-là
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { connectors.open(Connectors.Kind.TIKTOK, context) }
    val onConnect: (Connectors.Kind) -> Unit = { k ->
        when (k) {
            Connectors.Kind.YOUTUBE -> connectYouTube()
            Connectors.Kind.TIKTOK -> if (android.os.Build.VERSION.SDK_INT >= 33 && activity != null) notifPerm.launch(android.Manifest.permission.POST_NOTIFICATIONS) else connectors.open(k, context)
            Connectors.Kind.PINTEREST -> connectors.open(k, context)
        }
    }

    // l'écran reste allumé pendant le rangement : on regarde la bibliothèque se remplir
    val view = LocalView.current
    val running = state.phase == Importer.Phase.RUNNING || state.phase == Importer.Phase.READING
    DisposableEffect(running) {
        val w = (view.context as? android.app.Activity)?.window
        if (running) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Column(Modifier.fillMaxSize().background(NK.paper).padding(top = topInset())) {
        NkTopBar(tr("Importer", "Import"), onBack)
        AnimatedContent(
            when (state.phase) {
                Importer.Phase.IDLE -> 0
                Importer.Phase.READING -> 1
                Importer.Phase.RUNNING -> 2
                Importer.Phase.DONE -> 3
            },
            transitionSpec = { fadeIn(tween(350)) togetherWith fadeOut(tween(200)) },
            label = "import-phase",
            modifier = Modifier.weight(1f),
        ) { phase ->
            when (phase) {
                0 -> ImportStart(state, pick, conn, connectors.pinterestReady, connectors.tiktokReady, onConnect)
                1 -> Reading()
                2 -> ImportRunning(state)
                else -> ImportDone(
                    state,
                    onKeep = { importer.finish(); onLibrary() },
                    onCancel = { importer.cancel(); onBack() },
                    onPaywall = onPaywall,
                    onMore = pick,
                )
            }
        }
    }
}

@Composable
internal fun ImportStart(
    state: Importer.State,
    pick: () -> Unit,
    conn: Map<Connectors.Kind, Connectors.Status> = emptyMap(),
    pinterestReady: Boolean = false,
    tiktokReady: Boolean = false,
    onConnect: (Connectors.Kind) -> Unit = {},
) {
    val context = LocalContext.current
    var showHow by remember { mutableStateOf(false) }
    fun openExport(s: Source) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.url))) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.enter(0, 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sources.forEach { PlatformGlyph(it, 52.dp) }
        }
        Text(tr("Tous tes enregistrés, rangés d'un coup", "All your saved posts, sorted in one go"), style = NkText.title1, color = NK.ink, modifier = Modifier.semantics { heading() }.enter(60, 10.dp))
        Text(
            tr(
                "Connecte tes comptes : je récupère tout et je range chaque vidéo dans la bonne playlist. Aucune question avant la fin.",
                "Connect your accounts: I fetch everything and sort each video into the right playlist. No questions until the end.",
            ),
            style = NkText.body, color = NK.muted, modifier = Modifier.enter(100, 10.dp),
        )
        if (state.locked > 0) {
            Text(tr("${state.locked} enregistrés attendent Nutkin Pro pour être rangés.", "${state.locked} saved posts are waiting for Nutkin Pro."), style = NkText.small, color = NK.accent)
        }
        state.error?.let { err ->
            Text(
                if (err == Importer.ERR_ALREADY) tr("Tout ça est déjà dans Nutkin.", "All of this is already in Nutkin.")
                else tr("Je n'ai trouvé aucun enregistré dans ce fichier. Choisis le .zip reçu par mail (ou le fichier JSON).", "I found no saved posts in this file. Pick the .zip you got by email (or the JSON file)."),
                style = NkText.small, color = NK.red, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Spacer(Modifier.height(2.dp))
        sources.forEachIndexed { i, s ->
            val kind = when (s.platform) {
                Platform.Pinterest -> Connectors.Kind.PINTEREST.takeIf { pinterestReady }
                Platform.YouTube -> Connectors.Kind.YOUTUBE
                Platform.TikTok -> Connectors.Kind.TIKTOK.takeIf { tiktokReady }
                else -> null
            }
            ConnectRow(
                s, kind?.let { conn[it] ?: Connectors.Status.Idle },
                hint = when (s.platform) {
                    Platform.Pinterest -> if (kind != null) tr("Toutes tes épingles, en quelques secondes", "All your pins, in seconds") else tr("Par fichier : demande tes données", "By file: request your data")
                    Platform.YouTube -> tr("Tes playlists et tes « J'aime », en quelques secondes", "Your playlists and likes, in seconds")
                    Platform.TikTok -> if (kind != null) tr("TikTok prépare ton export (souvent quelques heures). Je n'y lis que tes favoris, je range tout seul et je te préviens", "TikTok prepares your export (often a few hours). I only read your favourites, sort them myself and let you know") else tr("Par fichier : demande tes données", "By file: request your data")
                    else -> tr("Pas de connexion possible : demande le fichier « Enregistré »", "No direct connection: request your “Saved” file")
                },
                onAction = { if (kind != null) onConnect(kind) else openExport(s) },
                modifier = Modifier.enter(140 + i * 50, 10.dp),
            )
        }

        // ---------- par fichier ----------
        Spacer(Modifier.height(10.dp))
        Text(tr("Tu as un fichier d'export ?", "Got an export file?"), style = NkText.title3, color = NK.ink)
        Text(
            tr(
                "Le .zip reçu par mail, tel quel (plusieurs à la fois si tu veux), ou Partager → Nutkin depuis Fichiers. Pour YouTube, le fichier Takeout ajoute « À regarder plus tard ».",
                "The .zip you got by email, as is (several at once if you like), or Share → Nutkin from Files. For YouTube, the Takeout file adds “Watch later”.",
            ),
            style = NkText.small, color = NK.muted,
        )
        NkButton(tr("Choisir mes fichiers", "Pick my files"), pick, full = true, icon = "folder", variant = ButtonVariant.Secondary)
        Text(
            if (showHow) tr("Masquer", "Hide") else tr("Comment obtenir le fichier ?", "How do I get the file?"),
            style = NkText.label, color = NK.accent,
            modifier = Modifier.clip(NkShapes.pill).clickable { showHow = !showHow }.padding(vertical = 8.dp),
        )
        AnimatedVisibility(showHow) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                sources.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clip(NkShapes.tile).clickable { openExport(s) }.padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PlatformGlyph(s, 32.dp)
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = NkText.label, color = NK.ink)
                            Text(s.how, style = NkText.small, color = NK.muted)
                        }
                        NkIcon("open_in_new", size = 18.dp, tint = NK.muted)
                    }
                }
                Text(
                    tr("Le fichier arrive par mail, en quelques minutes ou jusqu'à 2 jours selon le réseau.", "The file arrives by email, within minutes or up to 2 days depending on the app."),
                    style = NkText.small, color = NK.muted,
                )
            }
        }
        Text(
            tr("Tes 100 enregistrés les plus récents sont offerts.", "Your 100 most recent saved posts are free."),
            style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

/** Une ligne par réseau : « Connecter » (ou « Fichier »), puis l'état en direct. */
@Composable
private fun ConnectRow(s: Source, status: Connectors.Status?, hint: String, onAction: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).animateContentSize().padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlatformGlyph(s)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
            Text(s.name, style = NkText.bodyStrong, color = NK.ink)
            val (line, color) = when (status) {
                is Connectors.Status.Working -> status.text to NK.accent
                is Connectors.Status.Found -> tr("${status.count} trouvés ✓", "${status.count} found ✓") to NK.green
                is Connectors.Status.Waiting -> tr("TikTok prépare tes favoris… je te préviens dès qu'ils arrivent", "TikTok is preparing your favourites… I'll let you know when they arrive") to NK.accent
                is Connectors.Status.Failed -> status.text to NK.red
                else -> hint to NK.muted
            }
            AnimatedContent(line, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "conn") { t -> Text(t, style = NkText.small, color = color) }
        }
        when (status) {
            is Connectors.Status.Working, is Connectors.Status.Waiting ->
                CircularProgressIndicator(color = NK.accent, strokeWidth = 3.dp, modifier = Modifier.size(26.dp))
            is Connectors.Status.Found ->
                Box(Modifier.size(32.dp).clip(NkShapes.pill).background(NK.green), contentAlignment = Alignment.Center) { DrawCheck(size = 20.dp, color = NK.white, stroke = 2.6.dp) }
            null -> NkButton(tr("Fichier", "File"), onAction, size = ButtonSize.Md, variant = ButtonVariant.Ghost, trailingIcon = "open_in_new")
            else -> NkButton(
                if (status is Connectors.Status.Failed) tr("Réessayer", "Retry") else tr("Connecter", "Connect"),
                onAction, size = ButtonSize.Md, variant = ButtonVariant.Accent,
            )
        }
    }
}

@Composable
private fun Reading() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(color = NK.accent, strokeWidth = 4.dp, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(18.dp))
        Text(tr("J'ouvre tes fichiers…", "Opening your files…"), style = NkText.title3, color = NK.ink)
        Text(tr("Je cherche tes enregistrés", "Looking for your saved posts"), style = NkText.small, color = NK.muted)
    }
}

@Composable
internal fun ImportRunning(state: Importer.State) {
    val context = LocalContext.current
    val collections by context.container.repository.observeCollections().collectAsStateWithLifecycle(emptyList())
    val shown by animateIntAsState(state.processed, tween(500), label = "count")
    val target = (state.total - state.locked).coerceAtLeast(1)
    val f by animateFloatAsState(state.fraction, spring(0.9f, Spring.StiffnessVeryLow), label = "bar")
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(8.dp))
            Text("$shown", style = NkText.stat.copy(fontSize = 72.sp, lineHeight = 74.sp), color = NK.ink)
            Text(tr("sur $target rangés", "of $target sorted"), style = NkText.body, color = NK.muted)
            val eta = remember(state.processed) { context.container.importer.etaMs() }
            if (eta != null) {
                val min = (eta / 60_000).toInt()
                Text(
                    if (min < 1) tr("Presque fini", "Almost done") else tr("Encore ≈ $min min", "≈ $min min left"),
                    style = NkText.label, color = NK.accent,
                )
            }
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0.02f, 1f)).clip(NkShapes.pill)
                    .background(Brush.horizontalGradient(listOf(NK.accent, NK.green))),
            )
        }
        // les vignettes qui arrivent, la plus récente à gauche
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().height(132.dp)) {
            items(state.recent, key = { it.id }) { r ->
                Box(
                    Modifier.animateItem().width(96.dp).fillMaxHeight().clip(NkShapes.thumb).background(NK.surface),
                    contentAlignment = Alignment.BottomStart,
                ) {
                    if (r.thumb != null) AsyncImage(r.thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    else sources.firstOrNull { it.platform == r.platform }?.let { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlatformGlyph(it, 36.dp) } }
                    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).padding(6.dp)) {
                        Text(r.title.ifBlank { r.platform.name }, style = NkText.caption, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // les playlists qui se remplissent
        Text(tr("Tes playlists se remplissent", "Your playlists are filling up"), style = NkText.label, color = NK.ink)
        CollectionCounts(state, collections)
        Text(
            tr("Tu peux quitter l'app : l'import reprend où il en était.", "You can leave the app: the import picks up where it left off."),
            style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun CollectionCounts(state: Importer.State, collections: List<app.nutkin.data.CollectionWithCount>) {
    val rows = state.perCollection.entries.sortedByDescending { it.value }
    val inboxName = tr("En vrac", "Unsorted")
    Column(Modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { (id, n) ->
            val c = collections.firstOrNull { it.id == id }
            val max = rows.first().value.coerceAtLeast(1)
            val w by animateFloatAsState(n / max.toFloat(), spring(0.8f, Spring.StiffnessLow), label = "col")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(c?.emoji ?: "📥", fontSize = 22.sp)
                Column(Modifier.weight(1f)) {
                    Text(c?.name ?: inboxName, style = NkText.bodyStrong, color = NK.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(NkShapes.pill).background(NK.surfaceDeep)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(w.coerceIn(0.03f, 1f)).clip(NkShapes.pill).background(NK.accent))
                    }
                }
                AnimatedContent(n, transitionSpec = { (slideInHorizontally { -it / 2 } + fadeIn()) togetherWith fadeOut() }, label = "n") { v ->
                    Text("$v", style = NkText.bodyStrong, color = NK.ink)
                }
            }
        }
    }
}

@Composable
internal fun ImportDone(state: Importer.State, onKeep: () -> Unit, onCancel: () -> Unit, onPaywall: () -> Unit, onMore: () -> Unit) {
    val context = LocalContext.current
    val collections by context.container.repository.observeCollections().collectAsStateWithLifecycle(emptyList())
    val lists = state.perCollection.size
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(8.dp))
                Box(Modifier.size(72.dp).clip(NkShapes.pill).background(if (state.saved > 0) NK.green else NK.surfaceDeep), contentAlignment = Alignment.Center) {
                    if (state.saved > 0) DrawCheck(size = 40.dp, color = NK.white) else Text("🤔", fontSize = 32.sp)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    when (state.saved) {
                        0 -> tr("Rien de nouveau", "Nothing new")
                        1 -> tr("1 trouvaille rangée", "1 find sorted")
                        else -> tr("${state.saved} trouvailles rangées", "${state.saved} finds sorted")
                    },
                    style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() },
                )
                if (lists > 0) Text(
                    if (lists > 1) tr("dans $lists playlists, sans que tu lèves le petit doigt", "into $lists playlists, without lifting a finger")
                    else tr("dans 1 playlist", "into 1 playlist"),
                    style = NkText.body, color = NK.muted, textAlign = TextAlign.Center,
                )
            }
            CollectionCounts(state, collections)
            val notes = listOfNotNull(
                state.duplicates.takeIf { it > 0 }?.let { tr("$it étaient déjà dans Nutkin", "$it were already in Nutkin") },
                state.failed.takeIf { it > 0 }?.let { tr("$it n'existent plus (supprimés par leur auteur)", "$it no longer exist (deleted by their creator)") },
            )
            if (notes.isNotEmpty()) Text(notes.joinToString(" · "), style = NkText.small, color = NK.muted)
            if (state.locked > 0) {
                Column(
                    Modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(tr("Encore ${state.locked} enregistrés à ranger", "${state.locked} more saved posts to sort"), style = NkText.title3, color = NK.ink)
                    Text(
                        tr("Tes 100 plus récents sont offerts. Avec Nutkin Pro, je range la suite tout de suite, au même endroit.", "Your 100 most recent are free. With Nutkin Pro, I'll sort the rest right away, the same way."),
                        style = NkText.small, color = NK.muted,
                    )
                    NkButton(tr("Tout ranger avec Pro", "Sort everything with Pro"), onPaywall, full = true, variant = ButtonVariant.Accent)
                }
            }
            Spacer(Modifier.height(4.dp))
            NkButton(tr("Voir ma bibliothèque", "See my library"), onKeep, full = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                NkButton(tr("Importer d'autres fichiers", "Import more files"), onMore, size = ButtonSize.Md, variant = ButtonVariant.Ghost)
                if (state.saved > 0) NkButton(tr("Annuler l'import", "Undo import"), onCancel, size = ButtonSize.Md, variant = ButtonVariant.Danger)
            }
        }
        if (state.saved > 0) ConfettiBurst(state.saved, Modifier.matchParentSize(), origin = androidx.compose.ui.geometry.Offset(0.5f, 0.12f), count = 60)
    }
}

/** Carte de l'accueil : proposée tant qu'on n'a pas importé (ou qu'un import tourne). */
@Composable
fun ImportHomeCard(state: Importer.State, onOpen: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val running = state.phase == Importer.Phase.RUNNING || state.phase == Importer.Phase.READING
    Row(
        modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).clickable(onClick = onOpen).padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) { sources.forEach { PlatformGlyph(it, 28.dp) } }
        Column(Modifier.weight(1f)) {
            Text(
                when {
                    running -> tr("Import : ${state.processed} sur ${(state.total - state.locked).coerceAtLeast(0)}", "Import: ${state.processed} of ${(state.total - state.locked).coerceAtLeast(0)}")
                    state.phase == Importer.Phase.DONE -> tr("Import terminé 🎉", "Import done 🎉")
                    else -> tr("Importe tous tes enregistrés", "Import all your saved posts")
                },
                style = NkText.bodyStrong, color = NK.ink,
            )
            Text(
                if (running || state.phase == Importer.Phase.DONE) tr("Touche pour voir", "Tap to see")
                else tr("TikTok, Insta, YouTube, Pinterest : rangés d'un coup", "TikTok, Insta, YouTube, Pinterest: sorted in one go"),
                style = NkText.small, color = NK.muted,
            )
        }
        if (!running && state.phase != Importer.Phase.DONE) NkIconButton("close", tr("Masquer", "Hide"), onDismiss, style = IconButtonStyle.Plain, tint = NK.muted)
        else NkIcon("chevron_right", size = 20.dp, tint = NK.faint, modifier = Modifier.padding(end = 12.dp))
    }
}
