package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.EmoteSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class EmoteIndexTest {
    private fun emote(name: String, provider: EmoteProvider, tag: String = "") =
        Emote(name, "$provider-$name$tag", provider, animated = false, zeroWidth = false, width = 28, height = 28, urls = listOf("u"))

    private val index = EmoteIndex(
        listOf(
            EmoteSet(EmoteProvider.SevenTv, channel = false, listOf(emote("KEKW", EmoteProvider.SevenTv), emote("EZ", EmoteProvider.SevenTv))),
            EmoteSet(EmoteProvider.Bttv, channel = true, listOf(emote("EZ", EmoteProvider.Bttv))),
            EmoteSet(EmoteProvider.Ffz, channel = false, listOf(emote("LilZ", EmoteProvider.Ffz))),
        ),
    )

    /** Text and emotes as "text|[emote]" for compact assertions. */
    private fun render(fragments: List<Fragment>) = fragments.joinToString("") {
        when (it) {
            is Fragment.ThirdPartyEmote -> "[${it.emote.provider.label}:${it.text}]"
            is Fragment.Emote -> "<${it.text}>"
            else -> it.text
        }
    }

    private fun resolve(text: String) = render(index.resolve(listOf(Fragment.Text(text))))

    @Test
    fun `whole words only, case-sensitive, punctuation stays text`() {
        assertEquals("lol [7TV:KEKW] that was ez", resolve("lol KEKW that was ez"))
        assertEquals("KEKW, (KEKW) kekw KEKWW", resolve("KEKW, (KEKW) kekw KEKWW"))
    }

    @Test
    fun `emotes at the start and end and multiple spaces`() {
        assertEquals("[7TV:KEKW]", resolve("KEKW"))
        assertEquals("[7TV:KEKW]  hi   [FFZ:LilZ]", resolve("KEKW  hi   LilZ"))
        assertEquals("  [7TV:KEKW] [7TV:KEKW]\t", resolve("  KEKW KEKW\t"))
        val pieces = index.resolve(listOf(Fragment.Text("a  KEKW  b")))
        assertEquals(listOf("a  ", "KEKW", "  b"), pieces.map { it.text })
    }

    @Test
    fun `channel emotes win over global ones`() {
        // Channel BTTV beats global 7TV, even though the sets were given in another order.
        assertEquals("[BTTV:EZ]", resolve("EZ"))
        assertEquals(EmoteProvider.Bttv, index["EZ"]?.provider)
        assertEquals(listOf("EZ", "KEKW", "LilZ"), index.all.map { it.name })
    }

    @Test
    fun `full precedence order`() {
        val all = EmoteProvider.entries.filter { it != EmoteProvider.Twitch }
        val sets = all.flatMap { p -> listOf(true, false).map { ch -> EmoteSet(p, ch, listOf(emote("X", p, if (ch) "c" else "g"))) } }
        val expected = listOf("SevenTv-Xc", "Bttv-Xc", "Ffz-Xc", "SevenTv-Xg", "Bttv-Xg", "Ffz-Xg")
        // Remove the winner each time: the next one in line must take over.
        for (i in expected.indices) {
            val remaining = sets.filter { s -> s.emotes.single().id in expected.drop(i) }.shuffled()
            assertEquals(expected[i], EmoteIndex(remaining)["X"]?.id)
        }
    }

    @Test
    fun `Twitch emotes, mentions and other fragments are left alone`() {
        val fragments = listOf(
            Fragment.Text("hi "),
            Fragment.Emote("Kappa", "25", animated = false),
            Fragment.Text(" EZ "),
            Fragment.Mention("@KEKW", "1", "kekw"),
        )
        val out = index.resolve(fragments)
        assertEquals("hi <Kappa> [BTTV:EZ] @KEKW", render(out))
        assertSame(fragments[1], out[1])
        assertSame(fragments.last(), out.last())
    }

    @Test
    fun `nothing to resolve returns the same objects`() {
        val fragments = listOf(Fragment.Text("no emotes here"))
        assertSame(fragments, index.resolve(fragments))
        val kekw = listOf(Fragment.Text("KEKW"))
        assertSame(kekw, EmoteIndex.Empty.resolve(kekw))
        val event = ChatEvent.ChatCleared
        assertSame(event, index.resolve(event))
    }

    @Test
    fun `the repository caches for 30 minutes and keeps old emotes when a refresh fails`() = runTest {
        var time = 0L
        val source = FakeSource()
        val repo = EmoteRepository(listOf(source), now = { time })
        val enabled = setOf(EmoteProvider.SevenTv)

        assertEquals("[7TV:A]", render(repo.index("1", enabled).resolve(listOf(Fragment.Text("A")))))
        assertEquals(2, source.calls) // global + channel

        time += 29 * 60_000L
        repo.index("1", enabled)
        assertEquals(2, source.calls)

        time += 2 * 60_000L
        source.fail = true
        val stale = repo.index("1", enabled)
        assertEquals(4, source.calls)
        assertEquals(setOf(EmoteProvider.SevenTv), stale.failed)
        assertTrue(stale["A"] != null) // the old channel emotes are still there

        // Not enabled: not fetched, not in the index.
        assertTrue(repo.index("1", emptySet()).isEmpty)
        assertEquals(4, source.calls)
    }

    private class FakeSource : EmoteSource {
        override val provider = EmoteProvider.SevenTv
        var calls = 0
        var fail = false

        override suspend fun global(): List<Emote> {
            calls++
            if (fail) throw IOException("down")
            return emptyList()
        }

        override suspend fun channel(twitchUserId: String): List<Emote> {
            calls++
            if (fail) throw IOException("down")
            return listOf(Emote("A", "a", provider, false, false, 0, 0, listOf("u")))
        }
    }
}
