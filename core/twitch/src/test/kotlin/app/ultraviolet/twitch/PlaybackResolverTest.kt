package app.ultraviolet.twitch

import app.ultraviolet.twitch.playback.HttpProxy
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.twitch.playback.LoginRefusal
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.twitch.playback.PlaybackResolver
import app.ultraviolet.twitch.playback.TokenStyle
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Credentials
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class PlaybackResolverTest {
    private val server = MockWebServer()
    private lateinit var resolver: PlaybackResolver

    @Before fun setUp() {
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        resolver = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base)
    }

    @After fun tearDown() = server.close()

    private val token = """{"data":{"streamPlaybackAccessToken":{"value":"{\"channel\":\"someone\"}","signature":"sig123","authorization":{"isForbidden":false,"forbiddenReasonCode":"NONE"},"__typename":"PlaybackAccessToken"}}}"""

    @Test
    fun `builds the usher playlist URL from the access token`() = runTest {
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        val playback = resolver.live("SomeOne")
        val gql = server.takeRequest()
        assertEquals(PlaybackResolver.WEB_PLAYER_CLIENT_ID, gql.headers["Client-ID"])
        assertTrue(gql.body!!.utf8().contains("\"login\":\"someone\""))
        assertTrue(playback.masterPlaylistUrl, playback.masterPlaylistUrl.contains("/api/channel/hls/someone.m3u8"))
        assertTrue(playback.masterPlaylistUrl.contains("sig=sig123"))
        assertTrue(playback.masterPlaylistUrl, playback.masterPlaylistUrl.contains("supported_codecs=h265%2Ch264"))
    }

    @Test
    fun `reports an offline channel`() = runTest {
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().code(404).body("[]").build())
        try {
            resolver.live("someone")
            fail("expected Offline")
        } catch (_: PlaybackException.Offline) {
        }
    }

    @Test
    fun `reports a channel that does not exist`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"data":{"streamPlaybackAccessToken":null}}""").build())
        try {
            resolver.live("nobody")
            fail("expected NotFound")
        } catch (_: PlaybackException.NotFound) {
        }
    }

    @Test
    fun `asks with the persisted query and a device id, falling back to the full query`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"PersistedQueryNotFound"}]}""").build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        val playback = resolver.live("someone")
        val first = server.takeRequest()
        val firstBody = first.body!!.utf8()
        assertTrue(firstBody.contains("persistedQuery") && !firstBody.contains("\"query\""))
        assertTrue(firstBody.contains("\"playerType\":\"popout\""))
        assertEquals(32, first.headers["X-Device-Id"]!!.length)
        val second = server.takeRequest().body!!.utf8()
        assertTrue(second.contains("\"query\":\"query PlaybackAccessToken"))
        assertEquals("#EXTM3U", playback.masterPlaylist)
    }

    @Test
    fun `sends the twitch_tv login and falls back to anonymous when Twitch rejects it`() = runTest {
        val base = server.url("/").toString().trimEnd('/')
        val withLogin = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { "webtoken" })
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"failed integrity check"}],"data":{"streamPlaybackAccessToken":null}}""").build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        val playback = withLogin.live("someone")
        assertEquals("OAuth webtoken", server.takeRequest().headers["Authorization"])
        assertEquals(null, server.takeRequest().headers["Authorization"])
        assertEquals(null, server.takeRequest().headers["Authorization"]) // never to usher
        assertTrue(!playback.authenticated)
        assertEquals(LoginRefusal.Integrity, playback.loginRefusal)
    }

    @Test
    fun `an expired twitch_tv login is told apart`() = runTest {
        val base = server.url("/").toString().trimEnd('/')
        val withLogin = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { "webtoken" })
        server.enqueue(MockResponse.Builder().code(401).body("""{"error":"Unauthorized","status":401,"message":"The \"Authorization\" token is invalid."}""").build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val playback = withLogin.live("someone")
        assertTrue(!playback.authenticated)
        assertEquals(LoginRefusal.Expired, playback.loginRefusal)
    }

    @Test
    fun `an integrity refusal without the login is reported as such, not as a missing channel`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        try {
            resolver.live("someone")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertEquals(1, server.requestCount) // not asked again with the full query
    }

    @Test
    fun `integrity refused for the login and then anonymously`() = runTest {
        val base = server.url("/").toString().trimEnd('/')
        val withLogin = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { "webtoken" })
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"failed integrity check"}],"data":null}""").build())
        try {
            withLogin.live("someone")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertEquals(2, server.requestCount)
    }

    private val integrityRefusal =
        """{"errors":[{"message":"failed integrity check","extensions":{"code":"IntegrityCheckFailed"}}],"data":{"streamPlaybackAccessToken":null}}"""

    @Test
    fun `an accepted twitch_tv login is reported`() = runTest {
        val base = server.url("/").toString().trimEnd('/')
        val withLogin = PlaybackResolver(OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { "webtoken" })
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        assertTrue(withLogin.live("someone").authenticated)
    }

    private fun experimentalResolver(
        login: String? = null,
        style: TokenStyle.Experimental = TokenStyle.Experimental(),
        gqlUrl: String = server.url("/gql").toString(),
    ): PlaybackResolver {
        val base = server.url("/").toString().trimEnd('/')
        return PlaybackResolver(OkHttpClient(), gqlUrl = gqlUrl, usherUrl = base, webAuthToken = { login }, tokenStyle = { style })
    }

    @Test
    fun `the Experimental style asks as the site player for usher's v2 playlist`() = runTest {
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        val playback = experimentalResolver().live("someone")
        assertTrue(server.takeRequest().body!!.utf8().contains("\"playerType\":\"site\""))
        val url = playback.masterPlaylistUrl
        assertTrue(url, url.contains("/api/v2/channel/hls/someone.m3u8") && url.contains("sig=sig123"))
        assertFalse(url, url.contains("player_backend") || url.contains("playlist_include_framerate"))
    }

    @Test
    fun `the Experimental style keeps the player a backup copy names`() = runTest {
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        experimentalResolver().live("someone", player = PlaybackResolver.BACKUP_PLAYERS.first())
        assertTrue(server.takeRequest().body!!.utf8().contains("\"playerType\":\"embed\""))
    }

    @Test
    fun `the Experimental style asks again without the login when Twitch forbids its token`() = runTest {
        val forbidden = """{"data":{"streamPlaybackAccessToken":{"value":"{}","signature":"s","authorization":{"isForbidden":true,"forbiddenReasonCode":"UNKNOWN"}}}}"""
        server.enqueue(MockResponse.Builder().body(forbidden).build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        val playback = experimentalResolver(login = "webtoken").live("someone")
        assertEquals("OAuth webtoken", server.takeRequest().headers["Authorization"])
        assertNull(server.takeRequest().headers["Authorization"])
        assertFalse(playback.authenticated)
        assertEquals(LoginRefusal.Other, playback.loginRefusal)
    }

    private fun grabbingResolver(grab: IntegrityGrab, login: String? = null, style: TokenStyle = TokenStyle.Experimental()): PlaybackResolver {
        val base = server.url("/").toString().trimEnd('/')
        return PlaybackResolver(
            OkHttpClient(), gqlUrl = "$base/gql", usherUrl = base, webAuthToken = { login },
            tokenStyle = { style }, integrityGrab = grab,
        )
    }

    @Test
    fun `Ultraviolet's own token style grabs an integrity token too`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val grab = FakeIntegrityGrab(null, integrityToken("grabbed"))

        grabbingResolver(grab, style = TokenStyle.Ultraviolet).live("someone")
        assertEquals(listOf<Pair<String?, Boolean>>("someone" to false), grab.grabs)
        assertNull(server.takeRequest().headers["Client-Integrity"])
        assertEquals("grabbed", server.takeRequest().headers["Client-Integrity"])
    }

    @Test
    fun `an integrity refusal is asked again with a token grabbed from Twitch's page`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val grab = FakeIntegrityGrab(null, integrityToken("grabbed"))

        grabbingResolver(grab).live("SomeOne")
        assertEquals(listOf<Pair<String?, Boolean>>("someone" to false), grab.grabs)
        assertNull(server.takeRequest().headers["Client-Integrity"])
        val retry = server.takeRequest().headers
        assertEquals("grabbed", retry["Client-Integrity"])
        assertEquals("pageclient", retry["Client-ID"])
        assertEquals("pagedevice", retry["X-Device-Id"])
        assertEquals("PageAgent/1", retry["User-Agent"])
    }

    @Test
    fun `a login refused for integrity keeps the login with a signed-in page's token`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val grab = FakeIntegrityGrab(null, integrityToken("signed-in"))

        val playback = grabbingResolver(grab, login = "webtoken").live("someone")
        assertEquals(listOf("someone" to true), grab.grabs)
        server.takeRequest()
        val retry = server.takeRequest().headers
        assertEquals("OAuth webtoken", retry["Authorization"])
        assertEquals("signed-in", retry["Client-Integrity"])
        assertTrue(playback.authenticated)
        assertNull(playback.loginRefusal)
    }

    @Test
    fun `a cached token goes along at once, and a refused one is grabbed anew only once`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        val grab = FakeIntegrityGrab(integrityToken("old"), integrityToken("new"))
        try {
            grabbingResolver(grab).live("someone")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertEquals("old", server.takeRequest().headers["Client-Integrity"])
        assertEquals("new", server.takeRequest().headers["Client-Integrity"])
        assertEquals(1, grab.grabs.size)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `nothing is grabbed with the automatic grab off or when no token comes`() = runTest {
        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        val off = FakeIntegrityGrab(integrityToken("unused"), integrityToken("unused"), enabled = false)
        try {
            grabbingResolver(off).live("someone")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertTrue(off.grabs.isEmpty())
        assertNull(server.takeRequest().headers["Client-Integrity"])

        server.enqueue(MockResponse.Builder().body(integrityRefusal).build())
        val none = FakeIntegrityGrab(null, null)
        try {
            grabbingResolver(none).live("someone")
            fail("expected IntegrityRequired")
        } catch (_: PlaybackException.IntegrityRequired) {
        }
        assertEquals(1, none.grabs.size)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `the Experimental style asks for AV1 only when it is turned on`() = runTest {
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val url = experimentalResolver(style = TokenStyle.Experimental(av1 = true)).live("someone").masterPlaylistUrl
        assertTrue(url, url.contains("supported_codecs=av1%2Ch265%2Ch264") && url.contains("platform=web"))

        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())
        val without = experimentalResolver().live("someone").masterPlaylistUrl
        assertTrue(without, without.contains("supported_codecs=h265%2Ch264") && !without.contains("platform=web"))
    }

    @Test
    fun `the token proxy carries only the token request, with its own login and never the twitch_tv one`() = runTest {
        val proxy = HttpProxy(server.hostName, server.port, user = "u", password = "p")
        server.enqueue(MockResponse.Builder().code(407).addHeader("Proxy-Authenticate", "Basic realm=\"proxy\"").build())
        server.enqueue(MockResponse.Builder().body(token).build())
        server.enqueue(MockResponse.Builder().body("#EXTM3U").build())

        // gql.invalid doesn't resolve: only a request through the proxy reaches the server.
        val playback = experimentalResolver(login = "webtoken", style = TokenStyle.Experimental(tokenProxy = proxy), gqlUrl = "http://gql.invalid/gql")
            .live("someone")
        val challenged = server.takeRequest()
        assertNull(challenged.headers["Proxy-Authorization"])
        val gql = server.takeRequest()
        assertEquals(Credentials.basic("u", "p"), gql.headers["Proxy-Authorization"])
        assertNull(gql.headers["Authorization"])
        assertFalse(playback.authenticated)
        assertEquals(LoginRefusal.TokenProxy, playback.loginRefusal)
    }

    @Test
    fun `an unreachable token proxy is a proxy failure`() = runTest {
        val closed = java.net.ServerSocket(0).use { it.localPort }
        try {
            experimentalResolver(style = TokenStyle.Experimental(tokenProxy = HttpProxy("127.0.0.1", closed))).live("someone")
            fail("expected ProxyFailed")
        } catch (_: PlaybackException.ProxyFailed) {
        }
    }

    @Test
    fun `plays through a proxy with only the channel name`() = runTest {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720\nhttps://video.example/720p.m3u8\n"
        server.enqueue(MockResponse.Builder().body(master).build())
        // MockWebServer is plain http; the template check needs https, so test the URL building through a
        // resolver pointed at it via a template that the check accepts and a rewrite in the test client.
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url
            chain.proceed(chain.request().newBuilder().url(url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()).build())
        }.build()
        val proxied = PlaybackResolver(http, webAuthToken = { "secret" })
        val playback = proxied.liveViaProxy("SomeOne", "https://proxy.example/live/\$channel?allow_source=true")
        val request = server.takeRequest()
        assertEquals("/live/someone", request.url.encodedPath)
        assertEquals(null, request.headers["Authorization"])
        assertTrue(playback.viaProxy)
        assertEquals("https://proxy.example/live/someone?allow_source=true", playback.masterPlaylistUrl)
    }

    @Test
    fun `rejects bad proxy answers and templates`() = runTest {
        server.enqueue(MockResponse.Builder().body("<html>blocked</html>").build())
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()).build())
        }.build()
        try {
            PlaybackResolver(http).liveViaProxy("x", "https://proxy.example/\$channel")
            fail("expected ProxyFailed")
        } catch (_: PlaybackException.ProxyFailed) {
        }
        assertTrue(!PlaybackResolver.isValidProxyTemplate("http://proxy.example/\$channel"))
        assertTrue(!PlaybackResolver.isValidProxyTemplate("https://proxy.example/live"))
        assertTrue(PlaybackResolver.isValidProxyTemplate("https://proxy.example/live/\$channel"))
    }
}
