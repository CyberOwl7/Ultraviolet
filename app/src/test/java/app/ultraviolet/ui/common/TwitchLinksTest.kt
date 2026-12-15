package app.ultraviolet.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitchLinksTest {
    @Test
    fun `login and device approval pages go to the browser`() {
        assertTrue(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/activate"))
        assertTrue(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/activate/"))
        assertTrue(TwitchLinks.isWebOnly("https", "m.twitch.tv", "/login"))
        assertTrue(TwitchLinks.isWebOnly("HTTPS", "Twitch.TV", "/Activate"))
        assertTrue(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/directory/category/just-chatting"))
    }

    @Test
    fun `channels and other sites stay in the app`() {
        assertFalse(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/somestreamer"))
        assertFalse(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/activated_gamer"))
        assertFalse(TwitchLinks.isWebOnly("https", "www.twitch.tv", "/"))
        assertFalse(TwitchLinks.isWebOnly("https", "www.twitch.tv", null))
        assertFalse(TwitchLinks.isWebOnly("https", "example.com", "/activate"))
        assertFalse(TwitchLinks.isWebOnly("http", "www.twitch.tv", "/activate"))
    }
}
