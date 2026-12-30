package app.ultraviolet.ui.live

import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.ui.chat.DismissedBanners
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RaidWatchTest {
    private val raid = Raid("r1", "42", "7", "target", "Target", "", 10, createdAtMillis = 0, forceAfterSeconds = 90)

    private inner class Tile(private val scope: TestScope, follow: Boolean = false, seen: Boolean = true, own: Boolean = false) {
        val raids = MutableSharedFlow<RaidEvent>(extraBufferCapacity = 8)
        val follow = MutableStateFlow(follow)
        val dismissed = DismissedBanners({ emptySet() }, {}, scope.backgroundScope) { scope.testScheduler.currentTime }
        var shown: RaidUi? = null
        val along = mutableListOf<String>()
        val went = mutableListOf<String>()

        init {
            scope.backgroundScope.launch {
                watchRaids(
                    "42", raids, this@Tile.follow, MutableStateFlow(seen), dismissed, { own }, { shown = it }, { along += it.id }, { went += it },
                    now = { scope.testScheduler.currentTime },
                )
            }
            scope.runCurrent()
        }

        fun hear(e: RaidEvent) {
            raids.tryEmit(e)
            scope.runCurrent()
        }
    }

    @Test fun `without Follow raids the banner shows and the tile stays`() = runTest {
        val tile = Tile(this)
        tile.hear(RaidEvent.Update(raid))
        assertEquals("r1", tile.shown?.raid?.id)
        tile.hear(RaidEvent.Go(raid))
        assertTrue(tile.shown!!.gone)
        assertTrue(tile.along.isEmpty() && tile.went.isEmpty())
        advanceTimeBy(StreamLive.GONE_KEEP_MS - 1_000)
        assertNotNull(tile.shown)
        advanceTimeBy(10_000)
        assertNull(tile.shown)
    }

    @Test fun `Follow raids counts the viewer in and moves the tile once it goes`() = runTest {
        val tile = Tile(this, follow = true)
        tile.hear(RaidEvent.Update(raid))
        assertTrue("r1" in tile.along && tile.went.isEmpty())
        // Twitch sends the go a few times, with the last viewer counts.
        repeat(3) {
            tile.hear(RaidEvent.Go(raid.copy(viewers = 11 + it)))
            advanceTimeBy(1_000)
        }
        assertEquals(listOf("target"), tile.went)
    }

    @Test fun `out of sight nobody is counted in ahead`() = runTest {
        val tile = Tile(this, follow = true, seen = false)
        tile.hear(RaidEvent.Update(raid))
        assertTrue(tile.along.isEmpty())
        tile.hear(RaidEvent.Go(raid))
        assertEquals(listOf("target"), tile.went)
    }

    @Test fun `a raid waved off isn't followed`() = runTest {
        val tile = Tile(this, follow = true)
        tile.hear(RaidEvent.Update(raid))
        tile.dismissed.add(tile.shown!!.key)
        runCurrent()
        assertNull(tile.shown)
        tile.hear(RaidEvent.Go(raid))
        assertTrue(tile.went.isEmpty())
    }

    @Test fun `the own channel's raid, a cancelled one and one from elsewhere`() = runTest {
        val own = Tile(this, follow = true, own = true)
        own.hear(RaidEvent.Update(raid))
        own.hear(RaidEvent.Go(raid))
        assertNotNull(own.shown)
        assertTrue(own.along.isEmpty() && own.went.isEmpty())
        val tile = Tile(this, follow = true)
        tile.hear(RaidEvent.Update(raid))
        tile.hear(RaidEvent.Cancelled(raid))
        assertNull(tile.shown)
        tile.hear(RaidEvent.Go(raid.copy(id = "r2", sourceId = "99")))
        assertTrue(tile.shown == null && tile.went.isEmpty())
    }
}
