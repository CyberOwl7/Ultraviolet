package app.ultraviolet.ui.player

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniDockTest {
    private val density = Density(1f)

    @Test
    fun movedWindowLandsWhereAsked() {
        val dock = MiniDock(fx = 1f, fy = 1f)
        dock.moveTo(100f, 300f, 1000f, 2000f, density, 0f, 0f, 0f)
        val b = dock.bounds(1000f, 2000f, density, 0f, 0f, 0f)
        assertEquals(100f, b.left, 0.01f)
        assertEquals(300f, b.top, 0.01f)
    }

    @Test
    fun movedWindowStaysOnScreen() {
        val dock = MiniDock(fx = 0.5f, fy = 0.5f)
        dock.moveTo(-500f, 5000f, 1000f, 2000f, density, 0f, 0f, 48f)
        val b = dock.bounds(1000f, 2000f, density, 0f, 0f, 48f)
        assertEquals(MiniDock.PAD.value, b.left, 0.01f)
        assertEquals(2000f - 48f - MiniDock.PAD.value, b.bottom, 0.01f)
    }

    @Test
    fun closedWindowLeavesOverTheNearerEdgeEntirely() {
        val right = MiniDock(fx = 0.8f)
        assertTrue(right.bounds(1000f, 2000f, density, 0f, 0f, 0f).left + right.wayOut(1000, density) >= 1000f)
        val left = MiniDock(fx = 0.2f)
        assertTrue(left.bounds(1000f, 2000f, density, 0f, 0f, 0f).right + left.wayOut(1000, density) <= 0f)
    }

    @Test
    fun closedWindowClearsASideNavigationBar() {
        val dock = MiniDock(fx = 0f)
        assertTrue(dock.bounds(2000f, 1000f, density, 48f, 0f, 0f).right + dock.wayOut(2000, density) <= 0f)
    }
}
