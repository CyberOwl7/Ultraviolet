package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.LatencyMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyMemoryTest {
    @After
    fun tearDown() = LatencyMemory.clear()

    private fun remember(channel: String, levelMs: Long, atMs: Long = 0) =
        LatencyMemory.remember(metered = false, mode = LatencyMode.Low, channel = channel, levelMs = levelMs, nowMs = atMs)

    private fun recall(channel: String, nowMs: Long = 0) = LatencyMemory.recall(false, LatencyMode.Low, channel, nowMs)

    @Test
    fun oneTroubledChannelDoesNotCarryOver() {
        remember("laggy", 3_500)
        assertNull(recall("other"))
        // The same channel opened again starts where it was.
        assertEquals(3_500L, recall("laggy"))
    }

    @Test
    fun twoOtherChannelsGiveTheLowestOfThem() {
        remember("laggy", 3_500)
        remember("fine", 1_500)
        assertEquals(1_500L, recall("third"))
    }

    @Test
    fun aSlowConnectionShowsOnEveryChannel() {
        remember("a", 3_000)
        remember("b", 3_250)
        assertEquals(3_000L, recall("c"))
    }

    @Test
    fun oldLevelsAreForgotten() {
        remember("a", 3_000, atMs = 0)
        remember("b", 3_000, atMs = 0)
        assertNull(recall("c", nowMs = LatencyMemory.MAX_AGE_MS + 1))
    }

    @Test
    fun otherNetworkOrModeIsSeparate() {
        remember("a", 3_000)
        remember("b", 3_000)
        assertNull(LatencyMemory.recall(metered = true, mode = LatencyMode.Low, channel = "c", nowMs = 0))
    }
}
