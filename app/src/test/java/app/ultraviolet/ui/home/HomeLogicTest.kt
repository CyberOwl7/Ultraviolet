package app.ultraviolet.ui.home

import app.ultraviolet.channels.SavedChannel
import app.ultraviolet.follows.FollowedEntry
import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.ScheduleCategory
import app.ultraviolet.twitch.helix.ScheduleSegment
import app.ultraviolet.twitch.helix.ScheduleVacation
import app.ultraviolet.twitch.helix.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class HomeLogicTest {
    private fun stream(id: String, viewers: Int, game: String = "", tags: List<String> = emptyList()) =
        Stream(id = "s$id", userId = id, userLogin = "u$id", userName = "U$id", gameId = game, gameName = "G$game", viewerCount = viewers, tags = tags)

    @Test fun `merges follows and saved channels, live first, each once`() {
        val feed = FollowingFeed.merge(
            followedLive = listOf(stream("1", 10), stream("2", 500)),
            savedLive = listOf(stream("3", 50), stream("1", 10)),
            followed = listOf(
                FollowedEntry("1", "u1", "U1", ""),
                FollowedEntry("2", "u2", "U2", ""),
                FollowedEntry("4", "u4", "zeta", ""),
                FollowedEntry("5", "u5", "Alpha", "a.png"),
            ),
            saved = listOf(SavedChannel("3", "u3", "U3"), SavedChannel("5", "u5", "Alpha"), SavedChannel("6", "u6", "beta")),
        )
        assertEquals(listOf("2", "3", "1"), feed.live.map { it.stream.userId })
        assertEquals(listOf(true, false, true), feed.live.map { it.followed })
        assertEquals(listOf(false, true, false), feed.live.map { it.saved })
        // Offline: by name, ignoring case; channel 5 is both followed and saved, listed once.
        assertEquals(listOf("Alpha", "beta", "zeta"), feed.offline.map { it.displayName })
        val alpha = feed.offline.first()
        assertTrue(alpha.followed && alpha.saved)
        assertEquals("a.png", alpha.avatarUrl)
    }

    @Test fun `recommendations come from the categories most live follows are in`() {
        val live = listOf(stream("1", 100, "a"), stream("2", 5, "b"), stream("3", 5, "b"), stream("4", 1000, "c"), stream("5", 1, ""))
        assertEquals(listOf("b", "c", "a"), Recommendations.categories(live).map { it.first })
        assertEquals(listOf("b"), Recommendations.categories(live, max = 1).map { it.first })
        val picks = Recommendations.unfollowed(listOf(stream("1", 1), stream("7", 1), stream("7", 1), stream("8", 1)), setOf("1"))
        assertEquals(listOf("7", "8"), picks.map { it.userId })
    }

    @Test fun `watched categories come first, two at most, then the follows' ones`() {
        val watched = listOf("w1" to "W1", "w2" to "W2", "w3" to "W3")
        val followed = listOf("w2" to "W2", "f1" to "F1")
        assertEquals(listOf("w1", "w2", "f1"), Recommendations.merge(watched, followed).map { it.first })
        assertEquals(listOf("f1"), Recommendations.merge(emptyList(), listOf("f1" to "F1")).map { it.first })
    }

    @Test fun `active means within 30 days`() {
        val now = Instant.parse("2026-11-25T12:00:00Z").toEpochMilli()
        assertTrue(ModerationTabGate.isRecent("2026-11-20T10:00:00Z", now))
        assertTrue(ModerationTabGate.isRecent("2026-11-01T00:00:00Z", now))
        assertTrue(ModerationTabGate.isRecent("2026-10-26T12:00:00Z", now))
        assertFalse(ModerationTabGate.isRecent("2026-10-20T00:00:00Z", now))
        assertFalse(ModerationTabGate.isRecent(null, now))
        assertFalse(ModerationTabGate.isRecent("not a date", now))
    }

    @Test fun `cards show three tags and how many more`() {
        assertEquals(listOf("a", "b", "c") to 2, visibleTags(listOf("a", "b", "c", "d", "e")))
        assertEquals(listOf("a") to 0, visibleTags(listOf("a")))
    }

    @Test fun `card tags that don't fit move into the plus chip, the first always stays`() {
        val plus = { _: Int -> 20 }
        assertEquals(3, fitTags(listOf(30, 30, 30), 0, plus, 4, 98))
        assertEquals(2, fitTags(listOf(30, 30, 30), 0, plus, 4, 97))
        assertEquals(1, fitTags(listOf(30, 30, 30), 2, plus, 4, 50))
        assertEquals(1, fitTags(listOf(150), 0, plus, 4, 120))
        assertEquals(3, fitTags(listOf(30, 30, 30), 5, plus, 4, Int.MAX_VALUE))
        assertEquals(0, fitTags(emptyList(), 0, plus, 4, 100))
    }

    @Test fun `a lone first tag with no room for its ellipsis goes into the plus chip`() {
        val asked = mutableListOf<Int>()
        val plus = { n: Int -> asked += n; 20 }
        val ellipsis = { 12 }
        // 30 - 20 - 4 = 6 left beside "+4": less than an empty pill's "…", so no tag, "+5".
        assertEquals(0, shownTagCount(1, 5, plus, 4, 30, ellipsis))
        assertEquals(listOf(4), asked)
        assertEquals(1, shownTagCount(1, 5, plus, 4, 50, ellipsis))
        // A "+N" wider than the card is drawn at the card's width.
        assertEquals(0, shownTagCount(1, 5, { 500 }, 4, 50, ellipsis))
        assertEquals(2, shownTagCount(2, 5, plus, 4, 30, ellipsis))
        assertEquals(1, shownTagCount(1, 1, plus, 4, 30, ellipsis))
    }

    @Test fun `offline channels most recently seen live first, then by name`() {
        val feed = FollowingFeed.merge(
            emptyList(), emptyList(),
            listOf(FollowedEntry("1", "u1", "beta", ""), FollowedEntry("2", "u2", "Alpha", ""), FollowedEntry("3", "u3", "gamma", "")),
            emptyList(),
            lastSeen = mapOf("3" to 500L, "1" to 900L),
        )
        assertEquals(listOf("beta", "gamma", "Alpha"), feed.offline.map { it.displayName })
        assertEquals(900L, feed.offline.first().lastLive)
    }

    @Test fun `activity lists upcoming segments and breaks, soonest first`() {
        val now = Instant.parse("2026-11-25T12:00:00Z").toEpochMilli()
        fun seg(id: String, start: String, end: String? = null, canceled: String? = null) =
            ScheduleSegment(id, start, end, "t$id", canceled, ScheduleCategory("c", "Cat"))
        val schedules = listOf(
            ChannelSchedule(
                listOf(
                    seg("past", "2026-11-24T10:00:00Z", "2026-11-24T12:00:00Z"),
                    seg("later", "2026-11-27T18:00:00Z"),
                    seg("running", "2026-11-25T11:00:00Z"), // no end: counts as on for a few hours
                    seg("cancelled", "2026-11-26T18:00:00Z", canceled = "2026-11-26T20:00:00Z"),
                    seg("tooFar", "2026-12-10T18:00:00Z"),
                ),
                "1", "One", "one",
            ),
            ChannelSchedule(null, "2", "Two", "two", ScheduleVacation("2026-11-20T00:00:00Z", "2026-11-30T00:00:00Z")),
        )
        val items = Activity.upcoming(schedules, now)
        assertEquals(listOf("Two", "One", "One"), items.map { it.name })
        assertTrue(items[0] is ActivityItem.Vacation)
        assertEquals(listOf("trunning", "tlater"), items.filterIsInstance<ActivityItem.Scheduled>().map { it.title })
    }

    @Test fun `schedules that could not be read are told apart from ones still loading`() {
        val feed = FollowingFeed.merge(emptyList(), emptyList(), listOf(FollowedEntry("1", "u1", "One", "")), emptyList(), emptyMap())
        assertFalse(FollowingPageState(refreshing = true).activityFailed)
        assertFalse(FollowingPageState(feed, refreshing = true).activityFailed)
        assertFalse(FollowingPageState(feed, activityLoading = true).activityFailed)
        assertFalse(FollowingPageState(feed, activity = emptyList()).activityFailed)
        assertTrue(FollowingPageState(feed).activityFailed)
    }

    @Test fun `swipe zones follow the bars - the tab bar's side changes pages`() {
        val zones = SwipeZones()
        // Tab bar at the bottom: the bottom half swipes it, the top half the categories bar on top.
        assertFalse(zones.swipesPages(y = 100f, height = 1000f, tabBarAtTop = false))
        assertTrue(zones.swipesPages(y = 600f, height = 1000f, tabBarAtTop = false))
        // Tab bar on top (above the categories): the top half changes pages.
        assertTrue(zones.swipesPages(y = 100f, height = 1000f, tabBarAtTop = true))
        assertFalse(zones.swipesPages(y = 600f, height = 1000f, tabBarAtTop = true))
        // Inverted: the other way round.
        assertTrue(zones.copy(inverted = true).swipesPages(y = 100f, height = 1000f, tabBarAtTop = false))
        assertFalse(zones.copy(inverted = true).swipesPages(y = 100f, height = 1000f, tabBarAtTop = true))
        assertTrue(SwipeZones(split = 0.7f).swipesPages(y = 650f, height = 1000f, tabBarAtTop = true))
        assertFalse(zones.pagesOnTop(tabBarAtTop = false))
        // Not measured yet: pages, whichever side the tab bar is on.
        assertTrue(zones.swipesPages(y = 0f, height = 0f, tabBarAtTop = false))
        assertEquals(SwipeZones.MAX_SPLIT, SwipeZones.clampSplit(1f))
    }

    @Test fun `a swipe settles one page on when flung, else on the nearest`() {
        assertEquals(2, settlePage(1.2f, startPage = 1, velocity = -2000f, threshold = 1000f, pageCount = 3))
        assertEquals(0, settlePage(0.9f, startPage = 1, velocity = 2000f, threshold = 1000f, pageCount = 3))
        assertEquals(1, settlePage(1.3f, startPage = 1, velocity = 0f, threshold = 1000f, pageCount = 3))
        assertEquals(2, settlePage(1.6f, startPage = 1, velocity = 0f, threshold = 1000f, pageCount = 3))
        assertEquals(2, settlePage(2f, startPage = 2, velocity = -2000f, threshold = 1000f, pageCount = 3)) // last page
    }

    @Test fun `guests get only the sections that work without an account`() {
        assertEquals(listOf(HomeSection.Live, HomeSection.Activity, HomeSection.Offline), sectionsOf(HomePage.Following, guest = false))
        assertEquals(listOf(HomeSection.Live, HomeSection.Offline), sectionsOf(HomePage.Following, guest = true))
        assertEquals(listOf(HomeSection.TopCategories, HomeSection.Recommendations, HomeSection.Networking), sectionsOf(HomePage.Browse, guest = false))
        assertEquals(listOf(HomeSection.TopCategories), sectionsOf(HomePage.Browse, guest = true))
    }
}
