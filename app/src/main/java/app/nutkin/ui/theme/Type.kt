package app.nutkin.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font as GFont
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.sp
import app.nutkin.R

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

private fun family(name: String, fallback: String, vararg weights: FontWeight): FontFamily {
    val gf = GoogleFont(name)
    return FontFamily(weights.flatMap { w -> listOf(GFont(gf, provider, w), Font(DeviceFontFamilyName(fallback), w)) })
}

val Figtree = family("Figtree", "sans-serif", FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold)
/** Le serif fait la voix de Nutkin : tous les grands titres (hero, titre 1 et 2). Le texte courant reste en Figtree. */
val Fraunces = family("Fraunces", "serif", FontWeight.Bold)
val SymbolsRounded = FontFamily(Font(R.font.material_symbols_rounded))

object NkText {
    val hero = TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.Bold, fontSize = 38.sp, lineHeight = 42.sp, letterSpacing = (-0.9).sp)
    val title1 = TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 35.sp, letterSpacing = (-0.6).sp)
    val title2 = TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 28.sp, letterSpacing = (-0.3).sp)
    val title3 = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 18.sp, lineHeight = 23.sp, letterSpacing = (-0.3).sp)
    val bodyStrong = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = (-0.15).sp)
    val bodyLg = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 24.sp)
    val body = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp)
    val small = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 18.sp)
    val button = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp)
    val label = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.2.sp)
    val stat = TextStyle(fontFamily = Figtree, fontWeight = FontWeight.ExtraBold, fontSize = 56.sp, lineHeight = 56.sp, letterSpacing = (-2).sp)
    val serifTitle = TextStyle(fontFamily = Fraunces, fontWeight = FontWeight.Bold, fontSize = 32.sp, lineHeight = 37.sp, letterSpacing = (-0.5).sp)
}

val NutkinTypography = Typography(
    displayLarge = NkText.hero, displayMedium = NkText.title1, displaySmall = NkText.title2,
    headlineLarge = NkText.title2, headlineMedium = NkText.title2, headlineSmall = NkText.title3,
    titleLarge = NkText.title3, titleMedium = NkText.bodyStrong, titleSmall = NkText.bodyStrong,
    bodyLarge = NkText.bodyLg, bodyMedium = NkText.body, bodySmall = NkText.small,
    labelLarge = NkText.button, labelMedium = NkText.label, labelSmall = NkText.caption,
)
