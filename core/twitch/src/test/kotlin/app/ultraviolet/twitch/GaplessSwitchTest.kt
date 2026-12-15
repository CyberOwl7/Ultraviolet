package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.GaplessSwitch
import app.ultraviolet.twitch.playback.StreamSwitcher
import app.ultraviolet.twitch.playback.SwitchSide
import app.ultraviolet.twitch.playback.SwitchStep
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GaplessSwitchTest {
    private val t0 = 1_700_000_000_000L
    private fun playing(at: Long, ahead: Long = 4_000) = SwitchSide(ready = true, playing = true, programMs = at, bufferedToMs = at + ahead)
    private fun paused(at: Long, bufferedTo: Long) = SwitchSide(ready = true, programMs = at, bufferedToMs = bufferedTo)

    @Test fun `waits for the new player, gives up when it fails or takes too long`() {
        val loading = SwitchSide(ready = false)
        assertEquals(SwitchStep.Wait, GaplessSwitch.next(1_000, playing(t0), loading))
        assertTrue(GaplessSwitch.next(GaplessSwitch.TIMEOUT_MS, playing(t0), loading) is SwitchStep.Abandon)
        assertTrue(GaplessSwitch.next(500, playing(t0), SwitchSide(ready = false, failed = true)) is SwitchStep.Abandon)
    }

    @Test fun `nothing moving on screen or no times, hand over at once`() {
        val incoming = paused(t0, t0 + 3_000)
        val stalled = SwitchSide(ready = false, playing = false, programMs = t0 + 5_000, bufferedToMs = t0 + 5_000)
        assertEquals(SwitchStep.Swap(0, 0), GaplessSwitch.next(1_000, stalled, incoming))
        val noTimes = SwitchSide(ready = true, playing = true)
        assertEquals(SwitchStep.Swap(0, 0), GaplessSwitch.next(1_000, noTimes, incoming))
    }

    @Test fun `a new player a little ahead takes over when the old one gets there`() {
        val step = GaplessSwitch.next(1_000, playing(t0), paused(t0 + 400, t0 + 4_000))
        assertEquals(SwitchStep.Swap(400, 0), step)
        // Catching up at 1.25x it gets there sooner.
        assertEquals(SwitchStep.Swap(320, 0), GaplessSwitch.next(1_000, playing(t0), paused(t0 + 400, t0 + 4_000), speed = 1.25f))
    }

    @Test fun `far ahead of an old player that lags, jump forward now`() {
        assertEquals(SwitchStep.Swap(0, 8_000), GaplessSwitch.next(1_000, playing(t0), paused(t0 + 8_000, t0 + 10_000)))
    }

    @Test fun `a forward jump never lands closer to live than the target`() {
        // Live minus the target is t0 + 5 s: the incoming one at t0 + 8 s is moved back there first.
        val tooClose = paused(t0 + 8_000, t0 + 10_000)
        assertEquals(SwitchStep.Seek(t0 + 5_000), GaplessSwitch.next(1_000, playing(t0), tooClose, maxProgramMs = t0 + 5_000))
        // From there the jump is to exactly the target.
        val atTarget = paused(t0 + 5_000, t0 + 10_000)
        assertEquals(SwitchStep.Swap(0, 5_000), GaplessSwitch.next(1_100, playing(t0), atTarget, maxProgramMs = t0 + 5_100))
        // A short timed swap is never affected (playback continues from the same moment).
        assertEquals(SwitchStep.Swap(400, 0), GaplessSwitch.next(1_000, playing(t0), paused(t0 + 400, t0 + 4_000), maxProgramMs = t0))
    }

    @Test fun `behind, moved just ahead of the old one, inside what it has loaded`() {
        // Started at t0, the old one has played on for 2 s since; loaded up to 4 s past it.
        val step = GaplessSwitch.next(2_000, playing(t0 + 2_000), paused(t0, t0 + 6_000))
        assertEquals(SwitchStep.Seek(t0 + 2_000 + GaplessSwitch.LEAD_MS), step)
    }

    @Test fun `a lagging copy, wait, then accept a short jump back`() {
        // It has only loaded up to where the old one plays: no way to get ahead of it yet.
        val incoming = paused(t0, t0 + 2_100)
        val outgoing = playing(t0 + 2_000)
        assertEquals(SwitchStep.Wait, GaplessSwitch.next(3_000, outgoing, incoming))
        // Out of patience: as far forward as it can go with a margin, and from there, swap (jumping back).
        val minAhead = GaplessSwitch.minAheadMs(outgoing)
        val late = GaplessSwitch.next(GaplessSwitch.PATIENCE_MS, outgoing, incoming)
        assertEquals(SwitchStep.Seek(t0 + 2_100 - minAhead), late)
        val moved = paused(t0 + 2_100 - minAhead, t0 + 2_100)
        assertEquals(SwitchStep.Swap(0, -minAhead + 100), GaplessSwitch.next(GaplessSwitch.PATIENCE_MS, outgoing, moved))
    }

    @Test fun `the margin follows what the old player has buffered`() {
        assertEquals(GaplessSwitch.MIN_AHEAD_FLOOR_MS, GaplessSwitch.minAheadMs(playing(t0, ahead = 200)))
        assertEquals(600, GaplessSwitch.minAheadMs(playing(t0, ahead = 1_200)))
        assertEquals(GaplessSwitch.MIN_AHEAD_CAP_MS, GaplessSwitch.minAheadMs(playing(t0, ahead = 20_000)))
    }
}

