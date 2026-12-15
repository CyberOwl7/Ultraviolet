package app.ultraviolet.ui.home

import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.gql.TagStreamsPage
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.Stream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TagSearchTest {
    private fun stream(id: String, viewers: Int, vararg tags: String) =
        Stream(id = "s$id", userId = id, userLogin = "u$id", userName = "U$id", viewerCount = viewers, tags = tags.toList())

    @Test fun `the directory answers first`() = runTest {
        var searched = false
        val result = TagMatch.search(
            tag = "Speedrun",
            directory = { TagStreamsPage(listOf(stream("1", 50, "Speedrun")), more = true) },
            channelSearch = { searched = true; emptyList() },
            loaded = { emptyList() },
        )
        assertEquals(TagSource.Directory, result.source)
        assertEquals(listOf("1"), result.streams.map { it.userId })
        assertTrue(result.more)
        assertTrue("no second request when the directory answered", !searched)
    }

    @Test fun `a failing directory falls back to channel search, then to loaded lists`() = runTest {
        val failures = mutableListOf<TagSource>()
        val fromSearch = TagMatch.search(
            tag = "speedrun",
            directory = { throw TwitchApiException(200, "IntegrityCheckFailed") },
            channelSearch = { listOf(stream("2", 10, "Speedrun")) },
            loaded = { emptyList() },
            onFailure = { source, _ -> failures += source },
        )
        assertEquals(TagSource.ChannelSearch, fromSearch.source)
        assertEquals(listOf(TagSource.Directory), failures)

        val fromLoaded = TagMatch.search(
            tag = "speedrun",
            directory = { TagStreamsPage(emptyList(), more = false) },
            channelSearch = { throw java.io.IOException("offline") },
            loaded = { listOf(stream("3", 1, "Speedrun")) },
        )
        assertEquals(TagSource.Loaded, fromLoaded.source)
        assertEquals(listOf("3"), fromLoaded.streams.map { it.userId })
    }

    @Test fun `guests skip the channel search`() = runTest {
        val result = TagMatch.search(
            tag = "cozy",
            directory = { throw java.io.IOException("offline") },
            channelSearch = null,
            loaded = { emptyList() },
        )
        assertEquals(TagSource.Loaded, result.source)
        assertTrue(result.streams.isEmpty())
    }

    @Test fun `channel search keeps live channels that carry the tag`() {
        val results = listOf(
            ChannelSearchResult("1", "a", "A", isLive = true, tags = listOf("Speedrun", "English")),
            // The search also matches titles and names: no tag, not kept.
            ChannelSearchResult("2", "speedrunfan", "SpeedrunFan", isLive = true, tags = listOf("English")),
            ChannelSearchResult("3", "c", "C", isLive = false, tags = listOf("speedrun")),
            ChannelSearchResult("1", "a", "A", isLive = true, tags = listOf("Speedrun")),
        )
        assertEquals(listOf("1"), TagMatch.liveTaggedIds(results, " SPEEDRUN "))
    }

    @Test fun `loaded streams are filtered, each channel once, most viewers first`() {
        val loaded = listOf(stream("1", 5, "Cozy"), stream("2", 50, "cozy"), stream("1", 5, "Cozy"), stream("3", 99, "Chill"))
        assertEquals(listOf("2", "1"), TagMatch.loaded(loaded, "cozy").map { it.userId })
    }

    @Test fun `requests from the channel screen are taken once`() {
        TagSearchRequests.request("  ")
        assertNull(TagSearchRequests.pending.value)
        TagSearchRequests.request(" Speedrun ")
        assertEquals("Speedrun", TagSearchRequests.pending.value)
        TagSearchRequests.consume("Other")
        assertEquals("Speedrun", TagSearchRequests.pending.value)
        TagSearchRequests.consume("Speedrun")
        assertNull(TagSearchRequests.pending.value)
    }
}
