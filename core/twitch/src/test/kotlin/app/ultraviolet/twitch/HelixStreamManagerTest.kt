package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.PredictionEnd
import app.ultraviolet.twitch.helix.RewardDraft
import app.ultraviolet.twitch.helix.cancelRaid
import app.ultraviolet.twitch.helix.createClip
import app.ultraviolet.twitch.helix.createCustomReward
import app.ultraviolet.twitch.helix.createPoll
import app.ultraviolet.twitch.helix.createPrediction
import app.ultraviolet.twitch.helix.createStreamMarker
import app.ultraviolet.twitch.helix.endPoll
import app.ultraviolet.twitch.helix.endPrediction
import app.ultraviolet.twitch.helix.getAdSchedule
import app.ultraviolet.twitch.helix.getChannelInformation
import app.ultraviolet.twitch.helix.getClips
import app.ultraviolet.twitch.helix.getCustomRewards
import app.ultraviolet.twitch.helix.getRedemptions
import app.ultraviolet.twitch.helix.modifyChannelInformation
import app.ultraviolet.twitch.helix.searchCategories
import app.ultraviolet.twitch.helix.snoozeNextAd
import app.ultraviolet.twitch.helix.startCommercial
import app.ultraviolet.twitch.helix.startRaid
import app.ultraviolet.twitch.helix.updateCustomReward
import app.ultraviolet.twitch.helix.updateRedemptionStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The stream-manager endpoints send what https://dev.twitch.tv/docs/api/reference documents. */
class HelixStreamManagerTest {
    private val server = MockWebServer()
    private lateinit var helix: HelixClient

    @Before fun setUp() {
        server.start()
        helix = HelixClient(OkHttpClient(), "client", Fixtures.FakeTokens(), server.url("/helix").toString())
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String = "", code: Int = 200) =
        server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private fun RecordedRequest.json(): JsonObject = TwitchJson.parseToJsonElement(body!!.utf8()).jsonObject
    private fun JsonObject.s(key: String) = this[key]!!.jsonPrimitive.content
    private fun RecordedRequest.q(name: String) = url.queryParameter(name)

