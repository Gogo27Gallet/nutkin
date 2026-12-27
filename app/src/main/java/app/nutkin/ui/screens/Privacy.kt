package app.nutkin.ui.screens

import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.LinkAnnotation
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

/** « En continuant, tu acceptes… » : une ligne, les deux textes à un toucher. */
@Composable
internal fun AcceptLine(modifier: Modifier = Modifier) {
    val link = TextLinkStyles(SpanStyle(color = NK.ink2, textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            append(tr("En continuant, tu acceptes les ", "By continuing, you accept the "))
            withLink(LinkAnnotation.Url(Legal.terms, link)) { append(tr("Conditions", "Terms")) }
            append(tr(" et la ", " and the "))
            withLink(LinkAnnotation.Url(Legal.privacy, link)) { append(tr("Politique de confidentialité", "Privacy Policy")) }
            append(".")
        },
        modifier.fillMaxWidth().padding(horizontal = 8.dp), style = NkText.caption, color = NK.muted, textAlign = TextAlign.Center,
    )
}

/**
 * Accepter en continuant : les mesures d'audience anonymes, décrites dans la politique, démarrent ; elles se coupent
 * dans Profil. Un refus déjà donné reste un refus.
 */
internal fun acceptTerms() {
    if (Analytics.consent.value == null) Analytics.setConsent(true)
}

/** D'où tu viens et ton code. */
@Composable
internal fun AboutPage(onNext: () -> Unit) {
    var source by remember { mutableStateOf(Analytics.source) }
    var code by remember { mutableStateOf(Analytics.ref) }
    fun done() {
        Analytics.source = source
        Telemetry.refCode(code)?.let { Analytics.ref = it }
        onNext()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(tr("Comment tu as connu Nutkin ?", "How did you hear about Nutkin?"), style = NkText.title1, color = NK.ink)
            val card = NK.surface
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
        }
        Box(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp, bottom = bottomInset())) { NkButton(tr("Continuer", "Continue"), ::done, full = true) }
    }
}
