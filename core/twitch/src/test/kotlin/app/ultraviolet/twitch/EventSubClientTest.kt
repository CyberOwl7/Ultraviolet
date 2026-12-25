package app.ultraviolet.twitch

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.eventsub.ConnectionStatus
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.helix.HelixClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Runs the real EventSub flow against a local WebSocket + Helix server. */
class EventSubClientTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val created = CopyOnWriteArrayList<String>()
    private val allSubscribed = CountDownLatch(5)
    @Volatile private var serverSocket: WebSocket? = null

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    @Test
    fun `subscribes after welcome and delivers chat messages`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        serverSocket = webSocket
                        webSocket.send(Fixtures.welcome("s-1"))
                    }
                }).build()
                // Leaving deletes the subscriptions (EventSubClient frees the connection slot).
                request.url.encodedPath == "/helix/eventsub/subscriptions" && request.method == "DELETE" ->
                    MockResponse.Builder().code(204).build()
                // The leftover check on a new session: none here.
                request.url.encodedPath == "/helix/eventsub/subscriptions" && request.method == "GET" ->
                    MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
                request.url.encodedPath == "/helix/eventsub/subscriptions" -> {
                    val body = request.body!!.utf8()
                    val type = Regex("\"type\":\"([^\"]+)\"").find(body)!!.groupValues[1]
                    created += body
                    allSubscribed.countDown()
                    MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated(type)).build()
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        val chat = ChatRepository(eventSub, helix)

        val received = scope.async {
            chat.events("1971641", "2914196").filterIsInstance<ChatEvent.Message>().first()
        }
        assertTrue("subscriptions not created", allSubscribed.await(10, TimeUnit.SECONDS))
        assertTrue(created.all { it.contains("\"session_id\":\"s-1\"") && it.contains("\"broadcaster_user_id\":\"1971641\"") })

        serverSocket!!.send(Fixtures.chatMessageFrame(channelId = "999")) // another channel: must be ignored
        serverSocket!!.send(Fixtures.chatMessageFrame())
        val message = withTimeout(10_000) { received.await() }.message
        assertEquals("1971641", message.channelId)
        assertEquals("Hi chat Kappa @someone", message.text)
    }

    @Test
    fun `refused and already existing types count as answered on a running session`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(Fixtures.welcome("s-1"))
                    }
                }).build()
                request.method == "DELETE" -> MockResponse.Builder().code(204).build()
                request.method == "GET" -> MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
                else -> {
                    val type = Regex("\"type\":\"([^\"]+)\"").find(request.body!!.utf8())!!.groupValues[1]
                    when (type) {
                        "refused" -> MockResponse.Builder().code(403).body("""{"error":"Forbidden","status":403,"message":"no"}""").build()
                        "there" -> MockResponse.Builder().code(409).body("""{"error":"Conflict","status":409,"message":"exists"}""").build()
                        else -> MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated(type)).build()
                    }
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        fun spec(type: String) = SubscriptionSpec(type, "1", mapOf("broadcaster_user_id" to "1"))

        withTimeout(20_000) {
            // Keeps the session running.
            val connected = CompletableDeferred<Unit>()
            val first = scope.launch { eventSub.subscribe(listOf(spec("fine"))).collect { if (it == EventSubEvent.Subscribed) connected.complete(Unit) } }
            connected.await()
            suspend fun check() {
                val events = eventSub.subscribe(listOf(spec("fine"), spec("refused"), spec("there"))).take(2).toList()
                assertEquals("refused", (events[0] as EventSubEvent.Failed).spec.type)
                assertEquals(EventSubEvent.Subscribed, events[1])
            }
            check()
            // Refused for someone else already: said again.
            val refused = CompletableDeferred<Unit>()
            val other = scope.launch { eventSub.subscribe(listOf(spec("refused"))).collect { if (it is EventSubEvent.Failed) refused.complete(Unit) } }
            refused.await()
            check()
            other.cancel()
            first.cancel()
        }
    }

    @Test
    fun `a subscription still being created when Twitch moves the socket is asked for on the new session`() = runBlocking {
        val moved = CountDownLatch(1)
        val onNew = CompletableDeferred<String>()
        fun socket(onOpen: (WebSocket) -> Unit) = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = onOpen(webSocket)
        }).build()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/ws" -> socket { serverSocket = it; it.send(Fixtures.welcome("s-1")) }
                request.url.encodedPath == "/moved" -> socket { it.send(Fixtures.welcome("s-2")); moved.countDown() }
                request.method == "DELETE" -> MockResponse.Builder().code(204).build()
                request.method == "GET" -> MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
                else -> {
                    val body = request.body!!.utf8()
                    val type = Regex("\"type\":\"([^\"]+)\"").find(body)!!.groupValues[1]
                    if ("s-2" in body) onNew.complete(type) else {
                        val url = server.url("/moved").toString().replace("http", "ws")
                        serverSocket!!.send(
                            """{"metadata":{"message_id":"r","message_type":"session_reconnect","message_timestamp":"2026-11-23T10:00:05Z"},
                               "payload":{"session":{"id":"s-1","status":"reconnecting","reconnect_url":"$url"}}}""",
                        )
                        moved.await(5, TimeUnit.SECONDS)
                        Thread.sleep(300) // the new session's welcome is read meanwhile
                    }
                    MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated(type)).build()
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        val job = scope.launch { eventSub.subscribe(listOf(SubscriptionSpec("late", "1", mapOf("broadcaster_user_id" to "1")))).collect {} }
        assertEquals("late", withTimeout(15_000) { onNew.await() })
        job.cancel()
    }

    @Test
    fun `a subscription Twitch's server failed on is asked for again`() = runBlocking {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(Fixtures.welcome("s-1"))
                    }
                }).build()
                request.method == "DELETE" -> MockResponse.Builder().code(204).build()
                request.method == "GET" -> MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
                asked.incrementAndGet() == 1 -> MockResponse.Builder().code(503).body("""{"error":"Service Unavailable","status":503,"message":""}""").build()
                else -> MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated("t")).build()
            }
        }
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        val first = withTimeout(20_000) { eventSub.subscribe(listOf(SubscriptionSpec("t", "1", mapOf("broadcaster_user_id" to "1")))).first() }
        assertEquals(EventSubEvent.Subscribed, first)
        assertEquals(2, asked.get())
    }

    /** The first [count] events of a chat for which Twitch refuses [refused]. */
    private suspend fun chatWithout(refused: Set<String>, count: Int): List<ChatEvent> {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.url.encodedPath == "/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(Fixtures.welcome("s-1"))
                    }
                }).build()
                request.method == "DELETE" -> MockResponse.Builder().code(204).build()
                request.method == "GET" -> MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
                else -> {
                    val type = Regex("\"type\":\"([^\"]+)\"").find(request.body!!.utf8())!!.groupValues[1]
                    if (type in refused) MockResponse.Builder().code(403).body("""{"error":"Forbidden","status":403,"message":"no"}""").build()
                    else MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated(type)).build()
                }
            }
        }
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        return withTimeout(20_000) { ChatRepository(eventSub, helix).events("1", "2").take(count).toList() }
    }

    @Test
    fun `chat says when Twitch refuses its subs and raids`() = runBlocking {
        val events = chatWithout(setOf("channel.chat.notification"), 2)
        assertEquals(ChatEvent.Connected, events[0])
        assertTrue((events[1] as ChatEvent.Problem).text.startsWith("Subs, raids and announcements"))
    }

    @Test
    fun `chat refused altogether only says that, as IRC takes over`() = runBlocking {
        val events = chatWithout(setOf("channel.chat.notification", "channel.chat.message"), 2)
        assertNotNull((events[0] as ChatEvent.Problem).refusal)
        assertEquals(ChatEvent.Connected, events[1])
    }

    /** A server whose answers to new subscriptions wait for [gate]; [waiting] counts those asked for, [deleted] the ones ended. */
    private fun gatedServer(gate: CountDownLatch, waiting: CountDownLatch, deleted: CountDownLatch) = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse = when {
            request.url.encodedPath == "/ws" -> MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(Fixtures.welcome("s-1"))
                }
            }).build()
            request.method == "DELETE" -> MockResponse.Builder().code(204).build().also { deleted.countDown() }
            request.method == "GET" -> MockResponse.Builder().code(200).body("""{"data":[],"pagination":{}}""").build()
            else -> {
                val type = Regex("\"type\":\"([^\"]+)\"").find(request.body!!.utf8())!!.groupValues[1]
                if (type != "first") {
                    waiting.countDown()
                    gate.await(10, TimeUnit.SECONDS)
                }
                MockResponse.Builder().code(202).body(Fixtures.subscriptionCreated(type)).build()
            }
        }
    }

    @Test
    fun `subscriptions are created side by side, and a collector leaving meanwhile leaves nothing behind`() = runBlocking {
        val gate = CountDownLatch(1)
        val waiting = CountDownLatch(3)
        val deleted = CountDownLatch(4) // the first one, and the three under way
        server.dispatcher = gatedServer(gate, waiting, deleted)
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        fun spec(type: String) = SubscriptionSpec(type, "1", mapOf("broadcaster_user_id" to "1"))

        withTimeout(20_000) {
            val connected = CompletableDeferred<Unit>()
            val first = scope.launch { eventSub.subscribe(listOf(spec("first"))).collect { if (it == EventSubEvent.Subscribed) connected.complete(Unit) } }
            connected.await()
            val leaving = scope.launch { eventSub.subscribe(listOf("a", "b", "c", "d").map(::spec)).collect {} }
            assertTrue("not asked for at once", waiting.await(5, TimeUnit.SECONDS))
            leaving.cancelAndJoin()
            gate.countDown()
            first.cancelAndJoin()
            // Nobody listens any more: the connection closes, and what was created is deleted.
            eventSub.status.first { it == ConnectionStatus.Idle }
            assertTrue("subscriptions left behind", deleted.await(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `a collector sharing subscriptions still being created hears they are there, also when the first one left`() = runBlocking {
        val gate = CountDownLatch(1)
        val waiting = CountDownLatch(1)
        server.dispatcher = gatedServer(gate, waiting, CountDownLatch(1))
        server.start()
        val http = OkHttpClient()
        val helix = HelixClient(http, "client", Fixtures.FakeTokens(), server.url("/helix").toString())
        val eventSub = EventSubClient(http, helix, scope, server.url("/ws").toString().replace("http", "ws"))
        fun spec(type: String) = SubscriptionSpec(type, "1", mapOf("broadcaster_user_id" to "1"))

        withTimeout(20_000) {
            val connected = CompletableDeferred<Unit>()
            val first = scope.launch { eventSub.subscribe(listOf(spec("first"))).collect { if (it == EventSubEvent.Subscribed) connected.complete(Unit) } }
            connected.await()
            // The same chat opened again before it was connected: the new screen shares what the old one asked for.
            val old = scope.launch { eventSub.subscribe(listOf(spec("a"))).collect {} }
            assertTrue("not asked for", waiting.await(5, TimeUnit.SECONDS))
            val told = CopyOnWriteArrayList<EventSubEvent>()
            val again = scope.launch { eventSub.subscribe(listOf(spec("a"))).collect { told += it } }
            delay(300)
            old.cancelAndJoin()
            gate.countDown()
            while (told.isEmpty()) delay(20)
            delay(200)
            assertEquals(listOf<EventSubEvent>(EventSubEvent.Subscribed), told.toList())
            again.cancelAndJoin()
            first.cancelAndJoin()
        }
    }
}
