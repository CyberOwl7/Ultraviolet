package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.PronounsApi
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PronounsApiTest {
    private val server = MockWebServer().apply { start() }

    @After fun tearDown() = server.close()

    private val list = """{"hehim":{"name":"hehim","subject":"He","object":"Him","singular":false},
        "theythem":{"name":"theythem","subject":"They","object":"Them","singular":false},
        "any":{"name":"any","subject":"Any","object":"","singular":true},"broken":{"name":"x"}}"""

    @Test fun `the list keeps pronouns with a subject`() {
        val all = PronounsApi.parseAll(list)
        assertEquals(setOf("hehim", "theythem", "any"), all.keys)
        assertEquals(PronounsApi.Pronoun("Any", "", true), all["any"])
        assertEquals(emptyMap<String, PronounsApi.Pronoun>(), PronounsApi.parseAll("nope"))
    }

    @Test fun `display reads main, main with a second, and singular ones`() {
        val all = PronounsApi.parseAll(list)
        assertEquals("He/Him", PronounsApi.display("hehim" to null, all))
        assertEquals("He/They", PronounsApi.display("hehim" to "theythem", all))
        assertEquals("Any", PronounsApi.display("any" to null, all))
        assertNull(PronounsApi.display("unknown" to null, all))
    }

    @Test fun `a user without pronouns is null, with them their IDs`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"channel_id":"1","channel_login":"bob","pronoun_id":"hehim","alt_pronoun_id":null}""").build())
        server.enqueue(MockResponse.Builder().code(404).build())
        val api = PronounsApi(OkHttpClient(), server.url("/").toString())
        assertEquals("hehim" to null, api.of("Bob"))
        assertEquals("/v1/users/bob", server.takeRequest().url.encodedPath)
        assertNull(api.of("nobody"))
    }
}