    @Test
    fun `reads and patches channel information`() = runTest {
        respond("""{"data":[{"broadcaster_id":"1","broadcaster_login":"me","broadcaster_name":"Me","broadcaster_language":"en",
            "game_id":"509658","game_name":"Just Chatting","title":"Hi","delay":0,"tags":["English"],
            "content_classification_labels":[],"is_branded_content":false}]}""")
        val info = helix.getChannelInformation("1")!!
        assertEquals("Just Chatting", info.gameName)
        assertEquals(listOf("English"), info.tags)
        val get = server.takeRequest()
        assertEquals("GET", get.method)
        assertEquals("/helix/channels", get.url.encodedPath)
        assertEquals("1", get.q("broadcaster_id"))

        respond(code = 204)
        helix.modifyChannelInformation("1", title = "New title", gameId = "33214", tags = listOf("English", "Chill"))
        val patch = server.takeRequest()
        assertEquals("PATCH", patch.method)
        assertEquals("1", patch.q("broadcaster_id"))
        val body = patch.json()
        assertEquals("New title", body.s("title"))
        assertEquals("33214", body.s("game_id"))
        assertEquals(listOf("English", "Chill"), body["tags"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertFalse("unchanged fields are left out", "broadcaster_language" in body)
    }

    @Test
    fun `searches categories`() = runTest {
        respond("""{"data":[{"id":"33214","name":"Fortnite","box_art_url":"https://x/33214-52x72.jpg"}],"pagination":{}}""")
        val found = helix.searchCategories("fort")
        assertEquals("Fortnite", found.single().name)
        assertEquals("https://x/33214-104x144.jpg", found.single().boxArt(104, 144))
        val r = server.takeRequest()
        assertEquals("/helix/search/categories", r.url.encodedPath)
        assertEquals("fort", r.q("query"))
    }

    @Test
    fun `creates markers and clips`() = runTest {
        respond("""{"data":[{"id":"m1","created_at":"2026-11-23T10:00:00Z","position_seconds":244,"description":"boss"}]}""")
        assertEquals(244, helix.createStreamMarker("1", "boss").positionSeconds)
        val marker = server.takeRequest()
        assertEquals("POST", marker.method)
        assertEquals("/helix/streams/markers", marker.url.encodedPath)
        assertEquals("1", marker.json().s("user_id"))
        assertEquals("boss", marker.json().s("description"))

        respond("""{"data":[{"id":"FiveWordsForClipSlug","edit_url":"https://clips.twitch.tv/FiveWordsForClipSlug/edit"}]}""", 202)
        val clip = helix.createClip("1", title = "Wow", durationSeconds = 20.0)
        assertEquals("https://clips.twitch.tv/FiveWordsForClipSlug/edit", clip.editUrl)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/helix/clips", r.url.encodedPath)
        assertEquals("1", r.q("broadcaster_id"))
        assertEquals("Wow", r.q("title"))
        assertEquals("20.0", r.q("duration"))

        respond("""{"data":[{"id":"FiveWordsForClipSlug","url":"https://clips.twitch.tv/FiveWordsForClipSlug","title":"Wow",
            "created_at":"2026-11-23T10:00:05Z","duration":20.0}],"pagination":{}}""")
        assertEquals("Wow", helix.getClips(listOf(clip.id)).single().title)
        val check = server.takeRequest()
        assertEquals("/helix/clips", check.url.encodedPath)
        assertEquals("FiveWordsForClipSlug", check.q("id"))
    }

    @Test
    fun `creates and ends polls`() = runTest {
        val poll = """{"data":[{"id":"p1","broadcaster_id":"1","title":"Next game?","choices":[
            {"id":"c1","title":"A","votes":3,"channel_points_votes":1,"bits_votes":0},{"id":"c2","title":"B","votes":1,"channel_points_votes":0,"bits_votes":0}],
            "channel_points_voting_enabled":true,"channel_points_per_vote":100,"status":"ACTIVE","duration":60,
            "started_at":"2026-11-23T10:00:00Z","ended_at":null}]}"""
        respond(poll)
        val created = helix.createPoll("1", "Next game?", listOf("A", "B"), 60, channelPointsPerVote = 100)
        assertTrue(created.isActive)
        assertEquals(4, created.totalVotes)
        assertEquals("2026-11-23T10:01:00Z", created.endsAt.toString())
        val body = server.takeRequest().json()
        assertEquals("1", body.s("broadcaster_id"))
        assertEquals(listOf("A", "B"), body["choices"]!!.jsonArray.map { it.jsonObject.s("title") })
        assertEquals(60, body["duration"]!!.jsonPrimitive.int)
        assertEquals("true", body.s("channel_points_voting_enabled"))
        assertEquals(100, body["channel_points_per_vote"]!!.jsonPrimitive.int)

        respond(poll.replace("ACTIVE", "TERMINATED"))
        helix.endPoll("1", "p1")
        val end = server.takeRequest()
        assertEquals("PATCH", end.method)
        assertEquals("/helix/polls", end.url.encodedPath)
        assertEquals("p1", end.json().s("id"))
        assertEquals("TERMINATED", end.json().s("status"))
    }

    @Test
    fun `creates, locks and resolves predictions`() = runTest {
        val prediction = """{"data":[{"id":"pr1","broadcaster_id":"1","title":"Win?","winning_outcome_id":null,
            "outcomes":[{"id":"o1","title":"Yes","users":2,"channel_points":500,"top_predictors":null,"color":"BLUE"},
                        {"id":"o2","title":"No","users":0,"channel_points":0,"top_predictors":null,"color":"PINK"}],
            "prediction_window":120,"status":"ACTIVE","created_at":"2026-11-23T10:00:00Z","ended_at":null,"locked_at":null}]}"""
        respond(prediction)
        val created = helix.createPrediction("1", "Win?", listOf("Yes", "No"), 120)
        assertEquals(500L, created.outcomes.first().channelPoints)
        val body = server.takeRequest().json()
        assertEquals(listOf("Yes", "No"), body["outcomes"]!!.jsonArray.map { it.jsonObject.s("title") })
        assertEquals(120, body["prediction_window"]!!.jsonPrimitive.int)

        respond(prediction.replace("\"ACTIVE\"", "\"LOCKED\""))
        helix.endPrediction("1", "pr1", PredictionEnd.LOCKED)
        val lock = server.takeRequest().json()
        assertEquals("LOCKED", lock.s("status"))
        assertFalse("winning_outcome_id" in lock)

        respond(prediction.replace("\"ACTIVE\"", "\"RESOLVED\""))
        helix.endPrediction("1", "pr1", PredictionEnd.RESOLVED, winningOutcomeId = "o1")
        val resolve = server.takeRequest()
        assertEquals("PATCH", resolve.method)
        assertEquals("RESOLVED", resolve.json().s("status"))
        assertEquals("o1", resolve.json().s("winning_outcome_id"))
    }

    @Test
    fun `ads, snooze and commercials`() = runTest {
        respond("""{"data":[{"next_ad_at":1690931298,"last_ad_at":1690930398,"duration":60,"preroll_free_time":90,"snooze_count":1,"snooze_refresh_at":1690932198}]}""")
        val schedule = helix.getAdSchedule("1")!!
        assertEquals(1, schedule.snoozeCount)
        assertEquals(1690931298L, schedule.nextAdAt)
        assertEquals("/helix/channels/ads", server.takeRequest().url.encodedPath)

        respond("""{"data":[{"snooze_count":0,"snooze_refresh_at":1690932198,"next_ad_at":1690931598}]}""")
        assertEquals(0, helix.snoozeNextAd("1").snoozeCount)
        val snooze = server.takeRequest()
        assertEquals("POST", snooze.method)
        assertEquals("/helix/channels/ads/schedule/snooze", snooze.url.encodedPath)
        assertEquals("1", snooze.q("broadcaster_id"))

        respond("""{"data":[{"length":60,"message":"Starting commercial break.","retry_after":480}]}""")
        assertEquals(480, helix.startCommercial("1", 60).retryAfter)
        val ad = server.takeRequest()
        assertEquals("/helix/channels/commercial", ad.url.encodedPath)
        assertEquals("1", ad.json().s("broadcaster_id"))
        assertEquals(60, ad.json()["length"]!!.jsonPrimitive.int)
    }

    @Test
    fun `starts and cancels raids`() = runTest {
        respond("""{"data":[{"created_at":"2026-11-23T10:00:00Z","is_mature":false}]}""")
        helix.startRaid("1", "2")
        val start = server.takeRequest()
        assertEquals("POST", start.method)
        assertEquals("/helix/raids", start.url.encodedPath)
        assertEquals("1", start.q("from_broadcaster_id"))
        assertEquals("2", start.q("to_broadcaster_id"))

        respond(code = 204)
        helix.cancelRaid("1")
        val cancel = server.takeRequest()
        assertEquals("DELETE", cancel.method)
        assertEquals("1", cancel.q("broadcaster_id"))
    }

    @Test
    fun `rewards and redemptions`() = runTest {
        val reward = """{"data":[{"broadcaster_id":"1","id":"r1","title":"Hydrate","prompt":"","cost":500,"image":null,
            "background_color":"#00E5CB","is_enabled":true,"is_user_input_required":false,
            "max_per_stream_setting":{"is_enabled":false,"max_per_stream":0},
            "max_per_user_per_stream_setting":{"is_enabled":true,"max_per_user_per_stream":2},
            "global_cooldown_setting":{"is_enabled":true,"global_cooldown_seconds":300},
            "is_paused":false,"is_in_stock":true,"should_redemptions_skip_request_queue":false,
            "redemptions_redeemed_current_stream":null,"cooldown_expires_at":null}]}"""
        respond(reward)
        val list = helix.getCustomRewards("1", onlyManageable = true)
        assertEquals(300L, list.single().globalCooldown.seconds)
        val draft = list.single().toDraft()
        assertEquals(2L, draft.maxPerUserPerStream)
        assertNull(draft.maxPerStream)
        val get = server.takeRequest()
        assertEquals("/helix/channel_points/custom_rewards", get.url.encodedPath)
        assertEquals("true", get.q("only_manageable_rewards"))

        respond(reward)
        helix.createCustomReward("1", RewardDraft("Hydrate", 500, cooldownSeconds = 300))
        val create = server.takeRequest()
        assertEquals("POST", create.method)
        assertEquals("1", create.q("broadcaster_id"))
        val body = create.json()
        assertEquals("Hydrate", body.s("title"))
        assertEquals("500", body.s("cost"))
        assertEquals("true", body.s("is_global_cooldown_enabled"))
        assertEquals("300", body.s("global_cooldown_seconds"))
        assertEquals("false", body.s("is_max_per_stream_enabled"))

        respond(reward)
        helix.updateCustomReward("1", "r1", draft.copy(isPaused = true))
        val update = server.takeRequest()
        assertEquals("PATCH", update.method)
        assertEquals("r1", update.q("id"))
        assertEquals("true", update.json().s("is_paused"))
        assertEquals("2", update.json().s("max_per_user_per_stream"))

        respond("""{"data":[{"id":"x1","user_id":"9","user_login":"viewer","user_name":"Viewer","user_input":"hi",
            "status":"UNFULFILLED","redeemed_at":"2026-11-23T10:00:00Z","reward":{"id":"r1","title":"Hydrate","prompt":"","cost":500}}],
            "pagination":{"cursor":"abc"}}""")
        val page = helix.getRedemptions("1", "r1")
        assertEquals("hi", page.data.single().userInput)
        assertEquals("abc", page.pagination?.cursor)
        val redemptions = server.takeRequest()
        assertEquals("/helix/channel_points/custom_rewards/redemptions", redemptions.url.encodedPath)
        assertEquals("UNFULFILLED", redemptions.q("status"))
        assertEquals("r1", redemptions.q("reward_id"))

        respond("""{"data":[{"id":"x1","status":"CANCELED","reward":{"id":"r1"}}]}""")
        helix.updateRedemptionStatus("1", "r1", listOf("x1", "x2"), refund = true)
        val refund = server.takeRequest()
        assertEquals("PATCH", refund.method)
        assertEquals(listOf("x1", "x2"), refund.url.queryParameterValues("id"))
        assertEquals("CANCELED", refund.json().s("status"))
    }

    @Test
    fun `explains a reward this app did not create`() = runTest {
        respond("""{"error":"Forbidden","status":403,"message":"The ID in the Client-Id header must match the client ID used to create the custom reward."}""", 403)
        val error = runCatching { helix.getRedemptions("1", "from-twitch-tv") }.exceptionOrNull() as TwitchApiException
        assertEquals(403, error.status)
    }
}
