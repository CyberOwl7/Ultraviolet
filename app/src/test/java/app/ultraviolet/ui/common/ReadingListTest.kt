package app.ultraviolet.ui.common

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingListTest {
    @Test
    fun onlyWideWindowsHaveEmptySides() {
        assertEquals(0.dp, readingSide(360.dp))
        assertEquals(0.dp, readingSide(720.dp))
        assertEquals(280.dp, readingSide(1280.dp))
    }
}
