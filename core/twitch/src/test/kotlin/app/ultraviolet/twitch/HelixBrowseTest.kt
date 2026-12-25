package app.ultraviolet.twitch

import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getAllFollowedChannels
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.twitch.helix.getSchedule
import app.ultraviolet.twitch.helix.getStreamsByGames
import app.ultraviolet.twitch.helix.getTopGames
import app.ultraviolet.twitch.helix.isFollowing
import app.ultraviolet.twitch.helix.latestArchiveDate
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HelixBrowseTest {
    private val server = MockWebServer()
    private lateinit var helix: HelixClient

    @Before fun setUp() {
        server.start()
        helix = HelixClient(OkHttpClient(), "client", Fixtures.FakeTokens(), server.url("/helix").toString())
    }

    @After fun tearDown() = server.close()

    private fun respond(body: String) = server.enqueue(MockResponse.Builder().body(body).build())

    @Test
    fun `top games with box art sizes`() = runTest {
        respond("""{"data":[{"id":"509658","name":"Just Chatting","box_art_url":"https://x/ttv-boxart/509658-{width}x{height}.jpg","igdb_id":""}],"pagination":{"cursor":"c"}}""")
        val page = helix.getTopGames(first = 20)
        assertEquals("Just Chatting", page.data.single().name)
        assertEquals("https://x/ttv-boxart/509658-144x192.jpg", page.data.single().boxArt(144, 192))
        val url = server.takeRequest().url.toString()
        assertTrue(url, url.contains("/helix/games/top") && url.contains("first=20"))
    }

    @Test
    fun `live streams of channels ask for a full page`() = runTest {
        respond("""{"data":[],"pagination":{}}""")
        helix.getStreams(userIds = listOf("1", "2"))
        val url = server.takeRequest().url.toString()
        // Twitch's default page is 20: with more live channels the rest would look offline.
        assertTrue(url, url.contains("user_id=1&user_id=2") && url.contains("first=100"))
    }

    @Test
    fun `streams of several categories in one request`() = runTest {
        respond("""{"data":[{"id":"s","user_id":"1","user_login":"a","user_name":"A","game_id":"1","tags":["English","Chill"]}],"pagination":{}}""")
        val streams = helix.getStreamsByGames(listOf("1", "2"), first = 10).data
        assertEquals(listOf("English", "Chill"), streams.single().tags)
        val url = server.takeRequest().url.toString()
        assertTrue(url, url.contains("game_id=1&game_id=2"))
    }

    @Test
    fun `follows every page of followed channels`() = runTest {
        respond("""{"total":2,"data":[{"broadcaster_id":"1","broadcaster_login":"one","broadcaster_name":"One","followed_at":"2022-05-24T22:22:08Z"}],"pagination":{"cursor":"c1"}}""")
        respond("""{"total":2,"data":[{"broadcaster_id":"2","broadcaster_login":"two","broadcaster_name":"Two"}],"pagination":{}}""")
        assertEquals(listOf("one", "two"), helix.getAllFollowedChannels("me").map { it.broadcasterLogin })
        assertTrue(server.takeRequest().url.toString().contains("user_id=me"))
        assertTrue(server.takeRequest().url.toString().contains("after=c1"))
    }

    @Test
    fun `clips since a date are asked for up to now`() = runTest {
        repeat(2) { respond("""{"data":[],"pagination":{}}""") }
        helix.getChannelClips("9", startedAt = "2026-11-01T00:00:00Z")
        val url = server.takeRequest().url
        assertEquals("2026-11-01T00:00:00Z", url.queryParameter("started_at"))
        // Without an end Twitch answers with one week from the start.
        assertTrue(url.toString(), url.queryParameter("ended_at").orEmpty() > "2026-11-01T00:00:00Z")
        helix.getChannelClips("9")
        assertNull(server.takeRequest().url.queryParameter("ended_at"))
    }

    @Test
    fun `follow check by broadcaster id`() = runTest {
        respond("""{"total":1,"data":[{"broadcaster_id":"9","broadcaster_login":"nine","broadcaster_name":"Nine"}]}""")
        respond("""{"total":0,"data":[]}""")
        assertTrue(helix.isFollowing("me", "9"))
        assertTrue(server.takeRequest().url.toString().contains("broadcaster_id=9"))
        assertFalse(helix.isFollowing("me", "10"))
    }

    @Test
    fun `latest past broadcast`() = runTest {
        respond("""{"data":[{"id":"v","user_id":"1","created_at":"2026-11-20T10:00:00Z","type":"archive"}],"pagination":{}}""")
        respond("""{"data":[],"pagination":{}}""")
        assertEquals("2026-11-20T10:00:00Z", helix.latestArchiveDate("1"))
        val url = server.takeRequest().url.toString()
        assertTrue(url, url.contains("type=archive") && url.contains("first=1"))
        assertNull(helix.latestArchiveDate("2"))
    }

    @Test
    fun `schedule segments, and none when Twitch answers 404`() = runTest {
        respond(
            """{"data":{"segments":[{"id":"a","start_time":"2026-11-28T18:00:00Z","end_time":"2026-11-28T20:00:00Z","title":"Speedruns",""" +
                """"canceled_until":null,"category":{"id":"1","name":"Celeste"},"is_recurring":true}],"broadcaster_id":"9",""" +
                """"broadcaster_name":"Nine","broadcaster_login":"nine","vacation":null},"pagination":{}}""",
        )
        val schedule = helix.getSchedule("9")!!
        val segment = schedule.segments!!.single()
        assertEquals("Speedruns", segment.title)
        assertEquals("Celeste", segment.category?.name)
        assertTrue(segment.isRecurring)
        assertEquals("nine", schedule.broadcasterLogin)
        val url = server.takeRequest().url.toString()
        assertTrue(url, url.contains("/helix/schedule") && url.contains("broadcaster_id=9"))

        server.enqueue(MockResponse.Builder().code(404).body("""{"error":"Not Found","status":404,"message":"segments were either all expired or never existed"}""").build())
        assertNull(helix.getSchedule("10"))
    }
}
