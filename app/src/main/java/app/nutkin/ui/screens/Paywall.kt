package app.nutkin.ui.screens

import app.nutkin.core.tr
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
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

/** La carte blanche à ombre douce, comme `card()` sur iPhone. */
@Composable
private fun Modifier.paywallCard(): Modifier =
    (if (NK.light) softShadow(NkShapes.card, 6.dp) else this).clip(NkShapes.card).background(if (NK.light) NK.white else NK.surface)

/**
 * Offre, la même que sur iPhone : le logo entouré de tes envies, le titre, Gratuit contre Pro, les deux offres,
 * l'essai en trois temps, et le bouton collé en bas avec « Restaurer » et les conditions.
 */
@Composable
fun PaywallScreen(vm: PaywallViewModel, onClose: () -> Unit, onUnlocked: () -> Unit, from: String = "app") {
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.nutkin.data.Analytics.log("paywall_viewed", "from" to from) }
    val context = LocalContext.current
    val haptics = rememberHaptics()
    LaunchedEffect(state.unlocked) { if (state.unlocked) { haptics.success(); onUnlocked() } }

    val annual = state.offers.firstOrNull { it.plan == Plan.Annual }?.price ?: FALLBACK_ANNUAL
    val monthly = state.offers.firstOrNull { it.plan == Plan.Monthly }?.price ?: FALLBACK_MONTHLY
    val isAnnual = state.selected == Plan.Annual
    val ready = remember { context.container.billing.isConfigured }
    // les envies choisies à l'accueil, reprises dans le titre
    val goals = remember {
        app.nutkin.core.DefaultCollections.goals.filter { it.key in context.container.prefs.goals }.take(2)
            .joinToString(tr(" et ", " and ")) { it.name }
    }
    val headline = if (from == "onboarding" && goals.isNotEmpty()) tr("$goals : garde tout, sans compter", "$goals: keep it all, no counting")
    else tr("Garde tout, sans limite", "Keep it all, no limits")

    Column(Modifier.fillMaxSize().background(NK.canvas)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = topBarInset())) {
            NkIconButton("close", tr("Fermer l'offre", "Close the offer"), onClose, style = IconButtonStyle.White)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            EmojiHero(180.dp)
            Text(headline, Modifier.semantics { heading() }, style = NkText.title1, color = NK.ink, textAlign = TextAlign.Center)
            FreeVsPro()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PlanCard(tr("Annuel", "Yearly"), annual, tr("3 jours gratuits", "3 days free"), isAnnual, Modifier.weight(1f)) { vm.select(Plan.Annual) }
                PlanCard(tr("Mensuel", "Monthly"), monthly, tr("Sans engagement", "No commitment"), !isAnnual, Modifier.weight(1f)) { vm.select(Plan.Monthly) }
            }
            if (isAnnual) TrialSteps()
            Text(
                tr("Sans Pro, tout reste à toi : tes trouvailles, la carte et le tri automatique.", "Without Pro it's all still yours: your finds, the map and auto-sorting."),
                style = NkText.small, color = NK.muted, textAlign = TextAlign.Center,
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = bottomInset()),
            verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.message != null) Text(state.message!!, style = NkText.small, color = NK.red, textAlign = TextAlign.Center)
            NkButton(
                if (isAnnual) tr("Essayer 3 jours gratuits", "Try 3 days free") else tr("Passer à Pro", "Go Pro"), { context.findActivity()?.let(vm::buy) },
                full = true, enabled = ready && !state.busy,
            )
            if (!ready) Text(tr("Achats pas encore activés dans cette version.", "Purchases aren't enabled in this version yet."), style = NkText.caption, color = NK.muted)
            Text(
                if (isAnnual) tr("Puis $annual par an, renouvelé automatiquement. Annulable à tout moment dans Google Play.", "Then $annual per year, renews automatically. Cancel anytime in Google Play.")
                else tr("$monthly par mois, renouvelé automatiquement. Annulable à tout moment dans Google Play.", "$monthly per month, renews automatically. Cancel anytime in Google Play."),
                style = NkText.caption, color = NK.muted, textAlign = TextAlign.Center,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Text(
                    tr("Restaurer", "Restore"),
                    Modifier.clip(NkShapes.pill).clickable(role = Role.Button, enabled = !state.busy, onClick = vm::restore).padding(vertical = 10.dp),
                    style = NkText.label, color = NK.accent,
                )
                listOf(tr("Conditions", "Terms") to app.nutkin.core.Legal.terms, tr("Confidentialité", "Privacy") to app.nutkin.core.Legal.privacy).forEach { (label, url) ->
                    Text(
                        label,
                        Modifier.clip(NkShapes.pill).clickable(role = Role.Button) {
                            runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
                        }.padding(vertical = 10.dp),
                        style = NkText.label, color = NK.accent,
                    )
                }
            }
        }
    }
}

