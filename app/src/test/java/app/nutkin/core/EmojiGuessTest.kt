package app.nutkin.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmojiGuessTest {
    @Test fun guesses_from_name() {
        assertEquals("🖼️", EmojiGuess.forName("Poster Idées"))
        assertEquals("📚", EmojiGuess.forName("Mangas à lire"))
        assertEquals("🥩", EmojiGuess.forName("Steakhouses"))
        assertEquals("🎬", EmojiGuess.forName("Films d'action"))
        assertEquals("🧳", EmojiGuess.forName("Road trip Portugal"))
        assertEquals("🏠", EmojiGuess.forName("Déco salon"))
        assertEquals("✅", EmojiGuess.forName("À faire"))
        assertEquals("🍷", EmojiGuess.forName("Vins nature"))
    }

    @Test fun nothing_when_unknown() {
        assertNull(EmojiGuess.forName("Zbrlx"))
        assertNull(EmojiGuess.forName(""))
    }
}
