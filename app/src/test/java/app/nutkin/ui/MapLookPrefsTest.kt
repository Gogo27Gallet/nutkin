package app.nutkin.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.nutkin.ui.map.MapLook
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Réglage « Carte : Style » : Relief par défaut, gardé dans `nutkin_ui` à côté de la qualité. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapLookPrefsTest {
    @Test fun relief_by_default_then_persisted_next_to_quality() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val sp = ctx.getSharedPreferences("nutkin_ui", android.content.Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val ui = UiPrefs.get(ctx)
        assertEquals(MapLook.Relief, ui.mapLook)
        ui.mapLook = MapLook.Satellite
        ui.mapQuality = app.nutkin.ui.map.MapQuality.Lite
        assertEquals(MapLook.Satellite, ui.mapLook)
        assertEquals("Satellite", sp.getString("map_look", null))
        assertEquals("Lite", sp.getString("map_quality", null))
    }
}
