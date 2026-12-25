package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.ChatSettingsUpdate
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.banUser
import app.ultraviolet.twitch.helix.deleteChatMessages
import app.ultraviolet.twitch.helix.getAllModeratedChannels
import app.ultraviolet.twitch.helix.getAllModerators
import app.ultraviolet.twitch.helix.getAllVips
import app.ultraviolet.twitch.helix.getChatSettings
import app.ultraviolet.twitch.helix.getFollow
import app.ultraviolet.twitch.helix.getShieldMode
import app.ultraviolet.twitch.helix.getPinnedChatMessage
import app.ultraviolet.twitch.helix.pinChatMessage
import app.ultraviolet.twitch.helix.unpinChatMessage
import app.ultraviolet.twitch.helix.updatePinnedChatMessage
import app.ultraviolet.twitch.helix.getUnbanRequests
import app.ultraviolet.twitch.helix.manageHeldAutoModMessage
import app.ultraviolet.twitch.helix.resolveUnbanRequest
import app.ultraviolet.twitch.helix.sendAnnouncement
import app.ultraviolet.twitch.helix.setShieldMode
import app.ultraviolet.twitch.helix.setSuspicion
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.unbanUser
import app.ultraviolet.twitch.helix.updateChatSettings
import app.ultraviolet.twitch.helix.warnUser
import app.ultraviolet.twitch.moderation.ModError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Request shapes of the moderation endpoints, checked against the examples in Twitch's API reference. */
class HelixModerationTest {
    private val server = MockWebServer()
    private lateinit var helix: HelixClient

    @Before fun setUp() {
        server.start()
        helix = HelixClient(OkHttpClient(), "client", Fixtures.FakeTokens(), server.url("/helix").toString())
    }

    @After fun tearDown() = server.close()

