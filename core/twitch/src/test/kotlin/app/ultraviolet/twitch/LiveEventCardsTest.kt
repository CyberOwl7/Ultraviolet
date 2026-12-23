package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveEventCards
import app.ultraviolet.twitch.live.PinnedChat
import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveEventCardsTest {
    private val cards = LiveEventCards("7")

    private fun poll(status: String, a: Int = 0, b: Int = 0) =
        cards.of(LiveEvent.PollChanged("7", Poll("p", "Next game?", listOf(Poll.Choice("a", "Chess", a), Poll.Choice("b", "Go", b)), status = status)))

    @Test fun `a poll is its start and its result`() {
        val start = poll("ACTIVE")!!
        assertEquals("Poll: Next game?", start.text)
        assertEquals("Chess · Go", start.info.params["detail"])
        assertEquals("7", start.info.channelId)
        assertNull(poll("ACTIVE", 1))
        val end = poll("COMPLETED", 3, 1)!!
        assertEquals("Winner: Chess (75%, 3 votes)", end.info.params["detail"])
        assertNull(poll("ARCHIVED", 3, 1))
        assertNull(poll("ACTIVE", 3, 1)) // late
    }

    @Test fun `a poll joined at its end, tied or without votes`() {
        assertEquals("Tie: Chess, Go (50%, 2 votes each)", poll("TERMINATED", 2, 2)!!.info.params["detail"])
        val other = LiveEventCards("7").of(LiveEvent.PollChanged("7", Poll("p", "Q", listOf(Poll.Choice("a", "A")), status = "COMPLETED")))!!
        assertEquals("No votes", other.info.params["detail"])
    }

    @Test fun `a prediction from start to result`() {
        fun at(status: String, winner: String? = null) = cards.of(
            LiveEvent.PredictionChanged(
                "7",
                Prediction(
                    "x", "Win?", winner,
                    listOf(Prediction.Outcome("y", "Yes", users = 2, channelPoints = 750), Prediction.Outcome("n", "No", users = 1, channelPoints = 250)),
                    status = status,
                ),
            ),
        )
        assertEquals("Prediction: Win?", at("ACTIVE")!!.text)
        assertNull(at("ACTIVE"))
        assertEquals("Yes 75% · No 25%", at("LOCKED")!!.info.params["detail"])
        assertNull(at("RESOLVE_PENDING"))
        assertEquals("Yes · 1,000 points to 2 viewers", at("RESOLVED", "y")!!.info.params["detail"])
        assertNull(at("RESOLVED", "y"))
        assertNull(at("LOCKED"))
    }

    @Test fun `a hype train's levels, and its end at the last one heard of`() {
        fun train(id: String, level: Int, end: String? = null) =
            cards.of(LiveEvent.HypeTrainChanged(HypeTrain(id, "7", level, 0, 0, 0, null, end)))
        assertEquals("Hype Train started", train("t", 1)!!.text)
        assertNull(train("t", 1))
        assertEquals("Hype Train reached level 3", train("t", 3)!!.text)
        assertNull(train("t", 3))
        assertEquals("Hype Train ended at level 3", train("t", 0, "COMPLETED")!!.text)
        assertNull(train("t", 3))
        assertEquals("Hype Train ended", train("u", 0, "EXPIRED")!!.text)
    }

    @Test fun `around a hype train`() {
        fun news(kind: LiveEvent.HypeTrainNews.Kind, name: String = "", source: String = "") = cards.of(LiveEvent.HypeTrainNews("7", kind, "", name, source))?.text
        assertEquals("A Hype Train is about to start", news(LiveEvent.HypeTrainNews.Kind.APPROACHING))
        assertNull(news(LiveEvent.HypeTrainNews.Kind.APPROACHING))
        assertEquals("Bob leads the Hype Train with Bits", news(LiveEvent.HypeTrainNews.Kind.CONDUCTOR, "Bob", "BITS"))
        assertEquals("Ann leads the Hype Train with subs", news(LiveEvent.HypeTrainNews.Kind.CONDUCTOR, "Ann", "SUBS"))
        assertEquals("The next Hype Train can start", news(LiveEvent.HypeTrainNews.Kind.READY_AGAIN))
    }

    @Test fun `pinned and unpinned messages`() {
        val pin = PinnedChat("p1", "7", "m1", "9", "bob", "Bob", "", "Be nice", pinnedBy = "Mia", endsAtMillis = null)
        val card = cards.of(LiveEvent.Pinned(pin))!!
        assertEquals("Message pinned by Mia", card.text)
        assertEquals("Bob: Be nice", card.info.params["detail"])
        assertNull(cards.of(LiveEvent.Pinned(pin)))
        assertEquals("Message unpinned", cards.of(LiveEvent.Unpinned("7", "p1"))!!.text)
    }

    @Test fun `a raid out is announced and goes, once each`() {
        val raid = Raid("r", "7", "8", "target", "Target", "", 1, null, null)
        assertEquals("A raid to Target is about to start", cards.of(RaidEvent.Update(raid))!!.text)
        assertNull(cards.of(RaidEvent.Update(raid))) // counting down
        val card = cards.of(RaidEvent.Go(raid))!!
        assertEquals(NoticeCategory.RAID_OUT, card.info.category)
        assertEquals("Raiding Target with 1 viewer", card.text)
        assertEquals("target", card.info.login)
        assertNull(cards.of(RaidEvent.Go(raid)))
        assertNull(cards.of(RaidEvent.Update(raid))) // late
        val off = raid.copy(id = "s")
        assertEquals("The raid to Target was called off", cards.of(RaidEvent.Cancelled(off))!!.text)
        assertNull(cards.of(RaidEvent.Update(off)))
    }
}
