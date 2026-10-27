package app.nutkin.ui.screens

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
            _state.update { it.copy(message = "Les achats ne sont pas encore branchés dans cette version.") }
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
                else it.copy(busy = false, message = "Aucun achat à restaurer pour ce compte Google Play.")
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
    val perMonth = String.format(Locale.FRANCE, "%.2f", a / 12).replace('.', ',') + " €"
    val m = parsePrice(monthly)
    val pct = if (m != null && m > 0) (100 - a / (m * 12) * 100).toInt() else null
    return "soit $perMonth par mois" to pct?.takeIf { it >= 5 }?.let { "−$it %" }
}

/**
 * Offre. Titre en serif, sticker « 3 jours gratuits », deux plans côte à côte, ce que tu débloques, frise datée de l'essai.
 * Croix visible tout de suite, « Restaurer mes achats » toujours visible, prix et conditions toujours lisibles.
 */
@Composable
fun PaywallScreen(vm: PaywallViewModel, onClose: () -> Unit, onUnlocked: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val name = context.container.prefs.firstName
    val haptics = rememberHaptics()
    LaunchedEffect(state.unlocked) { if (state.unlocked) { haptics.success(); onUnlocked() } }

    val annual = state.offers.firstOrNull { it.plan == Plan.Annual }?.price ?: FALLBACK_ANNUAL
    val monthly = state.offers.firstOrNull { it.plan == Plan.Monthly }?.price ?: FALLBACK_MONTHLY
    val isAnnual = state.selected == Plan.Annual
    val (perMonth, discount) = remember(annual, monthly) { annualMath(annual, monthly) }
    val syncAvailable = remember { context.container.sync.enabled }

    Box(Modifier.fillMaxSize().background(NK.canvas)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = topBarInset(), bottom = 270.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(48.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { LogoMark(36.dp, Modifier.enter(0)) }
                Box(Modifier.size(48.dp)) { NkIconButton("close", "Fermer l'offre", onClose, style = IconButtonStyle.Gray) }
            }
            Text(
                if (name.isBlank()) "Nutkin est gratuit pour tes 30 premières trouvailles" else "$name, Nutkin est gratuit pour tes 30 premières trouvailles",
                style = NkText.body, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(60),
            )
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                RevealText("Garde tout.", NkText.serifTitle, NK.ink, center = true, delayMs = 120, stepMs = 90)
                RevealText("Retrouve tout.", NkText.serifTitle, NK.ink, center = true, delayMs = 330, stepMs = 90)
            }

            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 4.dp).enter(500)) {
                Text("3 jours gratuits", Modifier.rotate(-3f).clip(NkShapes.card).background(NK.green).padding(horizontal = 22.dp, vertical = 12.dp), style = NkText.title2, color = NK.white)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().enter(600)) {
                PlanCard(Modifier.weight(1f), "Annuel", annual, "par an", perMonth ?: "3 jours gratuits", discount, isAnnual) { haptics.tick(); vm.select(Plan.Annual) }
                PlanCard(Modifier.weight(1f), "Mensuel", monthly, "par mois", "sans engagement", null, !isAnnual) { haptics.tick(); vm.select(Plan.Monthly) }
            }

            Timeline(annual, monthly, isAnnual, Modifier.enter(700))
            WhatYouGet(syncAvailable, Modifier.enter(780))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().enter(840)) {
                Perk("Trouvailles sans limite")
                Perk("Toutes sur la carte, toutes rangées toutes seules")
                Perk("Toujours sans compte, sans pub, sur ton téléphone")
            }
            Text(
                "Sans Pro, rien ne disparaît : tes 30 trouvailles, la carte et le tri restent à toi, gratuitement.",
                style = NkText.small, color = NK.muted, textAlign = TextAlign.Center, modifier = Modifier.enter(880),
            )
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(NK.canvas).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = bottomInset()),
            verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.message != null) Text(state.message!!, style = NkText.small, color = NK.red, textAlign = TextAlign.Center)
            Text(
                if (isAnnual) "Rien à payer aujourd'hui" else "Sans engagement, annulable à tout moment",
                style = NkText.label, color = NK.ink,
            )
            NkButton(
                if (isAnnual) "Essayer gratuitement" else "S'abonner", { context.findActivity()?.let(vm::buy) },
                full = true, enabled = !state.busy,
            )
            Text(
                if (isAnnual) "3 jours gratuits, puis $annual par an. Annulable à tout moment dans Google Play."
                else "$monthly par mois. Annulable à tout moment dans Google Play.",
                style = NkText.caption, color = NK.muted, textAlign = TextAlign.Center,
            )
            NkButton("Restaurer mes achats", vm::restore, variant = ButtonVariant.Ghost, size = ButtonSize.Md, enabled = !state.busy)
        }
    }
}

