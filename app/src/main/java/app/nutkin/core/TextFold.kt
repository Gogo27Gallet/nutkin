package app.nutkin.core

import java.text.Normalizer
import java.util.Locale

/**
 * Forme de comparaison d'un texte pour le tri automatique, toutes langues.
 * - Alphabet latin : minuscules sans accents (é → e, ß → ss, ł → l, ı/İ turcs → i, æ → ae…).
 * - Autres écritures (cyrillique, arabe, grec, devanagari, CJK, hangul, thaï…) : NFKC + minuscules, lettres et
 *   signes combinants gardés (les matras hindi en ont besoin). Arabe : voyelles brèves et tatweel retirés,
 *   alif/yā'/tā' marbūṭa unifiés. Russe : ё → е.
 * - Tout le reste (ponctuation, emoji, symboles) devient une espace.
 * La même fonction sert au vocabulaire et aux légendes : les deux côtés se comparent toujours à l'identique.
 */
object TextFold {

    fun fold(s: String): String {
        if (s.isEmpty()) return ""
        // İ (I point suscrit) et ı (i sans point) : le turc écrit souvent TARİF, kahvaltı
        val pre = Normalizer.normalize(s.replace('İ', 'i').replace('ı', 'i'), Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val out = StringBuilder(pre.length + 8)
        var prevLatin = false
        var i = 0
        while (i < pre.length) {
            val cp = pre.codePointAt(i)
            i += Character.charCount(cp)
            val type = Character.getType(cp)
            if (type == Character.NON_SPACING_MARK.toInt() || type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt()) {
                // accent latin ou voyelle brève arabe : retiré ; matra devanagari, dakuten japonais… : gardé
                val arabicMark = cp in 0x064B..0x065F || cp == 0x0670 || cp in 0x06D6..0x06ED
                if (!prevLatin && !arabicMark && out.isNotEmpty() && out[out.length - 1] != ' ') out.appendCodePoint(cp)
                continue
            }
            if (cp < 0x80) {
                val c = cp.toChar()
                if (c in 'a'..'z' || c in '0'..'9') { out.append(c); prevLatin = true } else { space(out); prevLatin = false }
                continue
            }
            if (!Character.isLetterOrDigit(cp)) { space(out); prevLatin = false; continue }
            val script = Character.UnicodeScript.of(cp)
            if (script == Character.UnicodeScript.LATIN) {
                prevLatin = true
                val special = latinSpecial(cp)
                if (special != null) { out.append(special); continue }
                val d = Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFD)
                for (ch in d) if (ch in 'a'..'z' || ch in '0'..'9') out.append(ch)
                continue
            }
            prevLatin = false
            when (cp) {
                0x0640 -> continue // tatweel
                0x0623, 0x0625, 0x0622, 0x0671 -> out.append('ا') // أ إ آ ٱ → ا
                0x0649 -> out.append('ي') // ى → ي
                0x0629 -> out.append('ه') // ة → ه
                0x0451 -> out.append('е') // ё → е
                else -> out.appendCodePoint(cp)
            }
        }
        return out.toString().trim().replace(spaces, " ")
    }

    private val spaces = Regex(" {2,}")

    private fun space(sb: StringBuilder) { if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ') }

    private fun latinSpecial(cp: Int): String? = when (cp) {
        0x00DF -> "ss" // ß
        0x00E6 -> "ae"; 0x0153 -> "oe"; 0x00F8 -> "o"; 0x0142 -> "l"; 0x0111 -> "d"; 0x00F0 -> "d"; 0x00FE -> "th"
        0x0131 -> "i"; 0x0140 -> "l"; 0x0127 -> "h"; 0x0167 -> "t"
        else -> null
    }

    /** Écritures sans espaces entre les mots (ou à particules collées) : on y cherche des sous-chaînes. */
    fun isSpaceless(cp: Int): Boolean = when (Character.UnicodeScript.of(cp)) {
        Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
        Character.UnicodeScript.HANGUL, Character.UnicodeScript.THAI, Character.UnicodeScript.LAO,
        Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR -> true
        // ー (allongement katakana) est « COMMON »
        else -> cp == 0x30FC
    }

    fun hasSpaceless(s: String): Boolean {
        var i = 0
        while (i < s.length) { val cp = s.codePointAt(i); if (isSpaceless(cp)) return true; i += Character.charCount(cp) }
        return false
    }

    /** Mot entièrement latin (a-z, 0-9) : règles de longueur et de pluriel du français/anglais. */
    fun isAscii(s: String) = s.all { it in 'a'..'z' || it in '0'..'9' || it == ' ' }

    /** Longueur en points de code (un kanji = 1). */
    fun len(s: String) = s.codePointCount(0, s.length)
}
