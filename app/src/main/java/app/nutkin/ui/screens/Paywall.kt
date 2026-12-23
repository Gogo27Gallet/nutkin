package app.nutkin.ui.screens

import app.nutkin.core.tr
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.data.FREE_LIMIT
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.nutkin.billing.BillingManager
import app.nutkin.billing.Plan
import app.nutkin.billing.PlanOffer
import app.nutkin.billing.PurchaseResult
import app.nutkin.ui.components.*
import app.nutkin.ui.container
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText
import kotlinx.coroutines.delay
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PaywallState(
    val offers: List<PlanOffer> = emptyList(),
    val selected: Plan = Plan.Annual,
    val busy: Boolean = false,
    val message: String? = null,
    val unlocked: Boolean = false,
)

class PaywallViewModel(private val billing: BillingManager) : ViewModel() {
    private val _state = MutableStateFlow(PaywallState())
    val state: StateFlow<PaywallState> = _state.asStateFlow()

    init { viewModelScope.launch { _state.update { it.copy(offers = billing.offers()) } } }

    fun select(plan: Plan) = _state.update { it.copy(selected = plan, message = null) }

    fun buy(activity: Activity) {
        if (!billing.isConfigured) {
            _state.update { it.copy(message = tr("Les achats ne sont pas encore branchés dans cette version.", "Purchases aren't connected in this version yet.")) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val result = billing.purchase(activity, _state.value.selected)
            _state.update {
                when (result) {
                    PurchaseResult.Success -> it.copy(busy = false, unlocked = true)
                    PurchaseResult.Cancelled -> it.copy(busy = false)
                    is PurchaseResult.Error -> it.copy(busy = false, message = result.message)
                }
            }
        }
    }

    fun restore() {
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val found = billing.restore()
            _state.update {
                if (found) it.copy(busy = false, unlocked = true)
                else it.copy(busy = false, message = tr("Aucun achat à restaurer pour ce compte Google Play.", "No purchase to restore for this Google Play account."))
            }
        }
    }
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private const val FALLBACK_ANNUAL = "39,99 €"
private const val FALLBACK_MONTHLY = "4,99 €"

/** « 39,99 € » → 39.99 ; null si le prix n'est pas lisible (on n'affiche alors aucun calcul). */
fun parsePrice(p: String): Double? = Regex("(\\d+(?:[.,]\\d{1,2})?)").find(p.replace("\u00A0", "").replace(" ", ""))?.value?.replace(',', '.')?.toDoubleOrNull()

/** Prix mensuel équivalent et remise réelle de l'annuel, calculés depuis les vrais prix (jamais inventés). */
fun annualMath(annual: String, monthly: String): Pair<String?, String?> {
    val a = parsePrice(annual) ?: return null to null
    // même écriture que le vrai prix (« 39,99 € » → « 3,33 € », « $39.99 » → « $3.33 ») : on remplace juste le nombre
    val num = Regex("\\d+(?:[.,]\\d{1,2})?").find(annual)?.value ?: return null to null
    val value = String.format(Locale.US, "%.2f", a / 12).let { if (',' in num) it.replace('.', ',') else it }
    val perMonth = annual.replaceFirst(num, value)
    val m = parsePrice(monthly)
    val pct = if (m != null && m > 0) (100 - a / (m * 12) * 100).toInt() else null
    return tr("soit $perMonth par mois", "just $perMonth/month") to pct?.takeIf { it >= 5 }?.let { tr("−$it %", "−$it%") }
}

/**
 * Offre. En haut, ton compteur (« 24 sur 30 ») et un titre à ton nom ; puis ce que Pro débloque, deux offres
 * empilées (l'annuelle mise en avant, remise calculée depuis les vrais prix), la frise de l'essai, et un bouton
 * collé en bas. Croix visible tout de suite, « Restaurer » toujours là, prix et conditions toujours lisibles.
 */
@Composable
fun PaywallScreen(vm: PaywallViewModel, onClose: () -> Unit, onUnlocked: () -> Unit, from: String = "app") {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.nutkin.data.Analytics.log("paywall_viewed", "from" to from) }
    val context = LocalContext.current
    val name = context.container.prefs.firstName.trim()
    val count by remember { context.container.repository.observeCount() }.collectAsStateWithLifecycle(0)
    val haptics = rememberHaptics()
    LaunchedEffect(state.unlocked) { if (state.unlocked) { haptics.success(); onUnlocked() } }

