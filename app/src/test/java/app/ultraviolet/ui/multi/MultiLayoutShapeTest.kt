package app.ultraviolet.ui.multi

import androidx.compose.ui.geometry.Size
import app.ultraviolet.multi.MultiLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun tilesKeepTheirShapeAndStayInsideWithoutOverlapping() {
        for (space in listOf(Size(1080f, 1900f), Size(2200f, 1000f), Size(1080f, 500f))) for (l in MultiLayout.entries) for (landscape in listOf(false, true)) for (n in 1..4) {
            val rects = tileRects(l, n, landscape, space, gap = 0f)
            val scrolls = groupRatio(l, n, landscape) == null
            assertEquals(n, rects.size)
            rects.forEachIndexed { i, r ->
                assertEquals(TILE, r.width / r.height, 0.001f)
                assertTrue(r.left >= -0.1f && r.right <= space.width + 0.1f && r.top >= -0.1f && (scrolls || r.bottom <= space.height + 0.1f))
                rects.drop(i + 1).forEach { o -> assertFalse("$l $n $landscape", r.deflate(0.5f).overlaps(o.deflate(0.5f))) }
            }
        }
    }

    @Test
    fun focusStripIsCentredBesideTheLargeOne() {
        // 400 × 225 fits the landscape group (4:3 of a tile) at 400 wide: 300 for the large one, 100 for the strip.
        val (main, a, b) = tileRects(MultiLayout.Focus, 3, true, Size(400f, 300f), gap = 0f)
        assertEquals(300f, main.width, 0.01f)
        assertEquals(100f, a.width, 0.01f)
        assertEquals(main.right, a.left, 0.01f)
        assertEquals(main.center.y, (a.top + b.bottom) / 2, 0.01f)
        assertEquals(a.bottom, b.top, 0.01f)
    }

    @Test
    fun theLoneTileOfThreeKeepsItsCornerInTheGrid() {
        val rects = tileRects(MultiLayout.Grid, 3, false, Size(322f, 400f), gap = 2f)
        assertEquals(rects[0].left, rects[2].left, 0f)
        assertEquals(rects[0].width, rects[2].width, 0f)
        assertEquals(2f, rects[1].left - rects[0].right, 0.01f)
    }
}
