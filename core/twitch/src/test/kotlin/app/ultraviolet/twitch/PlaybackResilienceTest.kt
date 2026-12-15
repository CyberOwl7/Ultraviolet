package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.AccessTokenInfo
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.BackupStreams
import app.ultraviolet.twitch.playback.BufferPolicy
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.LiveRecovery
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.PlayerIdentity
import app.ultraviolet.twitch.playback.QualityLimits
import app.ultraviolet.twitch.playback.QualityPreference
import app.ultraviolet.twitch.playback.RecoveryPlan
import app.ultraviolet.twitch.playback.RetryBackoff
import app.ultraviolet.twitch.playback.Variant
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackResilienceTest {
    // ---- Access token -------------------------------------------------------------------------------------------

    /** The shape of a real anonymous token's value (2026-11-25), IP and device ID replaced. */
    private val anonymous = """{"adblock":false,"authorization":{"forbidden":false,"reason":""},"blackout_enabled":false,""" +
        """"channel":"twitch","channel_id":12826,"chansub":{"restricted_bitrates":[],"view_until":1924905600},"ci_gb":false,""" +
        """"geoblock_reason":"","device_id":"x","expires":1795639451,"extended_history_allowed":false,"game":"",""" +
        """"hide_ads":false,"https_required":true,"mature":false,"notification_id":null,"partner":false,"platform":"web",""" +
        """"player_type":"popout","private":{"allowed_to_view":true},"privileged":false,"role":"","server_ads":true,""" +
        """"show_ads":true,"subscriber":false,"turbo":false,"user_id":null,"user_ip":"0.0.0.0","version":3}"""

    @Test fun `reads expiry and ad fields of a real token, which isn't ad-free`() {
        val info = AccessTokenInfo.parse(anonymous)
        assertEquals(1795639451L, info.expiresAtEpochSec)
        assertEquals(false, info.subscriber)
        assertEquals(false, info.turbo)
        assertEquals(true, info.showAds)
        assertNull(info.userId)
        assertNull(info.adFree)
    }

    @Test fun `subscriber, Turbo and explicit no-ads tokens are ad-free`() {
        assertEquals(AdFreeReason.Subscriber, AccessTokenInfo.parse(anonymous.replace("\"subscriber\":false", "\"subscriber\":true")).adFree)
        assertEquals(AdFreeReason.Turbo, AccessTokenInfo.parse(anonymous.replace("\"turbo\":false", "\"turbo\":true")).adFree)
        assertEquals(AdFreeReason.NoAds, AccessTokenInfo.parse(anonymous.replace("\"hide_ads\":false", "\"hide_ads\":true")).adFree)
        assertEquals(AdFreeReason.NoAds, AccessTokenInfo.parse(anonymous.replace("\"show_ads\":true", "\"show_ads\":false")).adFree)
        assertEquals("123", AccessTokenInfo.parse(anonymous.replace("\"user_id\":null", "\"user_id\":123")).userId)
    }

    @Test fun `unreadable or changed tokens count as unknown, never as ad-free`() {
        for (value in listOf(null, "", "not json", "[]", """{"subscriber":"maybe","turbo":{},"expires":"soon"}""")) {
            val info = AccessTokenInfo.parse(value)
            assertNull(value, info.adFree)
            assertNull(value, info.expiresAtEpochSec)
            assertFalse(value, info.isExpired(Long.MAX_VALUE / 2))
        }
        // Strings that are booleans/numbers are still understood.
        val stringy = AccessTokenInfo.parse("""{"subscriber":"true","expires":"100"}""")
        assertEquals(AdFreeReason.Subscriber, stringy.adFree)
        assertEquals(100L, stringy.expiresAtEpochSec)
    }

    @Test fun `expiry with a safety margin`() {
        val info = AccessTokenInfo(expiresAtEpochSec = 1_000)
        assertFalse(info.isExpired(nowEpochMs = 900_000))
        assertTrue(info.isExpired(nowEpochMs = 900_000, marginMs = 100_000))
        assertTrue(info.isExpired(nowEpochMs = 1_000_000))
    }

    @Test fun `reads the token back out of an usher URL`() {
        val url = "https://usher.ttvnw.net/api/channel/hls/x.m3u8".toHttpUrl().newBuilder()
            .addQueryParameter("sig", "s").addQueryParameter("token", anonymous.replace("\"turbo\":false", "\"turbo\":true"))
            .build().toString()
        val info = AccessTokenInfo.fromUsherUrl(url)
        assertEquals(1795639451L, info.expiresAtEpochSec)
        assertEquals(AdFreeReason.Turbo, info.adFree)
        assertNull(AccessTokenInfo.fromUsherUrl("https://proxy.example/live/x.m3u8").expiresAtEpochSec)
    }

    @Test fun `only a token issued to the login makes the stream ad-free`() = runTest {
        val server = MockWebServer()
        val subscribed = anonymous.replace("\"subscriber\":false", "\"subscriber\":true").replace("\"", "\\\"")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/gql" -> MockResponse.Builder().body("""{"data":{"streamPlaybackAccessToken":{"value":"$subscribed","signature":"s"}}}""").build()
                else -> MockResponse.Builder().body("#EXTM3U\n").build()
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val withLogin = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { "a".repeat(30) })
            val playback = withLogin.live("someone")
            assertTrue(playback.authenticated)
            assertEquals(AdFreeReason.Subscriber, playback.adFree)
            // The same token without a login of ours can't be trusted to mean anything for this viewer.
            val anonymousResolver = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base)
            assertNull(anonymousResolver.live("someone").adFree)
        } finally {
            server.close()
        }
    }

    // ---- Recovery after breaks and reconnects ------------------------------------------------------------------

    @Test fun `small distances are left to the catch-up speed`() {
        assertEquals(RecoveryPlan.None, LiveRecovery.plan(LatencyMode.Low, behindTargetMs = 1_500, bufferedMs = 10_000, maxSpeed = 1.15f))
        assertEquals(RecoveryPlan.None, LiveRecovery.plan(LatencyMode.Normal, behindTargetMs = 3_000, bufferedMs = 10_000, maxSpeed = 1.15f))
        assertEquals(RecoveryPlan.None, LiveRecovery.plan(LatencyMode.Low, behindTargetMs = null, bufferedMs = 0, maxSpeed = 1.15f))
    }

    @Test fun `far behind with enough buffered skips inside the buffer`() {
        // 20 s behind after an ad break, 25 s loaded: skip 20 s, keep the rest.
        val plan = LiveRecovery.plan(LatencyMode.Normal, behindTargetMs = 20_000, bufferedMs = 25_000, maxSpeed = 1.15f)
        assertEquals(RecoveryPlan.SkipInBuffer(20_000), plan)
        // Low latency: 6 s behind, 6.5 s loaded: skip what can be skipped, the speed does the last bit.
        val low = LiveRecovery.plan(LatencyMode.Low, behindTargetMs = 6_000, bufferedMs = 6_100, maxSpeed = 1.15f)
        assertEquals(RecoveryPlan.SkipInBuffer(5_800), low)
    }

    @Test fun `far behind without the buffer to skip jumps to live`() {
        assertEquals(RecoveryPlan.JumpToLive, LiveRecovery.plan(LatencyMode.Low, behindTargetMs = 8_000, bufferedMs = 1_000, maxSpeed = 1.15f))
        assertEquals(RecoveryPlan.JumpToLive, LiveRecovery.plan(LatencyMode.Normal, behindTargetMs = 30_000, bufferedMs = 0, maxSpeed = 1.5f))
    }

    @Test fun `a faster catch-up setting tolerates more before jumping`() {
        assertEquals(2_250L, LiveRecovery.jumpBehindMs(LatencyMode.Low, 1.15f))
        assertEquals(7_500L, LiveRecovery.jumpBehindMs(LatencyMode.Low, 1.5f))
        // Catching up off: only the minimum.
        assertEquals(LiveRecovery.minJumpBehindMs(LatencyMode.Normal), LiveRecovery.jumpBehindMs(LatencyMode.Normal, 1f))
    }

    @Test fun `retries back off up to a limit`() {
        val backoff = RetryBackoff(firstMs = 1_000, maxMs = 8_000)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 8_000L), (1..5).map(backoff::delayMs))
        assertEquals(8_000L, backoff.delayMs(10_000))
    }

    // ---- Quality per network -------------------------------------------------------------------------------------

    private val variants = listOf(
        Variant("a", "1080p60", 1080, 8_000_000), Variant("b", "720p60", 720, 4_500_000), Variant("c", "720p30", 720, 3_000_000),
        Variant("d", "480p30", 480, 1_500_000), Variant("e", "160p30", 160, 300_000), Variant("f", "audio_only", 0, 160_000),
    )

    @Test fun `quality preferences pick the expected variant`() {
        assertEquals("1080p60", QualityPreference.Auto.limits.bestVariant(variants)?.name)
        assertEquals("1080p60", QualityPreference.Source.limits.bestVariant(variants)?.name)
        assertEquals("720p60", QualityPreference.P720.limits.bestVariant(variants)?.name)
        assertEquals("480p30", QualityPreference.P480.limits.bestVariant(variants)?.name)
        // No 360p: the next lower.
        assertEquals("160p30", QualityPreference.P360.limits.bestVariant(variants)?.name)
        assertEquals("audio_only", QualityPreference.AudioOnly.limits.bestVariant(variants)?.name)
        // Nothing low enough: the lowest there is rather than nothing.
        assertEquals("160p30", QualityLimits(maxHeight = 100).bestVariant(variants)?.name)
    }

    @Test fun `metered networks use the mobile choice, and caps combine`() {
        assertEquals(QualityPreference.P480, QualityPreference.forNetwork(true, QualityPreference.Auto, QualityPreference.P480))
        assertEquals(QualityPreference.Auto, QualityPreference.forNetwork(false, QualityPreference.Auto, QualityPreference.P480))
        assertEquals(480, QualityPreference.P480.limits.cappedAt(720).maxHeight)
        assertEquals(720, QualityPreference.Auto.limits.cappedAt(720).maxHeight)
        assertEquals(QualityLimits(maxHeight = 720), QualityPreference.Source.limits.cappedAt(720))
        assertEquals(QualityPreference.P480.limits, QualityPreference.P480.limits.cappedAt(null))
        assertEquals(QualityPreference.P720, QualityPreference.fromName("P720", QualityPreference.Auto))
        assertEquals(QualityPreference.Auto, QualityPreference.fromName("bogus", QualityPreference.Auto))
    }

    // ---- Buffers ---------------------------------------------------------------------------------------------------

    @Test fun `start and rebuffer thresholds follow the live target`() {
        val policy = BufferPolicy.MAIN
        // Low latency (1 s target): half a second to start, more after a stall (2/3 of the target while the
        // delivery delay is unknown; the target minus it once measured).
        assertEquals(500L, policy.startThresholdMs(1_000, afterRebuffer = false))
        assertEquals(667L, policy.startThresholdMs(1_000, afterRebuffer = true))
        assertEquals(1_100L, policy.startThresholdMs(1_500, afterRebuffer = true, edgeLagMs = 400))
        // A slow delivery never makes it less than the start threshold.
        assertEquals(750L, policy.startThresholdMs(1_500, afterRebuffer = true, edgeLagMs = 1_400))
        // Normal (6 s target): the configured values.
        assertEquals(1_000L, policy.startThresholdMs(6_000, afterRebuffer = false))
        assertEquals(2_500L, policy.startThresholdMs(6_000, afterRebuffer = true))
        assertTrue(policy.minBufferMs >= policy.maxBufferMs / 2)
        assertEquals(0, policy.backBufferMs)
        assertTrue(BufferPolicy.TILE.targetBufferBytes < policy.targetBufferBytes)
    }

    @Test fun `backup copies of other channels are let go`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/gql" -> MockResponse.Builder().body("""{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"s"}}}""").build()
                request.url.encodedPath.startsWith("/api/") -> MockResponse.Builder().body(
                    "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720,VIDEO=\"720p30\"\n/v/720p.m3u8\n",
                ).build()
                else -> MockResponse.Builder().body("#EXTM3U\n#EXT-X-MEDIA-SEQUENCE:1\n#EXT-X-PROGRAM-DATE-TIME:2026-11-23T10:00:00.000Z\n#EXTINF:2.000,live\ns.ts\n").build()
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            var now = 0L
            val resolver = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base)
            val backups = BackupStreams(resolver, OkHttpClient(), listOf(PlayerIdentity("embed", "web")), clock = { now })
            backups.prepare("one")
            backups.prepare("two")
            assertEquals(2, backups.cachedCount)
            // Long enough later, preparing a third channel drops the others' copies.
            now += BackupStreams.OTHER_CHANNEL_KEEP_MS
            backups.prepare("three")
            assertEquals(1, backups.cachedCount)
            backups.prepare("four")
            backups.forgetOthers("four")
            assertEquals(1, backups.cachedCount)
        } finally {
            server.close()
        }
    }
}
