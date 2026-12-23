package app.ultraviolet.ui

import app.ultraviolet.ui.channelpage.ChannelPageLinks
import app.ultraviolet.ui.channelpage.ChannelPageLinks.Target
import app.ultraviolet.ui.common.Thumbnails
import app.ultraviolet.ui.login.LoginWebLinks
import app.ultraviolet.websession.WebSessionPurpose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLinksTest {
    @Test fun `channel page urls`() {
        assertEquals("https://m.twitch.tv/foo", ChannelPageLinks.url("foo", desktop = false))
        assertEquals("https://www.twitch.tv/foo/schedule", ChannelPageLinks.url("foo", desktop = true, ChannelPageLinks.Section.Schedule))
    }

    @Test fun `channel page keeps twitch pages but not logins`() {
        assertTrue(ChannelPageLinks.staysInside("www.twitch.tv", "/foo/videos"))
        assertTrue(ChannelPageLinks.staysInside("clips.twitch.tv", "/SomeClip"))
        assertFalse(ChannelPageLinks.staysInside("www.twitch.tv", "/login"))
        assertFalse(ChannelPageLinks.staysInside("passport.twitch.tv", "/"))
        assertFalse(ChannelPageLinks.staysInside("example.com", "/"))
        assertFalse(ChannelPageLinks.staysInside("eviltwitch.tv", "/"))
    }

    @Test fun `a signed-in page only leaves twitch for a checkout`() {
        fun go(url: String, purpose: WebSessionPurpose?, from: String): Target {
            val uri = java.net.URI(url)
            return ChannelPageLinks.target(uri.scheme, uri.host, uri.path, purpose, from)
        }
        val chat = "https://www.twitch.tv/popout/foo/chat"
        val subs = "https://www.twitch.tv/subs/foo"
        // Twitch's own pages stay; its login pages only for approving the TV login.
        assertEquals(Target.Inside, go("https://www.twitch.tv/bits-checkout/x", WebSessionPurpose.BuyBits, chat))
        assertEquals(Target.Browser, go("https://www.twitch.tv/login", WebSessionPurpose.BuyBits, chat))
        assertEquals(Target.Inside, go("https://passport.twitch.tv/", WebSessionPurpose.Activate, "https://www.twitch.tv/activate"))
        // A link in the chat of the Bits page: anyone can post one.
        assertEquals(Target.Browser, go("https://twitch-bits.example/login", WebSessionPurpose.BuyBits, chat))
        assertEquals(Target.Browser, go("https://notpaypal.com/", WebSessionPurpose.BuyBits, chat))
        assertEquals(Target.Browser, go("https://twitch-bits.example/", WebSessionPurpose.Subscribe, "https://www.twitch.tv/foo"))
        // Paying: the providers, and wherever the checkout and they lead (a bank's card check).
        assertEquals(Target.Inside, go("https://www.paypal.com/checkoutnow", WebSessionPurpose.BuyBits, chat))
        assertEquals(Target.Inside, go("https://pay.example/", WebSessionPurpose.Subscribe, subs))
        assertEquals(Target.Inside, go("https://acs.bank.example/3ds", WebSessionPurpose.GiftSubs, "https://www.paypal.com/checkoutnow"))
        // An address java.net.URI can't read is still the checkout's.
        assertEquals(Target.Inside, go("https://acs.bank.example/3ds", WebSessionPurpose.Subscribe, "https://pay.example/3ds?data=a|b{c}"))
        // A provider's page that anyone can make, posted in chat; the checkout itself may still lead to one.
        for (url in listOf("https://buy.stripe.com/abc", "https://www.paypal.com/paypalme/someone", "https://www.paypal.com/donate/?id=1")) {
            assertEquals(url, Target.Browser, go(url, WebSessionPurpose.BuyBits, chat))
            assertEquals(url, Target.Inside, go(url, WebSessionPurpose.Subscribe, subs))
        }
        // Not a checkout, not a web page, not encrypted.
        assertEquals(Target.Browser, go("https://www.paypal.com/", WebSessionPurpose.Points, chat))
        assertEquals(Target.Browser, go("https://example.com/", null, "https://m.twitch.tv/foo"))
        assertEquals(Target.Browser, go("http://www.twitch.tv/foo", WebSessionPurpose.Subscribe, subs))
        assertEquals(Target.Nowhere, go("intent://x", WebSessionPurpose.Subscribe, subs))
    }

    @Test fun `channel page blocks video`() {
        assertTrue(ChannelPageLinks.isVideo("usher.ttvnw.net"))
        assertTrue(ChannelPageLinks.isVideo("video-weaver.fra05.hls.ttvnw.net"))
        assertFalse(ChannelPageLinks.isVideo("static-cdn.jtvnw.net"))
    }

    @Test fun `desktop user agent keeps the engine version`() {
        val mobile = "Mozilla/5.0 (Linux; Android 15; Pixel 10) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/141.0.7390.4 Mobile Safari/537.36"
        val desktop = ChannelPageLinks.desktopUserAgent(mobile)
        assertTrue(desktop, desktop.contains("Chrome/141.0.7390.4"))
        assertFalse(desktop, desktop.contains("Android") || desktop.contains("Mobile"))
    }

    @Test fun `login web view stays on twitch and stops google sign-in`() {
        assertTrue(LoginWebLinks.staysInside("www.twitch.tv"))
        assertTrue(LoginWebLinks.staysInside("id.twitch.tv"))
        assertFalse(LoginWebLinks.staysInside("accounts.google.com"))
        assertTrue(LoginWebLinks.isBlockedSignIn("accounts.google.com"))
        assertTrue(LoginWebLinks.isBlockedSignIn("appleid.apple.com"))
        assertFalse(LoginWebLinks.isBlockedSignIn("www.twitch.tv"))
    }

    @Test fun `thumbnail cache keys follow the epoch`() {
        val url = "https://static-cdn.jtvnw.net/previews-ttv/live_user_foo-640x360.jpg"
        assertEquals("$url#5", Thumbnails.key(url, 5))
        assertTrue(Thumbnails.isStale(0, Thumbnails.MAX_AGE_MS, Thumbnails.MAX_AGE_MS))
        assertFalse(Thumbnails.isStale(0, Thumbnails.MAX_AGE_MS - 1, Thumbnails.MAX_AGE_MS))
        val before = Thumbnails.epoch.value
        Thumbnails.refresh(before + 1)
        assertEquals(before + 1, Thumbnails.epoch.value)
        assertEquals(Thumbnails.key(url, before), Thumbnails.previousKey(url))
        assertFalse(Thumbnails.refreshIfOlderThan(now = before + 2))
        assertTrue(Thumbnails.refreshIfOlderThan(now = before + 1 + Thumbnails.MAX_AGE_MS))
    }
}
