package app.ultraviolet.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class LoginSetupTest {
    private fun setup(web: String?, expired: Boolean = false, tv: Boolean = false) = LoginSetup.of("yae", web, expired, tv)

    @Test fun `an in-app login lacks only the TV login`() = assertEquals(LoginSetup(webLogin = false, tvLogin = true), setup("Yae"))

    @Test fun `a browser login lacks both`() = assertEquals(LoginSetup(webLogin = true, tvLogin = true), setup(null))

    @Test fun `an expired web login is asked for again`() =
        assertEquals(LoginSetup(webLogin = true, tvLogin = false), setup("yae", expired = true, tv = true))

    @Test fun `nothing is asked when both are there`() = assertFalse(setup("yae", tv = true).needed)

    @Test fun `another account's web login is left alone`() = assertFalse(setup("someone").needed)
}
