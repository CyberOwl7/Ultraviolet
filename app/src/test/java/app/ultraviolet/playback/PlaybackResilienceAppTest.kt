package app.ultraviolet.playback

import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.RecordingStreams
import app.ultraviolet.twitch.playback.VideoPlaybackResolver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Collections

/** Twitch and a proxy, answered in memory: records which hosts were asked. */
private class FakeTwitch(
    var subscriber: Boolean = false,
    var proxyWorks: Boolean = true,
    var twitchReachable: Boolean = true,
) : Interceptor {
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        asked += host
        val body = when (host) {
            "gql.twitch.tv" -> {
                if (!twitchReachable) throw UnknownHostException(host)
                val value = """{"expires":4102444800,"subscriber":$subscriber,"turbo":false,"show_ads":${!subscriber},"hide_ads":$subscriber}"""
                """{"data":{"streamPlaybackAccessToken":{"value":${quote(value)},"signature":"s"}}}"""
            }
            "usher.ttvnw.net" -> MASTER
            "proxy.example" -> if (proxyWorks) MASTER else return respond(request, 502, "bad gateway")
            else -> return respond(request, 404, "")
        }
        return respond(request, 200, body)
    }

    private fun respond(request: okhttp3.Request, code: Int, body: String) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("x").body(body.toResponseBody()).build()

    private fun quote(s: String) = "\"" + s.replace("\"", "\\\"") + "\""

    companion object {
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720,VIDEO=\"720p30\"\nhttps://video.example/720p.m3u8\n"
    }
}

class StreamSourceTest {
    private val proxy = SettingsStore.Proxy(enabled = true, template = "https://proxy.example/live/\$channel.m3u8", riskAccepted = true)
    private val noProxy = SettingsStore.Proxy(enabled = false, template = "", riskAccepted = false)

    private fun resolver(fake: FakeTwitch, loggedIn: Boolean) =
        PlaybackResolver(OkHttpClient.Builder().addInterceptor(fake).build(), webAuthToken = { if (loggedIn) "t".repeat(30) else null })

    @Test fun `a subscriber plays directly, ad-free, without the proxy`() = runTest {
        val fake = FakeTwitch(subscriber = true)
        val resolved = StreamSource.resolve("someone", resolver(fake, loggedIn = true), proxy, webLogin = "me")
        assertEquals(AdFreeReason.Subscriber, resolved.adFree)
        assertFalse(resolved.playback.viaProxy)
        assertFalse("the proxy must not be asked", "proxy.example" in fake.asked)
        assertTrue(resolved.notes.single().text.startsWith("Ad-free: you're subscribed"))
    }

    @Test fun `with a login but ads, the proxy is still used`() = runTest {
        val fake = FakeTwitch(subscriber = false)
        val resolved = StreamSource.resolve("someone", resolver(fake, loggedIn = true), proxy, webLogin = "me")
        assertNull(resolved.adFree)
        assertTrue(resolved.playback.viaProxy)
    }

    @Test fun `without a login the proxy comes first, and Twitch when it fails`() = runTest {
        val fake = FakeTwitch(proxyWorks = false)
        val resolved = StreamSource.resolve("someone", resolver(fake, loggedIn = false), proxy, webLogin = null)
        assertFalse(resolved.playback.viaProxy)
        assertEquals(listOf("proxy.example", "gql.twitch.tv", "usher.ttvnw.net"), fake.asked.toList())
        assertTrue(resolved.notes.single().important)
    }

    @Test fun `Twitch unreachable with a login falls back to the proxy, without one the error stands`() = runTest {
        val fake = FakeTwitch(twitchReachable = false)
        val viaProxy = StreamSource.resolve("someone", resolver(fake, loggedIn = true), proxy, webLogin = "me")
        assertTrue(viaProxy.playback.viaProxy)
        val error = runCatching { StreamSource.resolve("someone", resolver(fake, loggedIn = true), noProxy, webLogin = "me") }.exceptionOrNull()
        assertTrue(error is IOException)
    }

