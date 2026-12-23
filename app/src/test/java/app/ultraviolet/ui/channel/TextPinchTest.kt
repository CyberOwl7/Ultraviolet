package app.ultraviolet.ui.channel

import app.ultraviolet.chat.ChatDisplaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPinchTest {
    private var saved = 1f
    private val saves = mutableListOf<Float>()
    private val pinch = TextPinch({ saved }, { saves += it })

    @Test fun `slow pinches add up in steps`() {
        repeat(20) { pinch.zoom(1.01f) } // 1.22
        assertEquals(1.2f, pinch.scale(saved), 0.001f)
        assertEquals(1.2f, pinch.shown!!, 0.001f)
        pinch.end()
        assertNull(pinch.shown)
        assertEquals(listOf(1.2f), saves.map { Math.round(it * 100) / 100f })
        // Stays at the new size until the saved one follows, then the saved one counts.
        assertEquals(1.2f, pinch.scale(saved), 0.001f)
        saved = saves.single()
        pinch.savedChanged()
        saved = 0.9f
        assertEquals(0.9f, pinch.scale(saved), 0f)
    }

    @Test fun `two fingers resting change nothing, also between two steps`() {
        saved = 1.13f
        pinch.zoom(1.005f)
        pinch.zoom(0.99f)
        assertNull(pinch.shown)
        assertEquals(1.13f, pinch.scale(saved), 0f)
        pinch.end()
        assertTrue(saves.isEmpty())
    }

    @Test fun `out and back again saves nothing`() {
        pinch.zoom(1.5f)
        assertEquals(1.5f, pinch.scale(saved), 0.001f)
        pinch.zoom(1 / 1.5f)
        pinch.end()
        assertTrue(saves.isEmpty())
        assertEquals(1f, pinch.scale(saved), 0f)
    }

    @Test fun `stays within the sizes there are`() {
        pinch.zoom(50f)
        assertEquals(ChatDisplaySettings.MAX_TEXT_SCALE, pinch.scale(saved), 0.001f)
        pinch.zoom(0.001f)
        assertEquals(ChatDisplaySettings.MIN_TEXT_SCALE, pinch.scale(saved), 0.001f)
    }
}
