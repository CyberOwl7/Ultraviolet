package app.ultraviolet.twitch

import app.ultraviolet.twitch.publicapi.ChannelProfileGql
import app.ultraviolet.twitch.publicapi.ViewerGql
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelProfileTest {
    @Test fun `a channel page is read from the website's answer`() {
        val p = ChannelProfileGql.parse(
            ViewerGql.parseResponse(
                """{"data":{"user":{"id":"7","login":"ztks","displayName":"ztks","description":" hi ","createdAt":"2014-02-07T00:00:00Z",
                  "bannerImageURL":"https://x/banner.png","profileImageURL":"https://x/me.png","followers":{"totalCount":3},
                  "lastBroadcast":{"startedAt":"2019-02-27T10:00:00Z"},"roles":{"isAffiliate":true,"isPartner":false},"stream":null,
                  "channel":{"socialMedias":[{"title":"YouTube","url":"https://youtube.com/x"},{"title":"bad","url":"javascript:x"}]},
                  "panels":[{"title":"Rules","description":"**Be nice**","imageURL":null,"linkURL":null},{},
                    {"title":null,"description":null,"imageURL":"https://x/p.png","linkURL":"https://x"}],
                  "primaryTeam":null}}}""",
            ),
        )!!
        assertEquals("hi", p.description)
        assertEquals(3, p.followers)
        assertEquals("2019-02-27T10:00:00Z", p.lastBroadcastAt)
        assertTrue(p.affiliate)
        assertNull(p.live)
        assertEquals(listOf("YouTube"), p.socials.map { it.title })
        assertEquals(2, p.panels.size)
        assertNull(p.team)
        assertNull(ChannelProfileGql.parse(ViewerGql.parseResponse("""{"data":{"user":null}}""")))
    }

    @Test fun `a live channel has its stream`() {
        val p = ChannelProfileGql.parse(
            ViewerGql.parseResponse("""{"data":{"user":{"id":"7","login":"a","displayName":"A","stream":{"id":"1","title":"t","viewersCount":12,"createdAt":"2026-12-03T00:00:00Z","game":{"displayName":"Chess"}}}}}"""),
        )!!
        assertEquals(12, p.live?.viewers)
        assertEquals("Chess", p.live?.game)
    }

    @Test fun `suggestions are the side bar's similar streamers`() {
        val list = ChannelProfileGql.suggestions(
            ViewerGql.parseResponse(
                """{"data":{"sideNav":{"sections":{"edges":[
                  {"node":{"id":"provider-side-nav-recommended-1","content":{"edges":[{"node":{"broadcaster":{"login":"nope"}}}]}}},
                  {"node":{"id":"provider-side-nav-similar-streamer-currently-watching-1","content":{"edges":[
                    {"node":{"id":"1","viewersCount":40,"game":{"displayName":"Chess"},
                      "broadcaster":{"id":"2","login":"alice","displayName":"Alice","profileImageURL":"https://x/a.png","broadcastSettings":{"title":"hi"}}}},
                    {"node":{"id":"3","broadcaster":null}},
                    {"node":{"id":"1b","broadcaster":{"login":"Alice"}}}]}}}]}}}}""",
            ),
        )
        assertEquals(listOf("alice"), list.map { it.login })
        assertEquals(40, list.single().viewers)
        assertEquals("Chess", list.single().game)
        assertEquals("hi", list.single().title)
    }
}
