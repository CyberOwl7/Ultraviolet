package app.ultraviolet.ui.home

import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.publicapi.ChannelStats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelRankingTest {
    private fun channel(login: String, live: Boolean = false, name: String = login) =
        ChannelSearchResult(id = "id-$login", login = login, displayName = name, isLive = live)

    private fun stats(followers: Int?, partner: Boolean = false, affiliate: Boolean = false) = ChannelStats(followers, partner, affiliate)

    private fun ranked(query: String, vararg entries: Pair<ChannelSearchResult, ChannelStats?>) =
        ChannelRanking.rank(query, entries.map { it.first }, entries.mapNotNull { (c, s) -> s?.let { c.id to it } }.toMap()).map { it.login }

    @Test fun `large verified channels come before small ones, even live ones`() {
        assertEquals(
            listOf("kaicenat", "kaisafan", "kai123"),
            ranked(
                "kai",
                channel("kai123") to stats(3),
                channel("kaisafan", live = true) to stats(40, affiliate = true),
                channel("kaicenat") to stats(19_000_000, partner = true),
            ),
        )
        assertEquals(listOf("bigpartner", "bigother"), ranked("big", channel("bigother") to stats(5_000), channel("bigpartner") to stats(5_000, partner = true)))
    }

    @Test fun `a large channel with the text inside its name beats a tiny one starting with it`() {
        assertEquals(listOf("thegrefg", "gref01"), ranked("gref", channel("gref01") to stats(2), channel("thegrefg") to stats(12_000_000, partner = true)))
    }

    @Test fun `the name typed in full comes first however small`() {
        assertEquals(listOf("ninja_x", "ninja_xl"), ranked("Ninja_X", channel("ninja_xl") to stats(9_000_000, partner = true), channel("ninja_x") to stats(1)))
    }

    @Test fun `spaces in the typed name don't matter`() {
        assertEquals(listOf("kaicenat", "other"), ranked("kai cenat", channel("other") to stats(5), channel("kaicenat") to stats(5)))
    }

    @Test fun `without sizes live channels come first and Twitch's order is kept`() {
        assertEquals(listOf("abc", "aba", "abb"), ranked("ab", channel("aba") to null, channel("abb") to null, channel("abc", live = true) to null))
    }

    private val creator = channel("shorkseven", name = "ShorkSeven")

    @Test fun `the creator stays on top until the typed letters stop matching`() {
        for (q in listOf("", "  ", "s", "Shork", "shork seven", "ShorkSeven")) assertTrue(q, ChannelRanking.pinsCreator(q, creator))
        for (q in listOf("shorky", "seven", "shorkseven1", "!!", "ninja")) assertFalse(q, ChannelRanking.pinsCreator(q, creator))
    }

    @Test fun `the pinned creator isn't listed twice, and is an ordinary result otherwise`() {
        val found = BrowseState(query = "sho", searchChannels = listOf(channel("shoto"), creator))
        val pinned = found.withCreator(creator)
        assertEquals(creator, pinned.creator)
        assertEquals(listOf("shoto"), pinned.searchChannels.map { it.login })
        // Switched off (null), or another name typed.
        assertEquals(found, found.withCreator(null))
        val other = found.copy(query = "seven")
        assertNull(other.withCreator(creator).creator)
        assertEquals(2, other.withCreator(creator).searchChannels.size)
    }
}
