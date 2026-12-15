package app.ultraviolet.ui.channel

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LiveInfoTextTest {
    private val us = Locale.US

    @Test fun `seconds and signed seconds`() {
        assertEquals("3.4 s", LiveInfoText.seconds(3_420, us))
        assertEquals("+1.2 s", LiveInfoText.signedSeconds(1_200, us))
        assertEquals("−0.5 s", LiveInfoText.signedSeconds(-500, us))
        assertEquals("0.0 s", LiveInfoText.signedSeconds(0, us))
        assertEquals("3,4 s", LiveInfoText.seconds(3_420, Locale.GERMANY))
    }

    @Test fun `speed, bitrate, bytes and resolution`() {
        assertEquals("1.10×", LiveInfoText.speed(1.1f, us))
        assertEquals("6.2 Mb/s", LiveInfoText.bitrate(6_200_000, us))
        assertEquals("230 kb/s", LiveInfoText.bitrate(230_000, us))
        assertEquals("120 MB", LiveInfoText.bytes(120_000_000, us))
        assertEquals("1.50 GB", LiveInfoText.bytes(1_500_000_000, us))
        assertEquals("1080p60", LiveInfoText.resolution(1080, 59.94f))
        assertEquals("720p", LiveInfoText.resolution(720, 30f))
        assertEquals("160p", LiveInfoText.resolution(160, null))
    }

    @Test fun `speed gauge shows how much of the catch-up range is used`() {
        assertEquals(0f, LiveInfoText.speedGauge(1f, 1.2f), 1e-4f)
        assertEquals(0.5f, LiveInfoText.speedGauge(1.1f, 1.2f), 1e-4f)
        assertEquals(1f, LiveInfoText.speedGauge(1.3f, 1.2f), 1e-4f)
        assertEquals(0.6f, LiveInfoText.speedGauge(0.97f, 1.2f), 1e-4f)
        assertEquals(0f, LiveInfoText.speedGauge(1.05f, 1f), 1e-4f)
    }
}
