package app.nutkin.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import app.nutkin.ui.components.LocalReducedMotion
import app.nutkin.ui.components.prefersReducedMotion

private fun scheme(light: Boolean) = (if (light) lightColorScheme() else darkColorScheme()).copy(
    primary = NK.ink, onPrimary = NK.onInk,
    background = NK.canvas, onBackground = NK.ink,
    surface = NK.canvas, onSurface = NK.ink,
    surfaceVariant = NK.surface, onSurfaceVariant = NK.muted,
    outline = NK.faint, outlineVariant = NK.line,
)

object NkShapes {
    val pill = CircleShape
    val card = RoundedCornerShape(20.dp)
    val tile = RoundedCornerShape(14.dp)
    val thumb = RoundedCornerShape(16.dp)
    val sheet = RoundedCornerShape(28.dp)
    val sheetTop = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
}

val NutkinShapes = Shapes(
    small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp), extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Thème de l'app. Suit le réglage « Apparence » ([NK.mode]) et le mode sombre du téléphone, change à chaud
 * (sans redémarrer) et accorde la fenêtre : icônes de la barre d'état et de navigation, fond sous le contenu.
 * [paintWindow] = false pour une fenêtre translucide (feuille de partage posée sur une autre app).
 */
@Composable
fun NutkinTheme(paintWindow: Boolean = true, content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val reduced = androidx.compose.runtime.remember(context) { context.prefersReducedMotion() }
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    androidx.compose.runtime.SideEffect { if (NK.systemDark != systemDark) NK.systemDark = systemDark }
    val light = NK.light
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) androidx.compose.runtime.SideEffect {
        val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
        val c = androidx.core.view.WindowCompat.getInsetsController(window, view)
        c.isAppearanceLightStatusBars = light
        c.isAppearanceLightNavigationBars = light
        if (paintWindow) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(NK.canvas.toArgb()))
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalReducedMotion provides reduced) {
        MaterialTheme(colorScheme = scheme(light), typography = NutkinTypography, shapes = NutkinShapes, content = content)
    }
}

/** À appeler au début de chaque activité, avant setContent : pose le mode choisi et l'état du téléphone, sans image de transition. */
object Theming {
    fun init(activity: android.app.Activity) {
        NK.mode = app.nutkin.ui.UiPrefs.get(activity).themeMode
        NK.systemDark = (activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    /**
     * Android 12+ : l'écran de démarrage suit aussi un choix explicite (Clair / Sombre). Avant, il suit le téléphone
     * (values-night) et l'app se met au bon thème dès la première image.
     */
    fun applyNightMode(context: android.content.Context, mode: ThemeMode) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        runCatching {
            val ui = context.getSystemService(android.app.UiModeManager::class.java) ?: return
            ui.setApplicationNightMode(
                when (mode) {
                    ThemeMode.Light -> android.app.UiModeManager.MODE_NIGHT_NO
                    ThemeMode.Dark -> android.app.UiModeManager.MODE_NIGHT_YES
                    ThemeMode.System -> android.app.UiModeManager.MODE_NIGHT_AUTO
                },
            )
        }
    }
}
