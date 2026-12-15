package app.ultraviolet.ui.multi

import app.ultraviolet.multi.MultiLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MultiLayoutShapeTest {
    private fun ratio(layout: MultiLayout, n: Int, landscape: Boolean) = groupRatio(layout, n, landscape)!!

    @Test
    fun oneStreamIsOneTileInEveryLayout() {
        MultiLayout.entries.forEach { l ->
            assertEquals(TILE, ratio(l, 1, false), 0f)
            assertEquals(TILE, ratio(l, 1, true), 0f)
        }
    }

    @Test
    fun gridIsTwoTilesThenTwoByTwo() {
        assertEquals(TILE / 2, ratio(MultiLayout.Grid, 2, false), 1e-6f) // stacked
        assertEquals(TILE * 2, ratio(MultiLayout.Grid, 2, true), 1e-6f) // side by side
        assertEquals(TILE, ratio(MultiLayout.Grid, 3, false), 1e-6f)
        assertEquals(TILE, ratio(MultiLayout.Grid, 4, true), 1e-6f)
    }

    @Test
    fun focusShapeIsTheSameForAnyCount() {
        // Large tile FOCUS_SLOTS strip-heights tall (portrait) or wide (landscape), plus the strip.
        for (n in 2..4) {
            assertEquals(TILE * 3 / 4, ratio(MultiLayout.Focus, n, false), 1e-6f)
            assertEquals(TILE * 4 / 3, ratio(MultiLayout.Focus, n, true), 1e-6f)
        }
    }

    @Test
    fun stackIsARowInLandscapeAndScrollsInPortrait() {
        assertEquals(TILE * 3, ratio(MultiLayout.Stack, 3, true), 1e-6f)
        assertNull(groupRatio(MultiLayout.Stack, 3, false))
    }
}
