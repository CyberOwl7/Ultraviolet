package app.ultraviolet.ui.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeDrawerTest {
    @Test
    fun asWideAsAPhoneOnAnyLargerWindow() {
        assertEquals(360.dp, homeDrawerWidth(1920.dp, 0.dp))
        assertEquals(360.dp, homeDrawerWidth(1280.dp, 0.dp))
        assertEquals(400.dp, homeDrawerWidth(915.dp, 40.dp))
    }

    @Test
    fun narrowWindowsKeepAStripOfTheChannel() {
        assertEquals(312.dp, homeDrawerWidth(360.dp, 0.dp))
        assertEquals(40.dp, homeDrawerWidth(80.dp, 0.dp))
    }

    @Test
    fun aFlingDecidesElseHowFarItIsOut() {
        assertTrue(HomeDrawerState.settlesOpen(0.1f, 500f, 400f))
        assertFalse(HomeDrawerState.settlesOpen(0.9f, -500f, 400f))
        assertTrue(HomeDrawerState.settlesOpen(0.6f, -100f, 400f))
        assertFalse(HomeDrawerState.settlesOpen(0.4f, 100f, 400f))
    }

    @Test
    fun theMiddleOfTheSideIsTheMenus() {
        val grip = edgeGrip(1000f, 800f, edge = 32f, grip = 200f)
        assertTrue(grip.contains(Offset(5f, 400f)))
        assertFalse(grip.contains(Offset(5f, 100f))) // Android's Back
        assertFalse(grip.contains(Offset(40f, 400f)))
        assertEquals(150f, edgeGrip(1000f, 150f, edge = 32f, grip = 200f).height)
    }
}
