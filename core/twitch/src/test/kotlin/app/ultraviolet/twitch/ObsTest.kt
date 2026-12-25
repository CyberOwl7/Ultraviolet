package app.ultraviolet.twitch

import app.ultraviolet.twitch.obs.ObsAuth
import app.ultraviolet.twitch.obs.ObsClient
import app.ultraviolet.twitch.obs.ObsConfig
import app.ultraviolet.twitch.obs.ObsEvent
import app.ultraviolet.twitch.obs.ObsRecordStatus
import app.ultraviolet.twitch.obs.ObsRequestException
import app.ultraviolet.twitch.obs.ObsStats
import app.ultraviolet.twitch.obs.ObsStreamStatus
import app.ultraviolet.twitch.obs.StreamHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ObsAuthTest {
    @Test
    fun `authentication string matches the protocol's recipe`() {
        // The salt and challenge from the obs-websocket protocol doc, password "supersecretpassword";
        // expected value computed independently: base64(sha256(base64(sha256(password + salt)) + challenge)).
        assertEquals(
            "1Ct943GAT+6YQUUX47Ia/ncufilbe6+oD6lY+5kaCu4=",
            ObsAuth.authentication(
                "supersecretpassword",
                salt = "lM1GncleQOaCu9lT1yeUZhFYnqhsLLP1G5lAGo3ixaI=",
                challenge = "+IxH4CnCiqpX1rM9scsNynZzbOe4KhDeYcTNS3PDaeY=",
            ),
        )
    }

    @Test
    fun `reads an address as it is typed or pasted`() {
        assertEquals("192.168.1.5" to 4455, ObsConfig.parseAddress(" ws://192.168.1.5:4455/ "))
        assertEquals("gaming.local" to null, ObsConfig.parseAddress("gaming.local"))
        assertEquals("fe80::1" to 4456, ObsConfig.parseAddress("[fe80::1]:4456"))
        assertEquals("fe80::1" to null, ObsConfig.parseAddress("[fe80::1]"))
        assertEquals("fd7a:115c:a1e0::1" to null, ObsConfig.parseAddress("fd7a:115c:a1e0::1"))
    }

    @Test
    fun `recognises home network and tailscale hosts`() {
        listOf("192.168.1.20", "10.0.0.5", "172.20.1.1", "100.101.102.103", "127.0.0.1", "obs-pc", "gaming.local",
            "desktop.tail1234.ts.net", "fd7a:115c:a1e0::1", "[fe80::1]").forEach { assertTrue(it, ObsAuth.isLocalHost(it)) }
        listOf("8.8.8.8", "100.128.0.1", "obs.example.com", "2001:4860:4860::8888", "").forEach { assertFalse(it, ObsAuth.isLocalHost(it)) }
    }

    @Test
    fun `brackets ipv6 hosts in the url`() {
        assertEquals("ws://192.168.1.2:4455", ObsConfig("192.168.1.2").url)
        assertEquals("ws://[fd7a::1]:4456", ObsConfig("fd7a::1", 4456).url)
    }
}

class ObsEventTest {
    private fun event(type: String, data: String) =
        ObsClient.parseEvent(kotlinx.serialization.json.Json.parseToJsonElement("""{"eventType":"$type","eventIntent":1,"eventData":$data}""").jsonObject)

    @Test
    fun `studio mode, transitions, sources, replay buffer and volume events`() {
        assertEquals(ObsEvent.StudioModeChanged(true), event("StudioModeStateChanged", """{"studioModeEnabled":true}"""))
        assertEquals(ObsEvent.PreviewSceneChanged("BRB"), event("CurrentPreviewSceneChanged", """{"sceneName":"BRB","sceneUuid":"u"}"""))
        assertEquals(ObsEvent.TransitionChanged("Fade"), event("CurrentSceneTransitionChanged", """{"transitionName":"Fade","transitionUuid":"t"}"""))
        assertEquals(ObsEvent.TransitionDurationChanged(500), event("CurrentSceneTransitionDurationChanged", """{"transitionDuration":500}"""))
        assertEquals(
            ObsEvent.SceneItemEnabledChanged("Gaming", 7, false),
            event("SceneItemEnableStateChanged", """{"sceneName":"Gaming","sceneUuid":"u","sceneItemId":7,"sceneItemEnabled":false}"""),
        )
        assertEquals(ObsEvent.SceneItemsChanged("Gaming"), event("SceneItemRemoved", """{"sceneName":"Gaming","sourceName":"Cam","sceneItemId":3}"""))
        assertEquals(ObsEvent.ReplayBufferStateChanged(true), event("ReplayBufferStateChanged", """{"outputActive":true,"outputState":"OBS_WEBSOCKET_OUTPUT_STARTED"}"""))
        assertEquals(ObsEvent.ReplaySaved("C:/Videos/Replay.mkv"), event("ReplayBufferSaved", """{"savedReplayPath":"C:/Videos/Replay.mkv"}"""))
        assertEquals(ObsEvent.InputVolumeChanged("Mic", -6.0), event("InputVolumeChanged", """{"inputName":"Mic","inputUuid":"i","inputVolumeMul":0.5,"inputVolumeDb":-6.0}"""))
    }
}