    val annual = state.offers.firstOrNull { it.plan == Plan.Annual }?.price ?: FALLBACK_ANNUAL
    val monthly = state.offers.firstOrNull { it.plan == Plan.Monthly }?.price ?: FALLBACK_MONTHLY
    val isAnnual = state.selected == Plan.Annual
    val (perMonth, discount) = remember(annual, monthly) { annualMath(annual, monthly) }
    val syncAvailable = remember { context.container.sync.enabled }
    val left = (FREE_LIMIT - count).coerceAtLeast(0)
    // les envies choisies à l'accueil, reprises dans le titre
    val goalsLine = remember {
        app.nutkin.core.DefaultCollections.goals.filter { it.key in context.container.prefs.goals }.take(2)
            .joinToString(tr(" et ", " and ")) { it.name }
    }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = topBarInset(), bottom = 230.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Nutkin Pro", Modifier.weight(1f).padding(start = 4.dp), style = NkText.label, color = NK.accent)
                NkIconButton("close", tr("Fermer l'offre", "Close the offer"), onClose, style = IconButtonStyle.Gray)
            }

            // en haut, petit : des trouvailles (ou ton compteur) ; l'essentiel (prix, offres) tient sur le premier écran
            if (count == 0) PhotoFan(Modifier.enter(0))
            else UsageRing(count, Modifier.enter(0))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (name.isBlank()) tr("Tout garder, sans limite", "Keep it all, no limits") else tr("$name, garde tout", "$name, keep it all"),
                    style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center,
                )
                Text(
                    when {
                        from == "onboarding" && goalsLine.isNotEmpty() -> tr("$goalsLine : garde tout, sans compter.", "$goalsLine: keep it all, no counting.")
                        left == 0 -> tr("Tes $FREE_LIMIT trouvailles gratuites sont pleines. Rien ne disparaît.", "Your $FREE_LIMIT free finds are full. Nothing disappears.")
                        count == 0 -> tr("$FREE_LIMIT trouvailles offertes. Pro enlève la limite.", "$FREE_LIMIT finds free. Pro removes the limit.")
                        else -> tr("Encore $left gratuites. Avec Pro, plus de compteur.", "$left free left. With Pro, no more counting.")
                    },
                    style = NkText.body, color = NK.muted, textAlign = TextAlign.Center,
                )
            }

            FreeVsPro(Modifier.enter(80))

            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max).enter(140), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlanCard(
                    tr("Annuel", "Yearly"), perMonthShort(annual) ?: annual, if (perMonthShort(annual) != null) tr("/mois", "/mo") else "",
                    tr("$annual par an", "$annual a year"), discount ?: tr("Meilleur prix", "Best value"),
                    tr("3 jours gratuits", "3 days free"), isAnnual, Modifier.weight(1f).fillMaxHeight(),
                ) { haptics.tick(); vm.select(Plan.Annual) }
                PlanCard(
                    tr("Mensuel", "Monthly"), monthly, tr("/mois", "/mo"), tr("Sans engagement", "No commitment"), null, null, !isAnnual,
                    Modifier.weight(1f).fillMaxHeight(),
                ) { haptics.tick(); vm.select(Plan.Monthly) }
            }

            if (isAnnual) TrialSteps(annual, Modifier.enter(200))
            Text(
                tr("Sans Pro, tout reste à toi : tes trouvailles, la carte et le tri automatique, gratuitement.", "Without Pro, it's all still yours: your finds, the map and auto-sorting, for free."),
                style = NkText.small, color = NK.muted, textAlign = TextAlign.Center,
            )
        }

        // le bouton reste en bas, au-dessus d'un fondu : on voit toujours le prix et comment annuler
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to NK.canvas.copy(alpha = 0f), 0.14f to NK.canvas))
                .padding(horizontal = 20.dp).padding(top = 26.dp, bottom = bottomInset()),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.message != null) Text(state.message!!, style = NkText.small, color = NK.red, textAlign = TextAlign.Center)
            Box(Modifier.fillMaxWidth().shimmer()) {
                NkButton(
                    if (isAnnual) tr("Essayer 3 jours gratuits", "Try 3 days free") else tr("Passer à Pro", "Go Pro"), { haptics.tick(); context.findActivity()?.let(vm::buy) },
                    full = true, enabled = !state.busy, trailingIcon = "arrow_forward",
                )
            }
            Text(
                if (isAnnual) tr("Rien à payer aujourd'hui. Puis $annual par an, renouvelé automatiquement. Annulable à tout moment dans Google Play.", "Nothing to pay today. Then $annual per year, renews automatically. Cancel anytime in Google Play.")
                else tr("$monthly par mois, renouvelé automatiquement, sans engagement. Annulable à tout moment dans Google Play.", "$monthly per month, renews automatically, no commitment. Cancel anytime in Google Play."),
                style = NkText.caption, color = NK.muted, textAlign = TextAlign.Center,
            )
            LegalLinks()
            Text(
                tr("Restaurer mes achats", "Restore purchases"),
                Modifier.heightIn(min = 44.dp).clip(NkShapes.pill).clickable(role = Role.Button, enabled = !state.busy, onClick = vm::restore)
                    .wrapContentHeight(Alignment.CenterVertically).padding(horizontal = 12.dp),
                style = NkText.label, color = NK.ink2,
            )
        }
    }
}

