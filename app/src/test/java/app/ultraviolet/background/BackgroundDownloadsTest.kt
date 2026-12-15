package app.ultraviolet.background

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundDownloadsTest {
    @Test fun `the background lurk's own stream isn't the user using the app`() {
        assertFalse(BackgroundDownloads.inUse(visible = false, playing = "a", except = "a"))
        assertTrue(BackgroundDownloads.inUse(visible = false, playing = "b", except = "a"))
        assertTrue(BackgroundDownloads.inUse(visible = true, playing = "a", except = "a"))
        assertFalse(BackgroundDownloads.inUse(visible = false, playing = null, except = null))
        assertTrue(BackgroundDownloads.inUse(visible = false, playing = "a", except = null))
    }
}