class StreamHealthTest {
    private fun sample(bytes: Long, durationMs: Long, at: Long, active: Boolean = true) = StreamHealth.Sample(
        ObsStreamStatus(active = active, bytes = bytes, durationMs = durationMs, skippedFrames = 30, totalFrames = 3000),
        ObsStats(cpuUsage = 12.5, activeFps = 60.0, renderSkippedFrames = 6, renderTotalFrames = 6000, outputSkippedFrames = 0, outputTotalFrames = 6000),
        at,
    )

    @Test
    fun `bitrate from byte deltas over OBS's own duration`() {
        // 1.5 MB in 2 s of output = 6000 kbit/s, even though the requests took 2.5 s of wall clock.
        val h = StreamHealth.of(sample(10_000_000, 60_000, 0), sample(11_500_000, 62_000, 2_500))
        assertEquals(6000, h.bitrateKbps)
        assertEquals(1.0, h.droppedFramesPercent, 1e-9)
        assertEquals(0.1, h.renderLagPercent, 1e-9)
        assertEquals(0.0, h.skippedFramesPercent, 1e-9)
    }

    @Test
    fun `no bitrate without a previous sample, when offline or after a restart`() {
        assertNull(StreamHealth.of(null, sample(1000, 1000, 0)).bitrateKbps)
        assertNull(StreamHealth.bitrate(sample(1000, 1000, 0, active = false), sample(2000, 2000, 1000)))
        assertNull(StreamHealth.bitrate(sample(5_000_000, 10_000, 0), sample(1000, 500, 2000)))
        // No duration from OBS: falls back to the wall clock.
        assertEquals(4000, StreamHealth.bitrate(sample(0, 0, 0), sample(1_000_000, 0, 2000)))
    }
}

