package app.nutkin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.nutkin.ui.components.Globe
import app.nutkin.ui.components.GlobePin
import app.nutkin.ui.components.LandData
import app.nutkin.ui.components.LandProjector
import app.nutkin.ui.screens.HomeScreen
import app.nutkin.ui.screens.OnboardingScreen
import app.nutkin.ui.theme.NK
import app.nutkin.ui.theme.NutkinTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * Régression : « ça bug pour passer du globe à la bibliothèque ». On part de la page du globe (tour automatique en
 * cours), on va jusqu'à l'offre, on la ferme, et on doit arriver une seule fois dans la bibliothèque, sans exception.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w393dp-h852dp-xxhdpi", application = NutkinApp::class)
class OnboardingFlowTest {
    @get:Rule val rule = createComposeRule()

    private val container get() = (RuntimeEnvironment.getApplication() as NutkinApp).container

    private fun step(ms: Long, times: Int = 1) = repeat(times) {
        ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        rule.mainClock.advanceTimeBy(ms)
        ShadowLooper.idleMainLooper()
    }

    private fun click(text: String) {
        rule.onAllNodesWithText(text).onFirst().performClick()
        step(400, 6)
    }

    @Test fun globe_to_library() {
        container.prefs.firstName = "Léa"
        container.prefs.goals = setOf("cuisine", "escapades")
        NK.light = true
        var doneCalls = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NutkinTheme {
                var done by remember { mutableStateOf(false) }
                Box(Modifier.fillMaxSize().background(NK.canvas)) {
                    if (!done) OnboardingScreen(onDone = { doneCalls++; done = true; NK.light = false }, startPage = 6)
                    else HomeScreen({}, {}, {}, {}, {}, {})
                }
            }
        }
        // le tour du globe vise plusieurs épingles
        step(500, 16)
        click("Continuer")                  // globe → autorisations
        step(800)
        click("Continuer")                  // → je range tes premières vidéos
        // les vignettes se décodent sur un vrai fil d'arrière-plan : on laisse passer du vrai temps entre les pas
        repeat(24) { Thread.sleep(100); step(500) }   // les vidéos volent vers leurs playlists (4,5 s), puis « Continuer » apparaît
        click("Continuer")                  // → offre
        rule.onAllNodesWithContentDescription("Fermer l'offre").onFirst().performClick()
        // double appui : on ne doit sortir qu'une fois
        runCatching { rule.onAllNodesWithContentDescription("Fermer l'offre").onFirst().performClick() }
        step(500, 8)
        assertEquals(1, doneCalls)
        assertTrue(container.prefs.onboardingDone)
        // l'accueil est là (la section « Bibliothèque » est plus bas, hors de l'écran : on vise le champ de recherche du haut)
        rule.onAllNodesWithText("Les dernières").onFirst().assertExists()
        // plus aucun globe à l'écran : le tour est bien arrêté
        assertEquals(0, rule.onAllNodesWithContentDescription("Globe avec tes lieux. Glisse pour le faire tourner.").fetchSemanticsNodes().size)
    }

    /** Beaucoup d'épingles, rotation et visée : ça doit rester dessinable (épingles plafonnées, pas d'exception). */
    @Test fun globe_many_pins_and_pause() {
        val pins = List(2_000) { GlobePin(it.toLong(), -60.0 + (it % 120), -170.0 + (it * 7 % 340), if (it % 2 == 0) "🍝" else "📍") }
        var paused by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent { NutkinTheme { Globe(pins, selectedId = 5, onSelect = {}, focus = app.nutkin.ui.components.GlobeFocus(38.7, -9.1), paused = paused) } }
        step(100, 20)
        paused = true
        step(100, 10)
        paused = false
        step(100, 10)
    }

    @Test fun land_projection_reuses_buffers() {
        val land = LandData.load(RuntimeEnvironment.getApplication())
        assertTrue("points de terre chargés", land.size > 10_000)
        val p = LandProjector(land)
        p.project(0.45f, 0.1f, 500f, 500f, 400f)
        val visible = (p.brightCount + p.dimCount) / 2
        // un hémisphère : à peu près la moitié des points
        assertTrue(visible in p.n / 5..p.n * 4 / 5)
        val buf = p.bright
        p.project(0.2f, 2.0f, 500f, 500f, 400f)
        assertTrue("mêmes tampons d'une image à l'autre", buf === p.bright)
    }
}
