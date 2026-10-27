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
fun PaywallScreen(vm: PaywallViewModel, onClose: () -> Unit, onUnlocked: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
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

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = topBarInset(), bottom = 210.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Nutkin Pro", Modifier.weight(1f).padding(start = 4.dp), style = NkText.label, color = NK.accent)
                NkIconButton("close", tr("Fermer l'offre", "Close the offer"), onClose, style = IconButtonStyle.Gray)
            }

            // rien rangé encore (fin d'onboarding) : un anneau vide ne dit rien, on montre plutôt des trouvailles
            if (count == 0) WelcomeStack(Modifier.fillMaxWidth(0.95f).enter(60))
            else UsageRing(count, Modifier.enter(60))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RevealText(
                    if (name.isBlank()) tr("Garde tout. Sans limite.", "Keep everything. No limits.") else tr("$name, garde tout. Sans limite.", "$name, keep everything. No limits."),
                    NkText.title1, NK.ink, center = true, delayMs = 120, stepMs = 70,
                )
                Text(
                    when {
                        left == 0 -> tr("Tu as rempli tes $FREE_LIMIT trouvailles gratuites. Rien ne disparaît : Pro ouvre juste la suite.", "You've filled your $FREE_LIMIT free finds. Nothing disappears: Pro just opens up what's next.")
                        count == 0 -> tr("Les $FREE_LIMIT premières trouvailles sont offertes. Pro enlève la limite, pour toujours.", "Your first $FREE_LIMIT finds are free. Pro removes the limit, for good.")
                        else -> tr("Encore $left ${if (left > 1) "trouvailles gratuites" else "trouvaille gratuite"}. Avec Pro, plus jamais de compteur.", "$left free ${if (left == 1) "find" else "finds"} left. With Pro, no more counting.")
                    },
                    style = NkText.body, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(380),
                )
            }

            WhatYouGet(syncAvailable, Modifier.enter(480))

            Column(Modifier.fillMaxWidth().enter(600), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PlanRow(
                    tr("Annuel", "Yearly"), annual, tr("par an", "per year"), perMonth, badge = discount?.let { tr("$it · Le plus choisi", "$it · Most popular") } ?: tr("Le plus choisi", "Most popular"),
                    note = tr("3 jours gratuits", "3 days free"), selected = isAnnual,
                ) { haptics.tick(); vm.select(Plan.Annual) }
                PlanRow(tr("Mensuel", "Monthly"), monthly, tr("par mois", "per month"), tr("Sans engagement", "No commitment"), badge = null, note = null, selected = !isAnnual) { haptics.tick(); vm.select(Plan.Monthly) }
            }

            if (isAnnual) TrialSteps(annual, Modifier.enter(700))
            Text(
                tr("Sans Pro, tout reste à toi : tes trouvailles, la carte et le tri automatique, gratuitement.", "Without Pro, it's all still yours: your finds, the map and auto-sorting, for free."),
                style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(760),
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
            NkButton(
                if (isAnnual) tr("Essayer 3 jours gratuits", "Try 3 days free") else tr("Passer à Pro", "Go Pro"), { haptics.tick(); context.findActivity()?.let(vm::buy) },
                full = true, enabled = !state.busy, trailingIcon = "arrow_forward",
            )
            Text(
                if (isAnnual) tr("Rien à payer aujourd'hui. Puis $annual par an, annulable à tout moment dans Google Play.", "Nothing to pay today. Then $annual per year, cancel anytime in Google Play.")
                else tr("$monthly par mois, sans engagement. Annulable à tout moment dans Google Play.", "$monthly per month, no commitment. Cancel anytime in Google Play."),
                style = NkText.caption, color = NK.muted, textAlign = TextAlign.Center,
            )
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

/** Une offre : rond de sélection, nom, prix ; l'étiquette orange au-dessus pour l'annuelle. */
@Composable
private fun PlanRow(title: String, price: String, period: String, detail: String?, badge: String?, note: String?, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val border by animateColorAsState(if (selected) NK.accent else NK.line, tween(180), label = "plan")
    val tone by animateColorAsState(if (selected) NK.accentSoft.copy(alpha = 0.6f) else NK.paper, tween(180), label = "plan-tone")
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(top = if (badge != null) 12.dp else 0.dp).fillMaxWidth().pressScale(source, 0.98f).clip(NkShapes.card).background(tone)
                .border(if (selected) 2.dp else 1.dp, border, NkShapes.card)
                .clickable(source, null, role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(24.dp).clip(NkShapes.pill).background(if (selected) NK.accent else Color.Transparent)
                    .border(2.dp, if (selected) NK.accent else NK.faint, NkShapes.pill),
                contentAlignment = Alignment.Center,
            ) { if (selected) NkIcon("check", size = 15.dp, tint = NK.white) }
            Column(Modifier.weight(1f)) {
                Text(title, style = NkText.bodyStrong, color = NK.ink)
                if (detail != null) Text(detail, style = NkText.small, color = NK.muted)
                if (note != null) Text(note, style = NkText.small, color = NK.accent)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(price, style = NkText.title3, color = NK.ink)
                Text(period, style = NkText.small, color = NK.muted)
            }
        }
        if (badge != null) Text(
            badge, Modifier.align(Alignment.TopStart).padding(start = 16.dp).clip(NkShapes.pill).background(NK.accent).padding(horizontal = 10.dp, vertical = 3.dp),
            style = NkText.caption, color = NK.white,
        )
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