@Composable
private fun Perk(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp).clip(NkShapes.pill).background(NK.accent), contentAlignment = Alignment.Center) { NkIcon("check", size = 15.dp, tint = NK.white) }
        Text(text, style = NkText.bodyStrong, color = NK.ink)
    }
}

/** Frise de l'essai, datée : ce qui se passe aujourd'hui, jusqu'à quand annuler sans payer, quand l'abonnement commence. */
@Composable
private fun Timeline(annualPrice: String, monthlyPrice: String, isAnnual: Boolean, modifier: Modifier = Modifier, today: java.time.LocalDate = java.time.LocalDate.now()) {
    val context = LocalContext.current
    val fmt = remember { java.time.format.DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE) }
    val end = today.plusDays(3)
    val steps = if (isAnnual) listOf(
        "Aujourd'hui" to "Tout est débloqué. Rien à payer.",
        "Jusqu'au ${end.minusDays(1).format(fmt)}" to "Tu changes d'avis ? Annule en deux taps dans Google Play, sans rien payer.",
        "Le ${end.format(fmt)}" to "Fin de l'essai : l'abonnement commence, $annualPrice par an.",
    ) else listOf(
        "Aujourd'hui" to "Tout est débloqué : $monthlyPrice pour le premier mois.",
        "Chaque mois" to "Tu arrêtes quand tu veux dans Google Play.",
    )
    val reduced = LocalReducedMotion.current
    val lit = remember { Animatable(0f) }
    LaunchedEffect(isAnnual) { if (reduced) lit.snapTo(steps.size.toFloat()) else { lit.snapTo(0f); lit.animateTo(steps.size.toFloat(), tween(2_000 + steps.size * 300)) } }
    Column(modifier.fillMaxWidth().clip(NkShapes.card).background(NK.surface).padding(18.dp)) {
        steps.forEachIndexed { i, (title, body) ->
            val on = lit.value >= i + 0.5f
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val c by animateColorAsState(if (on) NK.ink else NK.surfaceDeep, tween(300), label = "dot")
                    Box(Modifier.size(22.dp).clip(NkShapes.pill).background(c), contentAlignment = Alignment.Center) {
                        if (on) NkIcon("check", size = 13.dp, tint = NK.onInk)
                    }
                    if (i < steps.lastIndex) Box(Modifier.width(2.dp).height(40.dp).background(NK.surfaceDeep)) {
                        Box(Modifier.fillMaxWidth().fillMaxHeight((lit.value - i - 0.5f).coerceIn(0f, 1f)).background(NK.ink))
                    }
                }
                Column(Modifier.padding(bottom = 10.dp)) {
                    Text(title, style = NkText.bodyStrong, color = NK.ink)
                    Text(body, style = NkText.small, color = NK.muted)
                }
            }
        }
        if (isAnnual) {
            // Pas de notification (aucune permission demandée) : un rappel dans ton agenda, si tu veux.
            Row(
                Modifier.padding(top = 4.dp).heightIn(min = 48.dp).clip(NkShapes.pill)
                    .clickable(role = Role.Button) { addTrialReminder(context, end.minusDays(1)) }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NkIcon("add", size = 18.dp, tint = NK.accent)
                Text("Me le rappeler dans mon agenda", style = NkText.label, color = NK.accent)
            }
        }
    }
}

/** Ouvre l'agenda avec un rappel la veille de la fin de l'essai (aucune permission : c'est l'agenda qui enregistre). */
private fun addTrialReminder(context: Context, day: java.time.LocalDate) {
    val start = day.atTime(10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    val intent = android.content.Intent(android.content.Intent.ACTION_INSERT)
        .setData(android.provider.CalendarContract.Events.CONTENT_URI)
        .putExtra(android.provider.CalendarContract.Events.TITLE, "Nutkin : l'essai gratuit se termine demain")
        .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, "Pour arrêter sans payer : Google Play > Paiements et abonnements > Abonnements.")
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
        .putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, start + 15 * 60_000)
    runCatching { context.startActivity(intent) }
}

