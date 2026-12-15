package app.ultraviolet.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class LiveWidgetTest {
    @Test fun `viewer counts are short`() {
        assertEquals("950", LiveWidget.compact(950))
        assertEquals("1K", LiveWidget.compact(1_000))
        assertEquals("12.3K", LiveWidget.compact(12_345))
        assertEquals("2M", LiveWidget.compact(2_000_000))
    }
}