/** Le compteur gratuit en anneau orange : où tu en es sur les [FREE_LIMIT] trouvailles offertes. */
@Composable
private fun UsageRing(count: Int, modifier: Modifier = Modifier) {
    val target = (count / FREE_LIMIT.toFloat()).coerceIn(0f, 1f)
    val p = remember { Animatable(0f) }
    LaunchedEffect(target) { p.animateTo(target, tween(1_100)) }
    val track = NK.surfaceDeep; val accent = NK.accent
    Box(
        modifier.size(132.dp).semantics(mergeDescendants = true) { contentDescription = tr("$count trouvailles sur $FREE_LIMIT gratuites", "$count of $FREE_LIMIT free finds") },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val w = 11.dp.toPx()
            val inset = w / 2
            val sz = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
            val tl = androidx.compose.ui.geometry.Offset(inset, inset)
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawArc(track, -90f, 360f, false, tl, sz, style = stroke)
            if (p.value > 0f) drawArc(accent, -90f, 360f * p.value, false, tl, sz, style = stroke)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CountUp(count, NkText.title1, NK.ink, durationMs = 1_000)
            Text(tr("sur $FREE_LIMIT", "of $FREE_LIMIT"), style = NkText.small, color = NK.muted)
        }
    }
}

/** L'essai en trois temps, datés : aujourd'hui, le rappel la veille, le premier paiement. */
@Composable
private fun TrialSteps(annualPrice: String, modifier: Modifier = Modifier, today: java.time.LocalDate = java.time.LocalDate.now()) {
    val context = LocalContext.current
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern(if (app.nutkin.core.Lang.fr) "d MMM" else "MMM d", app.nutkin.core.Lang.locale) }
    val end = today.plusDays(3)
    val steps = listOf(
        Triple("🔓", tr("Aujourd'hui", "Today"), tr("Tout est débloqué", "Everything unlocked")),
        Triple("🔔", end.minusDays(1).format(fmt), tr("Dernier jour pour annuler sans payer", "Last day to cancel for free")),
        Triple("⭐", end.format(fmt), tr("$annualPrice pour l'année", "$annualPrice for the year")),
    )
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Comment marche l'essai", "How the trial works"), style = NkText.bodyStrong, color = NK.ink)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEachIndexed { i, (emoji, title, body) ->
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(34.dp).clip(NkShapes.pill).background(if (i == 0) NK.accent else NK.paper),
                            contentAlignment = Alignment.Center,
                        ) { Text(emoji, fontSize = 16.sp) }
                        if (i < steps.lastIndex) Box(Modifier.weight(1f).padding(horizontal = 4.dp).height(2.dp).background(NK.surfaceDeep))
                    }
                    Text(title, style = NkText.label, color = NK.ink)
                    Text(body, style = NkText.caption, color = NK.muted)
                }
            }
        }
        Row(
            Modifier.heightIn(min = 44.dp).clip(NkShapes.pill).clickable(role = Role.Button) { addTrialReminder(context, end.minusDays(1)) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            NkIcon("add", size = 18.dp, tint = NK.accent)
            Text(tr("Me le rappeler dans mon agenda", "Remind me in my calendar"), style = NkText.label, color = NK.accent)
        }
    }
}