    private fun reply(body: String = "", code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun RecordedRequest.json(): JsonObject = Json.parseToJsonElement(body!!.utf8()).jsonObject
    private fun RecordedRequest.query(name: String) = url.queryParameter(name)

    @Test
    fun `ban sends the user in a data object and the ids in the query`() = runTest {
        reply("""{"data":[{"broadcaster_id":"1234","moderator_id":"5678","user_id":"9876","created_at":"2021-09-28T18:22:31Z","end_time":null}]}""")
        val result = helix.banUser("1234", "5678", "9876", reason = "no reason")
        assertNull(result.endTime)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/helix/moderation/bans", request.url.encodedPath)
        assertEquals("1234", request.query("broadcaster_id"))
        assertEquals("5678", request.query("moderator_id"))
        assertEquals("""{"data":{"user_id":"9876","reason":"no reason"}}""", request.body!!.utf8())
        assertTrue(request.headers["Content-Type"]!!.startsWith("application/json"))
    }

    @Test
    fun `vips and moderators are read page by page for the broadcaster`() = runTest {
        reply("""{"data":[{"user_id":"11","user_name":"Ann","user_login":"ann"}],"pagination":{"cursor":"c1"}}""")
        reply("""{"data":[{"user_id":"12","user_name":"Bo","user_login":"bo"}],"pagination":{}}""")
        assertEquals(listOf("ann", "bo"), helix.getAllVips("1234").map { it.userLogin })
        val first = server.takeRequest()
        assertEquals("/helix/channels/vips", first.url.encodedPath)
        assertEquals("1234", first.query("broadcaster_id"))
        assertEquals("c1", server.takeRequest().query("after"))

        reply("""{"data":[{"user_id":"13","user_name":"Cy","user_login":"cy"}],"pagination":{}}""")
        assertEquals(listOf("13"), helix.getAllModerators("1234").map { it.userId })
        val mods = server.takeRequest()
        assertEquals("/helix/moderation/moderators", mods.url.encodedPath)
        assertEquals("1234", mods.query("broadcaster_id"))
    }

    @Test
    fun `timeout adds the duration`() = runTest {
        reply("""{"data":[{"user_id":"9876","end_time":"2021-09-28T18:32:31Z"}]}""")
        val result = helix.banUser("1", "2", "9876", durationSeconds = 600)
        assertEquals("2021-09-28T18:32:31Z", result.endTime)
        assertEquals("""{"data":{"user_id":"9876","duration":600}}""", server.takeRequest().body!!.utf8())
    }

    @Test
    fun `unban is a DELETE with everything in the query`() = runTest {
        reply(code = 204)
        helix.unbanUser("1234", "5678", "5432")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/helix/moderation/bans?broadcaster_id=1234&moderator_id=5678&user_id=5432", request.url.encodedPath + "?" + request.url.encodedQuery)
    }

    @Test
    fun `deleting one message or all of chat`() = runTest {
        reply(code = 204)
        reply(code = 204)
        helix.deleteChatMessages("1", "2", "abc-123")
        helix.deleteChatMessages("1", "2", null)
        val one = server.takeRequest()
        assertEquals("DELETE", one.method)
        assertEquals("/helix/moderation/chat", one.url.encodedPath)
        assertEquals("abc-123", one.query("message_id"))
        assertNull(server.takeRequest().query("message_id"))
    }

    @Test
    fun `suspicious users are marked in the body and unmarked in the query`() = runTest {
        reply("""{"data":[{"user_id":"9876","broadcaster_id":"1","moderator_id":"2","updated_at":"2026-02-05T00:00:00Z","status":"RESTRICTED","types":["MANUALLY_ADDED"]}]}""")
        helix.setSuspicion("1", "2", "9876", Suspicion.Restricted)
        val mark = server.takeRequest()
        assertEquals("POST", mark.method)
        assertEquals("/helix/moderation/suspicious_users", mark.url.encodedPath)
        assertEquals("1" to "2", mark.query("broadcaster_id") to mark.query("moderator_id"))
        assertEquals("""{"user_id":"9876","status":"RESTRICTED"}""", mark.json().toString())

        reply("""{"data":[{"user_id":"9876","status":"NO_TREATMENT","types":[]}]}""")
        helix.setSuspicion("1", "2", "9876", null)
        val unmark = server.takeRequest()
        assertEquals("DELETE", unmark.method)
        assertEquals("9876", unmark.query("user_id"))
    }

    @Test
    fun `warn needs a reason in the data object`() = runTest {
        reply("""{"data":[{"broadcaster_id":"404040","user_id":"9876","moderator_id":"404041","reason":"stop doing that!"}]}""")
        val warning = helix.warnUser("404040", "404041", "9876", "stop doing that!")
        assertEquals("stop doing that!", warning.reason)
        val request = server.takeRequest()
        assertEquals("/helix/moderation/warnings", request.url.encodedPath)
        assertEquals("404041", request.query("moderator_id"))
        assertEquals("""{"data":{"user_id":"9876","reason":"stop doing that!"}}""", request.body!!.utf8())
    }

    @Test
    fun `automod approve and deny`() = runTest {
        reply(code = 204)
        reply(code = 204)
        helix.manageHeldAutoModMessage("9327994", "836013710", allow = true)
        helix.manageHeldAutoModMessage("9327994", "836013710", allow = false)
        val allow = server.takeRequest()
        assertEquals("/helix/moderation/automod/message", allow.url.encodedPath)
        assertEquals("""{"user_id":"9327994","msg_id":"836013710","action":"ALLOW"}""", allow.body!!.utf8())
        assertEquals("DENY", server.takeRequest().json()["action"].toString().trim('"'))
    }

    @Test
    fun `unban requests are listed and resolved through the query string`() = runTest {
        reply("""{"data":[{"id":"92af","broadcaster_id":"274637212","moderator_id":null,"user_id":"424596340","user_login":"quotrok","user_name":"quotrok","text":"Please unban me","status":"pending","created_at":"2022-08-07T02:07:55Z","resolved_at":null,"resolution_text":null}],"pagination":{"cursor":"c"}}""")
        reply("""{"data":[{"id":"92af","user_id":"424596340","status":"denied","resolution_text":"no"}]}""")
        val page = helix.getUnbanRequests("274637212", "141981764")
        assertEquals("Please unban me", page.data.single().text)
        assertEquals("c", page.pagination?.cursor)
        val resolved = helix.resolveUnbanRequest("274637212", "141981764", "92af", approve = false, resolutionText = "no")
        assertEquals("denied", resolved.status)

        val list = server.takeRequest()
        assertEquals("GET", list.method)
        assertEquals("pending", list.query("status"))
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/helix/moderation/unban_requests", patch.url.encodedPath)
        assertEquals("92af", patch.query("unban_request_id"))
        assertEquals("denied", patch.query("status"))
        assertEquals("no", patch.query("resolution_text"))
        assertEquals(0L, patch.bodySize)
    }

    @Test
    fun `chat settings are read and changed partially`() = runTest {
        reply("""{"data":[{"broadcaster_id":"1234","moderator_id":"5678","slow_mode":false,"slow_mode_wait_time":null,"follower_mode":true,"follower_mode_duration":0,"subscriber_mode":false,"emote_mode":false,"unique_chat_mode":false,"non_moderator_chat_delay":true,"non_moderator_chat_delay_duration":4}]}""")
        reply("""{"data":[{"broadcaster_id":"1234","slow_mode":true,"slow_mode_wait_time":10,"follower_mode":false,"follower_mode_duration":null}]}""")
        val settings = helix.getChatSettings("1234", "5678")
        assertTrue(settings.followerMode)
        assertEquals(0, settings.followerModeMinutes)
        assertEquals(4, settings.chatDelaySeconds)
        val updated = helix.updateChatSettings("1234", "5678", ChatSettingsUpdate(slowMode = true, slowModeSeconds = 10, followerMode = false, followerModeMinutes = 5))
        assertEquals(10, updated.slowModeSeconds)

        assertEquals("5678", server.takeRequest().query("moderator_id"))
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("/helix/chat/settings", patch.url.encodedPath)
        assertEquals("1234", patch.query("broadcaster_id"))
        // A duration is only sent with its mode turned on (Twitch rejects it otherwise).
        assertEquals("""{"follower_mode":false,"slow_mode":true,"slow_mode_wait_time":10}""", patch.body!!.utf8())
    }

    @Test
    fun `shield mode status and toggle`() = runTest {
        reply("""{"data":[{"is_active":true,"moderator_id":"98765","moderator_name":"SimplySimple","moderator_login":"simplysimple","last_activated_at":"2022-07-26T17:16:03Z"}]}""")
        reply("""{"data":[{"is_active":false,"moderator_id":"98765","moderator_name":"SimplySimple","moderator_login":"simplysimple","last_activated_at":"2022-07-26T17:16:03Z"}]}""")
        assertTrue(helix.getShieldMode("12345", "98765").isActive)
        assertFalse(helix.setShieldMode("12345", "98765", false).isActive)
        assertEquals("GET", server.takeRequest().method)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/helix/moderation/shield_mode", put.url.encodedPath)
        assertEquals("""{"is_active":false}""", put.body!!.utf8())
    }

    @Test
    fun `announcement with a color`() = runTest {
        reply(code = 204)
        helix.sendAnnouncement("11111", "44444", "Hello chat!", "purple")
        val request = server.takeRequest()
        assertEquals("/helix/chat/announcements", request.url.encodedPath)
        assertEquals("44444", request.query("moderator_id"))
        assertEquals("""{"message":"Hello chat!","color":"purple"}""", request.body!!.utf8())
    }

    @Test
    fun `follow lookup returns the follow or null`() = runTest {
        reply("""{"total":8,"data":[{"user_id":"11111","user_name":"UserDisplayName","user_login":"userloginname","followed_at":"2022-05-24T22:22:08Z"}],"pagination":{}}""")
        reply("""{"total":8,"data":[],"pagination":{}}""")
        assertEquals("2022-05-24T22:22:08Z", helix.getFollow("123456", "11111")?.followedAt)
        assertNull(helix.getFollow("123456", "22222"))
        val request = server.takeRequest()
        assertEquals("/helix/channels/followers", request.url.encodedPath)
        assertEquals("11111", request.query("user_id"))
        assertEquals("123456", request.query("broadcaster_id"))
    }

    @Test
    fun `moderated channels follows every page`() = runTest {
        reply("""{"data":[{"broadcaster_id":"1","broadcaster_login":"a","broadcaster_name":"A"}],"pagination":{"cursor":"next"}}""")
        reply("""{"data":[{"broadcaster_id":"2","broadcaster_login":"b","broadcaster_name":"B"}],"pagination":{}}""")
        assertEquals(listOf("a", "b"), helix.getAllModeratedChannels("me").map { it.broadcasterLogin })
        assertEquals("me", server.takeRequest().query("user_id"))
        assertEquals("next", server.takeRequest().query("after"))
    }

    @Test
    fun `Twitch errors become clear categories`() = runTest {
        fun error(status: Int, message: String) = reply("""{"error":"x","status":$status,"message":"$message"}""", status)
        error(400, "The user specified in the user_id field may not be banned.")
        error(400, "The user specified in the user_id field is already banned.")
        error(403, "The user in moderator_id is not one of the broadcaster's moderators.")
        error(429, "Too Many Requests")
        error(400, "The user specified in the user_id query parameter is not banned.")
        val kinds = (1..5).map {
            try {
                helix.banUser("1", "2", "3")
                fail("should throw")
                error("unreachable")
            } catch (e: TwitchApiException) {
                ModError.from(e)
            }
        }
        assertTrue(kinds[0] is ModError.Protected)
        assertTrue(kinds[1] is ModError.AlreadyBanned)
        assertTrue(kinds[2] is ModError.NoPermission)
        assertTrue(kinds[3] is ModError.RateLimited)
        assertTrue(kinds[4] is ModError.NotBanned)
        assertEquals("The user specified in the user_id field may not be banned.", kinds[0].detail)
    }

    @Test
    fun `pins, reads, updates and unpins a chat message through query parameters`() = runTest {
        reply(code = 204)
        helix.pinChatMessage("1", "2", "m1", durationSeconds = 5_000)
        val pin = server.takeRequest()
        assertEquals("PUT", pin.method)
        assertEquals("/helix/chat/pins", pin.url.encodedPath)
        assertEquals("m1", pin.query("message_id"))
        assertEquals("1800", pin.query("duration_seconds")) // Twitch's maximum
        assertEquals("1", pin.query("broadcaster_id"))
        assertEquals("2", pin.query("moderator_id"))

        reply("""{"data":[{"message_id":"m1","broadcaster_id":"1","sender_user_id":"9","sender_user_login":"bob","sender_user_name":"Bob","pinned_by_user_id":"2","pinned_by_user_login":"mod","pinned_by_user_name":"Mod","message":{"text":"hello","fragments":[]},"starts_at":"2026-11-25T10:00:00Z","ends_at":null,"updated_at":"2026-11-25T10:00:00Z"}]}""")
        val pinned = helix.getPinnedChatMessage("1", "2")!!
        assertEquals("hello", pinned.message?.text)
        assertEquals("Bob", pinned.senderName)
        assertNull(pinned.endsAt)
        assertEquals("GET", server.takeRequest().method)

        reply("""{"data":[]}""")
        assertNull(helix.getPinnedChatMessage("1", "2"))
        server.takeRequest()

        reply(code = 204)
        helix.updatePinnedChatMessage("1", "2", "m1", durationSeconds = null)
        val update = server.takeRequest()
        assertEquals("PATCH", update.method)
        assertNull(update.query("duration_seconds"))

        reply(code = 204)
        helix.unpinChatMessage("1", "2", "m1")
        val unpin = server.takeRequest()
        assertEquals("DELETE", unpin.method)
        assertEquals("m1", unpin.query("message_id"))
    }
}

