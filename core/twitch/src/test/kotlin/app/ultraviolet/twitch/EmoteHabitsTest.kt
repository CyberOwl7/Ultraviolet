package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.ChatEmoteWindow
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteHabits
import app.ultraviolet.twitch.emotes.EmoteMeanings
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteUsage
import app.ultraviolet.twitch.emotes.EmoteUse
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
        val (a, b, c) = listOf("a", "b", "c").map(::emote)
        var usage = EmoteUsage().sent(listOf(a, a, b, c), "1", now)
        assertEquals(mapOf("a" to listOf("b"), "b" to listOf("c")), usage.followers)
        usage = usage.sent(listOf(a, c), "1", now)
        assertEquals(listOf("c", "b"), usage.followers["a"])
        assertEquals(mapOf(key("a") to 2, key("b") to 1, key("c") to 2), usage.counts)
        // As stored and read again, and as stored by a version that didn't know of these.
        assertEquals(usage, TwitchJson.decodeFromString(EmoteUsage.serializer(), TwitchJson.encodeToString(EmoteUsage.serializer(), usage)))
        assertEquals(EmoteUsage(favorites = listOf("a")), TwitchJson.decodeFromString(EmoteUsage.serializer(), """{"favorites":["a"]}"""))
    }

    private val day = 24 * 60 * 60_000L
    private val now = 1_000 * day
    private fun EmoteUsage.sentTimes(times: Int, name: String, room: String, at: Long = now): EmoteUsage =
        (1..times).fold(this) { u, _ -> u.sent(listOf(emote(name)), room, at) }
    private fun first(usage: EmoteUsage, room: String, vararg names: String, often: Map<String, Int> = emptyMap(), own: Set<String> = emptySet()) =
        rankEmotes("pog", names.map(::emote).asSequence(), habits = EmoteHabits(usage, room = room, often = often, own = own, now = now)).first().name

    @Test
    fun `each channel has its own favorites`() {
        val usage = EmoteUsage().sentTimes(20, "pogA", "one").sentTimes(5, "pogB", "two")
        assertEquals("pogA", first(usage, "one", "pogA", "pogB"))
        assertEquals("pogB", first(usage, "two", "pogA", "pogB"))
        assertEquals("pogA", first(usage, "three", "pogA", "pogB")) // new here: the one sent most anywhere
        val picks = EmoteUsage().picked("pog", "pogA", "one").picked("pog", "pogB", "two")
        assertEquals("pogA", first(picks, "one", "pogA", "pogB"))
        assertEquals("pogB", first(picks, "two", "pogA", "pogB"))
        assertEquals("pogB", first(picks, "three", "pogA", "pogB")) // the last pick
    }

    @Test
    fun `an emote is known by its name in every channel`() {
        val other = Emote("KEKW", "another-id", EmoteProvider.Bttv, false, false, 32, 32, listOf("u"))
        val habits = EmoteHabits(EmoteUsage().sentTimes(1, "KEKW", "one"), room = "two", now = now)
        assertTrue(habits.knows(other))
        assertTrue(habits.score(other) > 0)
    }

    @Test
    fun `old use fades`() {
        val usage = EmoteUsage().sentTimes(30, "pogA", "one", now - 200 * day).sentTimes(4, "pogB", "one")
        assertEquals("pogB", first(usage, "one", "pogA", "pogB"))
        assertEquals(1.0, EmoteUse(2.0, now - 30 * day).at(now), 0.001)
        assertEquals(2.0, EmoteUse(2.0, now + day).at(now), 0.0) // the clock was put back
    }

    @Test
    fun `what a channel's chat uses most, and its own emotes, come before strangers`() {
        assertEquals("pogB", first(EmoteUsage(), "one", "pogA", "pogB", often = mapOf(key("pogA") to 3, key("pogB") to 90)))
        assertEquals("pogB", first(EmoteUsage(), "one", "pogA", "pogB", own = setOf("pogB")))
    }

    @Test
    fun `a new emote gets in among many old ones`() {
        val full = EmoteUsage(counts = (1..300).associate { "k$it" to 9 }, sent = (1..400).associate { "n$it" to EmoteUse(9.0, now) })
        val next = full.sentTimes(2, "new", "one")
        assertEquals(2, next.counts[key("new")])
        assertEquals(2.0, next.sent.getValue("new").times, 0.0)
        assertEquals(300, next.counts.size)
        assertEquals(400, next.sent.size)
        assertEquals(40, (1..50).fold(EmoteUsage()) { u, i -> u.sentTimes(1, "a", "r$i") }.rooms.size)
    }

    @Test
    fun `counts from before go on, and what happened before loading is added`() {
        val old = EmoteUsage(counts = mapOf(key("KEKW") to 10))
        assertEquals(11.0, old.sentTimes(1, "KEKW", "one").sent.getValue("KEKW").times, 0.0)
        val stored = EmoteUsage().sentTimes(3, "KEKW", "one").picked("k", "KEKW", "one")
        val merged = stored.merge(EmoteUsage().sentTimes(1, "KEKW", "one").sentTimes(1, "LUL", "two"))
        assertEquals(4.0, merged.sent.getValue("KEKW").times, 0.0)
        assertEquals(4.0, merged.rooms.getValue("one").sent.getValue("KEKW").times, 0.0)
        assertEquals("KEKW", merged.rooms.getValue("one").picks["k"])
        assertEquals(listOf("one", "two"), merged.rooms.keys.toList())
        assertEquals(4, merged.counts[key("KEKW")])
    }

    @Test
    fun `the chat window counts messages, for ten minutes`() {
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
        assertTrue(EmoteHabits(EmoteUsage()).score(emote("x")) == 0.0)
        assertFalse(EmoteHabits(EmoteUsage(), mapOf(key("x") to 5)).knows(emote("x")))
    }
}
