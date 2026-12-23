package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.GqlShouts
import app.ultraviolet.twitch.gql.ShoutAccess
import app.ultraviolet.twitch.gql.ShoutBonus
import app.ultraviolet.twitch.gql.ShoutClip
import app.ultraviolet.twitch.gql.ShoutPart
import app.ultraviolet.twitch.gql.ShoutReaction
import app.ultraviolet.twitch.gql.ShoutResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GqlShoutsTest {
    private val server = MockWebServer()
    private var token: String? = "webtoken123"
    private lateinit var shouts: GqlShouts

    @Before fun setUp() {
        server.start()
        shouts = GqlShouts(OkHttpClient(), { token }, server.url("/gql").toString(), "webclient", "device")
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun sentVariables(): JsonObject =
        TwitchJson.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject.getValue("variables").jsonObject

    private fun <T> ok(result: ShoutResult<T>): T = (result as ShoutResult.Ok).value

    @Test
    fun `reads what the account may do`() = runTest {
        respond("""{"data":{"creatorMessagesAvailable":{"hasReceived":true,"unreadCount":2,"isEligibleCreator":false},"currentUser":{"id":"100"}}}""")
        assertEquals(ShoutAccess("100", hasReceived = true, unread = 2, canSend = false), ok(shouts.access()))
        assertEquals("OAuth webtoken123", server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `no answer about Shouts never counts as access`() = runTest {
        respond("""{"data":{"creatorMessagesAvailable":null,"currentUser":{"id":"100"}}}""")
        assertTrue(shouts.access() is ShoutResult.Failed)
        respond("""{"data":{"creatorMessagesAvailable":{"hasReceived":true,"unreadCount":1,"isEligibleCreator":true},"currentUser":null}}""")
        assertTrue(shouts.access() is ShoutResult.Failed)
        respond("""{"errors":[{"message":"Cannot query field \"creatorMessagesAvailable\" on type \"Query\"."}]}""")
        assertTrue(shouts.access() is ShoutResult.Failed)
        respond("""{"error":"Unauthorized"}""", code = 401)
        assertEquals(ShoutResult.NoWebLogin, shouts.access())
        token = null
        assertEquals(ShoutResult.NoWebLogin, shouts.access())
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `missing fields mean no`() = runTest {
        respond("""{"data":{"creatorMessagesAvailable":{},"currentUser":{"id":"100"}}}""")
        assertEquals(ShoutAccess("100", hasReceived = false, unread = 0, canSend = false), ok(shouts.access()))
    }

    @Test
    fun `reads the inbox`() = runTest {
        respond(
            """{"data":{"creatorMessageFeed":{"edges":[{"node":{"id":"s1","creator":{"id":"7","login":"cara","displayName":"Cara","profileImageURL":"https://a/p.png"},
            "body":[{"plainText":"Thanks "},{"id":"25","emoteCode":"Kappa"}],"sentAt":"2026-12-01T10:00:00Z","cohortType":"ENGAGED_FOLLOWERS","isPublic":true,"lastSeenAt":null,
            "clips":[{"slug":"Fun-1","title":"Fun","url":"https://clips.twitch.tv/Fun-1","assets":[{"aspectRatio":0.5625,"thumbnailURL":"tall"},{"aspectRatio":1.7778,"thumbnailURL":"wide"}]}],
            "actions":[{"type":"FOLLOW_BUTTON","isClaimed":false,"value":null},{"type":"CHANNEL_POINTS_BONUS","isClaimed":false,"value":150}]}},
            {"node":{"id":"s0","creator":null,"body":[],"sentAt":"2026-12-01T10:00:00Z"}}],
            "pageInfo":{"hasNextPage":true,"endCursor":"next"}}}}""",
        )
        val page = ok(shouts.received())
        assertEquals("next", page.olderCursor)
        val s = page.shouts.single()
        assertEquals("cara", s.fromLogin)
        assertEquals(listOf(ShoutPart.Text("Thanks "), ShoutPart.Emote("25", "Kappa")), s.body)
        assertEquals(1796119200000L, s.sentAtMs)
        assertTrue(s.public)
        assertFalse(s.seen)
        assertEquals(ShoutClip("Fun-1", "Fun", "wide", "https://clips.twitch.tv/Fun-1"), s.clip)
        assertEquals(ShoutBonus(150, claimed = false), s.bonus)
        assertFalse("after" in sentVariables())
    }

    @Test
    fun `reads the Shouts sent, from a cursor on`() = runTest {
        respond(
            """{"data":{"creatorSentMessages":{"edges":[{"node":{"id":"s1","body":[{"plainText":"Hi"}],"sentAt":"2026-12-01T10:00:00Z",
            "cohortType":"RAID_WELCOME","recipientCount":40,"viewCount":12,"clips":[]}}],"pageInfo":{"hasNextPage":false,"endCursor":"x"}}}}""",
        )
        val page = ok(shouts.sent("c1"))
        assertEquals(null, page.olderCursor)
        assertEquals(40 to 12, page.shouts.single().let { it.recipients to it.views })
        assertEquals("\"c1\"", sentVariables()["after"].toString())
    }

    @Test
    fun `reads the viewer groups`() = runTest {
        respond(
            """{"data":{"creatorMessagingCohorts":{"cohorts":[{"cohortType":"NEW_FOLLOWERS","viewerCount":8,"canSend":true,"lastSentAt":null},
            {"cohortType":"ENGAGED_FOLLOWERS","viewerCount":90,"canSend":false,"lastSentAt":"2026-12-01T10:00:00Z"},{"cohortType":"UNKNOWN","viewerCount":1,"canSend":true}]}}}""",
        )
        val (followers, regulars) = ok(shouts.groups())
        assertTrue(followers.canSend && followers.needsClip && !followers.public)
        assertTrue(!regulars.canSend && !regulars.needsClip && regulars.public)
    }

    @Test
    fun `sends a Shout to one group`() = runTest {
        respond("""{"data":{"createCreatorMessage":{"message":{"id":"s9"},"recipientCount":8,"error":null}}}""")
        assertEquals(8, ok(shouts.sendShout("NEW_FOLLOWERS", "Welcome!", "Fun-1")))
        assertEquals(
            """{"input":{"cohortType":"NEW_FOLLOWERS","body":[{"text":"Welcome!"}],"clips":[{"slug":"Fun-1"}]}}""",
            sentVariables().toString(),
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `says why Twitch turned a Shout down`() = runTest {
        respond("""{"data":{"createCreatorMessage":{"message":null,"recipientCount":null,"error":{"code":"AUTOMOD_REJECTED"}}}}""")
        assertEquals(ShoutResult.Refused("AUTOMOD_REJECTED"), shouts.sendShout("RAID_WELCOME", "x", null))
        assertFalse("clips" in sentVariables().getValue("input").jsonObject)
    }

    @Test
    fun `a Shout whose answer is lost is not sent twice`() = runTest {
        respond("", code = 502)
        assertTrue(shouts.sendShout("RAID_WELCOME", "x", null) is ShoutResult.Failed)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `reads the reactions, one or several of the viewer's own`() = runTest {
        fun answer(mine: String) =
            """{"data":{"availableReactionsByContentType":{"reactions":[{"type":"LIKE","asset":{"id":"1"}},{"type":"LOVE","asset":{"id":"62835"}},{"type":"PRAISE","asset":{"id":"3"}}]},
            "aggregateReactionsBreakdownByContentKeys":{"totals":[{"totalBreakdown":[{"count":3,"reaction":{"type":"LOVE"}},{"count":0,"reaction":{"type":"LIKE"}}]}]},
            "currentReactionsByContentKeys":{"reactions":[$mine]}}}"""
        respond(answer("""{"reaction":{"type":"LOVE"},"reactions":null}"""))
        val one = ok(shouts.reactions("s1", "7"))
        assertEquals(listOf(ShoutReaction("LIKE", null), ShoutReaction("LOVE", "62835")), one.available)
        assertEquals(mapOf("LOVE" to 3), one.counts)
        assertEquals(setOf("LOVE"), one.mine)
        respond(answer("""{"reaction":{"type":"LOVE"},"reactions":[{"type":"LOVE"},{"type":"LIKE"}]}"""))
        assertEquals(setOf("LOVE", "LIKE"), ok(shouts.reactions("s1", "7")).mine)
        respond(answer("null"))
        assertEquals(emptySet<String>(), ok(shouts.reactions("s1", "7")).mine)
    }

    @Test
    fun `reacts and takes a reaction back`() = runTest {
        respond("""{"data":{"addReactionByContentKey":{"error":null}}}""")
        ok(shouts.react("s1", "7", "HYPE", on = true))
        assertEquals("""{"input":{"channelID":"7","contentID":"s1","contentType":"CREATOR_MESSAGE","reactionType":"HYPE"}}""", sentVariables().toString())
        respond("""{"data":{"removeReactionByContentKey":{"error":null}}}""")
        ok(shouts.react("s1", "7", "HYPE", on = false))
    }

    @Test
    fun `reads the unread count from the live topic`() {
        assertEquals("creator-messages-available.100", GqlShouts.topic("100"))
        val payload = TwitchJson.parseToJsonElement("""{"type":"UNREAD","unread":{"hasReceived":true,"unreadCount":3}}""").jsonObject
        assertEquals(3, GqlShouts.unreadIn(payload))
        assertEquals(null, GqlShouts.unreadIn(JsonObject(emptyMap())))
    }
}