/** L'essai en trois temps. */
@Composable
private fun TrialSteps() {
    val steps = listOf(
        Triple("🔓", tr("Aujourd'hui", "Today"), tr("Tout est débloqué, rien à payer", "Everything unlocked, nothing to pay")),
        Triple("🔔", tr("Dans 2 jours", "In 2 days"), tr("Dernier jour pour annuler sans payer", "Last day to cancel for free")),
        Triple("⭐", tr("Dans 3 jours", "In 3 days"), tr("L'abonnement commence, sauf si tu as annulé", "The subscription starts unless you cancelled")),
    )
    Column(Modifier.fillMaxWidth().paywallCard().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(tr("Comment marche l'essai", "How the trial works"), style = NkText.bodyStrong, color = NK.ink)
        steps.forEach { (emoji, title, body) ->
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(emoji, fontSize = 20.sp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = NkText.label, color = NK.ink)
                    Text(body, style = NkText.small, color = NK.muted)
                }
            }
        }
    }
}

/** Gratuit ou Pro, côte à côte : seulement ce qui change vraiment, puis ce qui reste offert. */
@Composable
private fun FreeVsPro() {
    val rows = listOf(
        Triple(tr("Trouvailles", "Finds"), "$FREE_LIMIT", "∞"),
        Triple(tr("Import TikTok, Insta…", "TikTok, Insta… import"), "${app.nutkin.data.Importer.FREE_IMPORT}", "∞"),
        Triple(tr("Carte et globe", "Map and globe"), "✓", "✓"),
        Triple(tr("Tri automatique", "Auto-sorting"), "✓", "✓"),
    )
    Column(Modifier.fillMaxWidth().paywallCard().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp).clearAndSetSemantics { }) {
            Spacer(Modifier.weight(1f))
            Text(tr("Gratuit", "Free"), Modifier.width(60.dp), style = NkText.label, color = NK.muted, textAlign = TextAlign.Center)
            Text("Pro", Modifier.width(44.dp), style = NkText.label, color = NK.accent, textAlign = TextAlign.Center)
        }
        rows.forEach { (label, free, pro) ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = tr("$label : gratuit $free, Pro $pro", "$label: free $free, Pro $pro") },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, Modifier.weight(1f), style = NkText.body, color = NK.ink)
                Text(free, Modifier.width(60.dp), style = NkText.bodyStrong, color = NK.muted, textAlign = TextAlign.Center)
                Text(pro, Modifier.width(44.dp), style = NkText.bodyStrong, color = NK.accent, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Une offre : le prix en grand, la coche quand elle est choisie. */
@Composable
private fun PlanCard(title: String, price: String, note: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
    val tone by animateColorAsState(if (selected) NK.accent.copy(alpha = 0.12f) else if (NK.light) NK.white else NK.surface, tween(180), label = "plan-tone")
    Column(
        modifier.clip(shape).background(tone).border(2.dp, if (selected) NK.accent else NK.accent.copy(alpha = 0f), shape)
            .clickable(role = Role.RadioButton) { haptics.tick(); onClick() }.semantics { this.selected = selected }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = NkText.label, color = NK.ink)
            Box(
                Modifier.size(20.dp).clip(NkShapes.pill).background(if (selected) NK.accent else NK.accent.copy(alpha = 0f))
                    .border(2.dp, NK.accent, NkShapes.pill),
                contentAlignment = Alignment.Center,
            ) { if (selected) NkIcon("check", size = 13.dp, tint = NK.white) }
        }
        Text(price, style = NkText.title2, color = NK.ink, maxLines = 1)
        Text(note, style = NkText.caption, color = NK.muted)
    }
}
