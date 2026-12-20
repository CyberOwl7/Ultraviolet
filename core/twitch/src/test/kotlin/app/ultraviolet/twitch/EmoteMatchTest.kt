package app.ultraviolet.twitch

import app.ultraviolet.twitch.emotes.EmoteMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmoteMatchTest {
    private fun tier(name: String, query: String, loose: Boolean = false) = EmoteMatch.of(name, query, loose)?.tier

    @Test
    fun `word starts inside names`() {
        assertTrue(EmoteMatch.isWordStart("catJAM", 3))
        assertTrue(EmoteMatch.isWordStart("KEKWait", 3))
        assertFalse(EmoteMatch.isWordStart("KEKWait", 2))
        assertTrue(EmoteMatch.isWordStart("pepe_Dance", 5))
        assertTrue(EmoteMatch.isWordStart("Pepo2Hype", 4))
        assertFalse(EmoteMatch.isWordStart("KEKW", 3))
    }

    @Test
    fun `tiers from the whole name to letters in order`() {
        assertEquals(0, tier("LUL", "lul"))
        assertEquals(1, tier("PogChamp", "pog"))
        assertEquals(2, tier("PogChamp", "champ"))
        assertEquals(2, tier("KEKWait", "wait"))
        assertEquals(3, tier("PogChamp", "ogch"))
        assertNull(tier("PogChamp", "og")) // two letters in the middle of a word: too common
        assertNull(tier("FeelsGoodMan", "fgm"))
        assertEquals(4, tier("FeelsGoodMan", "fgm", loose = true))
        assertEquals(4, tier("FeelsGoodMan", "feelgoo", loose = true))
        assertEquals(5, tier("KEKW", "kkw", loose = true))
        assertNull(tier("KEKW", "kwk", loose = true))
        assertNull(tier("Kappa", "Kappa123"))
    }

    @Test
    fun `exact case and position`() {
        assertEquals(EmoteMatch(1, true, 0), EmoteMatch.of("KEKW", "KEK"))
        assertEquals(EmoteMatch(1, false, 0), EmoteMatch.of("KEKW", "kek"))
        assertEquals(EmoteMatch(2, true, 3), EmoteMatch.of("catJAM", "JAM"))
        // The match at a word start counts, not an earlier one in the middle of a word.
        assertEquals(EmoteMatch(2, false, 6), EmoteMatch.of("xdanceDance", "dance"))
    }

    @Test(timeout = 2_000)
    fun `names with many one-letter words don't take exponential time`() {
        val name = (0 until 40).joinToString("_") { "a" } // 40 one-letter words
        assertNull(EmoteMatch.of(name, "a".repeat(30) + "b", loose = true))
        assertEquals(4, tier(name, "aa", loose = true))
    }
}
