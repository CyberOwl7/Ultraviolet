package app.ultraviolet.ui.home

import app.ultraviolet.twitch.helix.ChannelSearchResult
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseStateTest {
    private val answered = BrowseState(query = "nobody ", searchedFor = "nobody")

    @Test
    fun `nothing found once Twitch answered with nothing`() = assertTrue(answered.nothingFound)

    @Test
    fun `not while typing on, searching or without a search`() {
        assertFalse(answered.copy(query = "nobodyelse").nothingFound)
        assertFalse(answered.copy(searching = true).nothingFound)
        assertFalse(answered.copy(query = "", searchedFor = null).nothingFound)
        assertFalse(BrowseState(query = "a").nothingFound) // too short: never asked
    }

    @Test
    fun `not with a channel found`() =
        assertFalse(answered.copy(searchChannels = listOf(ChannelSearchResult(id = "1", login = "nobody", displayName = "Nobody"))).nothingFound)
}
