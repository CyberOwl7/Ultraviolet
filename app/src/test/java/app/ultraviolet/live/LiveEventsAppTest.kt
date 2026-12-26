package app.ultraviolet.live

import app.ultraviolet.emotes.PersonalEmotes
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveSnapshot
import app.ultraviolet.twitch.live.PinnedChat
import app.ultraviolet.ui.chat.DismissedBanners
import app.ultraviolet.ui.live.LiveBanner
import app.ultraviolet.twitch.events.ApproachingTrain
import app.ultraviolet.twitch.events.TrainDetails
import app.ultraviolet.twitch.events.TrainKind
import app.ultraviolet.ui.live.LiveBannerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveEventsAppTest {
    private fun poll(status: String, id: String = "p1") = Poll(id, "Next game?", listOf(Poll.Choice("a", "A", 3), Poll.Choice("b", "B", 5)), status = status)
    private fun prediction(status: String, id: String = "x1") = Prediction(id, "Win?", winningOutcomeId = "o1", outcomes = listOf(Prediction.Outcome("o1", "Yes")), status = status)
    private fun pin(id: String = "pin1", endsAt: Long? = null) = PinnedChat(id, "42", "m", "9", "v", "V", "#fff", "hello", "Mod", endsAt)

    // ---- Banners -----------------------------------------------------------------------------------------------

    @Test fun `a poll shows while active, then with its result for a while`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.PollChanged("42", poll("ACTIVE")))
        assertEquals(listOf("poll:p1"), state.current.value.map { it.key })
        advanceTimeBy(10 * 60_000L)
        assertEquals(1, state.current.value.size) // an active poll never times out here
        state.apply(LiveEvent.PollChanged("42", poll("COMPLETED")))
        assertFalse((state.current.value.single() as LiveBanner.PollBanner).poll.isActive)
        advanceTimeBy(LiveBannerState.RESULT_MS + 1)
        runCurrent()
        assertTrue(state.current.value.isEmpty())
    }

    @Test fun `predictions stay through locking and pending, and go after the result`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.PredictionChanged("42", prediction("ACTIVE")))
        state.apply(LiveEvent.PredictionChanged("42", prediction("LOCKED")))
        state.apply(LiveEvent.PredictionChanged("42", prediction("RESOLVE_PENDING")))
        advanceTimeBy(LiveBannerState.RESULT_MS * 3)
        assertEquals("RESOLVE_PENDING", (state.current.value.single() as LiveBanner.PredictionBanner).prediction.status)
        state.apply(LiveEvent.PredictionChanged("42", prediction("RESOLVED")))
        advanceTimeBy(LiveBannerState.RESULT_MS + 1)
        runCurrent()
        assertTrue(state.current.value.isEmpty())
    }

    @Test fun `the hype train end keeps the last level`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.HypeTrainChanged(HypeTrain("t", "42", 4, 100, 500, 900, expiresAtMillis = null)))
        state.apply(LiveEvent.HypeTrainChanged(HypeTrain("t", "42", 0, 0, 0, 0, null, endReason = "COMPLETED")))
        val train = (state.current.value.single() as LiveBanner.HypeTrainBanner).train
        assertEquals(4, train.level)
        assertTrue(train.ended)
        advanceTimeBy(LiveBannerState.HYPE_END_MS + 1)
        runCurrent()
        assertTrue(state.current.value.isEmpty())
    }

    @Test fun `pins come and go, and moderators and the broadcaster don't get a second one`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.Pinned(pin()))
        assertEquals(listOf("pin:pin1"), state.current.value.map { it.key })
        state.apply(LiveEvent.Unpinned("42", "other"))
        assertEquals(1, state.current.value.size)
        state.apply(LiveEvent.Unpinned("42", "pin1"))
        assertTrue(state.current.value.isEmpty())

        val mod = LiveBannerState(backgroundScope).apply { skipPins = true; skipPollsAndPredictions = true }
        mod.apply(LiveEvent.Pinned(pin()))
        mod.apply(LiveEvent.PollChanged("42", poll("ACTIVE")))
        mod.apply(LiveEvent.HypeTrainChanged(HypeTrain("t", "42", 1, 1, 2, 1, null)))
        assertEquals(listOf("hype:t"), mod.current.value.map { it.key })
    }

    @Test fun `the snapshot fills in only what events haven't said`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.PredictionChanged("42", prediction("LOCKED", id = "new")))
        state.fill(LiveSnapshot(poll = poll("ACTIVE"), prediction = prediction("ACTIVE", id = "old"), pin = pin()))
        val keys = state.current.value.map { it.key }
        assertEquals(listOf("pin:pin1", "prediction:new", "poll:p1"), keys)
        // An ended poll in the snapshot isn't brought up for someone joining now.
        val other = LiveBannerState(backgroundScope)
        other.fill(LiveSnapshot(poll = poll("COMPLETED")))
        assertTrue(other.current.value.isEmpty())
    }

    @Test fun `what ended during a gap goes with the next snapshot, unless told of since`() = runTest {
        val state = LiveBannerState(backgroundScope)
        state.apply(LiveEvent.PollChanged("42", poll("ACTIVE")))
        state.apply(LiveEvent.PredictionChanged("42", prediction("LOCKED")))
        state.apply(LiveEvent.Pinned(pin()))
        val told = System.currentTimeMillis()
        state.fill(LiveSnapshot(), asked = told - 60_000)
        assertEquals(3, state.current.value.size)
        state.fill(LiveSnapshot(prediction = prediction("LOCKED")), asked = told + 60_000)
        assertEquals(listOf("prediction:x1"), state.current.value.map { it.key })
    }

    @Test fun `a poll whose end was missed goes a little after its time`() = runTest {
        val state = LiveBannerState(backgroundScope)
        val started = java.time.Instant.now().toString()
        state.apply(LiveEvent.PollChanged("42", poll("ACTIVE").copy(startedAt = started, duration = 60)))
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, state.current.value.size)
        advanceTimeBy(LiveBannerState.POLL_GRACE_MS + 1)
        runCurrent()
        assertTrue(state.current.value.isEmpty())
    }

    // ---- Dismissed banners -------------------------------------------------------------------------------------

    @Test fun `dismissals are stored with an expiry and come back after a restart`() = runTest {
        var stored = setOf<String>()
        var now = 1_000_000L
        val first = DismissedBanners({ stored }, { stored = it }, backgroundScope) { now }
        runCurrent()
        first.add("poll:p1")
        runCurrent()
        assertTrue("poll:p1" in first)
        assertEquals(1, stored.size)

        val second = DismissedBanners({ stored }, { stored = it }, backgroundScope) { now }
        runCurrent()
        assertTrue("poll:p1" in second)
        now += DismissedBanners.KEEP_MS + 1
        assertFalse("poll:p1" in second)
        second.add("pin:x") // writing drops what expired
        runCurrent()
        assertEquals(listOf("pin:x"), stored.mapNotNull { DismissedBanners.decode(it)?.first })

        second.clear()
        assertTrue(stored.isEmpty())
        assertFalse("pin:x" in second)
    }

    @Test fun `a hidden banner can be brought back`() = runTest {
        var stored = setOf<String>()
        val banners = DismissedBanners({ stored }, { stored = it }, backgroundScope) { 0L }
        runCurrent()
        banners.add("modpin:m1")
        runCurrent()
        val before = banners.version.value
        banners.remove("modpin:m1")
        runCurrent()
        assertFalse("modpin:m1" in banners)
        assertTrue(stored.isEmpty())
        assertTrue(banners.version.value > before)
    }

    @Test fun `a dismissal made before the stored ones are read doesn't lose them`() = runTest {
        var stored = setOf(DismissedBanners.encode("old", Long.MAX_VALUE))
        val banners = DismissedBanners({ stored }, { stored = it }, backgroundScope) { 0L }
        banners.add("new") // before the load ran
        runCurrent()
        assertEquals(setOf("old", "new"), stored.mapNotNull { DismissedBanners.decode(it)?.first }.toSet())
        assertNull(DismissedBanners.decode("garbage"))
    }

    // ---- Personal 7TV emotes -----------------------------------------------------------------------------------

    private fun e(name: String) = Emote(name, "id-$name", EmoteProvider.SevenTv, false, false, 28, 28, listOf("https://x/$name"))

    @Test fun `personal emotes belong to whoever is entitled to the set`() {
        val personal = PersonalEmotes()
        personal.setCreated("set")
        personal.setChanged(SevenTvEvent.EmoteSetChanged("set", listOf(e("Mine"), e("Two")), emptyList(), emptyList(), null))
        assertNull(personal.index("7")) // nobody has it yet
        personal.entitle("7", "set", granted = true)
        assertEquals(setOf("Mine", "Two"), personal.index("7")!!.all.map { it.name }.toSet())
        assertNull(personal.index("8"))
        personal.setChanged(SevenTvEvent.EmoteSetChanged("set", emptyList(), listOf("id-Two"), emptyList(), null))
        assertEquals(listOf("Mine"), personal.index("7")!!.all.map { it.name })
        personal.entitle("7", "set", granted = false)
        assertNull(personal.index("7"))
    }

    @Test fun trainDetailsStayAndOldAnswersDont() = runTest {
        val state = LiveBannerState(backgroundScope)
        fun train(total: Long, details: TrainDetails? = null, end: String? = null) =
            LiveEvent.HypeTrainChanged(HypeTrain("t", "1", level = 2, progress = total, goal = 1000, total = total, expiresAtMillis = null, endReason = end, details = details))
        fun shown() = (state.current.value.single() as LiveBanner.HypeTrainBanner).train
        val golden = TrainDetails(TrainKind.GoldenKappa)
        val soon = ApproachingTrain("s", "1", TrainKind.Treasure, eventsLeft = 1, expiresAtMillis = null)
        state.apply(LiveEvent.HypeTrainApproaching("1", soon))
        assertEquals(LiveBanner.ApproachingBanner(soon), state.current.value.single())
        state.apply(train(100))
        state.apply(LiveEvent.HypeTrainApproaching("1", soon)) // it runs already
        state.apply(train(100, golden))
        state.apply(train(300))
        assertEquals(300L to golden, shown().total to shown().details)
        // Asked before the last message, answered after it.
        state.apply(train(200, TrainDetails(TrainKind.Treasure)))
        assertEquals(300L to TrainKind.Treasure, shown().total to shown().details?.kind)
        state.apply(train(0, end = "COMPLETED"))
        assertEquals(2, shown().level)
        state.apply(train(300, golden))
        assertTrue(shown().ended)
        advanceTimeBy(LiveBannerState.HYPE_END_MS + 1)
        assertTrue(state.current.value.isEmpty())
        state.apply(train(300, golden))
        assertTrue(state.current.value.isEmpty())
    }
}
