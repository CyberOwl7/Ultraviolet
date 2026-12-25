package app.ultraviolet.twitch

import app.ultraviolet.twitch.check.AccountChange
import app.ultraviolet.twitch.check.DryRun
import app.ultraviolet.twitch.check.NotSentException
import app.ultraviolet.twitch.check.SafeRequests
import app.ultraviolet.twitch.check.Trouble
import app.ultraviolet.twitch.check.TroubleListener
import app.ultraviolet.twitch.check.readOnly
import app.ultraviolet.twitch.gql.DropsGql
import app.ultraviolet.twitch.gql.GqlFollows
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.setModerator
import app.ultraviolet.twitch.helix.pinChatMessage
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The Twitch check must not change anything on the account: what leaves the phone while it runs. */
class SafeRequestsTest {
    private val server = MockWebServer()
    private val sent = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
    private var answer = STOPPED

    /** Everything goes to [server], whatever address it was meant for. */
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        chain.proceed(chain.request().newBuilder().url(url).build())
    }.build()

    @Before fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                sent += request
                return MockResponse.Builder().body(answer).build()
            }
        }
        server.start()
    }

    @After fun tearDown() = server.close()

    private fun RecordedRequest.json(): JsonObject = TwitchJson.parseToJsonElement(body!!.utf8()).jsonObject

    @Test
    fun `reads go out as they are`() = runTest {
        answer = """{"data":{"currentUser":{"bitsBalance":7}}}"""
        val viewer = ViewerGql(http.readOnly(), { "token" })
        assertEquals(7L, viewer.bitsBalance())
        answer = """{"data":{"channel":{"self":{"watchStreakMilestone":null}}}}"""
        assertEquals(0, viewer.watchStreak("1")?.count)
        assertEquals(2, sent.size)
        assertNull(sent[0].json().obj("variables")!![SafeRequests.VARIABLE])
    }

    @Test
    fun `every change is kept on the phone by the reading client`() = runTest {
        val readOnly = http.readOnly()
        ViewerGql(readOnly, { "token" }).run {
            claim("1", "2")
            sendCheer("1", 100, "Cheer100")
            deleteMessage("1", "2")
            shareStreak("1", "2", null)
        }
        GqlFollows(readOnly, { "token" }).follow("1")
        val helix = HelixClient(readOnly, "client", Fixtures.FakeTokens())
        val changes = listOf<suspend () -> Any?>(
            { DropsGql(readOnly, { "token" }).claim("1") },
            { helix.setModerator("1", "2", add = true) },
            { helix.pinChatMessage("1", "1", "m") },
        )
        for (change in changes) {
            assertTrue(runCatching { change() }.exceptionOrNull() is NotSentException)
        }
        assertEquals(emptyList<RecordedRequest>(), sent)
    }

    @Test
    fun `a rehearsed change is always one Twitch can't carry out`() = runTest {
        for (change in AccountChange.entries) {
            sent.clear()
            assertNull(change.name, change.rehearse(http, "token"))
            assertTrue(change.name, sent.isNotEmpty())
            for (request in sent) {
                val body = request.json()
                val variables = body.obj("variables")!!
                val query = body.str("query")
                if (query == null) {
                    assertEquals("a stored change goes without its input", emptySet<String>(), variables.keys)
                } else {
                    assertTrue(query, query.contains("@include(if: \$uvDryRun)") && query.contains("\$uvDryRun: Boolean!)"))
                    // An empty list is no Boolean: Twitch stops there. It comes last, so that it reads the others first.
                    assertEquals(SafeRequests.VARIABLE, variables.keys.last())
                    assertEquals(JsonArray(emptyList()), variables[SafeRequests.VARIABLE])
                }
            }
        }
    }

    @Test
    fun `the change keeps its own fields and input`() {
        val body = gqlQuery("mutation Do(\$input: DoInput!) {\n  doIt(input: \$input) { error { code } }\n}") {}
        assertEquals(
            "mutation Do(\$input: DoInput!, \$uvDryRun: Boolean!) { doIt(input: \$input) @include(if: \$uvDryRun) { error { code } }\n}",
            SafeRequests.harmless(body)!!.str("query"),
        )
        val without = gqlQuery("mutation { doIt { error { code } } }") {}
        assertEquals("mutation(\$uvDryRun: Boolean!) { doIt @include(if: \$uvDryRun) { error { code } } }", SafeRequests.harmless(without)!!.str("query"))
    }

    @Test
    fun `what can't be made harmless isn't sent`() = runTest {
        val odd = listOf(
            gqlQuery("mutation Two(\$a: A!) { one(input: \$a) { id } two(input: \$a) { id } }") {},
            gqlQuery("mutation NoFields(\$a: A!) { one(input: \$a) }") {},
            gqlQuery("query Read { me { id } } mutation Sneaky { doIt { id } }") {},
            gqlQuery("mutation Twice { one { id } } mutation Again { two { id } }") {},
            gqlPersisted("Unknown", "0".repeat(64)) {},
            JsonObject(gqlQuery("mutation Do { doIt { id } }") {} + gqlPersisted("ClaimCommunityPoints", ViewerGql.CLAIM_HASH) {}),
        )
        for (body in odd) {
            assertEquals(body.toString(), false, SafeRequests.isRead(body))
            if ("Sneaky" !in body.toString()) assertNull(body.toString(), SafeRequests.harmless(body))
        }
        // A read's name doesn't make a change one: the hash says what it is.
        assertEquals(false, SafeRequests.isRead(gqlPersisted("ChannelPointsContext", ViewerGql.CLAIM_HASH) {}))
        val rehearsed = runCatching { DryRun(http).of { it.postGql("https://gql.twitch.tv/gql", "client", odd[0]) } }
        assertTrue(rehearsed.exceptionOrNull() is NotSentException)
        assertEquals(0, sent.size)
    }

    @Test
    fun `tells what Twitch no longer takes`() {
        assertNull(SafeRequests.judge(200, STOPPED))
        assertNull(SafeRequests.judge(200, """{"errors":[{"message":"Variable \"${'$'}input\" of required type \"ClaimInput!\" was not provided."}]}"""))
        fun kind(status: Int, vararg errors: String) =
            SafeRequests.judge(status, """{"errors":[${errors.joinToString { """{"message":"$it"}""" }}]}""")?.kind
        assertEquals(Trouble.Kind.Changed, kind(200, "PersistedQueryNotFound"))
        assertEquals(Trouble.Kind.Changed, kind(200, "Cannot query field 'x' on type 'Y'.", "Variable 'uvDryRun' got invalid value"))
        assertEquals(Trouble.Kind.Integrity, kind(200, "failed integrity check"))
        assertEquals(Trouble.Kind.TwitchDown, kind(200, "service timeout"))
        assertEquals(Trouble.Kind.LoginRejected, SafeRequests.judge(401, """{"error":"Unauthorized","status":401}""")?.kind)
        assertEquals(Trouble.Kind.TwitchDown, SafeRequests.judge(503, "<html>")?.kind)
        // It went through as if nothing had been wrong with it: that must not pass for "fine".
        assertEquals(Trouble.Kind.Unknown, SafeRequests.judge(200, """{"data":{}}""")?.kind)
    }

    @Test
    fun `listens for what the app leaves out`() = runTest {
        val listener = TroubleListener()
        val client = http.newBuilder().addInterceptor(listener).build()
        answer = """{"data":{"currentUser":null}}"""
        assertNull(ViewerGql(client, { "token" }).bitsBalance())
        assertNull(listener.heard)
        answer = """{"errors":[{"message":"service error"}],"data":{"currentUser":{"id":"1"}}}"""
        assertNull(ViewerGql(client, { "token" }).bitsBalance())
        assertEquals(Trouble(Trouble.Kind.TwitchDown, "service error"), listener.heard)
    }

    @Test
    fun `troubles are told apart`() {
        assertEquals(Trouble(Trouble.Kind.NotAllowed, "401 Missing scope: channel:read:polls"), Trouble.of(TwitchApiException(401, "Missing scope: channel:read:polls")))
        assertEquals(Trouble.Kind.LoginRejected, Trouble.of(TwitchApiException(401, "Invalid OAuth token")).kind)
        assertEquals(Trouble.Kind.TooMany, Trouble.of(TwitchApiException(429, "Too Many Requests")).kind)
        assertEquals(Trouble.Kind.Changed, Trouble.of(TwitchApiException(410, "Gone")).kind)
        assertEquals(Trouble.Kind.Unreachable, Trouble.of(java.net.UnknownHostException("gql.twitch.tv")).kind)
        assertEquals(Trouble.Kind.Changed, Trouble.of(IllegalStateException("odd")).kind)
        assertEquals(Trouble.Kind.LoginRejected, Trouble.of(TwitchApiException(200, "unauthenticated")).kind)
        assertEquals("Unexpected token", Trouble.of(IllegalStateException("Unexpected token\nJSON input: {\"name\":\"someone\"}")).words)
        // The channel watched stays out of what is shared.
        assertEquals("NotFound", Trouble.of(app.ultraviolet.twitch.playback.PlaybackException.NotFound("someone")).words)
    }

    private companion object {
        const val STOPPED = """{"errors":[{"message":"Variable \"${'$'}uvDryRun\" got invalid value []; Boolean cannot represent a non boolean value: []"}]}"""
    }
}
