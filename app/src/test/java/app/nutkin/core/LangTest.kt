package app.nutkin.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LangTest {
    @After fun reset() = Lang.apply("fr")

    @Test fun `le texte suit la langue choisie`() {
        Lang.apply("en")
        assertEquals("Finds", tr("Trouvailles", "Finds"))
        Lang.apply("fr")
        assertEquals("Trouvailles", tr("Trouvailles", "Finds"))
    }

    @Test fun `pluriel français dès 2, anglais sauf 1`() {
        Lang.apply("fr")
        assertEquals("trouvaille", plural(0, "trouvaille", "trouvailles", "find", "finds"))
        assertEquals("trouvailles", plural(2, "trouvaille", "trouvailles", "find", "finds"))
        Lang.apply("en")
        assertEquals("finds", plural(0, "trouvaille", "trouvailles", "find", "finds"))
        assertEquals("find", plural(1, "trouvaille", "trouvailles", "find", "finds"))
    }

    @Test fun `choix inconnu ou absent, langue du téléphone`() {
        Lang.apply("de")
        assertEquals(Lang.detect(), Lang.code)
        Lang.apply(null)
        assertEquals(Lang.detect(), Lang.code)
    }
}
