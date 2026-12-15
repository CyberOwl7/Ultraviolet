package app.ultraviolet.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PickVariantTest {
    // Twitch's order: source first, audio only (no height) last.
    private val heights = listOf(1080, 720, 480, 360, 160, -1)

    @Test fun tallestThatFits() = assertEquals(2, VideoDownloads.pickVariant(heights, 480))
    @Test fun sourceWhenAllowed() = assertEquals(0, VideoDownloads.pickVariant(heights, 1080))
    @Test fun smallestWhenNoneFits() = assertEquals(1, VideoDownloads.pickVariant(listOf(720, 160, -1), 100))
    @Test fun audioOnlyNever() = assertNull(VideoDownloads.pickVariant(listOf(-1), 480))
}
