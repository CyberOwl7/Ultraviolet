package app.ultraviolet.emotes

import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteCatalog
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.EmoteUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the row over the message box offers, for whole texts. */
class EmoteOffersTest {
    private fun emote(name: String, overlay: Boolean = false) = Emote(name, name, EmoteProvider.SevenTv, false, overlay, 32, 32, listOf("u"))
    private fun key(name: String) = "SevenTv:$name"

    private val catalog = EmoteCatalog(
        "1",
        emptyList(),
        EmoteIndex(
            listOf(
                EmoteSet(
                    EmoteProvider.SevenTv,
                    channel = true,
                    listOf("KEKW", "KEKWait", "Kappa", "FeelsGoodMan", "PepeLaugh", "GoodGame", "peepoTheThing", "catjam", "hi").map { emote(it) } + emote("RainTime", overlay = true),
                ),
            ),
        ),
    )
    private val none = EmoteHabits.None

    /** The emotes offered with the cursor at the end of [text]. */
    private fun offers(text: String, habits: EmoteHabits = none, plain: Boolean = true) =
        offerEmotes(text, text.length, catalog, habits, plain)
    private fun List<EmoteOffer>.names() = map { it.emote.name }

    @Test
    fun `names the keyboard split into words`() {
        assertEquals(EmoteOffer(emote("FeelsGoodMan"), 3, 13, "feelsgood"), offers("so feels good").first())
        assertEquals("GoodGame", offers("so feels good")[1].emote.name) // the word alone, after it
        assertEquals(EmoteOffer(emote("FeelsGoodMan"), 0, 14, "feelsgoodman"), offers("feels good man").first())
        assertEquals(EmoteOffer(emote("FeelsGoodMan"), 0, 11, "feelsgood"), offers(":feels good").first()) // the colon goes too
        assertEquals("PepeLaugh", offers("Pepe la").first().emote.name)
        assertEquals("catjam", offers("cat jam").first().emote.name) // no capitals to tell its words by
        // Two spaces, or an emote before the word: not one name. Nor is KEKWait "ke kwai".
        assertEquals(listOf(7), offers("feels  goodm").map { it.start }) // for "goodm" alone
        assertEquals(emptyList<String>(), offers("KEKW aitx").names())
        assertEquals(listOf(3), offers("ke kwai").map { it.start })
        assertEquals(listOf("FeelsGoodMan"), offers("feels good m").names())
        assertEquals(emptyList<String>(), offers("so m").names())
    }

    @Test
    fun `a lone colon offers the usual ones`() {
        assertEquals(emptyList<String>(), offers("hi :").names())
        val habits = EmoteHabits(EmoteUsage(favorites = listOf(key("Kappa")), counts = mapOf(key("KEKW") to 40, key("GONE") to 99)), chat = mapOf(key("catjam") to 2))
        assertEquals(listOf("KEKW", "Kappa", "catjam"), offers("hi :", habits, plain = false).names())
        assertEquals(EmoteOffer(emote("KEKW"), 3, 4), offers("hi :", habits).first())
    }

    @Test
    fun `after an emote - again, what usually follows, overlays`() {
        assertEquals(listOf("KEKW", "RainTime"), offers("lol KEKW ").names())
        assertEquals(EmoteOffer(emote("KEKW"), 9, 9), offers("lol KEKW ").first())
        val habits = EmoteHabits(EmoteUsage().sent(listOf(emote("KEKW"), emote("Kappa")), "1", 0L))
        assertEquals(listOf("KEKW", "Kappa", "RainTime"), offers("KEKW ", habits).names())
        assertEquals(listOf("RainTime"), offers("KEKW RainTime ").names())
        assertEquals(emptyList<String>(), offers("KEKW ", plain = false).names())
        assertEquals(emptyList<String>(), offers("KEKW, ").names())
        assertEquals(emptyList<String>(), offers("hi ").names()) // an emote here, but more likely the word
        assertEquals("hi", offers("hi ", EmoteHabits(EmoteUsage(recent = listOf(key("hi"))))).first().emote.name)
        assertEquals(emptyList<EmoteOffer>(), offerEmotes("KEKW lol", 5, catalog, none)) // at the start of a word
        assertEquals(emptyList<EmoteOffer>(), offers(""))
    }

    @Test
    fun `numbers`() {
        val numbers = EmoteCatalog("1", emptyList(), EmoteIndex(listOf(EmoteSet(EmoteProvider.SevenTv, true, listOf("4Head", "5Head", "moon2S", "pepeD1", "pepeD10", "pepeD2", "x4").map { emote(it) }))))
        fun names(text: String) = offerEmotes(text, text.length, numbers, none).names()
        assertEquals(listOf("4Head"), names("so 4")) // not every name with a 4 in it
        assertEquals(EmoteOffer(emote("4Head"), 3, 9, "4head"), offerEmotes("so 4 head", 9, numbers, none).first())
        assertEquals("5Head", names("five head").first())
        assertEquals("5Head", names("fiveh").first())
        assertEquals("moon2S", names("moon 2 s").first())
        assertEquals(listOf("pepeD1", "pepeD2", "pepeD10"), names("pepeD"))
        assertEquals(listOf("pepeD1", "pepeD10"), names("pepeD1"))
        assertEquals(emptyList<String>(), offerEmotes("2", 1, numbers, none).names())
        assertEquals(EmoteOffer(emote("5Head"), 0, 7, "5head"), closedEmote(":5head", ":5head:", 7, numbers, none))
    }

    @Test
    fun `after an emote, what usually follows it is likelier`() {
        val habits = EmoteHabits(EmoteUsage(followers = mapOf("Kappa" to listOf("KEKWait"))))
        assertEquals("KEKW", offers("so kek", habits).first().emote.name)
        assertEquals("KEKWait", offers("Kappa kek", habits).first().emote.name)
    }

    @Test
    fun `closing the second colon makes the emote`() {
        fun close(before: String, habits: EmoteHabits = none) = closedEmote(before, "$before:", before.length + 1, catalog, habits)
        assertEquals(EmoteOffer(emote("KEKW"), 3, 9, "kekw"), close("hi :kekw"))
        assertEquals("Kappa", close(":Kappa")?.emote?.name)
        assertNull(close(":kek")) // no whole name
        assertNull(close("kekw"))
        assertNull(close(":"))
        assertNull(closedEmote(":kekw: ", ":kekw:", 6, catalog, none)) // deleted back to it
        assertNull(closedEmote("", ":kekw:", 6, catalog, none)) // pasted
        assertEquals(0 to 6, closedEmote(":kekw there", ":kekw: there", 6, catalog, none)?.let { it.start to it.end })
    }
}