/**
 * Ce que tu débloques, en images : le globe de tes lieux, le tri automatique, et la synchro seulement si elle existe
 * vraiment dans cette version (pas de promesse en l'air).
 */
@Composable
internal fun WhatYouGet(syncAvailable: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Ce que tu gardes, sans limite", style = NkText.title3, color = NK.ink, modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
            FeatureTile("Ta carte", "Chaque lieu épinglé, même après 30", Modifier.weight(1f).fillMaxHeight()) {
                Box(Modifier.size(96.dp).clip(NkShapes.pill).background(NK.black)) {
                    Globe(paywallPins, selectedId = null, onSelect = {}, modifier = Modifier.fillMaxSize(), interactive = false, startLat = 0.75, startLon = 0.05)
                }
            }
            FeatureTile("Tri automatique", "#recette va dans À cuisiner", Modifier.weight(1f).fillMaxHeight()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.height(96.dp).wrapContentHeight()) {
                    Text("#recette", Modifier.clip(NkShapes.pill).background(NK.ink).padding(horizontal = 12.dp, vertical = 5.dp), style = NkText.label, color = NK.onInk)
                    NkIcon("arrow_forward", Modifier.rotate(90f), size = 18.dp, tint = NK.muted)
                    Text("🍝 À cuisiner", Modifier.clip(NkShapes.pill).background(NK.white).padding(horizontal = 12.dp, vertical = 5.dp), style = NkText.label, color = NK.black)
                }
            }
        }
        if (syncAvailable) FeatureTile("Sur tous tes appareils", "Tes trouvailles synchronisées, avec un simple code par e-mail", Modifier.fillMaxWidth(), horizontal = true) {
            Text("📱 ⇄ 💻", style = NkText.title2, modifier = Modifier.semantics { contentDescription = "Téléphone et ordinateur synchronisés" })
        }
    }
}

private val paywallPins = listOf(
    GlobePin(1, 38.72, -9.14, "🧳"), GlobePin(2, 48.86, 2.35, "🍷"), GlobePin(3, 41.90, 12.50, "🍝"), GlobePin(4, 43.48, -1.56, "🏄"),
)

@Composable
private fun FeatureTile(title: String, body: String, modifier: Modifier = Modifier, horizontal: Boolean = false, visual: @Composable () -> Unit) {
    val content: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = NkText.bodyStrong, color = NK.ink)
            Text(body, style = NkText.small, color = NK.muted)
        }
    }
    if (horizontal) Row(
        modifier.clip(NkShapes.card).background(NK.surface).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) { visual(); content() }
    else Column(
        modifier.clip(NkShapes.card).background(NK.surface).padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { Box(Modifier.clearAndSetSemantics { }) { visual() }; Box(Modifier.fillMaxWidth()) { content() } }
}

@Composable
private fun PlanCard(modifier: Modifier, title: String, price: String, period: String, detail: String, badge: String?, selected: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val border by animateColorAsState(if (selected) NK.accent else Color.Transparent, tween(180), label = "plan")
    val tone by animateColorAsState(if (selected) NK.accentSoft.copy(alpha = 0.5f) else NK.surface, tween(180), label = "plan-tone")
    Box(modifier) {
        Column(
            Modifier.padding(top = 10.dp).fillMaxWidth().pressScale(source, 0.97f).clip(NkShapes.card).background(tone)
                .border(2.dp, border, NkShapes.card)
                .clickable(source, null, role = Role.RadioButton, onClick = onClick).semantics { this.selected = selected }.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, style = NkText.label, color = NK.muted)
            Spacer(Modifier.height(6.dp))
            Text(price, style = NkText.title2, color = NK.ink)
            Text(period, style = NkText.small, color = NK.muted)
            Spacer(Modifier.height(6.dp))
            Text(detail, style = NkText.caption, color = if (selected) NK.accent else NK.muted)
        }
        if (badge != null) Text(
            badge, Modifier.align(Alignment.TopEnd).padding(end = 12.dp).clip(NkShapes.pill).background(NK.ink).padding(horizontal = 10.dp, vertical = 3.dp),
            style = NkText.caption, color = NK.onInk,
        )
    }
}
