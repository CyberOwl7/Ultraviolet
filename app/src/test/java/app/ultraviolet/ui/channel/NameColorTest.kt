package app.ultraviolet.ui.channel

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NameColorTest {
    @Test fun `a pale color is darkened just to the limit`() {
        for (pale in listOf(Color.White, Color.Yellow, Color(0xFFB9F2FF))) {
            assertEquals(0.3f, pale.noLighterThan(0.3f).luminance(), 0.03f)
        }
    }

    @Test fun `a color dark enough stays as it is`() {
        assertEquals(Color.Blue, Color.Blue.noLighterThan(0.3f))
    }

    @Test fun `a see-through color stays see-through`() {
        assertTrue(Color.White.copy(alpha = 0.5f).noLighterThan(0.3f).alpha < 0.51f)
    }
}
