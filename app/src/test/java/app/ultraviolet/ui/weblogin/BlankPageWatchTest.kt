package app.ultraviolet.ui.weblogin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankPageWatchTest {
    @Test fun `an empty page or no answer is blank, anything drawn is not`() {
        assertTrue(BlankPageWatch.looksBlank("0"))
        assertTrue(BlankPageWatch.looksBlank("null"))
        assertTrue(BlankPageWatch.looksBlank(null))
        assertFalse(BlankPageWatch.looksBlank("42"))
        assertFalse(BlankPageWatch.looksBlank("3.0"))
    }

    @Test fun `a page laid out at no height is blank even with a form in it`() {
        assertTrue(BlankPageWatch.looksBlank("\"h0\""))
        assertTrue(BlankPageWatch.isZeroHeight("\"h0\""))
        assertFalse(BlankPageWatch.isZeroHeight("0"))
    }

    @Test fun `the stretch script sets the given height`() {
        assertTrue(BlankPageWatch.stretchScript(756).contains("'756px'"))
    }
}
