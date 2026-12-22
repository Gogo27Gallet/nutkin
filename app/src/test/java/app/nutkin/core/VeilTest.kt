package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Test

class VeilTest {
    @Test fun matches_the_build_script() {
        assertEquals("", Veil.reveal(""))
        assertEquals("sk-test é", Veil.reveal("AQ5eERcFEQ2nhA=="))
    }
}
