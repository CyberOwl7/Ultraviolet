package app.ultraviolet.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.util.Locale

class FormatTest {
    @Test
    fun `compact viewer counts`() {
        Locale.setDefault(Locale.US)
        assertEquals("999", compactCount(999))
        assertEquals("1.2K", compactCount(1234))
        assertEquals("12K", compactCount(12_345))
        assertEquals("1.5M", compactCount(1_500_000))
    }

    @Test
    fun `uptime in hours and minutes`() {
        assertEquals("3:07", uptime("2026-11-23T10:00:00Z", Instant.parse("2026-11-23T13:07:59Z")))
        assertEquals("", uptime("not a date"))
    }

    @Test
    fun `twitch times as epoch millis`() {
        assertEquals(Instant.parse("2026-11-23T10:00:00Z").toEpochMilli(), epochMillis("2026-11-23T10:00:00Z"))
        assertNull(epochMillis(null))
        assertNull(epochMillis(" "))
        assertNull(epochMillis("not a date"))
    }

    @Test
    fun `clock in ascii digits whatever the locale`() {
        Locale.setDefault(Locale.forLanguageTag("ar-EG"))
        try {
            assertEquals("0:00", clock(-5))
            assertEquals("0:59", clock(59))
            assertEquals("59:59", clock(3599))
            assertEquals("1:00:00", clock(3600))
        } finally {
            Locale.setDefault(Locale.US)
        }
    }
}
