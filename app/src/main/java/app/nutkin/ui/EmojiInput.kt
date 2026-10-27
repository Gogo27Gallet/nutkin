package app.nutkin.ui

import app.nutkin.core.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nutkin.core.DefaultCollections
import app.nutkin.ui.components.NkIcon
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NkShapes
import app.nutkin.ui.theme.NkText

/**
 * Premier emoji d'un texte tapé ou collé (un « graphème » entier : drapeaux, peaux, familles ZWJ, keycaps).
 * Les lettres, chiffres, espaces et ponctuation sont ignorés. null s'il n'y en a aucun.
 */
fun firstEmoji(text: String): String? {
    if (text.isEmpty()) return null
    val it = java.text.BreakIterator.getCharacterInstance()
    it.setText(text)
    var start = it.first()
    var end = it.next()
    while (end != java.text.BreakIterator.DONE) {
        val g = text.substring(start, end)
        if (isEmojiCluster(g)) return g
        start = end; end = it.next()
    }
    return null
}

private fun isEmojiCluster(g: String): Boolean {
    val cps = g.codePoints().toArray()
    if (cps.isEmpty()) return false
    if (cps.contains(0x20E3)) return true // keycap 1️⃣ #️⃣
    val c = cps[0]
    if (Character.isLetterOrDigit(c) || Character.isWhitespace(c)) return false
    if (c >= 0x1F000) return true                       // pictogrammes, visages, drapeaux (indicateurs régionaux)
    if (c in 0x2600..0x27BF || c in 0x2B00..0x2BFF || c in 0x2300..0x23FF) return true // ☕ ✨ ⭐ ⌚
    if (Character.getType(c) == Character.OTHER_SYMBOL.toInt() && cps.contains(0xFE0F)) return true // ©️ ™️ ↗️
    return false
}

/** BreakIterator du JDK ne regroupe pas toujours les séquences ZWJ : on recolle ce qui suit un ZWJ ou un sélecteur. */
internal fun firstEmojiFull(text: String): String? {
    val first = firstEmoji(text) ?: return null
    val i = text.indexOf(first)
    var j = i + first.length
    while (j < text.length) {
        val cp = text.codePointAt(j)
        val n = Character.charCount(cp)
        when {
            cp == 0x200D && j + n < text.length -> { val next = text.codePointAt(j + n); j += n + Character.charCount(next) }
            cp == 0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F -> j += n
            else -> break
        }
    }
    return text.substring(i, j)
}

/**
 * Choix de l'emoji d'une playlist : les propositions, plus une tuile « + » qui ouvre le clavier pour taper ou coller
 * le tien (seul le premier emoji est gardé, les lettres sont ignorées).
 */
@Composable
fun EmojiChooser(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier, tone: androidx.compose.ui.graphics.Color = NK.surface) {
    val proposals = DefaultCollections.emojiChoices
    val custom = selected.takeIf { it.isNotEmpty() && it !in proposals }
    var typing by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "own") {
                val on = typing || custom != null
                Box(
                    Modifier.size(52.dp).clip(NkShapes.tile).background(if (custom != null) NK.ink else tone)
                        .border(1.5.dp, if (on) NK.accent else NK.line, NkShapes.tile)
                        .clickable(role = Role.Button, onClickLabel = tr("Taper ton emoji", "Type your emoji")) { typing = true }
                        .semantics { contentDescription = if (custom != null) tr("Ton emoji : $custom", "Your emoji: $custom") else tr("Ton emoji", "Your emoji") },
                    contentAlignment = Alignment.Center,
                ) {
                    if (custom != null) Text(custom, style = NkText.title3) else NkIcon("add", size = 24.dp, tint = NK.ink)
                }
            }
            items(proposals) { em ->
                val on = em == selected
                Box(
                    Modifier.size(52.dp).clip(NkShapes.tile).background(if (on) NK.ink else tone)
                        .clickable(role = Role.RadioButton) { onSelect(em); typing = false }.semantics { this.selected = on },
                    contentAlignment = Alignment.Center,
                ) { Text(em, style = NkText.title3) }
            }
        }
        if (typing) {
            var raw by remember { mutableStateOf("") }
            LaunchedEffect(Unit) { focus.requestFocus() }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(NkShapes.pill).background(tone).border(1.5.dp, NK.ink, NkShapes.pill).padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(tr("Ton emoji", "Your emoji"), style = NkText.label, color = NK.muted)
                BasicTextField(
                    raw,
                    { v ->
                        // on ne garde que le premier emoji : « Noël 🎄 » donne 🎄, « abc » ne donne rien
                        val e = firstEmojiFull(v)
                        raw = e.orEmpty()
                        if (e != null) onSelect(e)
                    },
                    Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = tr("Tape ou colle un emoji", "Type or paste an emoji") },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 24.sp, color = NK.ink, textAlign = TextAlign.Start),
                    cursorBrush = SolidColor(NK.accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    decorationBox = { inner -> Box { if (raw.isEmpty()) Text(tr("Tape ou colle un emoji", "Type or paste an emoji"), style = NkText.body, color = NK.faint); inner() } },
                )
            }
        }
    }
}