    @Test fun `an expired token is noticed from the stream URL`() = runTest {
        val playback = resolver(FakeTwitch(), loggedIn = false).live("someone")
        val info = app.ultraviolet.twitch.playback.AccessTokenInfo.fromUsherUrl(playback.masterPlaylistUrl)
        assertEquals(4102444800L, info.expiresAtEpochSec)
        assertFalse(info.isExpired(System.currentTimeMillis()))
        assertTrue(info.isExpired(4102444800L * 1000))
    }

    @Test fun `offline stays offline whatever the proxy says`() = runTest {
        val fake = object : Interceptor {
            override fun intercept(chain: Interceptor.Chain): Response {
                val code = if (chain.request().url.host == "usher.ttvnw.net") 404 else 200
                val body = if (chain.request().url.host == "gql.twitch.tv") {
                    """{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"s"}}}"""
                } else {
                    "[]"
                }
                return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                    .body(body.toResponseBody()).build()
            }
        }
        val r = PlaybackResolver(OkHttpClient.Builder().addInterceptor(fake).build(), webAuthToken = { "t".repeat(30) })
        val error = runCatching { StreamSource.resolve("someone", r, proxy, webLogin = "me") }.exceptionOrNull()
        assertTrue(error is PlaybackException.Offline)
    }
}

class ResilientLoadErrorPolicyTest {
    @Test fun `tells a lost connection from other failures`() {
        assertTrue(ResilientLoadErrorPolicy.isNetworkError(UnknownHostException("usher.ttvnw.net")))
        assertTrue(ResilientLoadErrorPolicy.isNetworkError(IOException("wrapped", SocketTimeoutException())))
        assertFalse(ResilientLoadErrorPolicy.isNetworkError(IOException("parse")))
        assertFalse(ResilientLoadErrorPolicy.isNetworkError(IllegalStateException()))
        assertFalse(ResilientLoadErrorPolicy.isNetworkError(null))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AdBlockerResilienceTest {
    private fun blocker(fake: FakeTwitch): AdBlocker {
        val http = OkHttpClient.Builder().addInterceptor(fake).build()
        return AdBlocker(BackupStreams(PlaybackResolver(http), http), RecordingStreams(http, VideoPlaybackResolver(http)), http)
    }

    private val ads = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n#EXT-X-PROGRAM-DATE-TIME:2026-11-25T10:00:00.000Z\n#EXTINF:2.000,Amazon|1\nhttps://video.example/ad.ts\n"
    private val live = "#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:2\n#EXT-X-PROGRAM-DATE-TIME:2026-11-25T10:00:02.000Z\n#EXTINF:2.000,live\nhttps://video.example/s.ts\n"

    @Test fun `the end of a break is announced, for getting back to live`() = runTest(UnconfinedTestDispatcher()) {
        val blocker = blocker(FakeTwitch())
        blocker.setPolicy("someone", block = false, useBackup = false)
        val ended = launch { blocker.breakEnded.first() }
        blocker.process("https://video.example/720p.m3u8", ads)
        assertTrue(blocker.adBreak.value != null)
        blocker.process("https://video.example/720p.m3u8", live)
        assertNull(blocker.adBreak.value)
        assertTrue(ended.isCompleted)
    }

    @Test fun `an ad-free stream prepares no backup, one with ads does`() {
        val fake = FakeTwitch()
        val blocker = blocker(fake)
        blocker.setPolicy("someone", block = true, useBackup = true)
        // Not known yet whether it's ad-free: nothing is asked for.
        Thread.sleep(300)
        assertFalse("gql.twitch.tv" in fake.asked)
        blocker.setAdFree("someone", AdFreeReason.Subscriber)
        Thread.sleep(300)
        assertFalse("gql.twitch.tv" in fake.asked)
        assertEquals(AdFreeReason.Subscriber, blocker.adFree.value)
        blocker.setAdFree("someone", null)
        val deadline = System.currentTimeMillis() + 3_000
        while ("gql.twitch.tv" !in fake.asked && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertTrue("gql.twitch.tv" in fake.asked)
        // A new stream forgets it.
        blocker.reset()
        assertNull(blocker.adFree.value)
    }
}
