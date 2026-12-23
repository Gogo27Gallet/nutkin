package app.nutkin.ui.screens

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.nutkin.core.Legal
import app.nutkin.core.Telemetry
import app.nutkin.core.tr
import app.nutkin.data.Analytics
import app.nutkin.ui.components.*
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

private val sources get() = listOf(
    "tiktok" to "TikTok", "instagram" to "Instagram", "youtube" to "YouTube",
    "friend" to tr("Un proche", "A friend"), "store" to "Play Store", "other" to tr("Autre", "Other"),
)

@Composable
internal fun LegalLinks(modifier: Modifier = Modifier, start: Boolean = false) {
    val context = LocalContext.current
    fun open(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    Row(modifier.fillMaxWidth(), horizontalArrangement = if (start) Arrangement.spacedBy(20.dp) else Arrangement.Center) {
        listOf(tr("Conditions", "Terms") to Legal.terms, tr("Confidentialité", "Privacy") to Legal.privacy).forEach { (label, url) ->
            Text(
                label,
                Modifier.clip(NkShapes.pill).clickable(role = Role.Button) { open(url) }.padding(horizontal = if (start) 0.dp else 12.dp, vertical = 10.dp),
                style = NkText.label, color = NK.accent,
            )
        }
    }
}

/** Les deux réponses ont la même taille et le même poids : refuser est aussi facile qu'accepter. */
@Composable
private fun ConsentAnswers(onAnswer: (Boolean) -> Unit) {
    val haptics = app.nutkin.ui.components.rememberHaptics()
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        NkButton(tr("D'accord", "OK"), { onAnswer(true) }, full = true)
        Row(
            Modifier.clip(NkShapes.pill).clickable(role = Role.Button) { haptics.tick(); onAnswer(false) }.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(14.dp).border(1.5.dp, NK.muted, RoundedCornerShape(4.dp)))
            Text(tr("Continuer sans statistiques", "Continue without statistics"), style = NkText.small, color = NK.muted)
        }
    }
}

private val consentText get() = tr(
    "Écrans ouverts, temps passé, boutons utilisés, langue et provenance, sous un numéro au hasard. Jamais tes liens, titres ou lieux. Modifiable dans Moi.",
    "Screens opened, time spent, buttons used, language and how you found us, under a random number. Never your links, titles or places. You can change this in Me.",
)

/** D'où tu viens, ton code, puis la question des statistiques (qui fait passer à la suite). */
@Composable
internal fun AboutPage(onNext: () -> Unit) {
    var source by remember { mutableStateOf(Analytics.source) }
    var code by remember { mutableStateOf(Analytics.ref) }
    fun answer(yes: Boolean) {
        Analytics.source = source
        Telemetry.refCode(code)?.let { Analytics.ref = it }
        Analytics.setConsent(yes)
        onNext()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("Comment tu as connu Nutkin ?", "How did you hear about Nutkin?"), style = NkText.title1, color = NK.ink)
            val card = if (NK.light) NK.white else NK.surface
            val haptics = rememberHaptics()
            // trois par ligne, des pastilles blanches : la même grille que sur iPhone
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.chunked(3).forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line.forEach { (key, label) ->
                            val on = source == key
                            Box(
                                Modifier.weight(1f).height(44.dp).clip(NkShapes.pill).background(if (on) NK.accent else card)
                                    .clickable(role = Role.RadioButton) { haptics.tick(); source = if (on) "" else key }.semantics { selected = on },
                                contentAlignment = Alignment.Center,
                            ) { Text(label, style = NkText.label, color = if (on) NK.white else NK.ink, maxLines = 1) }
                        }
                    }
                }
            }
            NkField(code, { code = it.take(20) }, tr("Tu as un code ? (facultatif)", "Got a code? (optional)"), label = tr("Code", "Code"), tone = card)
            Column(Modifier.fillMaxWidth().clip(NkShapes.card).background(card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Tu nous aides à améliorer Nutkin ?", "Help us improve Nutkin?"), style = NkText.bodyStrong, color = NK.ink)
                Text(consentText, style = NkText.small, color = NK.muted)
                LegalLinks(start = true)
            }
        }
        Box(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp, bottom = bottomInset())) { ConsentAnswers(::answer) }
    }
}

/** Pour ceux qui avaient Nutkin avant que la question existe. */
@Composable
internal fun ConsentSheet() {
    val consent by Analytics.consent.collectAsStateWithLifecycle()
    var dismissed by remember { mutableStateOf(false) }
    if (consent != null || dismissed) return
    app.nutkin.ui.NkSheet(onDismiss = { dismissed = true }) {
        Text(tr("Tu nous aides à améliorer Nutkin ?", "Help us improve Nutkin?"), style = NkText.title2, color = NK.ink)
        Text(consentText, style = NkText.body, color = NK.muted)
        LegalLinks()
        ConsentAnswers { Analytics.setConsent(it) }
    }
}