/** Ouvre l'agenda avec un rappel la veille de la fin de l'essai (aucune permission : c'est l'agenda qui enregistre). */
private fun addTrialReminder(context: Context, day: java.time.LocalDate) {
    val start = day.atTime(10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent = android.content.Intent(android.content.Intent.ACTION_INSERT)
        .setData(android.provider.CalendarContract.Events.CONTENT_URI)
        .putExtra(android.provider.CalendarContract.Events.TITLE, tr("Nutkin : l'essai gratuit se termine demain", "Nutkin: your free trial ends tomorrow"))
        .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, tr("Pour arrêter sans payer : Google Play > Paiements et abonnements > Abonnements.", "To stop without paying: Google Play > Payments & subscriptions > Subscriptions."))
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, start + 15 * 60_000)
    runCatching { context.startActivity(intent) }
}

/**
 * Ce que Pro débloque, une ligne par avantage. La synchro n'apparaît que si elle existe vraiment dans cette version
 * (pas de promesse en l'air).
 */
@Composable
internal fun WhatYouGet(syncAvailable: Boolean, modifier: Modifier = Modifier) {
    val rows = buildList {
        add(Triple("♾️", tr("Trouvailles sans limite", "Unlimited finds"), tr("Garde tout ce que tu veux, plus de compteur", "Keep everything you want, no more counting")))
        add(Triple("🌍", tr("Tous tes lieux sur le globe", "All your places on the globe"), tr("Chaque adresse épinglée, jusqu'à la rue", "Every address pinned, down to the street")))
        add(Triple("✨", tr("Rangé tout seul", "Sorted for you"), tr("La bonne playlist choisie à chaque partage", "The right playlist picked every time you share")))
        if (syncAvailable) add(Triple("🔄", tr("Sur tous tes appareils", "On all your devices"), tr("Synchronisé avec un simple code par e-mail", "Synced with a simple code by email")))
    }
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(vertical = 6.dp)) {
        rows.forEach { (emoji, title, body) ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(Modifier.size(42.dp).clip(NkShapes.tile).background(NK.paper), contentAlignment = Alignment.Center) { Text(emoji, fontSize = 20.sp) }
                Column(Modifier.weight(1f)) {
                    Text(title, style = NkText.bodyStrong, color = NK.ink)
                    Text(body, style = NkText.small, color = NK.muted)
                }
            }
        }
    }
}

/** « 39,99 € » par an → « 3,33 € » (prix mensuel équivalent), au format du prix d'origine. */
internal fun perMonthShort(annual: String): String? {
    val v = parsePrice(annual) ?: return null
    val m = Math.floor(v / 12 * 100) / 100
    val num = String.format(if (annual.contains(',')) java.util.Locale.FRANCE else java.util.Locale.US, "%.2f", m)
    return Regex("(\\d+(?:[.,]\\d{1,2})?)").replaceFirst(annual.replace("\u00A0", " "), num)
}

