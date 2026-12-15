package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.LatencyMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** BandwidthMemory and LatencyMemory written out at one launch and read back at the next (PlaybackMemoryStore). */
class PlaybackMemoryPersistTest {
    @After
    fun forget() {
        BandwidthMemory.clear()
        LatencyMemory.clear()
    }

    private val hour = 60 * 60_000L

    @Test
    fun bandwidthComesBackAtTheNextLaunch() {
        BandwidthMemory.remember(false, BandwidthMemory.Known(6_000_000, 9_000_000), nowMs = 1_000)
        val saved = BandwidthMemory.snapshot(nowMs = 1_000, wallNowMs = 50 * hour)
        BandwidthMemory.clear()
        // Next launch, three hours later; the elapsed-realtime clock restarted (a reboot).
        BandwidthMemory.restore(saved, nowMs = 10, wallNowMs = 53 * hour)
        assertEquals(BandwidthMemory.Known(6_000_000, 9_000_000), BandwidthMemory.recall(false, nowMs = 20))
        assertNull(BandwidthMemory.recall(true, nowMs = 20))
    }

    @Test
    fun bandwidthTooOldIsNotTakenBack() {
        BandwidthMemory.remember(true, BandwidthMemory.Known(2_000_000, 3_000_000), nowMs = 0)
        val saved = BandwidthMemory.snapshot(nowMs = 0, wallNowMs = 0)
        BandwidthMemory.clear()
        BandwidthMemory.restore(saved, nowMs = 0, wallNowMs = BandwidthMemory.RESTORE_MAX_AGE_MS + 1)
        assertNull(BandwidthMemory.recall(true, nowMs = 0))
    }

    @Test
    fun latencyKeepsItsAgeAcrossLaunches() {
        LatencyMemory.remember(false, LatencyMode.Low, "chan", 2_500, nowMs = 0)
        val saved = LatencyMemory.snapshot(nowMs = 0, wallNowMs = 0)
        LatencyMemory.clear()
        LatencyMemory.restore(saved, nowMs = 5_000, wallNowMs = 10 * 60_000L)
        assertEquals(2_500L, LatencyMemory.recall(false, LatencyMode.Low, "chan", nowMs = 5_000))
        // 30 minutes after it was learned (20 after the restore), it's gone as it would be in one run.
        assertNull(LatencyMemory.recall(false, LatencyMode.Low, "chan", nowMs = 5_000 + 20 * 60_000L + 1))
    }

    @Test
    fun garbageIsSkipped() {
        BandwidthMemory.restore("nonsense\nfalse,x,1,2\n,,,", nowMs = 0, wallNowMs = 0)
        LatencyMemory.restore("true,NoSuchMode,c,1,0\n1,2", nowMs = 0, wallNowMs = 0)
        assertNull(BandwidthMemory.recall(false, nowMs = 0))
        assertNull(LatencyMemory.recall(true, LatencyMode.Low, "c", nowMs = 0))
    }
}
