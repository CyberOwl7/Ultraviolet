package app.ultraviolet.twitch

import app.ultraviolet.twitch.events.ChannelNow
import app.ultraviolet.twitch.events.ChannelNowGql
import app.ultraviolet.twitch.events.ChannelNowUpdates
import app.ultraviolet.twitch.events.HypeTrainGql
import app.ultraviolet.twitch.events.Leaderboard
import app.ultraviolet.twitch.events.Sponsor
import app.ultraviolet.twitch.events.TrainDetails
import app.ultraviolet.twitch.events.TrainKind
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveEventParser
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** Answers as Twitch gave them on 2026-12-26, with other names (sponsors and charity: made up after the website's code). */
class ChannelNowTest {
    private val nowMs = Instant.parse("2026-12-26T10:30:00Z").toEpochMilli()

    private fun json(text: String): JsonObject = TwitchJson.parseToJsonElement(text).jsonObject
    private fun fixture(name: String) = javaClass.getResourceAsStream("/events/$name")!!.readBytes().decodeToString()
    private fun data(name: String) = json(fixture(name))["data"]!!.jsonObject
    private val now: ChannelNow by lazy { ChannelNowGql.parse(data("channel-now.json")["channel"]!!.jsonObject, nowMs) }

    @Test fun `the gift sub event says what Twitch's app says`() {
        val g = now.gifts!!
        assertEquals(2, g.level)
        assertEquals(2, g.giftsLeft)
        assertEquals(4, g.nextReward)
        assertEquals(5500f / 6500, g.fraction, 0.001f)
        assertTrue(g.partnerShown)
        assertEquals(listOf("Viewer1" to 7L, "Viewer2" to 3L, "Viewer3" to 2L), g.topGifters.map { it.name to it.score })
        assertEquals(listOf("PowerUpDoomL", "PowerUpDoomR", "Epic Gifter 2026"), g.rewards.filter { it.level == 1 }.map { it.name })
        assertTrue(g.rewards.first { it.badge }.imageUrl!!.startsWith("https://"))
        assertNull(g.copy(filling = 20).nextReward)
        assertNull(g.copy(giftWorth = 0).giftsLeft)
        // Over: gone.
        assertNull(ChannelNowGql.parse(data("channel-now.json")["channel"]!!.jsonObject, Instant.parse("2027-01-02T00:00:00Z").toEpochMilli()).gifts)
    }

    @Test fun `leaderboards, goals, sponsors and charity`() {
        assertEquals(listOf(Leaderboard.Kind.Gifts, Leaderboard.Kind.Bits, Leaderboard.Kind.Clips), now.leaderboards.map { it.kind })
        val gifts = now.leaderboards[0]
        assertEquals("leaderboard-events-v1.sub-gifts-sent-100-MONTH", gifts.topic)
        assertEquals(Leaderboard.Place(12, 1), gifts.own)
        assertEquals(Leaderboard.Period.Month, gifts.period)
        assertEquals(nowMs + 509_602_000, gifts.endsAtMillis)
        assertNull(now.leaderboards[1].own)
        assertEquals("A clip", now.leaderboards[2].rows.single().clip!!.title)
        assertEquals(listOf("SUB_POINTS", "NEW_BITS"), now.goals.map { it.type })
        assertEquals("Next emote slot!", now.goals[0].description)
        assertEquals("#003FBD", now.goals[0].color)
        assertFalse(now.goals[0].reached)
        assertTrue(now.goals[1].reached)
        assertEquals(listOf(Sponsor.Kind.SubDiscount, Sponsor.Kind.Banner), now.sponsors.map { it.kind })
        assertEquals("https://a.example/go", now.sponsors[1].url)
        assertEquals("#00FF88", now.sponsors[1].color)
        assertEquals(40L to 100L, now.sponsors[0].current to now.sponsors[0].target)
        assertEquals("A Charity", now.charity!!.name)
        assertEquals(500L to 1000L, now.charity!!.raised to now.charity!!.target)
    }

    @Test fun `live messages keep it current`() {
        val gifts = ChannelNowUpdates.gifts("100")
        fun progress(level: Int, value: Int, total: Int) =
            json("""{"type":"progress","data":{"progress":{"level":{"value":$level,"goal":10500},"value":$value,"goal":6500,"total":$total},"userId":"9"}}""")
        val more = ChannelNowUpdates.apply(now, gifts, "progress", progress(3, 6000, 10_000))
        assertEquals(1, more.now.gifts!!.giftsLeft)
        assertFalse(more.reread)
        // An older one that comes late changes nothing.
        assertEquals(more.now, ChannelNowUpdates.apply(more.now, gifts, "progress", progress(3, 5500, 9_500)).now)
        val up = ChannelNowUpdates.apply(more.now, gifts, "progress", progress(4, 500, 11_000))
        assertEquals(3, up.now.gifts!!.level)
        assertTrue(up.reread)
        assertNull(ChannelNowUpdates.apply(up.now, gifts, "campaign_update", json("""{"data":{"optedOut":true}}""")).now.gifts)
        assertTrue(ChannelNowUpdates.apply(ChannelNow(), gifts, "progress", progress(1, 1, 1)).reread)
    }

    @Test fun `goals change, come and go`() {
        val topic = "creator-goals-events-v1.100"
        val id = now.goals[0].id
        fun goal(id: String, current: Int, state: String = "ACTIVE") =
            json("""{"data":{"goal":{"id":"$id","contributionType":"SUB_POINTS","state":"$state","description":"x","currentContributions":$current,"targetContributions":80,"progressBarAccentColor":"003FBD"}}}""")
        val a = ChannelNowUpdates.apply(now, topic, "goal_updated", goal(id, 41)).now
        assertEquals(41, a.goals[0].current)
        assertEquals("#003FBD", a.goals[0].color)
        assertEquals(3, ChannelNowUpdates.apply(a, topic, "goal_created", goal("new", 0)).now.goals.size)
        assertEquals(1, ChannelNowUpdates.apply(a, topic, "goal_finished", goal(id, 80)).now.goals.size)
        assertEquals(1, ChannelNowUpdates.apply(a, topic, "goal_updated", goal(id, 80, "FINISHED")).now.goals.size)
    }

    @Test fun `a leaderboard's message is enough when its names are known`() {
        val topic = now.leaderboards[1].topic!!
        fun message(top: String) = json(
            """{"identifier":{"domain":"bits-usage-by-channel-v1"},"top":[$top],
               "event":{"id":"e","entry_key":"300","event_value":2000,"metadata":{"display_name":"New One","login":"newone"}}}""",
        )
        val r = ChannelNowUpdates.apply(now, topic, "", message("""{"rank":1,"score":2000,"entry_key":"300"},{"rank":2,"score":1500,"entry_key":"200"}"""))
        assertFalse(r.reread)
        assertEquals(listOf("New One", "Viewer1"), r.now.leaderboards[1].rows.map { it.name })
        assertEquals(now.leaderboards[0], r.now.leaderboards[0])
        val unknown = ChannelNowUpdates.apply(now, topic, "", message("""{"rank":1,"score":2000,"entry_key":"999"}"""))
        assertTrue(unknown.reread)
        assertEquals(now, unknown.now)
    }

    @Test fun `a field Twitch no longer knows costs only its part`() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val q = request.body!!.utf8()
                val answer = when {
                    "sponsorships" in q -> """{"errors":[{"message":"Cannot query field \"sponsorships\" on type \"Channel\"."}]}"""
                    "goals(" in q -> """{"data":{"channel":{"id":"1","goals":{"edges":[{"node":{"id":"g","contributionType":"SUBS","state":"ACTIVE"}}]}}}}"""
                    else -> """{"data":{"channel":{"id":"1"}}}"""
                }
                return MockResponse.Builder().body(answer).build()
            }
        }
        server.start()
        try {
            val gql = ChannelNowGql(OkHttpClient(), gqlUrl = server.url("/gql").toString())
            assertEquals(listOf("g"), gql.read("1").goals.map { it.id })
            assertEquals(1 + ChannelNowGql.Part.entries.size, server.requestCount)
            // From then on one question again, without it.
            assertEquals(listOf("g"), gql.read("1").goals.map { it.id })
            assertEquals(2 + ChannelNowGql.Part.entries.size, server.requestCount)
        } finally {
            server.close()
        }
    }

    @Test fun `an error at Twitch isn't taken for a field it no longer knows`() = runBlocking {
        val server = MockWebServer()
        repeat(2) { server.enqueue(MockResponse.Builder().body("""{"errors":[{"message":"service timeout"}]}""").build()) }
        server.enqueue(MockResponse.Builder().body("""{"data":{"channel":{"id":"1","goals":{"edges":[{"node":{"id":"g","contributionType":"SUBS","state":"ACTIVE"}}]}}}}""").build())
        server.start()
        try {
            val gql = ChannelNowGql(OkHttpClient(), gqlUrl = server.url("/gql").toString())
            val goals = setOf(ChannelNowGql.Part.Goals)
            repeat(2) { assertTrue(runCatching { gql.read("1", goals) }.exceptionOrNull() is TwitchApiException) }
            assertEquals(listOf("g"), gql.read("1", goals).goals.map { it.id })
        } finally {
            server.close()
        }
    }

    @Test fun `a community train with its details`() {
        val s = HypeTrainGql.parse("100", data("hype-train-community.json"))
        assertNull(s.approaching)
        val t = s.train!!
        assertEquals(4, t.level)
        assertEquals(400L to 2300L, t.progress to t.goal)
        val d = t.details!!
        assertEquals(TrainKind.Community, d.kind)
        assertEquals(TrainDetails.Community(emotes = 28, next = 31, level = 2, reached = true), d.community)
        assertEquals(17, d.bestLevel)
        assertEquals("#000000", d.color)
        assertEquals(500L, d.giftWorth)
        assertEquals(listOf(true to 400L, false to 5L), d.conductors.map { it.bits to it.amount })
        assertEquals("LilTrickster", d.rewards[0].name)
        assertEquals(TrainDetails.Mark.No, d.record)
    }

    @Test fun `a train about to start, and the other kinds`() {
        val a = HypeTrainGql.parse("100", data("hype-train-approaching.json"))
        assertNull(a.train)
        assertEquals(1, a.approaching!!.eventsLeft)
        assertNotNull(a.approaching!!.expiresAtMillis)
        fun kind(fields: String) = HypeTrainGql.parse("1", json("""{"channel":{"hypeTrain":{"execution":{"id":"t",$fields}}}}""")).train!!.details!!
        val treasure = kind(""""isTreasureTrain":true,"treasureTrainDetails":{"discountPercentage":35,"discountLevelThreshold":3,"status":"REACHED"}""")
        assertEquals(TrainKind.Treasure, treasure.kind)
        assertEquals(TrainDetails.Discount(35, 3, TrainDetails.Mark.Reached), treasure.discount)
        assertEquals(TrainKind.GoldenKappa, kind(""""isGoldenKappaTrain":true""").kind)
        val mythic = kind(""""variantTrainDetails":{"__typename":"MythicTrainDetails","selectedEmote":{"id":"e1","token":"Wow"}}""")
        assertEquals(TrainKind.Mythic to "Wow", mythic.kind to mythic.prize!!.name)
        assertEquals(TrainKind.Chest, kind(""""variantTrainDetails":{"__typename":"PinataTrainDetails"}""").kind)
        val shared = kind(""""sharedHypeTrainDetails":{"sharedProgress":[{"user":{"id":"1","displayName":"Me"}},{"user":{"id":"2","displayName":"You"}}]}""")
        assertEquals(listOf("You"), shared.sharedWith)
        assertEquals(TrainKind.Regular, shared.kind)
    }

    @Test fun `the new hype train topic reads like the old one`() {
        val end = json("""{"type":"hype-train-end","data":{"id":"t","ended_at":1798280761000,"ending_reason":"COMPLETED"}}""")
        val old = LiveEventParser.parse("hype-train-events-v1.5", "hype-train-end", end)
        assertTrue((old as LiveEvent.HypeTrainChanged).train.ended)
        assertEquals(old, LiveEventParser.parse("hype-train-events-v2.5", "hype-train-end", end))
    }
}
