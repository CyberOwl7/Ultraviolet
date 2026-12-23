package app.ultraviolet.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatLinksTest {
    private fun urls(text: String) = ChatLinks.find(text).map { it.url }

    @Test
    fun findsLinksWithAndWithoutScheme() {
        assertEquals(listOf("https://twitch.tv/xqc"), urls("check twitch.tv/xqc now"))
        assertEquals(listOf("https://example.com/a?b=c"), urls("go to https://example.com/a?b=c."))
        assertEquals(listOf("https://youtu.be/abc"), urls("see (youtu.be/abc)"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/X_(y)"), urls("https://en.wikipedia.org/wiki/X_(y)"))
        assertEquals(listOf("https://www.example.org"), urls("www.example.org!"))
    }

    @Test
    fun `a bare address with another address inside still gets its scheme`() {
        assertEquals(
            listOf("https://web.archive.org/web/2020/https://example.com/a"),
            urls("web.archive.org/web/2020/https://example.com/a"),
        )
        assertEquals(listOf("https://example.com/?u=http://x.io/y"), urls("see example.com/?u=http://x.io/y now"))
        assertEquals(listOf("HTTPS://Example.com/x"), urls("HTTPS://Example.com/x"))
    }

    @Test
    fun chatWordsAreNotLinks() {
        assertTrue(urls("e.g. file.txt Mr.Me go.to v1.2.3").isEmpty())
        assertTrue(urls("mail me@example.com").isEmpty())
        assertTrue(urls("example.community").isEmpty())
    }

    @Test
    fun positionsCoverOnlyTheLink() {
        val found = ChatLinks.find("hi twitch.tv/a.").single()
        assertEquals(3, found.start)
        assertEquals(14, found.end)
    }

    @Test
    fun channelLinksOpenInTheApp() {
        assertEquals("xqc", ChatLinks.channelLogin("https://www.twitch.tv/xQc"))
        assertEquals("xqc", ChatLinks.channelLogin("https://m.twitch.tv/xqc/"))
        assertNull(ChatLinks.channelLogin("https://www.twitch.tv/xqc/clip/Abc")) // a clip: browser
        assertNull(ChatLinks.channelLogin("https://www.twitch.tv/settings")) // a Twitch page, not a channel
        assertNull(ChatLinks.channelLogin("https://clips.twitch.tv/Abc"))
        assertNull(ChatLinks.channelLogin("https://example.com/xqc"))
        assertTrue(ChatLinks.isTwitch("https://clips.twitch.tv/Abc"))
        assertFalse(ChatLinks.isTwitch("https://nottwitch.tv/x"))
    }

    @Test
    fun `only web links are opened`() {
        assertTrue(ChatLinks.isWeb("https://example.com/x"))
        assertTrue(ChatLinks.isWeb("HTTP://example.com"))
        for (url in listOf("intent://x#Intent;scheme=foo;end", "file:///sdcard/x", "content://contacts", "tel:123", "twitch://open", "")) {
            assertFalse(url, ChatLinks.isWeb(url))
        }
    }

    @Test
    fun `a link another app opens is a plain channel link or nothing`() {
        assertEquals("https://www.twitch.tv/xqc", IncomingIntent.channelLink("https://m.twitch.tv/xQc/?sr=a#top"))
        assertEquals("https://www.twitch.tv/xqc", IncomingIntent.channelLink("https://www.twitch.tv/xqc?from=a|b"))
        // The streak reminder's "Lurk" button: the stream starts as a lurk only if this is still there.
        assertEquals("https://www.twitch.tv/xqc?uv_lurk=1", IncomingIntent.channelLink("https://www.twitch.tv/xqc?uv_lurk=1"))
        val refused = listOf(
            "https://www.twitch.tv/xqc%0D%0APRIVMSG%20%23foo%20:hi", // would be a command of its own in chat
            "https://www.twitch.tv/xqc%2F..%2Ffoo",
            "https://www.twitch.tv/a%20b",
            "https://www.twitch.tv/directory",
            "https://www.twitch.tv/",
            "https://evil.example/xqc",
            // What the navigation library calls the app's own screens.
            "android-app://androidx.navigation/app.ultraviolet.ui.channelpage.ChannelPageRoute/x/true?webSession=Activate",
            "not a link",
        )
        for (url in refused) assertNull(url, IncomingIntent.channelLink(url))
    }

    @Test
    fun `clip and video links open in the player`() {
        val clip = ChatLinks.videoRoute("https://clips.twitch.tv/FunnyClip-abc_123")!!
        assertTrue(clip.isClip)
        assertEquals("FunnyClip-abc_123", clip.id)
        assertEquals("FunnyClip-abc_123", ChatLinks.videoRoute("https://clips.twitch.tv/embed?parent=x&clip=FunnyClip-abc_123")?.id)
        val channelClip = ChatLinks.videoRoute("https://www.twitch.tv/ShorkSeven/clip/Abcd-1")!!
        assertEquals("shorkseven", channelClip.login)
        val video = ChatLinks.videoRoute("https://www.twitch.tv/videos/2345678?t=1h2m3s")!!
        assertFalse(video.isClip)
        assertEquals("2345678", video.id)
        assertEquals(3723, video.startSeconds)
        assertEquals(0, ChatLinks.videoRoute("https://m.twitch.tv/videos/2345678")!!.startSeconds)
        assertEquals("Abcd-1", ChatLinks.videoRoute("https://m.twitch.tv/clip/Abcd-1?tt_medium=redt")?.id)
        assertNull(ChatLinks.videoRoute("https://www.twitch.tv/xqc"))
        assertNull(ChatLinks.videoRoute("https://www.twitch.tv/videos/abc"))
        assertNull(ChatLinks.videoRoute("https://clips.twitch.tv/create"))
        assertNull(ChatLinks.videoRoute("https://example.com/videos/123"))
        assertEquals(90, ChatLinks.seconds("90s"))
        assertEquals(90, ChatLinks.seconds("90"))
        assertNull(ChatLinks.seconds("soon"))
        assertNull(ChatLinks.seconds("999999h"))
        assertNull(ChatLinks.seconds("99999999999999999999s"))
    }
}