/** The switch driver against fake players, in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamSwitcherTest {
    private class Fake(val url: String, var readyAt: Long, var programMs: Long, var bufferedAheadOfLive: Long = 0) {
        var failed = false
        var discarded = false
    }

    /** The old player plays [base] + virtual time; a new one starts paused where the old one was. */
    private class Rig(val scope: TestScope, val base: Long = 1_700_000_000_000L) : StreamSwitcher.Ops<Fake> {
        val log = mutableListOf<String>()
        val prepared = mutableListOf<Fake>()
        var handedOver: Pair<Fake, Long>? = null
        var handedOverAt = -1L
        var inPlace: String? = null
        var seamless = true
        var readyAfter = 1_000L
        var oldPlaying = true
        val now get() = scope.testScheduler.currentTime
        val oldProgram get() = base + now

        var playing = "main"
        override fun plays(url: String) = url == playing
        override fun canSwitchSeamlessly() = seamless
        override fun prepare(url: String) = Fake(url, readyAt = now + readyAfter, programMs = oldProgram).also { prepared += it }
        override fun outgoing() = SwitchSide(ready = true, playing = oldPlaying, programMs = oldProgram, bufferedToMs = oldProgram + 3_000)
        override fun side(player: Fake) = SwitchSide(
            ready = now >= player.readyAt,
            programMs = player.programMs,
            // It keeps loading towards live (live ≈ the old playhead + 3 s).
            bufferedToMs = oldProgram + 3_000 + player.bufferedAheadOfLive,
            failed = player.failed,
        )
        override fun speed() = 1f
        override fun seek(player: Fake, programMs: Long) {
            player.programMs = programMs
            player.readyAt = now + 100 // a seek inside the buffer: ready again shortly
        }
        override fun handOver(player: Fake, jumpMs: Long) {
            handedOver = player to jumpMs
            playing = player.url
            handedOverAt = now
            // The new player now shows player.programMs; the old one showed oldProgram at this instant.
            log += "gap ${player.programMs - oldProgram}"
        }
        override fun discard(player: Fake) {
            player.discarded = true
        }
        override fun inPlace(url: String) {
            inPlace = url
        }
        override fun log(message: String) {
            log += message
        }
    }

    @Test fun `prepares, lines up and hands over without a jump`() = runTest {
        val rig = Rig(this)
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        assertTrue(switcher.switching)
        advanceTimeBy(5_000)
        runCurrent()
        val (player, jump) = rig.handedOver ?: error("no hand-over")
        assertEquals("backup", player.url)
        assertEquals(0L, jump)
        // At the moment of the hand-over both show the same moment.
        assertEquals("gap 0", rig.log.last())
        assertTrue(rig.handedOverAt in 1_000L..2_500L)
        assertFalse(switcher.switching)
        assertEquals(null, rig.inPlace)
    }

    @Test fun `an error in the new player falls back to the old switch`() = runTest {
        val rig = Rig(this).apply { readyAfter = 60_000 }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        advanceTimeBy(500)
        rig.prepared.single().failed = true
        advanceTimeBy(500)
        assertTrue(rig.prepared.single().discarded)
        assertEquals("backup", rig.inPlace)
        assertEquals(null, rig.handedOver)
    }

    @Test fun `too slow, the old switch after the timeout`() = runTest {
        val rig = Rig(this).apply { readyAfter = 60_000 }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        advanceTimeBy(GaplessSwitch.TIMEOUT_MS + 500)
        assertEquals("backup", rig.inPlace)
        assertTrue(rig.prepared.single().discarded)
    }

    @Test fun `a stream that can't take a second player switches in place at once`() = runTest {
        val rig = Rig(this).apply { seamless = false }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        assertEquals("backup", rig.inPlace)
        assertTrue(rig.prepared.isEmpty())
    }

    @Test fun `a new switch replaces one under way, cancel throws the second player away`() = runTest {
        val rig = Rig(this).apply { readyAfter = 3_000 }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        advanceTimeBy(500)
        switcher.switchTo("other backup")
        assertTrue(rig.prepared[0].discarded)
        assertFalse(rig.prepared[1].discarded)
        switcher.cancel()
        assertTrue(rig.prepared[1].discarded)
        advanceTimeBy(10_000)
        assertEquals(null, rig.handedOver)
        assertEquals(null, rig.inPlace)
    }

    @Test fun `back to the stream that plays before the switch is done, the switch is just dropped`() = runTest {
        val rig = Rig(this).apply { readyAfter = 3_000 }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        advanceTimeBy(500)
        switcher.switchTo("main")
        assertTrue(rig.prepared.single().discarded)
        assertFalse(switcher.switching)
        advanceTimeBy(10_000)
        assertEquals(null, rig.handedOver)
        assertEquals(null, rig.inPlace)
    }

    @Test fun `while the old player is stuck, the new one takes over as soon as it can play`() = runTest {
        val rig = Rig(this).apply { oldPlaying = false }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        switcher.switchTo("backup")
        advanceTimeBy(1_150)
        assertTrue(rig.handedOver != null)
        assertTrue(rig.handedOverAt <= 1_100)
    }

    @Test fun `a reload of the same url is forced through, with its own fallback`() = runTest {
        val rig = Rig(this)
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        // Not forced: already playing it, nothing happens.
        assertFalse(switcher.switchTo("main"))
        assertTrue(rig.prepared.isEmpty())
        var reloaded: String? = null
        assertTrue(switcher.switchTo("main", force = true) { reloaded = it })
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals("main", rig.handedOver?.first?.url)
        assertEquals(null, reloaded)
        assertEquals(null, rig.inPlace)
        // When it can't be seamless, the caller's fallback runs instead of the copy switch.
        rig.seamless = false
        assertFalse(switcher.switchTo("main", force = true) { reloaded = it })
        assertEquals("main", reloaded)
        assertEquals(null, rig.inPlace)
    }

    @Test fun `an abandoned reload uses the caller's fallback`() = runTest {
        val rig = Rig(this).apply { readyAfter = 60_000 }
        val switcher = StreamSwitcher(backgroundScope, rig, clock = { testScheduler.currentTime })
        var reloaded: String? = null
        switcher.switchTo("main?fresh", force = true) { reloaded = it }
        advanceTimeBy(GaplessSwitch.TIMEOUT_MS + 500)
        assertEquals("main?fresh", reloaded)
        assertEquals(null, rig.inPlace)
        assertTrue(rig.prepared.single().discarded)
    }
}
