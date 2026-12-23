package app.nutkin.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.R
import app.nutkin.core.tr
import app.nutkin.ui.components.rememberHaptics
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

@Composable
internal fun GoogleG(size: Dp = 20.dp) = Image(painterResource(R.drawable.ic_google_g), null, Modifier.size(size))

/** Le bouton blanc avec le « G » de Google. */
@Composable
internal fun GoogleWhiteButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val haptics = rememberHaptics()
    Row(
        modifier.fillMaxWidth().height(54.dp).clip(NkShapes.pill).background(Color.White)
            .border(1.dp, Color(0x1F000000), NkShapes.pill)
            .clickable(role = Role.Button) { haptics.tick(); onClick() },
        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        GoogleG()
        Text(label, style = NkText.button, color = Color(0xFF1F1F1F))
    }
}

/** Avant l'écran de Google, dont le texte fait peur : ce que Nutkin peut voir, et ce qu'il ne peut pas. */
@Composable
internal fun DriveExplainer(onDismiss: () -> Unit, onContinue: () -> Unit) {
    app.nutkin.ui.NkSheet(onDismiss = onDismiss) {
        Text(tr("Une copie dans ton Drive", "A copy in your Drive"), Modifier.semantics { heading() }, style = NkText.title2, color = NK.ink)
        listOf(
            Triple("🙅", tr("Aucun compte à créer", "No account to create"), tr("Google sert seulement à garder ta sauvegarde chez toi.", "Google is only used to keep your backup with you.")),
            Triple("🔒", tr("Nutkin ne voit que son dossier", "Nutkin only sees its own folder"), tr("Pas tes photos, tes documents ni tes mails.", "Not your photos, documents or emails.")),
            Triple("👋", tr("Ton nom et ton adresse", "Your name and address"), tr("Juste pour te saluer et montrer quel Drive est branché.", "Only to greet you and show which Drive is connected.")),
        ).forEach { (emoji, title, body) ->
            Row(Modifier.semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(emoji, fontSize = 22.sp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = NkText.bodyStrong, color = NK.ink)
                    Text(body, style = NkText.small, color = NK.muted)
                }
            }
        }
        Text(
            tr("Google va te demander d'autoriser Nutkin : c'est pour ce dossier. Tu peux arrêter quand tu veux dans Moi.", "Google will ask you to allow Nutkin: that's for this folder. You can stop any time in Me."),
            style = NkText.small, color = NK.muted,
        )
        GoogleWhiteButton(tr("Continuer vers Google", "Continue to Google"), onClick = onContinue)
        Text(
            tr("Pas maintenant", "Not now"),
            Modifier.fillMaxWidth().clip(NkShapes.pill).clickable(role = Role.Button, onClick = onDismiss).padding(vertical = 10.dp),
            style = NkText.label, color = NK.muted, textAlign = TextAlign.Center,
        )
    }
}
