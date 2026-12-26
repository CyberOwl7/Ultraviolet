package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteRepository
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.emotes.EmoteSource
import app.ultraviolet.twitch.emotes.RoomEmotes
import app.ultraviolet.twitch.emotes.SevenTvEvent
import app.ultraviolet.twitch.emotes.SevenTvEventApi
import app.ultraviolet.twitch.emotes.StvSubscription
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Hermes and 7TV's EventAPI against a local WebSocket server that answers like the real ones did. */
class LiveSocketsTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    private fun fixture(name: String): String =
        javaClass.getResourceAsStream("/live/$name")?.use { it.readBytes().decodeToString() } ?: error("No fixture $name")

    private fun json(text: String): JsonObject = TwitchJson.parseToJsonElement(text).jsonObject
    private fun JsonObject.s(vararg path: String): String? {
        var o: JsonObject = this
        for (key in path.dropLast(1)) o = o[key] as? JsonObject ?: return null
        return o[path.last()]?.jsonPrimitive?.content
    }

    /** A server that sends Hermes' welcome, records what the client sends and lets the test answer. */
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

        fun next(): String = received.poll(10, TimeUnit.SECONDS) ?: error("nothing sent by the client")
    }

    private fun hermes(token: String? = null) = HermesClient(
        OkHttpClient(),
        scope,
        authToken = { token },
        url = server.url("/v1").toString().replace("http", "ws"),
    )

    @Test fun `subscribes topics after the welcome and routes their notifications`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = hermes()

        // Another topic stays wanted all along, so the socket stays open when polls.42 is left.
        val other = scope.async { client.topic("raid.42").toList() }
        val events = scope.async { client.topic("polls.42").take(2).toList() }
        val subscribe = listOf(json(fake.next()), json(fake.next())).first { it.s("subscribe", "pubsub", "topic") == "polls.42" }
        assertEquals("subscribe", subscribe.s("type"))
        assertEquals("pubsub", subscribe.s("subscribe", "type"))
        assertEquals("polls.42", subscribe.s("subscribe", "pubsub", "topic"))
        val subId = subscribe.s("subscribe", "id")!!
        assertTrue(subId.length <= 36) // Hermes refuses longer ones (SUB001)
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"$subId"},"result":"ok"},"id":"r1","parentId":"${subscribe.s("id")}","type":"subscribeResponse"}""")
        fake.socket.send(fixture("hermes-keepalive.json"))
        val payload = """{"type":"POLL_UPDATE","data":{"poll":{"poll_id":"p1"}}}"""
        fake.socket.send(
            """{"notification":{"subscription":{"id":"$subId"},"type":"pubsub","pubsub":${TwitchJson.encodeToString(kotlinx.serialization.json.JsonPrimitive(payload))}},"id":"n1","type":"notification"}""",
        )
        val got = withTimeout(10_000) { events.await() }
        assertEquals(HermesEvent.Subscribed("polls.42"), got[0])
        val message = got[1] as HermesEvent.Message
        assertEquals("POLL_UPDATE", message.type)
        assertEquals("p1", message.payload.s("data", "poll", "poll_id"))
        // The collector is gone: the topic is unsubscribed.
        val unsubscribe = json(fake.next())
        assertEquals("unsubscribe", unsubscribe.s("type"))
        assertEquals(subId, unsubscribe.s("unsubscribe", "id"))
        other.cancel()
    }

    @Test fun `a refused topic is reported, and topics needing a login aren't even asked for without one`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = hermes(token = null)

        val pins = scope.async { client.topic("pinned-chat-updates-v1.42").first() }
        val subscribe = json(fake.next())
        assertEquals("pinned-chat-updates-v1.42", subscribe.s("subscribe", "pubsub", "topic"))

        val user = scope.async { client.topic("community-points-user-v1.5", auth = true).first() }
        assertEquals(HermesEvent.Refused("community-points-user-v1.5", "NO_LOGIN"), withTimeout(10_000) { user.await() })
        assertTrue(fake.received.isEmpty()) // never sent
        // As Hermes answered an anonymous community-points-user-v1 subscription:
        val refused = fixture("hermes-subscribe-unauthorized.json")
            .replace("\"s7-community-points-user-v1.90075649\"", "\"${subscribe.s("subscribe", "id")}\"")
            .replace("\"parentId\": \"f7\"", "\"parentId\": \"${subscribe.s("id")}\"")
        fake.socket.send(refused)
        assertEquals(HermesEvent.Refused("pinned-chat-updates-v1.42", "SUB007"), withTimeout(10_000) { pins.await() })
    }

    @Test fun `an extension's refused topic is asked for again with a new token`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = hermes()
        val topic = "channel-ext-v1.42-geo-broadcast"

        val refused = scope.async { client.topic(topic, extensionToken = "old").take(2).toList() }
        val first = json(fake.next())
        assertEquals("old", first.s("subscribe", "extension", "token"))
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"${first.s("subscribe", "id")}"},"result":"error","errorCode":"SUB007"},"parentId":"${first.s("id")}","type":"subscribeResponse"}""")
        // The same token changes nothing.
        assertEquals(HermesEvent.Refused(topic, "SUB007"), withTimeout(10_000) { client.topic(topic, extensionToken = "old").first() })
        assertTrue(fake.received.isEmpty())
        // The new listener comes before the old one goes.
        val renewed = scope.async { client.topic(topic, extensionToken = "new").first() }
        val again = json(fake.next())
        assertEquals("new", again.s("subscribe", "extension", "token"))
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"${again.s("subscribe", "id")}"},"result":"ok"},"parentId":"${again.s("id")}","type":"subscribeResponse"}""")
        assertEquals(HermesEvent.Subscribed(topic), withTimeout(10_000) { renewed.await() })
        refused.cancel()
    }

    @Test fun `authenticates first with the web login, then asks for the user's own topic`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = hermes(token = "web-token-123")

        val events = scope.async { client.topic("community-points-user-v1.5", auth = true).first() }
        val auth = json(fake.next())
        assertEquals("authenticate", auth.s("type"))
        assertEquals("web-token-123", auth.s("authenticate", "token"))
        assertTrue(fake.received.isEmpty()) // nothing before the answer
        fake.socket.send("""{"authenticateResponse":{"result":"ok"},"id":"a","parentId":"${auth.s("id")}","type":"authenticateResponse"}""")
        val subscribe = json(fake.next())
        assertEquals("community-points-user-v1.5", subscribe.s("subscribe", "pubsub", "topic"))
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"${subscribe.s("subscribe", "id")}"},"result":"ok"},"parentId":"${subscribe.s("id")}","type":"subscribeResponse"}""")
        assertEquals(HermesEvent.Subscribed("community-points-user-v1.5"), withTimeout(10_000) { events.await() })
    }

    @Test fun `a bad web login leaves the socket working anonymously`() = runBlocking {
        val fake = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(fake).build())
        server.start()
        val client = hermes(token = "expired")

        val polls = scope.async { client.topic("polls.42").filterIsInstance<HermesEvent.Subscribed>().first() }
        val auth = json(fake.next())
        val own = scope.async { client.topic("community-points-user-v1.5", auth = true).first() }
        kotlinx.coroutines.delay(200) // registered before the answer
        // What Hermes answered to a made-up token on 2026-11-25:
        fake.socket.send("""{"authenticateResponse":{"result":"error","error":"bad token","errorCode":"AUTH002"},"id":"x","parentId":"${auth.s("id")}","type":"authenticateResponse"}""")
        assertEquals(HermesEvent.Refused("community-points-user-v1.5", "AUTH_FAILED"), withTimeout(10_000) { own.await() })
        val subscribe = json(fake.next())
        assertEquals("polls.42", subscribe.s("subscribe", "pubsub", "topic"))
        fake.socket.send("""{"subscribeResponse":{"subscription":{"id":"${subscribe.s("subscribe", "id")}"},"result":"ok"},"parentId":"${subscribe.s("id")}","type":"subscribeResponse"}""")
        assertEquals(HermesEvent.Subscribed("polls.42"), withTimeout(10_000) { polls.await() })
    }

    @Test fun `reconnects after the socket drops and subscribes again`() = runBlocking {
        val first = FakeHermes(fixture("hermes-welcome.json"))
        val second = FakeHermes(fixture("hermes-welcome.json"))
        server.enqueue(MockResponse.Builder().webSocketUpgrade(first).build())
        server.enqueue(MockResponse.Builder().webSocketUpgrade(second).build())
        server.start()
        val client = hermes()

        val job = scope.async { client.topic("hype-train-events-v1.42").filterIsInstance<HermesEvent.Subscribed>().take(2).toList() }
        val sub1 = json(first.next())
        first.socket.send("""{"subscribeResponse":{"subscription":{"id":"${sub1.s("subscribe", "id")}"},"result":"ok"},"parentId":"${sub1.s("id")}","type":"subscribeResponse"}""")
        first.socket.close(4000, "test")
        client.reconnectNow()
        val sub2 = json(second.next())
        assertEquals("hype-train-events-v1.42", sub2.s("subscribe", "pubsub", "topic"))
        second.socket.send("""{"subscribeResponse":{"subscription":{"id":"${sub2.s("subscribe", "id")}"},"result":"ok"},"parentId":"${sub2.s("id")}","type":"subscribeResponse"}""")
        assertEquals(2, withTimeout(15_000) { job.await() }.size)
        assertEquals(2, server.requestCount)
    }

    // ---- 7TV EventAPI ------------------------------------------------------------------------------------------

    @Test fun `7TV dispatches, as received`() {
        fun dispatch(name: String) = SevenTvEventApi.parseDispatch(json(fixture(name))["d"]!!.jsonObject)
        val created = dispatch("stv-emote-set-create.json").single() as SevenTvEvent.EmoteSetCreated
        assertEquals("NNYS 2025", created.name)
        val update = dispatch("stv-emote-set-update-pushed.json").single() as SevenTvEvent.EmoteSetChanged
        assertEquals(created.setId, update.setId)
        assertEquals("nnysClap", update.added.first().name)
        assertTrue(update.added.first().animated)
        assertTrue(update.added.first().urls.first().startsWith("https://cdn.7tv.app/emote/"))
        val entitled = dispatch("stv-entitlement-emote-set.json").single() as SevenTvEvent.Entitlement
        assertEquals(SevenTvEvent.Entitlement(true, "EMOTE_SET", created.setId, "754201843"), entitled)
        val paint = dispatch("stv-entitlement-paint.json").single() as SevenTvEvent.Entitlement
        assertEquals("PAINT", paint.kind)
    }

    @Test fun `7TV removals, renames and set switches (documented shape)`() {
        // ChangeMap as 7TV's EventAPI documents it (and Chatterino/FFZ read it).
        val emote = """{"id":"e1","name":"NEW","flags":0,"data":{"id":"e1","name":"OLD","animated":false,"flags":0,
            "host":{"url":"//cdn.7tv.app/emote/e1","files":[{"name":"1x.webp","width":28,"height":28}]}}}"""
        val change = SevenTvEventApi.parseDispatch(
            json(
                """{"type":"emote_set.update","body":{"id":"set1","actor":{"display_name":"Mod"},
                "pulled":[{"key":"emotes","index":3,"old_value":{"id":"e9","name":"Gone"}}],
                "updated":[{"key":"emotes","index":1,"old_value":{"id":"e1","name":"OLD"},"value":$emote}]}}""",
            ),
        ).single() as SevenTvEvent.EmoteSetChanged
        assertEquals(listOf("e9"), change.removed)
        assertEquals(listOf("NEW"), change.renamed.map { it.name })
        assertEquals("Mod", change.actor)
        val switched = SevenTvEventApi.parseDispatch(
            json(
                """{"type":"user.update","body":{"id":"stvuser","updated":[{"key":"connections","index":0,
                "value":[{"key":"emote_set","old_value":{"id":"a"},"value":{"id":"b"}}]}]}}""",
            ),
        )
        assertEquals(listOf(SevenTvEvent.ActiveSetSwitched("stvuser", "a", "b")), switched)
    }

    @Test fun `7TV subscribes after hello and again after a reconnect`() = runBlocking {
        val received = LinkedBlockingQueue<String>()
        val sockets = LinkedBlockingQueue<WebSocket>()
        repeat(2) {
            server.enqueue(
                MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        sockets += webSocket
                        webSocket.send(fixture("stv-hello.json"))
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        received += text
                    }
                }).build(),
            )
        }
        server.start()
        val api = SevenTvEventApi(OkHttpClient(), scope, url = server.url("/v3").toString().replace("http", "ws"))
        val subs = listOf(StvSubscription.emoteSet("set1")) + StvSubscription.channel("42")
        val first = scope.async { api.subscribe(subs).first() }
        val sent = (1..4).map { json(received.poll(10, TimeUnit.SECONDS) ?: error("no subscribe")) }
        assertTrue(sent.all { it["op"]!!.jsonPrimitive.content == "35" })
        assertEquals(setOf("emote_set.update", "emote_set.*", "entitlement.*", "cosmetic.*"), sent.map { it.s("d", "type") }.toSet())
        assertEquals("set1", sent.first { it.s("d", "type") == "emote_set.update" }.s("d", "condition", "object_id"))
        assertEquals("channel", sent.first { it.s("d", "type") == "entitlement.*" }.s("d", "condition", "ctx"))

        sockets.take().close(4000, "bye")
        api.reconnectNow()
        val again = (1..4).map { json(received.poll(15, TimeUnit.SECONDS) ?: error("no subscribe after reconnect")) }
        assertEquals(4, again.size)
        sockets.take().send(fixture("stv-emote-set-update-pushed.json"))
        assertTrue(withTimeout(10_000) { first.await() } is SevenTvEvent.EmoteSetChanged)
    }

    // ---- Live emote changes and personal emotes in RoomEmotes ----------------------------------------------------

    private fun e(name: String, id: String = name) = Emote(name, id, EmoteProvider.SevenTv, false, false, 28, 28, listOf("https://x/$id"))

    private fun message(user: String, text: String, room: String = "42") = ChatMessage(
        id = "m-$text", channelId = room, userId = user, login = "u", displayName = "U", color = "", badges = emptyList(),
        fragments = listOf(Fragment.Text(text)), text = text, messageType = "text", bits = 0, reply = null,
        sourceChannelId = null, timestamp = "2026-11-25T10:00:00Z",
    )

    private fun names(m: ChatMessage) = m.fragments.filterIsInstance<Fragment.ThirdPartyEmote>().map { it.emote.name }

    @Test fun `live 7TV changes reach the room, and personal emotes only their owner's messages`() = runBlocking {
        val source = object : EmoteSource {
            override val provider = EmoteProvider.SevenTv
            override suspend fun global() = emptyList<Emote>()
            override suspend fun channel(twitchUserId: String) = listOf(e("KEKW"), e("OLD", "r1"))
        }
        val rooms = RoomEmotes(EmoteRepository(listOf(source)), scope)
        rooms.setEnabled(setOf(EmoteProvider.SevenTv))
        rooms.load("42")
        assertEquals(listOf("KEKW", "OLD"), names(rooms.resolve(message("1", "KEKW OLD NEW"))))

        assertTrue(rooms.applyLive("42", EmoteProvider.SevenTv, added = listOf(e("Added")), removedIds = listOf("KEKW"), renamed = listOf(e("NEW", "r1"))))
        assertEquals(listOf("NEW", "Added"), names(rooms.resolve(message("1", "KEKW OLD NEW Added"))))
        assertFalse(rooms.applyLive("not-loaded", EmoteProvider.SevenTv, listOf(e("X")), emptyList()))

        val personal = EmoteIndex(listOf(EmoteSet(EmoteProvider.SevenTv, channel = true, emotes = listOf(e("Mine")))))
        rooms.personal = { userId -> if (userId == "7") personal else null }
        assertEquals(listOf("Mine", "Added"), names(rooms.resolve(message("7", "Mine Added"))))
        assertEquals(listOf("Added"), names(rooms.resolve(message("8", "Mine Added")))) // someone else typing it: just text
    }
}
