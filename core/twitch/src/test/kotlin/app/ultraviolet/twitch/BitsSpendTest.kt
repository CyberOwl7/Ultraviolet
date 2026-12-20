package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.BitsResult
import app.ultraviolet.twitch.publicapi.BitsSpend
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BitsSpendTest {
    private fun data(json: String) = ViewerGql.parseResponse(json)

    @Test
    fun cheerContentPutsTheCheermoteFirst() {
        assertEquals("Cheer100 gg", BitsSpend.cheerContent(100, "  gg "))
        assertEquals("Cheer1", BitsSpend.cheerContent(1, ""))
    }

    @Test
    fun gigantifyContentEndsWithTheEmote() {
        assertEquals("hype Kappa", BitsSpend.gigantifyContent(" hype ", "Kappa"))
        assertEquals("Kappa", BitsSpend.gigantifyContent("", "Kappa"))
    }

    @Test
    fun cheerSentGivesTheNewBalance() {
        val r = BitsSpend.parseCheer(data("""{"data":{"sendCheer":{"id":"x","currentUser":{"id":"1","bitsBalance":400},"validationError":null}}}"""))
        assertEquals(BitsResult.Sent(400), r)
    }

    @Test
    fun cheerRefusedKeepsTwitchsCode() {
        val r = BitsSpend.parseCheer(data("""{"data":{"sendCheer":{"id":null,"currentUser":null,"validationError":{"code":"INSUFFICIENT_BALANCE"}}}}"""))
        assertEquals(BitsResult.Refused("INSUFFICIENT_BALANCE"), r)
    }

    @Test
    fun cheerWithoutAnswerFails() {
        assertEquals(BitsResult.Failed("No answer from Twitch"), BitsSpend.parseCheer(data("""{"data":{"sendCheer":null}}""")))
    }

    @Test
    fun integrityCodeAsksForTwitchsPage() {
        val r = BitsSpend.parseCheer(data("""{"data":{"sendCheer":{"validationError":{"code":"FAILED_INTEGRITY_CHECK"}}}}"""))
        assertEquals(BitsResult.IntegrityRequired, r)
    }

    @Test
    fun gigantifyAnswers() {
        assertEquals(BitsResult.Sent(null), BitsSpend.parseGigantify(data("""{"data":{"sendGigantifiedChatEmote":{"error":null}}}""")))
        assertEquals(BitsResult.Sent(null), BitsSpend.parseGigantify(data("""{"data":{"sendGigantifiedChatEmote":{"error":{"code":"TRANSACTION_ALREADY_COMMITTED"}}}}""")))
        assertEquals(BitsResult.Refused("INSUFFICIENT_BALANCE"), BitsSpend.parseGigantify(data("""{"data":{"sendGigantifiedChatEmote":{"error":{"code":"INSUFFICIENT_BALANCE"}}}}""")))
    }

    @Test
    fun cheerAndGigantifySendTheWebsitesInput() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse.Builder().body("""{"data":{"sendCheer":{"id":"c1","currentUser":{"id":"1","bitsBalance":50},"validationError":null}}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"data":{"sendGigantifiedChatEmote":{"error":null}}}""").build())
        server.start()
        try {
            val gql = ViewerGql(OkHttpClient(), webToken = { "tok" }, gqlUrl = server.url("/gql").toString())
            assertEquals(BitsResult.Sent(50), gql.sendCheer("7", 100, "gg", id = "c1"))
            assertEquals(BitsResult.Sent(null), gql.gigantifyEmote("7", 200, "25", "Kappa", "big", transactionId = "t1"))
            val cheer = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val input = cheer["variables"]!!.jsonObject["input"]!!.jsonObject
            assertTrue(cheer["query"].toString().contains("sendCheer(input:"))
            assertEquals("\"c1\"", input["id"].toString())
            assertEquals("\"7\"", input["targetID"].toString())
            assertEquals("100", input["bits"].toString())
            assertEquals("\"Cheer100 gg\"", input["content"].toString())
            assertEquals("true", input["isAutoModEnabled"].toString())
            assertEquals("false", input["shouldCheerAnyway"].toString())
            val giant = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject["variables"]!!.jsonObject["input"]!!.jsonObject
            assertEquals("\"7\"", giant["channelID"].toString())
            assertEquals("200", giant["bitsCost"].toString())
            assertEquals("\"25\"", giant["emoteID"].toString())
            assertEquals("\"big Kappa\"", giant["message"].toString())
            assertEquals("\"t1\"", giant["transactionID"].toString())
        } finally {
            server.close()
        }
        assertTrue(ViewerGql(OkHttpClient(), webToken = { null }).sendCheer("7", 1, "") is BitsResult.Failed)
    }
}
