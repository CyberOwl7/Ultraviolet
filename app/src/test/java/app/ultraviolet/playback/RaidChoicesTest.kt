package app.ultraviolet.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RaidChoicesTest {
    private val raider = PlayingChannel("raider", "Raider", null)
    private val target = PlayingChannel("target", "Target", null)

    private fun lurking() = NowPlaying().apply {
        started(raider)
        setLurking(true)
    }

    @Test fun `a raid followed by itself goes on lurking`() {
        val now = lurking()
        now.carryChoices("raider", "Target", now = 1_000)
        now.cleared() // the raider's stream stops before the raided one starts
        assertFalse(now.choices.value.lurking)
        now.started(target, now = 5_000)
        assertTrue(now.choices.value.lurking)
        // Only that once: a channel opened after it starts as usual.
        now.started(raider, now = 6_000)
        assertEquals(StreamChoices(), now.choices.value)
        now.started(target, now = 7_000)
        assertEquals(StreamChoices(), now.choices.value)
    }

    @Test fun `back in the app before the raided stream starts, a lurk the app switched on is over`() {
        val now = NowPlaying().apply {
            started(raider)
            setLurking(true, sound = true, auto = true)
        }
        now.carryChoices("raider", "target", now = 1_000)
        now.cleared()
        now.endAutoLurk()
        now.started(target, now = 2_000)
        assertFalse(now.choices.value.lurking)
        // One the user switched on goes on.
        val own = lurking()
        own.carryChoices("raider", "target", now = 1_000)
        own.endAutoLurk()
        own.started(target, now = 2_000)
        assertTrue(own.choices.value.lurking)
    }

    @Test fun `another channel, a late start or another stream playing starts as usual`() {
        val other = lurking()
        other.carryChoices("raider", "target", now = 1_000)
        other.started(PlayingChannel("else", "Else", null), now = 2_000)
        assertEquals(StreamChoices(), other.choices.value)

        val late = lurking()
        late.carryChoices("raider", "target", now = 1_000)
        late.cleared()
        late.started(target, now = 100_000)
        assertEquals(StreamChoices(), late.choices.value)

        val elsewhere = lurking()
        elsewhere.carryChoices("quiet", "target", now = 1_000)
        elsewhere.started(target, now = 2_000)
        assertEquals(StreamChoices(), elsewhere.choices.value)
    }
}
