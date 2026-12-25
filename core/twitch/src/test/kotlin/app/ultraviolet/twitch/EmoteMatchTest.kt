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
        assertEquals(4, tier("PogChamp", "ogch"))
        assertNull(tier("PogChamp", "og")) // two letters in the middle of a word: too common
        assertNull(tier("FeelsGoodMan", "fgm"))
        assertEquals(5, tier("FeelsGoodMan", "fgm", loose = true))
        assertEquals(5, tier("FeelsGoodMan", "feelgoo", loose = true))
        assertEquals(7, tier("KEKW", "kkw", loose = true))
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

    @Test
    fun `a capital from the keyboard is no case typed on purpose`() {
        assertEquals(true, EmoteMatch.of("kekHeim", "Kek")?.exactCase)
        assertEquals(false, EmoteMatch.of("kekHeim", "KEk")?.exactCase)
        assertEquals(false, EmoteMatch.of("KEKW", "Kek")?.exactCase)
    }

    @Test
    fun `numbers are taken lightly`() {
        assertEquals(EmoteMatch.NUMBERS, tier("moon2S", "moons")) // left out
        assertEquals(EmoteMatch.NUMBERS, tier("moon2Smug", "moonsm2")) // elsewhere
        assertEquals(EmoteMatch.NUMBERS, tier("4Head", "head4"))
        assertEquals(EmoteMatch.NUMBERS, tier("B4SED", "based")) // for a letter
        assertEquals(EmoteMatch.NUMBERS, tier("PogChamp", "p0gch"))
        assertEquals(2, tier("4Head", "head"))
        assertNull(tier("4Head", "head5")) // another number
        assertNull(tier("4Head", "he5"))
        assertNull(tier("LUL", "111")) // no letters
        assertEquals(listOf("5head"), EmoteMatch.spellings("FiveHead"))
        assertEquals(listOf("fivehead"), EmoteMatch.spellings("5head"))
        assertEquals(listOf("tenhead"), EmoteMatch.spellings("10head"))
        assertEquals(emptyList<String>(), EmoteMatch.spellings("kekw"))
    }

    @Test
    fun `typos of the start of a name`() {
        assertEquals(1, EmoteMatch.typo("Kappa", "kapap")) // swapped
        assertEquals(1, EmoteMatch.typo("PogChamp", "pohch")) // wrong
        assertEquals(1, EmoteMatch.typo("KEKW", "keekw")) // one too many
        assertEquals(1, EmoteMatch.typo("OMEGALUL", "omgal")) // one missing
        assertEquals(2, EmoteMatch.typo("FeelsGoodMan", "feelgodm")) // two, from eight letters
        assertNull(EmoteMatch.typo("PogChamp", "pohcj")) // two in a short word
        assertNull(EmoteMatch.typo("KEKW", "kew")) // too short to tell
        assertNull(EmoteMatch.typo("Kappa", "lappa")) // another first letter
        assertNull(EmoteMatch.typo("LUL", "lulwx"))
        assertEquals(EmoteMatch.TYPO, tier("Kappa", "kapap", loose = true))
        assertNull(tier("Kappa", "kapap"))
    }

    @Test
    fun `the quick check only turns away names that match nothing`() {
        // Against the tiers that don't use it, for every short query over a small alphabet.
        val names = listOf("KEKWait", "catJAM", "a_b_c", "PogChamp", "aAbB", "Kappa123")
        val letters = "aAbBcKkp_1"
        val queries = letters.map { "$it" } + letters.flatMap { x -> letters.map { "$x$it" } } + letters.flatMap { x -> letters.flatMap { y -> letters.map { "$x$y$it" } } }
        for (name in names) for (q in queries) {
            val inOrder = Regex(q.map { Regex.escape("$it") }.joinToString(".*"), RegexOption.IGNORE_CASE).containsMatchIn(name)
            assertEquals("$q in $name", inOrder, EmoteMatch.mayMatch(name, q))
            if (name.contains(q, ignoreCase = true)) assertTrue(EmoteMatch.mayMatch(name, q))
        }
        assertFalse(EmoteMatch.mayMatch("LUL", "LULW"))
        assertTrue(EmoteMatch.mayMatch("LUL", "lul"))
    }

    @Test(timeout = 2_000)
    fun `names with many one-letter words don't take exponential time`() {
        val name = (0 until 40).joinToString("_") { "a" } // 40 one-letter words
        assertNull(EmoteMatch.of(name, "a".repeat(30) + "b", loose = true))
        assertEquals(5, tier(name, "aa", loose = true))
    }
}
