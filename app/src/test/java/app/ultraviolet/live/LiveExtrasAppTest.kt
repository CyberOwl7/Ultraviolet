package app.ultraviolet.live

import androidx.media3.common.Player
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.PlaybackEvent
import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.ui.live.RaidFollow
import app.ultraviolet.ui.live.StreamEnd
import app.ultraviolet.ui.live.StreamLive
import app.ultraviolet.ui.live.StreamLiveUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveExtrasAppTest {
    private val created = 1_000_000L
    private fun raid(id: String = "r1", source: String = "42", viewers: Int = 10) =
        Raid(id, source, "7", "target", "Target", "", viewers, createdAtMillis = created, forceAfterSeconds = 90)

    // ---- Raids --------------------------------------------------------------------------------------------------

    @Test fun `a raid counts down, goes, and the banner leaves a while later`() {
        var s = StreamLiveUi()
        s = StreamLive.onRaid(s, RaidEvent.Update(raid(viewers = 5)), "42", created + 1_000)
        assertFalse(s.raid!!.gone)
        assertEquals(89, StreamLive.secondsLeft(s.raid.raid, created + 1_000))
        assertEquals(0, StreamLive.secondsLeft(s.raid.raid, created + 200_000)) // never below 0
        s = StreamLive.onRaid(s, RaidEvent.Go(raid(viewers = 300)), "42", created + 20_000)
        assertTrue(s.raid!!.gone)
        assertEquals(created + 20_000, s.raid.goneAtMillis)
        // Twitch repeats the go and a late countdown message: neither moves or undoes it.
        s = StreamLive.onRaid(s, RaidEvent.Go(raid(viewers = 301)), "42", created + 21_000)
        s = StreamLive.onRaid(s, RaidEvent.Update(raid(viewers = 301)), "42", created + 21_500)
        assertTrue(s.raid!!.gone)
        assertEquals(created + 20_000, s.raid.goneAtMillis)
        assertEquals(301, s.raid.raid.viewers)
        assertSame(s, StreamLive.expire(s, created + 20_000 + StreamLive.GONE_KEEP_MS))
        assertNull(StreamLive.expire(s, created + 20_001 + StreamLive.GONE_KEEP_MS).raid)
    }

    @Test fun `cancelled, silent and incoming raids`() {
        var s = StreamLive.onRaid(StreamLiveUi(), RaidEvent.Update(raid()), "42", created)
        assertNull(StreamLive.onRaid(s, RaidEvent.Cancelled(raid()), "42", created + 5_000).raid)
        // A cancel of another raid leaves this one.
        assertEquals("r1", StreamLive.onRaid(s, RaidEvent.Cancelled(raid(id = "r2")), "42", created).raid!!.raid.id)
        // No news for a minute during the countdown: gone.
        assertNull(StreamLive.expire(s, created + StreamLive.SILENT_DROP_MS + 1).raid)
        // A raid out of another channel (incoming raids are chat cards already): ignored.
        s = StreamLive.onRaid(StreamLiveUi(), RaidEvent.Update(raid(source = "99")), "42", created)
        assertNull(s.raid)
        // The stream coming up again ends a raid banner.
        s = StreamLive.onRaid(StreamLiveUi(), RaidEvent.Go(raid()), "42", created)
        assertNull(StreamLive.onPlayback(s, PlaybackEvent.StreamUp(null), created).raid)
    }

    @Test fun `following a raid only when asked, once, soon after it went, never on the own channel`() {
        val s = StreamLive.onRaid(StreamLiveUi(), RaidEvent.Go(raid()), "42", created)
        val r = s.raid
        assertEquals(RaidFollow("r1", "target", created), StreamLive.follow(r, enabled = true, ownChannel = false, dismissed = false, alreadyFollowed = null, now = created + 1_000))
        assertNull(StreamLive.follow(r, enabled = false, ownChannel = false, dismissed = false, alreadyFollowed = null, now = created))
        assertNull(StreamLive.follow(r, enabled = true, ownChannel = true, dismissed = false, alreadyFollowed = null, now = created))
        assertNull(StreamLive.follow(r, enabled = true, ownChannel = false, dismissed = true, alreadyFollowed = null, now = created))
        assertNull(StreamLive.follow(r, enabled = true, ownChannel = false, dismissed = false, alreadyFollowed = "r1", now = created))
        assertNull(StreamLive.follow(r, enabled = true, ownChannel = false, dismissed = false, alreadyFollowed = null, now = created + StreamLive.FOLLOW_WITHIN_MS + 1))
        val countdown = StreamLive.onRaid(StreamLiveUi(), RaidEvent.Update(raid()), "42", created).raid
        assertNull(StreamLive.follow(countdown, enabled = true, ownChannel = false, dismissed = false, alreadyFollowed = null, now = created))
    }

    // ---- Stream up / down, viewers --------------------------------------------------------------------------------

    @Test fun `viewer count, stream down and up`() {
        var s = StreamLive.onPlayback(StreamLiveUi(), PlaybackEvent.ViewCount(1234, null), 1)
        assertEquals(1234, s.viewers)
        s = StreamLive.onPlayback(s, PlaybackEvent.StreamDown(null), 5)
        assertEquals(5L, s.endedAtMillis)
        assertNull(s.upAtMillis)
        s = StreamLive.onPlayback(s, PlaybackEvent.StreamUp(null), 9)
        assertNull(s.endedAtMillis)
        assertEquals(9L, s.upAtMillis)
        assertSame(s, StreamLive.onPlayback(s, PlaybackEvent.Commercial(90, false, null), 10))
    }

    @Test fun `a stream that ended has played out once the player stalls, ends or fails`() {
        assertFalse(StreamEnd.playedOut(Player.STATE_READY, failed = false))
        assertTrue(StreamEnd.playedOut(Player.STATE_BUFFERING, failed = false))
        assertTrue(StreamEnd.playedOut(Player.STATE_ENDED, failed = false))
        assertTrue(StreamEnd.playedOut(Player.STATE_IDLE, failed = false))
        assertTrue(StreamEnd.playedOut(Player.STATE_READY, failed = true))
    }

    // ---- Gifted subs on the user card ----------------------------------------------------------------------------

    @Test fun `gifted subs come from the running totals in this chat's gift notices`() {
        fun gift(user: String, total: String?, key: String) = app.ultraviolet.ui.channel.ChatEventLine(
            key, "gift",
            app.ultraviolet.twitch.chat.NoticeInfo(
                app.ultraviolet.twitch.chat.NoticeCategory.COMMUNITY_GIFT, channelId = "42", userId = user,
                params = listOfNotNull(total?.let { "cumulative_total" to it }).toMap(),
            ),
            userMessage = null,
        )
        val lines = listOf(gift("5", "20", "a"), gift("5", "25", "b"), gift("6", null, "c"), gift("7", "0", "d"))
        assertEquals(25, app.ultraviolet.ui.live.GiftedSubs.total(lines, "5"))
        assertNull(app.ultraviolet.ui.live.GiftedSubs.total(lines, "6")) // didn't share the total
        assertNull(app.ultraviolet.ui.live.GiftedSubs.total(lines, "7"))
        assertNull(app.ultraviolet.ui.live.GiftedSubs.total(lines, "8"))
    }

    // ---- Channel points ---------------------------------------------------------------------------------------

    @Test fun `points events update the balance and the waiting bonus of this channel only`() {
        val base = ChannelPoints("42", balance = 1_000, claimId = null, rewards = emptyMap())
        var p: ChannelPoints? = PointsLive.apply(base, LiveEvent.ClaimAvailable("u", "42", "c1"), "42")
        assertEquals("c1", p!!.claimId)
        // Watching earns points: the balance follows, the bonus still waits.
        p = PointsLive.apply(p, LiveEvent.PointsEarned("u", "42", 10, "WATCH", balance = 1_010), "42")
        assertEquals(1_010L, p!!.balance)
        assertEquals("c1", p.claimId)
        // Claimed (anywhere): nothing waits; without a balance in the message it's counted on.
        p = PointsLive.apply(p, LiveEvent.PointsEarned("u", "42", 50, "CLAIM", balance = null), "42")
        assertEquals(1_060L, p!!.balance)
        assertNull(p.claimId)
        // Another channel's events don't touch this one.
        assertEquals(300L, PointsLive.apply(p, LiveEvent.PointsSpent("u", "42", 300), "42")?.balance)
        assertSame(p, PointsLive.apply(p, LiveEvent.PointsSpent("u", "77", 300), "42"))
        assertSame(p, PointsLive.apply(p, LiveEvent.ClaimAvailable("u", "77", "c2"), "42"))
        assertSame(p, PointsLive.apply(p, LiveEvent.PointsEarned("u", "77", 10, "WATCH", 5), "42"))
        // Before the first read (or without one): the bonus still shows.
        val fresh = PointsLive.apply(null, LiveEvent.ClaimAvailable("u", "42", "c3"), "42")
        assertEquals("c3", fresh!!.claimId)
        assertNull(fresh.balance)
    }
}
