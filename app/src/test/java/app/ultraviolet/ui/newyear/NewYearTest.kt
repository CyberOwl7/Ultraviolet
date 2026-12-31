package app.ultraviolet.ui.newyear

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class NewYearTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    @Test fun waitsForMidnightOnThePhonesClock() {
        val evening = ZonedDateTime.of(2026, 12, 31, 23, 59, 58, 0, berlin)
        assertNull(NewYear.elapsed(evening))
        assertEquals(2_000L, NewYear.untilNext(evening))
        // The leap day and both clock changes lie in between.
        assertEquals(366L * 24 * 3600 * 1000, NewYear.untilNext(ZonedDateTime.of(2028, 1, 1, 0, 0, 0, 0, berlin)))
    }

    @Test fun playsForTheFirstSecondsOnly() {
        val midnight = ZonedDateTime.of(2027, 1, 1, 0, 0, 0, 0, berlin)
        assertEquals(0L, NewYear.elapsed(midnight))
        assertEquals(5_000L, NewYear.elapsed(midnight.plusSeconds(5)))
        assertNull(NewYear.elapsed(midnight.plusSeconds(12)))
        assertNull(NewYear.elapsed(midnight.plusMonths(6)))
    }

    @Test fun neverWaitsForNothing() {
        assertEquals(1L, NewYear.untilNext(ZonedDateTime.of(2026, 12, 31, 23, 59, 59, 999_999_999, berlin)))
    }

    @Test fun theGreetingGoesWhereNoPictureIs() {
        val portrait = Size(400f, 900f)
        assertEquals(Rect(0f, 0f, 400f, 900f), freeSpace(portrait, emptyList()))
        assertEquals(Rect(0f, 265f, 400f, 900f), freeSpace(portrait, listOf(Rect(0f, 40f, 400f, 265f))))
        // Full screen with black bars beside the picture.
        assertEquals(Rect(0f, 0f, 90f, 400f), freeSpace(Size(890f, 400f), listOf(Rect(90f, 0f, 800f, 400f))))
        // The picture fills the screen: no room at all.
        assertEquals(0f, freeSpace(Size(890f, 400f), listOf(Rect(0f, 0f, 890f, 400f))).let { it.width * it.height }, 0f)
    }
}
