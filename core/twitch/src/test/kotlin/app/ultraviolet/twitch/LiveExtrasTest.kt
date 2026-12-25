package app.ultraviolet.twitch

import app.ultraviolet.twitch.gql.ClipGql
import app.ultraviolet.twitch.gql.ClipInfo
import app.ultraviolet.twitch.gql.ClipLinks
import app.ultraviolet.twitch.helix.Clip
import app.ultraviolet.twitch.helix.HelixPage
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.LiveExtrasParser
import app.ultraviolet.twitch.live.PlaybackEvent
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.twitch.live.TopicSignal
import app.ultraviolet.twitch.live.onDeviceClock
import app.ultraviolet.twitch.live.watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Raids, playback events and clip cards. Files in `/live/` were captured from the live services on 2026-11-26
 * (Hermes, anonymously, ~250 live channels for an hour; gql.twitch.tv without a login). `raid_cancel_v2` didn't
 * happen while listening: its inline JSON follows twitch4j's PubSub model and is marked as such.
 */
class LiveExtrasTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/live/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")

    /** A captured `{topic, payload}` fixture -> (type, payload). */
    private fun captured(name: String): Pair<String, JsonObject> {
        val payload = TwitchJson.parseToJsonElement(fixture(name)).jsonObject["payload"]!!.jsonObject
        return payload["type"]!!.jsonPrimitive.content to payload
    }

    @Test fun `shoutout, in twitch4j's documented shape`() {
        val payload = TwitchJson.parseToJsonElement(
            """{"type":"create","data":{"broadcasterUserID":"135074820","targetUserID":"42941889","targetLogin":"arnaudryku",""" +
                """"targetUserProfileImageURL":"https://static-cdn.jtvnw.net/jtv_user_pictures/abc-profile_image-%s.jpeg",""" +
                """"sourceUserID":"72738644","sourceLogin":"diatorker","shoutoutID":"d2a6ac54","targetUserDisplayName":"ArnaudRyku",""" +
                """"targetUserCTAInfo":"","targetUserPrimaryColorHex":"000000"}}""",
        ).jsonObject
        val s = LiveExtrasParser.shoutout("create", payload)!!
        assertEquals("d2a6ac54", s.id)
        assertEquals("arnaudryku", s.targetLogin)
        assertEquals("ArnaudRyku", s.targetName)
        assertEquals("42941889", s.targetId)
        assertEquals("diatorker", s.byLogin)
        assertEquals("https://static-cdn.jtvnw.net/jtv_user_pictures/abc-profile_image-70x70.jpeg", s.targetAvatar)
        assertNull(LiveExtrasParser.shoutout("delete", payload))
        assertNull(LiveExtrasParser.shoutout("create", TwitchJson.parseToJsonElement("""{"type":"create","data":{}}""").jsonObject))
    }

    @Test fun `raid countdown and go, as received`() {
        val (type, payload) = captured("hermes-raid-update.json")
        val update = LiveExtrasParser.raid(type, payload) as RaidEvent.Update
        assertEquals("846f006f-8261-404f-8c0c-ac4d9c7062f8", update.raid.id)
        assertEquals("37284719", update.raid.sourceId)
        assertEquals("aveline_oficial", update.raid.targetLogin)
        assertEquals("Aveline_Oficial", update.raid.targetName)
        assertTrue(update.raid.targetAvatar.startsWith("https://static-cdn.jtvnw.net/"))
        assertEquals(15, update.raid.viewers)
        assertEquals(1_795_657_305_000L, update.raid.createdAtMillis)
        assertEquals(90, update.raid.forceAfterSeconds)
        assertEquals(1_795_657_395_000L, update.raid.goesAtMillis)

        val (goType, goPayload) = captured("hermes-raid-go.json")
        val go = LiveExtrasParser.raid(goType, goPayload) as RaidEvent.Go
        assertEquals(378, go.raid.viewers)
        assertEquals(update.raid.id, go.raid.id)
    }

    @Test fun `a raid's start in the time of a phone whose clock is off`() {
        val (type, payload) = captured("hermes-raid-update.json")
        val update = LiveExtrasParser.raid(type, payload)!!
        assertEquals(1_795_657_305_000L + 20_000, update.onDeviceClock(20_000).raid.createdAtMillis)
        assertTrue(update.onDeviceClock(-5_000) is RaidEvent.Update)
        assertEquals(update, update.onDeviceClock(0))
    }

    @Test fun `raid cancel (twitch4j's shape) and malformed raids`() {
        val cancel = TwitchJson.parseToJsonElement(
            """{"type":"raid_cancel_v2","raid":{"id":"r1","creator_id":"1","source_id":"1","target_id":"2","target_login":"two","target_display_name":"Two","target_profile_image":"","transition_jitter_seconds":0,"force_raid_now_seconds":90,"viewer_count":12}}""",
        ).jsonObject
        val e = LiveExtrasParser.raid("raid_cancel_v2", cancel) as RaidEvent.Cancelled
        assertEquals("two", e.raid.targetLogin)
        assertNull(e.raid.createdAtMillis)
        assertNull(e.raid.goesAtMillis)
        val noTarget = TwitchJson.parseToJsonElement("""{"raid":{"id":"r1","target_id":"2"}}""").jsonObject
        assertNull(LiveExtrasParser.raid("raid_update_v2", noTarget))
        assertNull(LiveExtrasParser.raid("raid_something_new", cancel))
    }

    @Test fun `viewer count, stream up and down, ad break, as received`() {
        val (vType, v) = captured("hermes-viewcount.json")
        val count = LiveExtrasParser.playback(vType, v) as PlaybackEvent.ViewCount
        assertTrue(count.viewers > 0)
        assertTrue(count.serverTimeMillis!! > 1_700_000_000_000L)

        val (upType, up) = captured("hermes-stream-up.json")
        assertTrue(LiveExtrasParser.playback(upType, up) is PlaybackEvent.StreamUp)
        val (downType, down) = captured("hermes-stream-down.json")
        val d = LiveExtrasParser.playback(downType, down) as PlaybackEvent.StreamDown
        assertTrue(d.serverTimeMillis!! % 1000 == 0L) // whole seconds there

        val (adType, ad) = captured("hermes-commercial.json")
        val commercial = LiveExtrasParser.playback(adType, ad) as PlaybackEvent.Commercial
        assertEquals(180, commercial.lengthSeconds)
        assertTrue(commercial.scheduled)
        assertEquals(1_795_657_156_235L, commercial.serverTimeMillis)

        assertNull(LiveExtrasParser.playback("commercial", TwitchJson.parseToJsonElement("""{"type":"commercial"}""").jsonObject))
        assertNull(LiveExtrasParser.playback("tos-strike", ad))
    }

    @Test fun `clip links in chat text`() {
        assertEquals(listOf("EnergeticTenaciousJalapenoWholeWheat-hSsoYfzNbjpw7HU6"), ClipLinks.slugs("lol https://www.twitch.tv/illojuan/clip/EnergeticTenaciousJalapenoWholeWheat-hSsoYfzNbjpw7HU6?filter=clips"))
        assertEquals(listOf("FunnyClipSlug"), ClipLinks.slugs("clips.twitch.tv/FunnyClipSlug"))
        assertEquals(listOf("EmbedSlug-ab_1"), ClipLinks.slugs("https://clips.twitch.tv/embed?clip=EmbedSlug-ab_1&parent=x"))
        assertEquals(listOf("MobileSlug"), ClipLinks.slugs("m.twitch.tv/somebody/clip/MobileSlug"))
        // In order, without repeats, at most three.
        assertEquals(
            listOf("One1", "Two2", "Three3"),
            ClipLinks.slugs("clips.twitch.tv/One1 twitch.tv/a/clip/Two2 clips.twitch.tv/One1 clips.twitch.tv/Three3 clips.twitch.tv/Four4"),
        )
        assertEquals(emptyList<String>(), ClipLinks.slugs("twitch.tv/somebody and clips.twitch.tv/create"))
        assertEquals(emptyList<String>(), ClipLinks.slugs("no links here"))
    }

    @Test fun `clip card from the website API, as received, and from Helix`() {
        val clip = ClipGql.parse(fixture("gql-clip.json"))!!
        assertEquals("NimbleProductiveAsparagusHeyGuys-s77ZvN10Yr-O2sfo", clip.slug)
        assertEquals("wow", clip.title)
        assertEquals(26.0, clip.durationSeconds, 0.01)
        assertEquals("shungiteeworks", clip.creator)
        assertEquals("xQc", clip.broadcaster)
        assertTrue(clip.views > 700_000)
        assertTrue(clip.thumbnailUrl.endsWith(".jpg"))
        assertEquals("https://www.twitch.tv/xqc/clip/NimbleProductiveAsparagusHeyGuys-s77ZvN10Yr-O2sfo", clip.url)
        // Unknown slug, as answered live (an alias of the same query returned null).
        assertNull(ClipGql.parse("""{"data":{"clip":null}}"""))

        // Helix GET /clips, the example from Twitch's API reference (fields used here).
        val page = TwitchJson.decodeFromString<HelixPage<Clip>>(
            """{"data":[{"id":"AwkwardHelplessSalamanderSwiftRage","url":"https://clips.twitch.tv/AwkwardHelplessSalamanderSwiftRage","embed_url":"https://clips.twitch.tv/embed?clip=AwkwardHelplessSalamanderSwiftRage","broadcaster_id":"67955580","broadcaster_name":"ChewieMelodies","creator_id":"53834192","creator_name":"BlackNova03","video_id":"205586603","game_id":"488191","language":"en","title":"babymetal","view_count":10,"created_at":"2017-11-30T22:34:18Z","thumbnail_url":"https://clips-media-assets.twitch.tv/157589949-preview-480x272.jpg","duration":60,"vod_offset":480,"is_featured":false}],"pagination":{}}""",
        )
        assertEquals(480, page.data.single().vodOffset)
        val info = ClipInfo.of(page.data.single())
        assertEquals("AwkwardHelplessSalamanderSwiftRage", info.slug)
        assertEquals("BlackNova03", info.creator)
        assertEquals("ChewieMelodies", info.broadcaster)
        assertEquals(60.0, info.durationSeconds, 0.01)
        assertEquals(10, info.views)
        assertEquals("https://clips-media-assets.twitch.tv/157589949-preview-480x272.jpg", info.thumbnailUrl)
    }

    /** A Hermes server that welcomes, records what the client sends and lets the test answer. */
    private class FakeHermes(private val welcome: String) : WebSocketListener() {
        val received = LinkedBlockingQueue<String>()
        @Volatile lateinit var socket: WebSocket
        override fun onOpen(webSocket: WebSocket, response: Response) {
            socket = webSocket
            webSocket.send(welcome)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            received += text
        }

        fun next(): JsonObject = TwitchJson.parseToJsonElement(received.poll(10, TimeUnit.SECONDS) ?: error("nothing sent")).jsonObject
    }

    @Test fun `watch says when a topic is live and passes its messages on`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = HermesClient(OkHttpClient(), scope, url = server.url("/v1").toString().replace("http", "ws"))

        val signals = scope.async { client.watch("video-playback-by-id.42").take(4).toList() }
        val subscribe = fake.next()
        val subId = subscribe["subscribe"]!!.jsonObject["id"]!!.jsonPrimitive.content
        val frameId = subscribe["id"]!!.jsonPrimitive.content
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"$subId"},"result":"ok"},"id":"r1","parentId":"$frameId","type":"subscribeResponse"}""")
        val payload = TwitchJson.parseToJsonElement(fixture("hermes-viewcount.json")).jsonObject["payload"].toString()
        fake.socket.send("""{"notification":{"subscription":{"id":"$subId"},"type":"pubsub","pubsub":${TwitchJson.encodeToString(JsonPrimitive(payload))}},"id":"n1","type":"notification"}""")
        // The socket goes away: not live any more (polling callers take over).
        Thread.sleep(300)
        fake.socket.close(1000, "bye")
        val got = withTimeout(15_000) { signals.await() }
        assertEquals(TopicSignal.Live(false), got[0])
        assertEquals(TopicSignal.Live(true), got[1])
        assertEquals("viewcount", (got[2] as TopicSignal.Message).type)
        assertEquals(TopicSignal.Live(false), got[3])
    }
}
