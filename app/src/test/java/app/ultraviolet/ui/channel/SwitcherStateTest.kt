package app.ultraviolet.ui.channel

import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.twitch.helix.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwitcherStateTest {
    private fun stream(name: String) = Stream(id = "s$name", userId = name, userLogin = name, userName = name)

    private fun List<Stream>?.names() = this?.map { it.userId }

    @Test fun `each stream shows once, without the one that plays and muted ones`() {
        val s = SwitcherState.tidy(
            SwitcherState(
                previous = stream("before"),
                channels = listOf("now", "before", "a", "muted", "b").map(::stream),
                category = listOf("a", "c", "now", "c", "before", "muted").map(::stream),
            ),
            current = "NOW", muted = setOf("muted"),
        )
        assertEquals("before", s.previous?.userId)
        assertEquals(listOf("a", "b"), s.channels.names())
        assertEquals(listOf("c"), s.category.names())
    }

    @Test fun `nothing loaded yet stays unknown, and the one that plays isn't the one before`() {
        val s = SwitcherState.tidy(SwitcherState(previous = stream("now")), current = "now", muted = emptySet())
        assertNull(s.channels)
        assertNull(s.previous)
    }

    @Test fun `the channel before is the last other one, also when going back and forth`() {
        val playing = NowPlaying()
        assertNull(playing.previousTo("a"))
        fun start(login: String) = playing.started(PlayingChannel(login, login, null))
        start("a")
        assertNull(playing.previousTo("a"))
        assertEquals("a", playing.previousTo("b")) // opened, not started yet
        start("b")
        assertEquals("a", playing.previousTo("b"))
        playing.cleared()
        start("a")
        assertEquals("b", playing.previousTo("a"))
        start("a") // reloaded
        assertEquals("b", playing.previousTo("A"))
        start("c")
        assertEquals("a", playing.previousTo("c"))
    }
}
