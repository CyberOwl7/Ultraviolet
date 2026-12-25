package app.ultraviolet.channels

import app.ultraviolet.storage.testDataStore
import app.ultraviolet.twitch.playback.QualityLimits
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChannelPlaybackTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default + Job())
    private val channels by lazy { ChannelPlayback(testDataStore(File(tmp.root, "channel_playback.preferences_pb")), scope) }

    @After fun end() = scope.cancel()

    @Test fun `each channel keeps its own volume, and its quality for each kind of network`() = runBlocking<Unit> {
        channels.setVolume("Quiet", 2.4f)
        channels.setQuality("quiet", metered = false, ChannelChoices.SOURCE)
        channels.setQuality("quiet", metered = true, 480)
        channels.setVolume("loud", 0.3f)
        val m = channels.saved.first()
        assertEquals(2.4f, m.volume("quiet")!!, 0f)
        assertEquals(2.4f, m.volume("QUIET")!!, 0f)
        assertEquals(0.3f, m.volume("loud")!!, 0f)
        assertEquals(ChannelChoices.SOURCE, m.quality("quiet", metered = false))
        assertEquals(480, m.quality("quiet", metered = true))
        assertNull(m.quality("loud", metered = false))
        assertNull(m.volume("other"))
        assertNull(m.volume(null))
    }

    @Test fun `switched off nothing applies, and it is all there again when switched on`() = runBlocking<Unit> {
        channels.setVolume("quiet", 2f)
        channels.setOn(false)
        assertNull(channels.saved.first().volume("quiet"))
        channels.setOn(true)
        assertEquals(2f, channels.saved.first().volume("quiet")!!, 0f)
        channels.forgetAll()
        assertNull(channels.saved.first().volume("quiet"))
    }

    @Test fun `back to auto with nothing else saved leaves no entry`() {
        val picked = ChannelPlayback.withChange(emptyList(), "a", 1) { it.copy(wifiQuality = 720) }
        assertEquals(listOf(ChannelChoices("a", wifiQuality = 720, at = 1)), picked)
        assertEquals(emptyList<ChannelChoices>(), ChannelPlayback.withChange(picked, "a", 2) { it.copy(wifiQuality = null) })
    }

    @Test fun `the oldest go when there are too many`() {
        var items = emptyList<ChannelChoices>()
        for (i in 0..ChannelPlayback.MAX) items = ChannelPlayback.withChange(items, "c$i", i.toLong()) { it.copy(volume = 1f) }
        assertEquals(ChannelPlayback.MAX, items.size)
        assertEquals("c${ChannelPlayback.MAX}", items.first().login)
        assertEquals("c1", items.last().login)
    }

    @Test fun `a remembered height is played, or the best under it`() {
        assertEquals(QualityLimits(maxHeight = 720, highest = true), ChannelChoices.limits(720))
        assertEquals(QualityLimits(highest = true), ChannelChoices.limits(ChannelChoices.SOURCE))
    }
}
