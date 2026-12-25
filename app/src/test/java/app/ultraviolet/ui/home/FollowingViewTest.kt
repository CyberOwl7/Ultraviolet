package app.ultraviolet.ui.home

import app.ultraviolet.channels.ChannelGroup
import app.ultraviolet.twitch.helix.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingViewTest {
    private fun live(id: String, viewers: Int, game: String, started: String, language: String = "en", title: String = "", tags: List<String> = emptyList()) =
        LiveEntry(
            Stream(id = "s$id", userId = id, userLogin = "login$id", userName = "Name$id", gameName = game, title = title, viewerCount = viewers, startedAt = started, language = language, tags = tags),
            followed = true, saved = false,
        )

    private fun offline(id: String, name: String, lastLive: Long = 0) = OfflineEntry(id, name.lowercase(), name, "", followed = true, saved = false, lastLive = lastLive)

    /** As FollowingFeed.merge leaves it: by viewers. */
    private val feed = FollowingFeed(
        live = listOf(
            live("1", 900, "Chess", "2026-12-24T10:00:00Z", title = "Road to 2000", tags = listOf("English")),
            live("2", 500, "Art", "2026-12-24T12:00:00Z", language = "de"),
            live("3", 40, "Chess", "2026-12-24T08:00:00Z", language = "de", tags = listOf("Blitz")),
            live("4", 5, "", "", title = "Hello"),
        ),
        offline = listOf(offline("7", "Zed", 300), offline("8", "Bob", 200), offline("9", "Amy")),
    )
    private val groups = listOf(ChannelGroup("g1", "Late", setOf("3", "7")), ChannelGroup("g2", "Early", setOf("3", "1", "9")), ChannelGroup("g3", "Empty"))

    private fun ids(order: FollowingOrder = FollowingOrder(), filter: FollowingFilter = FollowingFilter(), watched: Map<String, Long> = emptyMap()) =
        FollowingView.live(feed, order, filter, groups, watched).flatMap { p -> p.items.map { it.stream.userId } }

    @Test fun `by default the page is as the feed comes, under no header`() {
        assertEquals(listOf(FollowingPart("rest", null, feed.live)), FollowingView.live(feed, FollowingOrder(), FollowingFilter(), groups, emptyMap()))
        assertEquals(listOf(FollowingPart("rest", null, feed.offline)), FollowingView.offline(feed, FollowingOrder(), FollowingFilter(), groups, emptyMap()))
        assertFalse(FollowingFilter().active)
    }

    @Test fun `live orders`() {
        assertEquals(listOf("4", "3", "2", "1"), ids(FollowingOrder(LiveSort.FewestViewers)))
        assertEquals(listOf("2", "1", "3", "4"), ids(FollowingOrder(LiveSort.JustStarted)))
        assertEquals(listOf("3", "1", "2", "4"), ids(FollowingOrder(LiveSort.LiveLongest)))
        assertEquals(listOf("1", "2", "3", "4"), ids(FollowingOrder(LiveSort.Name)))
        // Same category: most viewers first; without one: last.
        assertEquals(listOf("2", "1", "3", "4"), ids(FollowingOrder(LiveSort.Category)))
        assertEquals(listOf("3", "1", "2", "4"), ids(FollowingOrder(LiveSort.MostWatched), watched = mapOf("login3" to 50L)))
    }

    @Test fun `offline orders`() {
        fun names(sort: OfflineSort, watched: Map<String, Long> = emptyMap()) =
            FollowingView.offline(feed, FollowingOrder(offline = sort), FollowingFilter(), groups, watched).flatMap { p -> p.items.map { it.displayName } }
        assertEquals(listOf("Zed", "Bob", "Amy"), names(OfflineSort.LastLive))
        assertEquals(listOf("Amy", "Bob", "Zed"), names(OfflineSort.Name))
        assertEquals(listOf("Amy", "Zed", "Bob"), names(OfflineSort.MostWatched, mapOf("amy" to 9L)))
    }

    @Test fun `filters by words, group, category and language together`() {
        assertEquals(listOf("1"), ids(filter = FollowingFilter(text = "road CHESS")))
        assertEquals(listOf("3"), ids(filter = FollowingFilter(text = "blitz")))
        assertEquals(listOf("1", "3"), ids(filter = FollowingFilter(group = "g2")))
        assertEquals(listOf("3"), ids(filter = FollowingFilter(categories = setOf("Chess"), languages = setOf("de"))))
        assertEquals(emptyList<String>(), ids(filter = FollowingFilter(group = "g3")))
        // A deleted group hides nothing.
        assertEquals(4, ids(filter = FollowingFilter(group = "gone")).size)
    }

    @Test fun `a picked category or language leaves the offline channels alone`() {
        val filter = FollowingFilter(categories = setOf("Chess"))
        assertTrue(filter.active)
        assertFalse(filter.activeOffline)
        assertEquals(3, FollowingView.offline(feed, FollowingOrder(), filter, groups, emptyMap()).sumOf { it.items.size })
        assertEquals(1, FollowingView.offline(feed, FollowingOrder(), FollowingFilter(text = "bo"), groups, emptyMap()).sumOf { it.items.size })
    }

    @Test fun `under groups each channel shows once, in the first of its groups, the others last`() {
        val order = FollowingOrder(grouping = FollowingGrouping.Groups)
        val parts = FollowingView.live(feed, order, FollowingFilter(), groups, emptyMap())
        assertEquals(listOf("Late" to listOf("3"), "Early" to listOf("1"), null to listOf("2", "4")), parts.map { p -> p.title to p.items.map { it.stream.userId } })
        val offline = FollowingView.offline(feed, order, FollowingFilter(), groups, emptyMap())
        assertEquals(listOf("Late", "Early", null), offline.map { it.title })
        // One group picked: no headers.
        assertEquals(listOf(null), FollowingView.live(feed, order, FollowingFilter(group = "g2"), groups, emptyMap()).map { it.title })
    }

    @Test fun `under categories in the order of the sorted list`() {
        val parts = FollowingView.live(feed, FollowingOrder(LiveSort.JustStarted, grouping = FollowingGrouping.Category), FollowingFilter(), groups, emptyMap())
        assertEquals(listOf("Art" to 1, "Chess" to 2, null to 1), parts.map { it.title to it.items.size })
        assertEquals(1, FollowingView.offline(feed, FollowingOrder(grouping = FollowingGrouping.Category), FollowingFilter(), groups, emptyMap()).size)
    }

    @Test fun `choices are counted, and a picked one stays without streams`() {
        assertEquals(listOf(FilterChoice("Chess", 2), FilterChoice("Art", 1), FilterChoice("Golf", 0)), FollowingView.categories(feed, setOf("Golf")))
        assertEquals(listOf(FilterChoice("de", 2), FilterChoice("en", 2)), FollowingView.languages(feed, emptySet()))
    }
}