/** Runs [ObsClient] against a fake obs-websocket server. */
class ObsClientTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val fromClient = LinkedBlockingQueue<JsonObject>()
    @Volatile private var serverSocket: WebSocket? = null

    @After fun tearDown() {
        scope.cancel()
        server.close()
    }

    private val hello = """{"op":0,"d":{"obsStudioVersion":"30.2.2","obsWebSocketVersion":"5.5.2","rpcVersion":1,
        "authentication":{"challenge":"+IxH4CnCiqpX1rM9scsNynZzbOe4KhDeYcTNS3PDaeY=","salt":"lM1GncleQOaCu9lT1yeUZhFYnqhsLLP1G5lAGo3ixaI="}}}"""

    /** A server that checks the password like OBS does and answers requests from [answer]. */
    private fun fakeObs(answer: (type: String, id: String) -> String?) {
        val expected = ObsAuth.authentication(
            "supersecretpassword",
            "lM1GncleQOaCu9lT1yeUZhFYnqhsLLP1G5lAGo3ixaI=",
            "+IxH4CnCiqpX1rM9scsNynZzbOe4KhDeYcTNS3PDaeY=",
        )
        repeat(3) { // the client may reconnect
            server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    serverSocket = webSocket
                    webSocket.send(hello)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    val msg = TwitchJson.parseToJsonElement(text).jsonObject
                    fromClient += msg
                    val d = msg["d"]!!.jsonObject
                    when (msg["op"]!!.jsonPrimitive.int) {
                        1 -> if (d["authentication"]?.jsonPrimitive?.content == expected) {
                            webSocket.send("""{"op":2,"d":{"negotiatedRpcVersion":1}}""")
                        } else {
                            webSocket.close(4009, "Authentication failed.")
                        }
                        6 -> {
                            val type = d["requestType"]!!.jsonPrimitive.content
                            val id = d["requestId"]!!.jsonPrimitive.content
                            answer(type, id)?.let { webSocket.send(it) }
                        }
                    }
                }
            }).build())
        }
        server.start()
    }

    private fun ok(type: String, id: String, data: String) =
        """{"op":7,"d":{"requestType":"$type","requestId":"$id","requestStatus":{"result":true,"code":100},"responseData":$data}}"""

    private fun ObsClient.awaitConnected() = runBlocking {
        withTimeout(10_000) { state.first { it is ObsClient.State.Connected || it is ObsClient.State.Failed } }
    }

    @Test
    fun `identifies with the password, then requests, responses and events`() = runBlocking {
        fakeObs { type, id ->
            when (type) {
                "GetSceneList" -> ok(type, id, """{"currentProgramSceneName":"Gaming","currentProgramSceneUuid":"u2","currentPreviewSceneName":null,
                    "scenes":[{"sceneIndex":0,"sceneName":"BRB","sceneUuid":"u0"},{"sceneIndex":1,"sceneName":"Gaming","sceneUuid":"u2"},{"sceneIndex":2,"sceneName":"Starting","sceneUuid":"u1"}]}""")
                "GetStreamStatus" -> ok(type, id, """{"outputActive":true,"outputReconnecting":false,"outputTimecode":"01:02:03.000",
                    "outputDuration":3723000,"outputCongestion":0.0,"outputBytes":123456789,"outputSkippedFrames":12,"outputTotalFrames":223380}""")
                "GetRecordStatus" -> ok(type, id, """{"outputActive":false,"outputPaused":false,"outputTimecode":"00:00:00.000","outputDuration":0,"outputBytes":0}""")
                "SetCurrentProgramScene" ->
                    """{"op":7,"d":{"requestType":"$type","requestId":"$id","requestStatus":{"result":false,"code":600,"comment":"No source was found by the name of `Nope`."}}}"""
                else -> null // never answered: times out
            }
        }
        val obs = ObsClient(OkHttpClient(), scope, requestTimeoutMs = 1_500)
        obs.connect(ObsConfig(server.hostName, server.port, "supersecretpassword"))
        val connected = obs.awaitConnected() as ObsClient.State.Connected
        assertEquals("30.2.2", connected.obsVersion)

        val identify = fromClient.poll(5, TimeUnit.SECONDS)!!
        assertEquals(1, identify["op"]!!.jsonPrimitive.int)
        assertEquals("1Ct943GAT+6YQUUX47Ia/ncufilbe6+oD6lY+5kaCu4=", identify["d"]!!.jsonObject["authentication"]!!.jsonPrimitive.content)
        assertEquals(ObsClient.EVENT_SUBSCRIPTIONS, identify["d"]!!.jsonObject["eventSubscriptions"]!!.jsonPrimitive.int)

        val scenes = obs.getSceneList()
        assertEquals("Gaming", scenes.current)
        assertEquals(listOf("Starting", "Gaming", "BRB"), scenes.scenes.map { it.name }) // OBS's top-to-bottom order

        val stream = obs.getStreamStatus()
        assertTrue(stream.active)
        assertEquals(123456789L, stream.bytes)
        assertEquals(ObsRecordStatus(active = false, timecode = "00:00:00.000"), obs.getRecordStatus())

        val refused = runCatching { obs.setCurrentProgramScene("Nope") }.exceptionOrNull() as ObsRequestException
        assertEquals(600, refused.code)

        val unanswered = runCatching { obs.call("StopStream") }.exceptionOrNull()
        assertTrue("$unanswered", unanswered is app.ultraviolet.twitch.obs.ObsNotConnectedException)

        // Subscribed before the events are sent (UNDISPATCHED): events has no replay, so a listener that starts late
        // (a busy machine) misses them and the test times out.
        val event = scope.async(start = CoroutineStart.UNDISPATCHED) { obs.events.first { it !is ObsEvent.Other } }
        serverSocket!!.send("""{"op":5,"d":{"eventType":"VendorEvent","eventIntent":512,"eventData":{}}}""")
        serverSocket!!.send("""{"op":5,"d":{"eventType":"CurrentProgramSceneChanged","eventIntent":4,"eventData":{"sceneName":"BRB","sceneUuid":"u0"}}}""")
        assertEquals(ObsEvent.SceneChanged("BRB"), withTimeout(5_000) { event.await() })

        val muted = scope.async(start = CoroutineStart.UNDISPATCHED) { obs.events.first { it is ObsEvent.InputMuteChanged } }
        serverSocket!!.send("""{"op":5,"d":{"eventType":"InputMuteStateChanged","eventIntent":8,"eventData":{"inputName":"Mic/Aux","inputUuid":"a","inputMuted":true}}}""")
        assertEquals(ObsEvent.InputMuteChanged("Mic/Aux", true), withTimeout(5_000) { muted.await() })

        obs.disconnect()
        assertEquals(ObsClient.State.Disconnected, obs.state.value)
    }

    @Test
    fun `audio inputs are the ones with a mute state`() = runBlocking {
        fakeObs { type, id ->
            when (type) {
                "GetInputList" -> ok(type, id, """{"inputs":[{"inputName":"Mic/Aux","inputUuid":"a","inputKind":"wasapi_input_capture"},
                    {"inputName":"Game Capture","inputUuid":"b","inputKind":"game_capture"}]}""")
                // Asked only for the inputs with audio (after their mute state).
                "GetInputVolume" -> ok(type, id, """{"inputVolumeMul":0.5,"inputVolumeDb":-6.0}""")
                else -> null
            }
        }
        // GetInputMute depends on the input's name, so it's answered here: only the microphone has audio.
        val obs = ObsClient(OkHttpClient(), scope, requestTimeoutMs = 3_000)
        obs.connect(ObsConfig(server.hostName, server.port, "supersecretpassword"))
        assertTrue(obs.awaitConnected() is ObsClient.State.Connected)
        val responder = scope.async {
            repeat(2) {
                val req = generateSequence { fromClient.poll(5, TimeUnit.SECONDS) }.first { it["op"]!!.jsonPrimitive.int == 6 &&
                    it["d"]!!.jsonObject["requestType"]!!.jsonPrimitive.content == "GetInputMute" }["d"]!!.jsonObject
                val id = req["requestId"]!!.jsonPrimitive.content
                val name = req["requestData"]!!.jsonObject["inputName"]!!.jsonPrimitive.content
                serverSocket!!.send(
                    if (name == "Mic/Aux") ok("GetInputMute", id, """{"inputMuted":true}""")
                    else """{"op":7,"d":{"requestType":"GetInputMute","requestId":"$id","requestStatus":{"result":false,"code":604}}}""",
                )
            }
        }
        val inputs = obs.getAudioInputs()
        responder.await()
        assertEquals(listOf("Mic/Aux"), inputs.map { it.name })
        assertTrue(inputs.single().muted)
        assertEquals(-6.0, inputs.single().volumeDb!!, 1e-9)
        obs.disconnect()
    }

    @Test
    fun `wrong password stops instead of retrying`() {
        fakeObs { _, _ -> null }
        val obs = ObsClient(OkHttpClient(), scope)
        obs.connect(ObsConfig(server.hostName, server.port, "wrong"))
        val state = obs.awaitConnected()
        assertTrue("$state", state is ObsClient.State.Failed && state.reason == ObsClient.State.Reason.AUTH_FAILED)
        obs.disconnect()
    }

    @Test
    fun `reconnects after the connection drops`() = runBlocking {
        fakeObs { _, _ -> null }
        val obs = ObsClient(OkHttpClient(), scope, backoffSeconds = intArrayOf(1))
        obs.connect(ObsConfig(server.hostName, server.port, "supersecretpassword"))
        assertTrue(obs.awaitConnected() is ObsClient.State.Connected)
        val first = serverSocket!!
        first.close(1001, "OBS is closing")
        withTimeout(10_000) { obs.state.first { it is ObsClient.State.Waiting } }
        withTimeout(10_000) { obs.state.first { it is ObsClient.State.Connected } }
        assertTrue(serverSocket !== first)
        obs.disconnect()
    }
}
