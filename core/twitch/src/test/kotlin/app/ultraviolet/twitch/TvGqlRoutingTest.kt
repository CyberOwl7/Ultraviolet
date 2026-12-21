package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.TvGqlRouting
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvGqlRoutingTest {
    @Test fun `only the integrity-guarded mutations are routed`() {
        assertTrue(TvGqlRouting.routes("""{"query":"mutation FollowUser(${'$'}input: FollowUserInput!) { followUser(input: ${'$'}input) { follow { followedAt } } }"}"""))
        assertTrue(TvGqlRouting.routes("""{"operationName":"ClaimCommunityPoints","extensions":{}}"""))
        assertTrue(TvGqlRouting.routes("""{"operationName":"DropsPage_ClaimDropRewards"}"""))
        assertFalse(TvGqlRouting.routes("""{"operationName":"PlaybackAccessToken"}"""))
        assertFalse(TvGqlRouting.routes("""{"operationName":"ChannelPointsContext"}"""))
    }

    @Test fun `refusals send the request the usual way`() {
        assertTrue(TvGqlRouting.refused(401, ""))
        assertTrue(TvGqlRouting.refused(200, """{"errors":[{"message":"failed integrity check"}]}"""))
        assertTrue(TvGqlRouting.refused(200, """{"error":"Unauthorized","status":401}"""))
        assertFalse(TvGqlRouting.refused(200, """{"data":{"followUser":{"follow":{"followedAt":"2026"}}}}"""))
    }
}
