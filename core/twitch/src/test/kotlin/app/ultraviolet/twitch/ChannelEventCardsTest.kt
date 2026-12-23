package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.live.ChannelEventCards
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.PlaybackEvent
import app.ultraviolet.twitch.live.RewardState
import app.ultraviolet.twitch.stream.ChannelChange
import app.ultraviolet.twitch.stream.StreamEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelEventCardsTest {
    private var now = 1_000_000L
    private val cards = ChannelEventCards("7") { now }
    private val bob = StreamEvent.User("9", "bob", "Bob")

    @Test fun `an ad break told by both services is one row`() {
        val row = cards.of(PlaybackEvent.Commercial(90, scheduled = true, null))!!
        assertEquals("Ad break of 1 min 30 s, as scheduled", row.text)
        assertEquals(NoticeCategory.AD_BREAK, row.info.category)
        now += 3_000
        val same = StreamEvent.AdBreakBegan(90, "2026-12-23T10:00:00Z", isAutomatic = false, requesterName = "Mia", at = "2026-12-23T10:00:00Z")
        assertNull(cards.of(same))
        now += 600_000
        assertEquals("Ad break of 1 min 30 s, started by Mia", cards.of(same)!!.text)
    }

    @Test fun `the stream starts and ends once each`() {
        assertEquals("The stream started", cards.of(PlaybackEvent.StreamUp(null))!!.text)
        assertNull(cards.of(StreamEvent.StreamOnline("live", "", "")))
        assertEquals("The stream ended", cards.of(StreamEvent.StreamOffline(""))!!.text)
        assertNull(cards.of(PlaybackEvent.StreamDown(null)))
        assertNull(cards.of(PlaybackEvent.ViewCount(5, null)))
    }

    @Test fun `only what changed about the stream is told`() {
        assertEquals("Category: Chess", cards.of(LiveEvent.StreamInfoChanged("7", "Hi", "Chess", "Hi", "Go"))!!.text)
        assertNull(cards.of(ChannelChange.Info("Hi", "Chess")))
        now++
        assertEquals("Title: Bye", cards.of(ChannelChange.Info("Bye", "Chess"))!!.text)
        assertNull(cards.of(LiveEvent.StreamInfoChanged("7", "Bye", "Chess", "Hi", "Chess")))
        now++
        assertEquals("Title: A · Category: B", cards.of(LiveEvent.StreamInfoChanged("7", "A", "B", "Bye", "Chess"))!!.text)
    }

    @Test fun `follows and subs`() {
        val follow = cards.of(StreamEvent.Followed(bob, "2026-12-23T10:00:00Z"))!!
        assertEquals("Bob followed", follow.text)
        assertTrue(NoticeInfo.STACK in follow.info.params)
        assertNull(cards.of(StreamEvent.Followed(bob, "2026-12-23T10:00:00Z")))
        val sub = cards.of(StreamEvent.Subscribed(bob, "2000", isGift = false, "2026-12-23T10:00:00Z"))!!
        assertEquals("Bob subscribed at Tier 2", sub.text)
        assertTrue(NoticeInfo.UNSHARED in sub.info.params)
        assertNull(cards.of(StreamEvent.Subscribed(bob, "1000", isGift = true, "2026-12-23T10:00:00Z")))
        assertEquals("Bob's sub ended", cards.of(ChannelChange.SubscriptionEnded("9", "bob", "Bob", false, "2026-12-23T10:00:00Z"))!!.text)
    }

    @Test fun `a reward's changes, not its redemptions`() {
        fun state(cost: Long, enabled: Boolean = true, paused: Boolean = false) =
            LiveEvent.RewardUpdated("7", RewardState("r", inStock = true, paused = paused, enabled = enabled, title = "Hydrate", cost = cost))
        assertNull(cards.of(state(100))) // not known before: nothing to compare with
        assertNull(cards.of(state(100)))
        assertEquals("Reward Hydrate: now costs 1,500 points", cards.of(state(1500))!!.text)
        assertNull(cards.of(ChannelChange.RewardUpdated("r", "Hydrate", 1500, enabled = true, paused = false)))
        now++
        assertEquals("Reward Hydrate: paused", cards.of(state(1500, paused = true))!!.text)
        assertEquals("New reward: Dance (1 point)", cards.of(LiveEvent.RewardListed("7", true, "d", "Dance", 1))!!.text)
        assertNull(cards.of(ChannelChange.RewardListed(true, "d", "Dance", 1)))
        assertEquals("Reward removed: Dance", cards.of(ChannelChange.RewardListed(false, "d", "Dance", 1))!!.text)
        assertEquals("Hydrate: Bob got the points back", cards.of(ChannelChange.RedemptionDone("x", "Bob", "Hydrate", refunded = true))!!.text)
    }

    @Test fun `goals`() {
        fun goal(step: String, current: Long) = cards.of(LiveEvent.GoalChanged("7", "g", step, "FOLLOWERS", "Party at 1,000", current, 1000))
        val new = goal("created", 900)!!
        assertEquals("New goal: 1,000 followers", new.text)
        assertEquals("Party at 1,000", new.info.params["detail"])
        assertNull(goal("updated", 950))
        assertEquals("Goal reached: 1,000 followers", goal("achieved", 1000)!!.text)
        assertEquals("Goal over: 950 of 1,000 followers", ChannelEventCards("7").of(LiveEvent.GoalChanged("7", "g", "finished", "FOLLOWERS", "", 950, 1000))!!.text)

        fun community(step: String, status: String, given: Long) = cards.of(LiveEvent.CommunityGoalChanged("7", "c", step, "New game", status, 500, given))
        assertEquals("New community goal: New game (500 points)", community("created", "STARTED", 0)!!.text)
        assertNull(community("updated", "STARTED", 100))
        assertEquals("Community goal reached: New game", community("updated", "ENDED", 500)!!.text)
        assertNull(community("updated", "ENDED", 500))
    }

    @Test fun `points earned, charity and shoutouts received`() {
        assertEquals("You earned 50 channel points for the bonus", cards.of(LiveEvent.PointsEarned("5", "7", 50, "CLAIM", null))!!.text)
        assertNull(cards.of(LiveEvent.PointsEarned("5", "7", 350, "WATCH_STREAK", null)))
        val charity = cards.of(ChannelChange.Charity("c", started = false, "Trees", "120.50 USD"))!!
        assertEquals("Charity campaign for Trees ended", charity.text)
        assertEquals("Raised: 120.50 USD", charity.info.params["detail"])
        val shoutout = cards.of(ChannelChange.ShoutoutReceived("9", "bob", "Bob", 1, "2026-12-23T10:00:00Z"))!!
        assertEquals("Bob gave this channel a shoutout", shoutout.text)
        assertEquals("Seen by 1 viewer", shoutout.info.params["detail"])
        assertTrue(ChannelEventCards.RECEIVED in shoutout.info.params)
    }
}
