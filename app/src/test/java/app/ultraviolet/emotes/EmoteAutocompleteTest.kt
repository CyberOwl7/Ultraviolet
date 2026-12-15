package app.ultraviolet.emotes

import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EmoteAutocompleteTest {
    private fun emote(name: String) = Emote(name, name, EmoteProvider.SevenTv, false, false, 32, 32, listOf("u"))

    private val pool = listOf("KEKW", "KEKWait", "kekHeim", "Kappa", "LUL").map(::emote)

    @Test
    fun `the word at the cursor needs two characters or a colon`() {
        assertEquals(EmoteQuery(3, 5, "KE"), emoteQueryAt("hi KE", 5))
        assertNull(emoteQueryAt("hi K", 4))
        assertEquals(EmoteQuery(3, 5, "K"), emoteQueryAt("hi :K", 5))
        assertNull(emoteQueryAt("hi :", 4))
        assertNull(emoteQueryAt("hi ", 3))
        assertNull(emoteQueryAt("@someone", 8))
        // Cursor inside a word: the typed part is the query, the whole word gets replaced.
        assertEquals(EmoteQuery(0, 7, "KEK"), emoteQueryAt("KEKWait there", 3))
    }

    @Test
    fun `suggestions start with the query, exact case and short names first`() {
        assertEquals(listOf("KEKW", "KEKWait", "kekHeim"), suggestEmotes("KEK", pool).map { it.name })
        assertEquals(listOf("kekHeim", "KEKW", "KEKWait"), suggestEmotes("kek", pool).map { it.name })
        assertEquals(emptyList<String>(), suggestEmotes("LUL", pool).map { it.name }) // only the word itself
        assertEquals(listOf("KEKW", "KEKWait"), suggestEmotes("KEKW", pool).map { it.name })
    }

    @Test
    fun `inserting adds the spaces it needs`() {
        assertEquals("hi KEKW " to 8, insertEmote("hi KE", 3, 5, "KEKW"))
        assertEquals("hi KEKW there" to 8, insertEmote("hi :KE there", 3, 6, "KEKW"))
        assertEquals("hi KEKW " to 8, insertEmote("hi", 2, 2, "KEKW")) // from the picker, cursor right after a word
        assertEquals("KEKW " to 5, insertEmote("", 0, 0, "KEKW"))
        assertEquals("ab " to 3, insertEmote("ab", 2, 2, "KEKW", maxLength = 3))
    }
}
