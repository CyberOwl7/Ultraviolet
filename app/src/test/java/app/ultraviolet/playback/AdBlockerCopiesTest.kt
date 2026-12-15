package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

/**
 * The ad blocker while the player switches between whole copies of a stream: during a seamless switch both
 * copies' playlists arrive, and which copy a playlist belongs to goes by its URL.
 */
class AdBlockerCopiesTest {
    /** Twitch in memory: every player type gets its own copy (sig = the type), [withAds] ones have ads. */
    private class Copies : Interceptor {
        val withAds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val url = request.url
            val body = when {
                url.host == "gql.twitch.tv" -> {
                    val sent = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                    val type = Regex("\"playerType\":\"([a-z]+)\"").find(sent)?.groupValues?.get(1) ?: "x"
                    """{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"$type","authorization":{"isForbidden":false}}}}"""
                }
                url.host == "usher.ttvnw.net" -> master(url.queryParameter("sig")!!)
                url.host == "cdn.example" -> media(url.pathSegments[0], ads = url.pathSegments[0] in withAds)
                else -> return respond(request, 404, "")
            }
            return respond(request, 200, body)
        }

        private fun respond(request: okhttp3.Request, code: Int, body: String) = Response.Builder()
            .request(request).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()
    }

    private val twitch = Copies()
    private val http = OkHttpClient.Builder().addInterceptor(twitch).build()
    private val blocker = AdBlocker(BackupStreams(PlaybackResolver(http), http), http)
    private val switches: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val collector = CoroutineScope(Dispatchers.Unconfined).apply { launch { blocker.switches.collect { switches += it } } }

    @After fun tearDown() {
        collector.cancel()
        blocker.reset()
    }

    private fun waitFor(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun segments(text: String) = text.lines().filter { it.startsWith("https://") }

    @Test fun `while copies change, each playlist is handled as the copy it belongs to`() {
        // The main stream keeps its ads throughout (so the background watch doesn't switch back meanwhile).
        twitch.withAds += "main"
        blocker.setPolicy("someone", block = true, useBackup = true)
        val mainMaster = "https://usher.ttvnw.net/api/channel/hls/someone.m3u8?sig=main"
        blocker.process(mainMaster, master("main"))
        val mainMedia = "https://cdn.example/main/720p.m3u8"

        // Ads without times can't be filled in place: once a backup is found, the whole stream switches to it.
        waitFor("the switch to a backup copy") {
            blocker.process(mainMedia, ADS_WITHOUT_TIMES)
            switches.isNotEmpty()
        }
        val firstCopy = switches.single()
        assertEquals("embed", firstCopy.toHttpUrl().queryParameter("sig"))

        // The new player loads the backup copy; the old one still loads the main stream, which is only filtered
        // (its ads cut) and starts no other switch.
        assertEquals(master("embed"), blocker.process(firstCopy, master("embed")))
        val backupOut = blocker.process("https://cdn.example/embed/720p.m3u8", media("embed", ads = false))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        assertEquals(2, segments(backupOut).size)
        val mainOut = blocker.process(mainMedia, ADS_WITHOUT_TIMES)
        assertEquals(listOf("https://cdn.example/main/s1.ts"), segments(mainOut))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        assertEquals(1, switches.size)

        // The backup copy gets ads itself: they're cut, and another player's copy is switched to.
        twitch.withAds += "embed"
        val withAds = blocker.process("https://cdn.example/embed/720p.m3u8", media("embed", ads = true))
        assertFalse(withAds.contains("ad.ts"))
        assertEquals(AdBreakMode.Paused, blocker.adBreak.value?.mode)
        waitFor("the switch to another copy") { switches.size == 2 }
        val secondCopy = switches[1]
        assertTrue(secondCopy.toHttpUrl().queryParameter("sig") != "embed")

        // Now the other copy speaks for the break, the first one (still loading until the hand-over) doesn't.
        blocker.process(secondCopy, master(secondCopy.toHttpUrl().queryParameter("sig")!!))
        val type = secondCopy.toHttpUrl().queryParameter("sig")!!
        blocker.process("https://cdn.example/$type/720p.m3u8", media(type, ads = false))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
        blocker.process("https://cdn.example/embed/720p.m3u8", media("embed", ads = true))
        assertEquals(AdBreakMode.Replaced, blocker.adBreak.value?.mode)
    }

    private companion object {
        fun master(copy: String) = "#EXTM3U\n" +
            "#EXT-X-MEDIA:TYPE=VIDEO,GROUP-ID=\"720p30\",NAME=\"720p\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1280x720,VIDEO=\"720p30\"\nhttps://cdn.example/$copy/720p.m3u8\n"

        fun media(copy: String, ads: Boolean) = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:100\n")
            append("#EXT-X-PROGRAM-DATE-TIME:2026-11-26T10:00:00.000Z\n#EXTINF:2.000,live\nhttps://cdn.example/$copy/s1.ts\n")
            append("#EXT-X-PROGRAM-DATE-TIME:2026-11-26T10:00:02.000Z\n")
            append(if (ads) "#EXTINF:2.000,Amazon|1\nhttps://cdn.example/$copy/ad.ts\n" else "#EXTINF:2.000,live\nhttps://cdn.example/$copy/s2.ts\n")
        }

        /** The main stream's break, without program date-times: nothing to fill it in place by. */
        const val ADS_WITHOUT_TIMES = "#EXTM3U\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:1\n" +
            "#EXTINF:2.000,live\nhttps://cdn.example/main/s1.ts\n#EXTINF:2.000,Amazon|1\nhttps://cdn.example/main/ad.ts\n"
    }
}
