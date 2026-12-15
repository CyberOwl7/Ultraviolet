package app.ultraviolet.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdBlockerTest {
    @Test fun `slots newer than the backup are waiting for it, not misaligned`() {
        // The backup's newest segment starts at 10 s; ad slots at 12 s and 14 s simply aren't there yet.
        assertFalse(AdBlocker.isMisaligned(listOf(12_000, 14_000), newestBackupMs = 10_000))
        // A slot at 6 s should have been covered: the two copies don't line up.
        assertTrue(AdBlocker.isMisaligned(listOf(6_000, 12_000), newestBackupMs = 10_000))
        // Nothing from the backup yet: nothing to judge by.
        assertFalse(AdBlocker.isMisaligned(listOf(6_000), newestBackupMs = null))
    }
}