/** Gratuit ou Pro, côte à côte : seulement ce qui change vraiment, puis ce qui reste offert. */
@Composable
private fun FreeVsPro(modifier: Modifier = Modifier) {
    val rows = listOf(
        Triple(tr("Trouvailles", "Finds"), "$FREE_LIMIT", "∞"),
        Triple(tr("Import TikTok, Insta…", "TikTok, Insta… import"), "${app.nutkin.data.Importer.FREE_IMPORT}", "∞"),
        Triple(tr("Carte et globe", "Map and globe"), "✓", "✓"),
        Triple(tr("Tri automatique", "Auto-sorting"), "✓", "✓"),
    )
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { }) {
            Spacer(Modifier.weight(1f))
            Text(tr("Gratuit", "Free"), Modifier.width(64.dp), style = NkText.label, color = NK.muted, textAlign = TextAlign.Center)
            Text("Pro", Modifier.width(56.dp), style = NkText.label, color = NK.accent, textAlign = TextAlign.Center)
        }
        rows.forEach { (label, free, pro) ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 7.dp).semantics(mergeDescendants = true) { contentDescription = tr("$label : gratuit $free, Pro $pro", "$label: free $free, Pro $pro") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), style = NkText.body, color = NK.ink)
                Text(free, Modifier.width(64.dp), style = NkText.bodyStrong, color = NK.muted, textAlign = TextAlign.Center)
                Text(pro, Modifier.width(56.dp), style = NkText.bodyStrong, color = NK.accent, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Une offre en carte : prix mensuel en grand, étiquette au-dessus, coche quand elle est choisie. */
@Composable
private fun PlanCard(
    title: String, price: String, unit: String, detail: String, badge: String?, note: String?, selected: Boolean,
    modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val border by animateColorAsState(if (selected) NK.accent else NK.line, tween(180), label = "plan")
    val tone by animateColorAsState(if (selected) NK.accentSoft.copy(alpha = 0.55f) else NK.paper, tween(180), label = "plan-tone")
    val lift by androidx.compose.animation.core.animateFloatAsState(if (selected) 1f else 0.97f, spring(0.6f, Spring.StiffnessMedium), label = "plan-lift")
    val haptics = app.nutkin.ui.components.rememberHaptics()
    Box(modifier.graphicsLayer { scaleX = lift; scaleY = lift }) {
        Column(
            Modifier.padding(top = 11.dp).fillMaxSize().pressScale(source, 0.97f).clip(NkShapes.card).background(tone)
                .border(if (selected) 2.dp else 1.dp, border, NkShapes.card)
                .clickable(source, null, role = Role.RadioButton) { haptics.tick(); onClick() }.semantics { this.selected = selected }
                .padding(start = 14.dp, end = 14.dp, top = 18.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = NkText.bodyStrong, color = NK.ink)
                Box(
                    Modifier.size(22.dp).clip(NkShapes.pill).background(if (selected) NK.accent else Color.Transparent)
                        .border(2.dp, if (selected) NK.accent else NK.faint, NkShapes.pill),
                    contentAlignment = Alignment.Center,
                ) { if (selected) NkIcon("check", size = 14.dp, tint = NK.white) }
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(price, style = NkText.title2, color = NK.ink, maxLines = 1)
                Text(unit, style = NkText.small, color = NK.muted, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
            }
            Text(detail, style = NkText.small, color = NK.muted)
            if (note != null) Text(note, style = NkText.label, color = NK.accent)
        }
        if (badge != null) Text(
            badge, Modifier.align(Alignment.TopCenter).clip(NkShapes.pill).background(NK.accent).padding(horizontal = 10.dp, vertical = 3.dp),
            style = NkText.caption, color = NK.white, maxLines = 1,
        )
    }
}

/** Reflet qui traverse le bouton toutes les 3 s : l'œil va au bouton, sans clignoter. */
private fun Modifier.shimmer(): Modifier = composed {
    if (LocalReducedMotion.current) return@composed this
    val t = rememberInfiniteTransition(label = "shine")
    val x by t.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(1_400, delayMillis = 1_800, easing = LinearEasing)), label = "shine-x")
    drawWithContent {
        drawContent()
        val w = size.width
        drawRect(
            androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0f)),
                start = androidx.compose.ui.geometry.Offset(w * x - 120f, 0f), end = androidx.compose.ui.geometry.Offset(w * x + 120f, size.height),
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.SrcAtop,
        )
    }
}

/** Éventail de trouvailles (photos seules, sans texte coupé) : compact, l'offre reste sur le premier écran. */
@Composable
private fun PhotoFan(modifier: Modifier = Modifier) {
    val photos = listOf(
        app.nutkin.R.drawable.nk_photo_pasta, app.nutkin.R.drawable.nk_photo_lisbon, app.nutkin.R.drawable.nk_photo_coffee,
        app.nutkin.R.drawable.nk_photo_table, app.nutkin.R.drawable.nk_photo_roadtrip,
    )
    val angles = listOf(-14f, -7f, 0f, 7f, 14f)
    val lifts = listOf(18, 6, 0, 6, 18)
    val reduced = LocalReducedMotion.current
    val t = rememberInfiniteTransition(label = "fan")
    val bob by t.animateFloat(0f, 1f, infiniteRepeatable(tween(3_200, easing = androidx.compose.animation.core.FastOutSlowInEasing), androidx.compose.animation.core.RepeatMode.Reverse), label = "fan-bob")
    Row(modifier.height(150.dp).clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy((-22).dp), verticalAlignment = Alignment.CenterVertically) {
        photos.forEachIndexed { i, res ->
            val w = if (reduced) 0f else (bob - 0.5f) * (if (i % 2 == 0) 1f else -1f)
            Box(
                Modifier.size(if (i == 2) 104.dp else 86.dp)
                    .graphicsLayer { rotationZ = angles[i] + w * 2f; translationY = (lifts[i] + w * 4f) * density }
                    .softShadow(NkShapes.tile, 10.dp).clip(NkShapes.tile).background(NK.white).padding(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(11.dp)),
            ) { DemoPhoto(res, Modifier.fillMaxSize()) }
        }
    }
}
