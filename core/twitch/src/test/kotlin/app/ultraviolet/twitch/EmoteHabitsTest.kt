package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.ChatEmoteWindow
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteMeanings
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteUsage
import app.ultraviolet.twitch.emotes.rankEmotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EmoteHabitsTest {
    private fun emote(name: String) = Emote(name, name, EmoteProvider.SevenTv, false, false, 32, 32, listOf("u"))
    private fun key(name: String) = "SevenTv:$name"
    private fun rank(query: String, vararg names: String, usage: EmoteUsage = EmoteUsage(), chat: Map<String, Int> = emptyMap(), loose: Boolean = false) =
        rankEmotes(query, names.map(::emote).asSequence(), loose, EmoteHabits(usage, chat)).map { it.name }

    @Test
    fun `emotes used often pass slightly better matches, never the whole name`() {
        val used = EmoteUsage(counts = mapOf(key("catJAM") to 60), recent = listOf(key("catJAM")))
        assertEquals(listOf("JAMMIES", "catJAM"), rank("jam", "catJAM", "JAMMIES"))
        assertEquals(listOf("catJAM", "JAMMIES"), rank("jam", "catJAM", "JAMMIES", usage = used))
        assertEquals(listOf("JAM", "catJAM"), rank("jam", "catJAM", "JAM", usage = used))
    }

    @Test
    fun `favorites, recently sent and what chat uses now come first among equals`() {
        assertEquals("pogB", rank("pog", "pogA", "pogB", usage = EmoteUsage(favorites = listOf(key("pogB")))).first())
        assertEquals("pogB", rank("pog", "pogA", "pogB", usage = EmoteUsage(recent = listOf(key("pogB"), key("pogA")))).first())
        assertEquals("pogB", rank("pog", "pogA", "pogB", chat = mapOf(key("pogA") to 1, key("pogB") to 9)).first())
    }

    @Test
    fun `a habit beats the case typed by habit, not one typed on purpose`() {
        val used = EmoteUsage(counts = mapOf(key("KEKW") to 3))
        assertEquals("KEKW", rank("kek", "kekHeim", "KEKW", usage = used).first())
        assertEquals("KEKW", rank("KEK", "kekHeim", "KEKW", usage = EmoteUsage(counts = mapOf(key("kekHeim") to 3))).first())
    }

    @Test
    fun `what was picked for the same letters goes first`() {
        val usage = EmoteUsage(counts = mapOf(key("KEKW") to 100)).picked("Ke", key("KEKWait"))
        assertEquals("KEKWait", rank("ke", "KEKW", "KEKWait", usage = usage).first())
        assertEquals(EmoteUsage(), EmoteUsage().picked("", "x"))
        assertEquals("b", EmoteUsage().picked("ke", "a").picked("KE", "b").picks["ke"])
        assertEquals(setOf("b", "a"), EmoteUsage().picked("a", "1").picked("b", "2").picked("a", "3").picks.keys)
        assertEquals(setOf("a"), EmoteUsage().picked("a", "1").picked("b", "2").picked("a", "3", max = 1).picks.keys)
    }

    @Test
    fun `typos only when nothing else fits`() {
        assertEquals(listOf("Kappa"), rank("kapap", "Kappa", "LUL", loose = true))
        assertEquals(listOf("KEKWait"), rank("kekwa", "KEKWait", "KEKW", loose = true)) // KEKW is one letter off
        assertEquals(emptyList<String>(), rank("kapap", "Kappa"))
        assertEquals(listOf("Kappa"), rank("kapap", "Kappa", usage = EmoteUsage(counts = mapOf(key("Kappa") to 1)))) // one the user knows
    }

    @Test
    fun `word starts of the user's own emotes work without a colon`() {
        assertEquals(emptyList<String>(), rank("fgm", "FeelsGoodMan"))
        assertEquals(listOf("FeelsGoodMan"), rank("fgm", "FeelsGoodMan", "FeelsGoodMeow", usage = EmoteUsage(favorites = listOf(key("FeelsGoodMan")))))
    }

    @Test
    fun `meanings`() {
        assertEquals(listOf("PepeLaugh", "KEKW", "OMEGALUL"), rank("laugh", "KEKW", "OMEGALUL", "PepeLaugh", "Sadge", loose = true))
        assertEquals(listOf("KEKW"), rank("lau", "KEKW", "Sadge", loose = true)) // still being typed
        assertEquals(emptyList<String>(), rank("laugh", "KEKW"))
        assertEquals(listOf("KEKW"), rank("laugh", "KEKW", "OMEGALUL", usage = EmoteUsage(recent = listOf(key("KEKW")))))
        assertEquals(emptyList<String>(), EmoteMeanings.namesFor("la", partial = true))
    }

    @Test
    fun `sent messages teach what follows what`() {
        var usage = EmoteUsage().used(listOf("a", "a", "b", "c"))
        assertEquals(mapOf("a" to listOf("b"), "b" to listOf("c")), usage.followers)
        usage = usage.used(listOf("a", "c"))
        assertEquals(listOf("c", "b"), usage.followers["a"])
        // As stored and read again, and as stored by a version that didn't know of these.
        assertEquals(usage, TwitchJson.decodeFromString(EmoteUsage.serializer(), TwitchJson.encodeToString(EmoteUsage.serializer(), usage)))
        assertEquals(EmoteUsage(favorites = listOf("a")), TwitchJson.decodeFromString(EmoteUsage.serializer(), """{"favorites":["a"]}"""))
    }

    @Test
    fun `the chat window counts messages, for ten minutes`() {
        val now = 100 * 60_000L
        fun message(at: Long?, vararg parts: Fragment) = ChatMessage(
            "m", "1", "u", "u", "U", "", emptyList(), parts.toList(), text = "", messageType = "text", bits = 0, reply = null,
            sourceChannelId = null, timestamp = at?.let { Instant.ofEpochMilli(it).toString() }.orEmpty(),
        )
        val window = ChatEmoteWindow(max = 3)
        val kappa = Fragment.Emote("Kappa", "25", false)
        val kekw = Fragment.ThirdPartyEmote("KEKW", emote("KEKW"))
        window.add(message(now, kappa, kappa, kekw), now)
        window.add(message(now - 11 * 60_000L, kekw), now) // old history
        assertEquals(mapOf("Twitch:25" to 1, key("KEKW") to 1), window.counts(now))
        window.add(message(null, kekw), now + 60_000)
        assertEquals(2, window.counts(now + 60_000)[key("KEKW")])
        assertEquals(mapOf(key("KEKW") to 1), window.counts(now + 10 * 60_000L + 1))
        repeat(5) { window.add(message(now, kappa), now) }
        assertEquals(3, window.counts(now).values.sum())
        assertTrue(EmoteHabits(EmoteUsage()).score("x") == 0.0)
        assertFalse(EmoteHabits(EmoteUsage(), mapOf("x" to 5)).knows("x"))
    }
}
