package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.TvGqlRouting
import app.ultraviolet.twitch.publicapi.CommunityGoal
import app.ultraviolet.twitch.publicapi.ResubOffer
import app.ultraviolet.twitch.publicapi.TakePart
import app.ultraviolet.twitch.publicapi.TakePartResult
import app.ultraviolet.twitch.publicapi.ViewerBet
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.publicapi.ViewerPart
import app.ultraviolet.twitch.publicapi.ViewerPoll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TakePartTest {
    private fun data(json: String) = ViewerGql.parseResponse("""{"data":$json}""")

    @Test
    fun readsEverythingTheViewerHasGoing() {
        val part = TakePart.parse(
            data(
                """{"user":{"id":"7",
                  "viewablePoll":{"id":"p1","settings":{"communityPointsVotes":{"cost":200,"isEnabled":true}},
                    "self":{"voter":{"choices":[{"pollChoice":{"id":"c2"},"votes":{"total":3}}]}}},
                  "self":{"resubNotification":{"id":"r1","token":"tok","months":14,"cumulativeTenureMonths":14,"streakTenureMonths":5}}},
                "channel":{"id":"7",
                  "activePredictionEvents":[{"id":"e2","self":{"restriction":null,"prediction":{"id":"x","points":500,"outcome":{"id":"o1"}}}}],
                  "lockedPredictionEvents":[{"id":"e3","self":{"restriction":"REGION_LOCKED","prediction":null}}],
                  "self":{"recentPredictions":[
                      {"id":"y","points":100,"pointsWon":240,"result":"WIN","outcome":{"id":"o9"},"event":{"id":"e1"}},
                      {"id":"x","points":300,"pointsWon":null,"result":null,"outcome":{"id":"o1"},"event":{"id":"e2"}}],
                    "communityPoints":{"balance":12345,"goalContributions":[{"goal":{"id":"g1"},"userPointsContributedThisStream":50}]}},
                  "communityPointsSettings":{"goals":[
                    {"id":"g1","title":"New chair","description":"","status":"STARTED","isInStock":true,"amountNeeded":1000,"pointsContributed":900,
                     "perStreamUserMaximumContribution":80,"backgroundColor":"#00FF00","image":null,"defaultImage":{"url2x":"https://x/i.png"}},
                    {"id":"g2","title":"Done","status":"ENDED","isInStock":true,"amountNeeded":10,"pointsContributed":10},
                    {"id":"g3","title":"Reached","status":"STARTED","isInStock":false,"amountNeeded":10,"pointsContributed":10}]}}}""",
            ),
        )
        assertEquals(12345L, part.balance)
        assertEquals(ViewerPoll("p1", mapOf("c2" to 3), extraVoteCost = 200), part.poll)
        assertTrue(part.poll!!.voted)
        // The running event's own word wins over the list of recent ones.
        assertEquals(mapOf("e1" to ViewerBet("o9", 100, "WIN", 240), "e2" to ViewerBet("o1", 500)), part.bets)
        assertEquals(mapOf("e3" to "REGION_LOCKED"), part.restrictions)
        assertEquals(ResubOffer("r1", "tok", months = 14, streakMonths = 5), part.resub)
        assertEquals(listOf(CommunityGoal("g1", "New chair", "", 1000, 900, 80, 50, "#00FF00", "https://x/i.png")), part.goals)
    }

    @Test
    fun anEmptyAnswerIsNothingGoing() {
        assertEquals(ViewerPart(), TakePart.parse(data("""{"user":null,"channel":{"id":"7","activePredictionEvents":null,"self":null,"communityPointsSettings":null}}""")))
        // No points for extra votes where the streamer has them off.
        assertNull(TakePart.parse(data("""{"user":{"viewablePoll":{"id":"p","settings":{"communityPointsVotes":{"cost":50,"isEnabled":false}},"self":null}}}""")).poll!!.extraVoteCost)
    }

    @Test
    fun aGoalTakesOnlyWhatIsLeft() {
        val goal = CommunityGoal("g", "", "", needed = 1000, given = 900, perViewer = 80, givenByViewer = 50, color = "", imageUrl = null)
        assertEquals(30, goal.most(5000))
        assertEquals(10, goal.most(10))
        assertEquals(100, goal.copy(perViewer = null).most(null))
        assertEquals(0, goal.copy(given = 1200).most(5000))
    }

    @Test
    fun payoutSharesThePot() {
        assertEquals(400, TakePart.payout(100, outcomePoints = 100, total = 700))
        assertEquals(800, TakePart.payout(100, outcomePoints = 0, total = 700)) // the only one on it: the whole pot
        assertEquals(100, TakePart.payout(100, 0, 0))
        assertEquals(0, TakePart.payout(0, 10, 10))
    }

    @Test
    fun answersSayWhatHappened() {
        fun predict(error: String) = TakePart.parseAnswer(data("""{"makePrediction":{"error":$error}}"""), "makePrediction")
        assertEquals(TakePartResult.Done, predict("null"))
        assertEquals(TakePartResult.AlreadyDone, predict("""{"code":"DUPLICATE_TRANSACTION"}"""))
        assertEquals(TakePartResult.Refused("EVENT_NOT_ACTIVE"), predict("""{"code":"EVENT_NOT_ACTIVE","maxPointsPerEvent":0}"""))
        assertEquals(TakePartResult.Refused("MAX_POINTS_PER_EVENT", 250_000), predict("""{"code":"MAX_POINTS_PER_EVENT","maxPointsPerEvent":250000}"""))
        assertEquals(TakePartResult.IntegrityRequired, predict("""{"code":"INTEGRITY_CHECK_FAILED"}"""))
        assertTrue(TakePart.parseAnswer(data("""{"makePrediction":null,"x":1}"""), "makePrediction") is TakePartResult.Failed)
        assertEquals(TakePartResult.Done, TakePart.parseResub(data("""{"useChatNotificationToken":{"isSuccess":true}}""")))
        assertTrue(TakePart.parseResub(data("""{"useChatNotificationToken":{"isSuccess":false}}""")) is TakePartResult.Failed)
        assertEquals(TakePartResult.Done, TakePart.parseRaid(data("""{"joinRaid":{"raidID":"r"}}"""), "joinRaid"))
        assertTrue(TakePart.parseRaid(data("""{"joinRaid":{"raidID":null}}"""), "joinRaid") is TakePartResult.Failed)
    }

    @Test
    fun sendsWhatTheWebsiteSends() = runBlocking {
        val server = MockWebServer()
        listOf(
            """{"makePrediction":{"error":null}}""", """{"voteInPoll":{"error":null}}""",
            """{"contributeCommunityPointsCommunityGoal":{"error":null}}""", """{"useChatNotificationToken":{"isSuccess":true}}""",
            """{"joinRaid":{"raidID":"r1"}}""", """{"leaveRaid":{"raidID":"r1"}}""",
        ).forEach { server.enqueue(MockResponse.Builder().body("""{"data":$it}""").build()) }
        server.start()
        try {
            val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
            assertEquals(TakePartResult.Done, gql.predict("e1", "o1", 500, id = "t1"))
            assertEquals(TakePartResult.Done, gql.voteInPoll("p1", "c1", "42", points = 0, id = "v1"))
            assertEquals(TakePartResult.Done, gql.giveToGoal("7", "g1", 30, id = "t2"))
            assertEquals(TakePartResult.Done, gql.shareResub("Someone", "tok1", "  ", withStreak = false))
            assertEquals(TakePartResult.Done, gql.joinRaid("r1"))
            assertEquals(TakePartResult.Done, gql.leaveRaid("r1"))
            fun next(): JsonObject {
                val body = server.takeRequest().body!!.utf8()
                assertTrue("tried with the TV login first", TvGqlRouting.routes(body))
                return Json.parseToJsonElement(body).jsonObject["variables"]!!.jsonObject["input"]!!.jsonObject
            }
            assertEquals("""{"eventID":"e1","outcomeID":"o1","points":500,"transactionID":"t1"}""", next().toString())
            assertEquals("""{"pollID":"p1","choiceID":"c1","userID":"42","voteID":"v1","tokens":{"bits":0,"channelPoints":0}}""", next().toString())
            assertEquals("""{"channelID":"7","goalID":"g1","amount":30,"transactionID":"t2"}""", next().toString())
            assertEquals("""{"channelLogin":"someone","tokenID":"tok1","includeStreak":false}""", next().toString())
            repeat(2) { assertEquals("""{"raidID":"r1"}""", next().toString()) }
        } finally {
            server.close()
        }
        val guest = ViewerGql(OkHttpClient(), webToken = { null })
        assertTrue(guest.predict("e", "o", 10, "t") is TakePartResult.Failed)
        assertNull(guest.viewerPart("7"))
    }

    @Test
    fun readingIsNotRoutedToTheTvLogin() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().body("""{"data":{"user":{"id":"7"},"channel":{"id":"7"}}}""").build())
        server.start()
        try {
            ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString()).viewerPart("7")
            assertFalse(TvGqlRouting.routes(server.takeRequest().body!!.utf8()))
        } finally {
            server.close()
        }
    }
}
