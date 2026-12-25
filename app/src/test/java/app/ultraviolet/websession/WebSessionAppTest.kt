package app.ultraviolet.websession

import app.ultraviolet.R
import app.ultraviolet.playback.AdFreeBenefits
import app.ultraviolet.playback.BenefitsLookup
import app.ultraviolet.playback.StreamSource
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.LurkBlock
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.twitch.gql.ViewerBenefits
import app.ultraviolet.twitch.gql.ViewerBenefitsGql
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.LoginRefusal
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import kotlinx.coroutines.awaitCancellation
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
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections

/** Twitch answered in memory: a token [value], the usher playlist, the proxy and the subscription query. */
private class FakeTwitch(private val value: String, private val benefits: String = "") : Interceptor {
    val asked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val host = request.url.host
        asked += host
        val requestBody = request.body?.let { b -> okio.Buffer().also { b.writeTo(it) }.readUtf8() }.orEmpty()
        val body = when {
            host == "gql.twitch.tv" && requestBody.contains("ViewerBenefits") -> benefits
            host == "gql.twitch.tv" -> """{"data":{"streamPlaybackAccessToken":{"value":${quote(value)},"signature":"s"}}}"""
            host == "usher.ttvnw.net" || host == "proxy.example" -> MASTER
            else -> ""
        }
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("x").body(body.toResponseBody()).build()
    }

    private fun quote(s: String) = "\"" + s.replace("\"", "\\\"") + "\""

    companion object {
        const val MASTER = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720,VIDEO=\"720p30\"\nhttps://video.example/720p.m3u8\n"
    }
}

class WebSessionAppTest {
    private val proxy = SettingsStore.Proxy(enabled = true, template = "https://proxy.example/live/\$channel.m3u8", riskAccepted = true)
    private val silentToken = """{"expires":4102444800,"show_ads":true,"user_id":"5"}"""
    private val explicitNo = """{"expires":4102444800,"subscriber":false,"turbo":false,"show_ads":true,"hide_ads":false,"user_id":"5"}"""

    private fun resolver(fake: FakeTwitch) = PlaybackResolver(OkHttpClient.Builder().addInterceptor(fake).build(), webAuthToken = { "t".repeat(30) })

    @Test fun `website answer makes a silent token ad-free and skips the proxy`() = runTest {
        val fake = FakeTwitch(silentToken)
        val resolved = StreamSource.resolve("someone", resolver(fake), proxy, "me") { ViewerBenefits(subscribed = true, turbo = false) }
        assertEquals(AdFreeReason.Subscriber, resolved.adFree)
        assertFalse(resolved.playback.viaProxy)
        assertFalse("proxy.example" in fake.asked)
    }

    // The token's "not subscribed" flag proved wrong for subscribers (see AdFreeDecision): the subscription check wins.
    @Test fun `subscription check wins over the token's explicit no`() = runTest {
        val resolved = StreamSource.resolve("someone", resolver(FakeTwitch(explicitNo)), proxy, "me") { ViewerBenefits(subscribed = true, turbo = true) }
        assertEquals(AdFreeReason.Turbo, resolved.adFree)
        assertFalse(resolved.playback.viaProxy)
        val notSubbed = StreamSource.resolve("someone", resolver(FakeTwitch(explicitNo)), proxy, "me") { ViewerBenefits(subscribed = false, turbo = false) }
        assertNull(notSubbed.adFree)
        assertTrue(notSubbed.playback.viaProxy)
    }

    @Test fun `a slow or failing website answer doesn't hold up the stream`() = runTest {
        val slow = BenefitsLookup { awaitCancellation() }
        val resolved = StreamSource.resolve("someone", resolver(FakeTwitch(silentToken)), proxy, "me", slow)
        assertNull(resolved.adFree)
        assertTrue(resolved.playback.viaProxy)
        val failing = BenefitsLookup { error("boom") }
        assertNull(StreamSource.resolve("someone", resolver(FakeTwitch(silentToken)), proxy, "me", failing).adFree)
    }

