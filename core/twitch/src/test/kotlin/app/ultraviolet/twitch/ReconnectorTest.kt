package app.ultraviolet.twitch

import app.ultraviolet.twitch.live.Reconnector
import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectorTest {
    private var now = 0L
    private val reconnector = Reconnector(longArrayOf(1, 2, 4), clockMs = { now })

    private fun connectedFor(ms: Long) {
        reconnector.connected()
        now += ms
    }

    @Test fun `a server that closes right away is asked less and less often`() {
        val waits = List(4) { connectedFor(100); reconnector.nextWaitMs() }
        assertEquals(listOf(1L, 2L, 4L, 4L), waits)
    }

    @Test fun `a connection that held starts the waits over, once`() {
        repeat(3) { reconnector.nextWaitMs() }
        connectedFor(Reconnector.STEADY_MS)
        assertEquals(1L, reconnector.nextWaitMs())
        now += Reconnector.STEADY_MS // the network is gone: nothing connected in between
        assertEquals(2L, reconnector.nextWaitMs())
    }

    @Test fun `moving to another address waits only after a connection that didn't last`() {
        connectedFor(Reconnector.STEADY_MS)
        assertEquals(0L, reconnector.nextMoveMs())
        connectedFor(100)
        assertEquals(1L, reconnector.nextMoveMs())
    }
}
