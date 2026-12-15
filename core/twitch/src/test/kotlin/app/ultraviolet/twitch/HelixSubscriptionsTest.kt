package app.ultraviolet.twitch

import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.SubscriptionCheck
import app.ultraviolet.twitch.helix.checkUserSubscription
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Helix `GET /subscriptions/user` and its scope (chat-cosmetics). */
class HelixSubscriptionsTest {
    @Test fun `helix subscription check`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val helix = HelixClient(OkHttpClient(), "client", Fixtures.FakeTokens(), server.url("/helix").toString())
            // The documented example answer.
            server.enqueue(
                MockResponse.Builder().code(200).body(
                    """{"data":[{"broadcaster_id":"149747285","broadcaster_name":"TwitchPresents","broadcaster_login":"twitchpresents","is_gift":false,"tier":"1000"}]}""",
                ).build(),
            )
            val yes = helix.checkUserSubscription("149747285", "141981764") as SubscriptionCheck.Subscribed
            assertEquals("1000", yes.subscription.tier)
            val request = server.takeRequest()
            assertEquals("/helix/subscriptions/user", request.url.encodedPath)
            assertEquals("149747285", request.url.queryParameter("broadcaster_id"))
            assertEquals("141981764", request.url.queryParameter("user_id"))
            server.enqueue(MockResponse.Builder().code(404).body("""{"error":"Not Found","status":404,"message":"no subscription"}""").build())
            assertEquals(SubscriptionCheck.NotSubscribed, helix.checkUserSubscription("1", "2"))
            server.enqueue(MockResponse.Builder().code(403).body("""{"error":"Forbidden","status":403,"message":"x"}""").build())
            assertEquals(SubscriptionCheck.Unknown(403), helix.checkUserSubscription("1", "2"))
            // 401 is refreshed once (FakeTokens), then reported as unknown.
            repeat(2) { server.enqueue(MockResponse.Builder().code(401).body("""{"error":"Unauthorized","status":401,"message":"Missing scope"}""").build()) }
            assertEquals(SubscriptionCheck.Unknown(401), helix.checkUserSubscription("1", "2"))
        } finally {
            server.close()
        }
        assertTrue(Scopes.SUBSCRIPTIONS in Scopes.all)
        assertEquals(listOf(Scopes.SUBSCRIPTIONS), Scopes.missingFrom(Scopes.all - Scopes.SUBSCRIPTIONS))
    }
}