    @Test fun `integrity refusal goes to the proxy, else ends the start without asking Twitch twice`() = runTest {
        val gqlCalls = java.util.concurrent.atomic.AtomicInteger()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = when (request.url.host) {
                "gql.twitch.tv" -> {
                    gqlCalls.incrementAndGet()
                    """{"errors":[{"message":"failed integrity check"}],"data":{"streamPlaybackAccessToken":null}}"""
                }
                else -> FakeTwitch.MASTER
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("x").body(body.toResponseBody()).build()
        }.build()
        val refusing = PlaybackResolver(http, webAuthToken = { "t".repeat(30) })
        assertTrue(StreamSource.resolve("someone", refusing, proxy, "me").playback.viaProxy)
        gqlCalls.set(0)
        try {
            StreamSource.resolve("someone", refusing, SettingsStore.Proxy(false, "", false), "me")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertEquals(2, gqlCalls.get()) // with the login, then anonymously; not a third time
    }

    @Test fun `the stream note says why the login wasn't used`() {
        assertEquals(R.string.note_login_expired, StreamSource.refusalNote(LoginRefusal.Expired))
        assertEquals(R.string.note_login_integrity, StreamSource.refusalNote(LoginRefusal.Integrity))
        assertEquals(StreamSource.refusalNote(null), StreamSource.refusalNote(LoginRefusal.Other))
    }

    @Test fun `no web login, no website question`() = runTest {
        var asked = false
        StreamSource.resolve("someone", resolver(FakeTwitch(silentToken)), proxy, null) { asked = true; null }
        assertFalse(asked)
    }

    @Test fun `website answers are cached per channel`() = runTest {
        val answer = """{"data":{"currentUser":{"id":"5","hasTurbo":false},"user":{"id":"9","self":{"subscriptionBenefit":{"id":"x","tier":"1000"}}}}}"""
        val fake = FakeTwitch(silentToken, answer)
        var clock = 0L
        val benefits = AdFreeBenefits(ViewerBenefitsGql(OkHttpClient.Builder().addInterceptor(fake).build(), { "t".repeat(30) }), now = { clock })
        assertEquals(true, benefits.lookup("Chan")!!.subscribed)
        assertEquals(true, benefits.lookup("chan")!!.subscribed)
        assertEquals(1, fake.asked.size)
        clock += 31 * 60_000L
        benefits.lookup("chan")
        assertEquals(2, fake.asked.size)
        benefits.clear()
        benefits.lookup("chan")
        assertEquals(3, fake.asked.size)
    }

    @Test fun `auto-lurk is on until turned off`() = assertTrue(app.ultraviolet.streaks.AutoLurkPrefs().enabled)

    @Test fun `background lurk only when everything allows it`() {
        fun blocked(
            enabled: Boolean = true,
            exempt: Boolean = true,
            appInUse: Boolean = false,
            already: Boolean = false,
            low: Boolean = false,
            saver: Boolean = false,
            network: Boolean = true,
        ) = AutoLurk.blocked(enabled, exempt, appInUse, already, low, saver, network)
        assertNull(blocked())
        assertEquals(LurkBlock.Off, blocked(enabled = false, exempt = false))
        assertEquals(LurkBlock.NoExemption, blocked(exempt = false, low = true))
        assertEquals(LurkBlock.AppInUse, blocked(appInUse = true))
        assertEquals(LurkBlock.AlreadyLurking, blocked(already = true))
        assertEquals(LurkBlock.BatteryLow, blocked(low = true))
        assertEquals(LurkBlock.PowerSave, blocked(saver = true))
        assertEquals(LurkBlock.Network, blocked(network = false))
        assertTrue(AutoLurk.DEFAULT_MINUTES in AutoLurk.MINUTES)
        assertTrue("longer than what counts as watched", AutoLurk.MINUTES.min() * 60_000L > WatchStreaks.WATCHED_AFTER_MS)
    }

    @Test fun `session cookie and purposes`() {
        assertEquals("auth-token=abc; Domain=.twitch.tv; Path=/; Secure; SameSite=Lax", WebSessionCookies.cookie("abc"))
        assertEquals(WebSessionPurpose.Points, WebSessionPurpose.of("Points"))
        assertNull(WebSessionPurpose.of(null))
        assertNull(WebSessionPurpose.of("Bogus"))
    }
}
