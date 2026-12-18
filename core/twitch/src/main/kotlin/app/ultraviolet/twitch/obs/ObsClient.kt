package app.ultraviolet.twitch.obs

import app.ultraviolet.twitch.live.LIVE_BACKOFF_SECONDS
import app.ultraviolet.twitch.live.Reconnector
import app.ultraviolet.twitch.live.TextSocket
import app.ultraviolet.twitch.live.arr
import app.ultraviolet.twitch.live.bool
import app.ultraviolet.twitch.live.int
import app.ultraviolet.twitch.live.long
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * A remote control for OBS Studio 28+ over obs-websocket v5 (JSON over a plain `ws://` WebSocket):
 * https://github.com/obsproject/obs-websocket/blob/master/docs/generated/protocol.md
 *
 * Handshake: the server sends Hello (op 0), possibly with an authentication challenge; we answer Identify (op 1)
 * with [ObsAuth.authentication] and the event categories we want; the server confirms with Identified (op 2).
 * Requests (op 6) carry a requestId that the RequestResponse (op 7) echoes, so several can be in flight; each one
 * times out after [requestTimeoutMs]. Events (op 5) come out of [events].
 *
 * After [connect] the client keeps the connection up: when it drops (OBS closed, Wi-Fi gone) it retries with
 * backoff until [disconnect]. A wrong password or an incompatible obs-websocket stops retrying ([State.Failed]).
 * WebSocket pings every 10 s notice a dead link (e.g. the phone left the Wi-Fi) without waiting for TCP.
 */
class ObsClient(
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val requestTimeoutMs: Long = 10_000,
    private val backoffSeconds: IntArray = LIVE_BACKOFF_SECONDS,
) {
    private val http = http.newBuilder()
        .pingInterval(10, TimeUnit.SECONDS)
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // idle is normal; the pings detect dead links
        .build()

    sealed interface State {
        data object Disconnected : State
        data class Connecting(val config: ObsConfig) : State
        data class Connected(val config: ObsConfig, val obsVersion: String, val webSocketVersion: String) : State
        data class Waiting(val config: ObsConfig, val retryInSeconds: Int, val reason: String) : State
        /** Retrying won't help: wrong password, or a server speaking another protocol version. */
        data class Failed(val config: ObsConfig, val reason: Reason, val detail: String) : State

        enum class Reason { AUTH_FAILED, UNSUPPORTED }
    }

    private val _state = MutableStateFlow<State>(State.Disconnected)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ObsEvent>(extraBufferCapacity = 256)
    val events: SharedFlow<ObsEvent> = _events.asSharedFlow()

    private var loop: Job? = null
    /** Bumped by connect/disconnect so a cancelled loop that is still finishing can't overwrite [state]. */
    @Volatile private var generation = 0
    @Volatile private var active: TextSocket? = null
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()

    /** Connects (replacing any current connection) and keeps reconnecting until [disconnect]. */
    @Synchronized
    fun connect(config: ObsConfig) {
        loop?.cancel()
        val gen = ++generation
        _state.value = State.Connecting(config)
        loop = scope.launch { connectionLoop(config, gen) }
    }

    @Synchronized
    fun disconnect() {
        loop?.cancel()
        loop = null
        generation++
        active?.close()
        active = null
        failPending("Disconnected")
        _state.value = State.Disconnected
    }

    // ---- Requests ----------------------------------------------------------------------------------------------

    /**
     * Sends a request and returns its responseData (empty when there is none). Throws [ObsRequestException] when
     * OBS refuses it and [ObsNotConnectedException] without a connection or when it closes before the answer.
     */
    suspend fun call(requestType: String, data: JsonObject? = null): JsonObject {
        val socket = active ?: throw ObsNotConnectedException()
        val id = UUID.randomUUID().toString()
        val answer = CompletableDeferred<JsonObject>()
        pending[id] = answer
        try {
            val message = buildJsonObject {
                put("op", OP_REQUEST)
                put("d", buildJsonObject {
                    put("requestType", requestType)
                    put("requestId", id)
                    data?.let { put("requestData", it) }
                })
            }
            if (!socket.send(message.toString())) throw ObsNotConnectedException()
            val response = try {
                withTimeout(requestTimeoutMs) { answer.await() }
            } catch (e: TimeoutCancellationException) {
                throw ObsNotConnectedException("OBS didn't answer $requestType")
            }
            val status = response["requestStatus"]?.jsonObject ?: JsonObject(emptyMap())
            if (status.bool("result") != true) {
                throw ObsRequestException(requestType, status.int("code") ?: 0, status.str("comment"))
            }
            return response["responseData"] as? JsonObject ?: JsonObject(emptyMap())
        } finally {
            pending.remove(id)
        }
    }

    suspend fun getSceneList(): ObsSceneList {
        val d = call("GetSceneList")
        // obs-websocket lists scenes bottom-up (sceneIndex 0 is the last one in OBS's Scenes dock).
        val scenes = d.arr("scenes").mapNotNull { it as? JsonObject }
            .sortedByDescending { it.int("sceneIndex") ?: 0 }
            .map { ObsScene(it.str("sceneName") ?: "", it.str("sceneUuid") ?: "") }
        return ObsSceneList(d.str("currentProgramSceneName"), scenes)
    }

    suspend fun setCurrentProgramScene(sceneName: String) {
        call("SetCurrentProgramScene", buildJsonObject { put("sceneName", sceneName) })
    }

    suspend fun getStreamStatus(): ObsStreamStatus {
        val d = call("GetStreamStatus")
        return ObsStreamStatus(
            active = d.bool("outputActive") ?: false,
            reconnecting = d.bool("outputReconnecting") ?: false,
            timecode = d.str("outputTimecode") ?: "",
            durationMs = d.long("outputDuration") ?: 0,
            congestion = d.double("outputCongestion") ?: 0.0,
            bytes = d.long("outputBytes") ?: 0,
            skippedFrames = d.long("outputSkippedFrames") ?: 0,
            totalFrames = d.long("outputTotalFrames") ?: 0,
        )
    }

    suspend fun startStream() { call("StartStream") }
    suspend fun stopStream() { call("StopStream") }

    suspend fun getRecordStatus(): ObsRecordStatus {
        val d = call("GetRecordStatus")
        return ObsRecordStatus(
            active = d.bool("outputActive") ?: false,
            paused = d.bool("outputPaused") ?: false,
            timecode = d.str("outputTimecode") ?: "",
            durationMs = d.long("outputDuration") ?: 0,
            bytes = d.long("outputBytes") ?: 0,
        )
    }

    suspend fun startRecord() { call("StartRecord") }

    /** Returns the saved file's path. */
    suspend fun stopRecord(): String? = call("StopRecord").str("outputPath")

    suspend fun getStats(): ObsStats {
        val d = call("GetStats")
        return ObsStats(
            cpuUsage = d.double("cpuUsage") ?: 0.0,
            memoryUsageMb = d.double("memoryUsage") ?: 0.0,
            activeFps = d.double("activeFps") ?: 0.0,
            averageFrameRenderTimeMs = d.double("averageFrameRenderTime") ?: 0.0,
            renderSkippedFrames = d.long("renderSkippedFrames") ?: 0,
            renderTotalFrames = d.long("renderTotalFrames") ?: 0,
            outputSkippedFrames = d.long("outputSkippedFrames") ?: 0,
            outputTotalFrames = d.long("outputTotalFrames") ?: 0,
        )
    }

    suspend fun getInputMute(inputName: String): Boolean =
        call("GetInputMute", buildJsonObject { put("inputName", inputName) }).bool("inputMuted") ?: false

    /** Returns the new mute state. */
    suspend fun toggleInputMute(inputName: String): Boolean =
        call("ToggleInputMute", buildJsonObject { put("inputName", inputName) }).bool("inputMuted") ?: false

    /**
     * The inputs that have audio, with their mute state. GetInputList doesn't say which inputs have audio, so this
     * asks each one for its mute state; OBS refuses that for video-only inputs, which are left out.
     */
    suspend fun getAudioInputs(): List<ObsInput> {
        val inputs = call("GetInputList").arr("inputs").mapNotNull { it as? JsonObject }
        return coroutineScope {
            inputs.map { input ->
                async {
                    val name = input.str("inputName") ?: return@async null
                    val muted = try {
                        getInputMute(name)
                    } catch (_: ObsRequestException) {
                        return@async null
                    }
                    ObsInput(name, input.str("inputUuid") ?: "", input.str("inputKind") ?: "", muted, getInputVolumeDb(name))
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** An input's volume in dB (OBS: -100 is silent, 0 is unchanged, up to +26), or null when it has none. */
    suspend fun getInputVolumeDb(inputName: String): Double? =
        try {
            call("GetInputVolume", buildJsonObject { put("inputName", inputName) }).double("inputVolumeDb")
        } catch (_: ObsRequestException) {
            null
        }

    suspend fun setInputVolumeDb(inputName: String, db: Double) {
        call("SetInputVolume", buildJsonObject {
            put("inputName", inputName)
            put("inputVolumeDb", db.coerceIn(MIN_VOLUME_DB, MAX_VOLUME_DB))
        })
    }

    // ---- Studio mode -------------------------------------------------------------------------------------------

    suspend fun getStudioModeEnabled(): Boolean = call("GetStudioModeEnabled").bool("studioModeEnabled") ?: false

    suspend fun setStudioModeEnabled(on: Boolean) {
        call("SetStudioModeEnabled", buildJsonObject { put("studioModeEnabled", on) })
    }

    /** The preview scene; null outside studio mode (OBS refuses the request then). */
    suspend fun getCurrentPreviewScene(): String? =
        try {
            call("GetCurrentPreviewScene").let { it.str("sceneName") ?: it.str("currentPreviewSceneName") }
        } catch (_: ObsRequestException) {
            null
        }

    suspend fun setCurrentPreviewScene(sceneName: String) {
        call("SetCurrentPreviewScene", buildJsonObject { put("sceneName", sceneName) })
    }

    /** Studio mode: the preview goes live with the current transition. */
    suspend fun triggerStudioModeTransition() { call("TriggerStudioModeTransition") }

    // ---- Transitions -------------------------------------------------------------------------------------------

    suspend fun getTransitions(): ObsTransitions = coroutineScope {
        val currentRead = async {
            try {
                call("GetCurrentSceneTransition")
            } catch (_: ObsRequestException) {
                JsonObject(emptyMap())
            }
        }
        val list = call("GetSceneTransitionList")
        val current = currentRead.await()
        ObsTransitions(
            current = list.str("currentSceneTransitionName") ?: current.str("transitionName"),
            durationMs = current.int("transitionDuration"),
            fixed = current.bool("transitionFixed") ?: false,
            transitions = list.arr("transitions").mapNotNull { it as? JsonObject }.mapNotNull { t ->
                val name = t.str("transitionName") ?: return@mapNotNull null
                ObsTransition(name, t.str("transitionKind") ?: "", t.bool("transitionFixed") ?: false)
            },
        )
    }

    suspend fun setCurrentTransition(name: String) {
        call("SetCurrentSceneTransition", buildJsonObject { put("transitionName", name) })
    }

    /** [ms] is kept within OBS's 50 ms to 20 s. */
    suspend fun setTransitionDuration(ms: Int) {
        call("SetCurrentSceneTransitionDuration", buildJsonObject { put("transitionDuration", ms.coerceIn(MIN_TRANSITION_MS, MAX_TRANSITION_MS)) })
    }

    // ---- Scene items (sources in a scene) ----------------------------------------------------------------------

    /** [sceneName]'s sources, top of OBS's Sources dock first. */
    suspend fun getSceneItems(sceneName: String): List<ObsSceneItem> =
        call("GetSceneItemList", buildJsonObject { put("sceneName", sceneName) }).arr("sceneItems")
            .mapNotNull { it as? JsonObject }
            .mapNotNull { i ->
                val id = i.int("sceneItemId") ?: return@mapNotNull null
                ObsSceneItem(id, i.str("sourceName") ?: "", i.bool("sceneItemEnabled") ?: true, i.int("sceneItemIndex") ?: 0, i.bool("isGroup") == true)
            }
            // obs-websocket counts the index from the bottom, as for scenes.
            .sortedByDescending { it.index }

    suspend fun setSceneItemEnabled(sceneName: String, itemId: Int, enabled: Boolean) {
        call("SetSceneItemEnabled", buildJsonObject {
            put("sceneName", sceneName)
            put("sceneItemId", itemId)
            put("sceneItemEnabled", enabled)
        })
    }

    // ---- Replay buffer -----------------------------------------------------------------------------------------

    /** Whether the replay buffer runs; null when OBS has none (it isn't turned on in OBS's output settings). */
    suspend fun getReplayBufferActive(): Boolean? =
        try {
            call("GetReplayBufferStatus").bool("outputActive") ?: false
        } catch (_: ObsRequestException) {
            null
        }

    suspend fun startReplayBuffer() { call("StartReplayBuffer") }
    suspend fun stopReplayBuffer() { call("StopReplayBuffer") }

    /** Saves the last seconds the buffer holds; OBS then reports the file ([ObsEvent.ReplaySaved]). */
    suspend fun saveReplayBuffer() { call("SaveReplayBuffer") }

    // ---- Connection --------------------------------------------------------------------------------------------

    private sealed interface Outcome {
        data class Lost(val reason: String) : Outcome
        data class Fatal(val reason: State.Reason, val detail: String) : Outcome
    }

    private fun setState(gen: Int, state: State) {
        if (gen == generation) _state.value = state
    }

    private suspend fun connectionLoop(config: ObsConfig, gen: Int) {
        val reconnect = Reconnector.seconds(backoffSeconds)
        while (currentCoroutineContext().isActive) {
            setState(gen, State.Connecting(config))
            val socket = TextSocket.open(http, config.url)
            val outcome = try {
                session(socket, config, gen, onIdentified = reconnect::connected)
            } catch (e: CancellationException) {
                socket.close()
                throw e
            } catch (e: Exception) {
                Outcome.Lost(e.message ?: e.toString())
            } finally {
                if (active === socket) active = null
                socket.close()
                failPending("Connection to OBS lost")
            }
            when (outcome) {
                is Outcome.Fatal -> {
                    setState(gen, State.Failed(config, outcome.reason, outcome.detail))
                    return
                }
                is Outcome.Lost -> {
                    val wait = reconnect.nextWaitSeconds()
                    setState(gen, State.Waiting(config, wait, outcome.reason))
                    reconnect.pauseSeconds(wait)
                }
            }
        }
    }

    private suspend fun session(socket: TextSocket, config: ObsConfig, gen: Int, onIdentified: () -> Unit): Outcome {
        // 1. Hello
        val hello = receive(socket, HANDSHAKE_TIMEOUT_MS) ?: return socket.outcome("OBS closed the connection")
        if (hello.int("op") != OP_HELLO) return Outcome.Lost("Not an obs-websocket v5 server")
        val h = hello["d"]?.jsonObject ?: JsonObject(emptyMap())
        val rpc = h.int("rpcVersion") ?: RPC_VERSION
        if (rpc < RPC_VERSION) return Outcome.Fatal(State.Reason.UNSUPPORTED, "rpcVersion $rpc")
        val auth = h["authentication"] as? JsonObject
        if (auth != null && config.password.isEmpty()) {
            return Outcome.Fatal(State.Reason.AUTH_FAILED, "OBS asks for a password")
        }

        // 2. Identify
        val identify = buildJsonObject {
            put("op", OP_IDENTIFY)
            put("d", buildJsonObject {
                put("rpcVersion", RPC_VERSION)
                if (auth != null) {
                    put("authentication", ObsAuth.authentication(config.password, auth.str("salt") ?: "", auth.str("challenge") ?: ""))
                }
                put("eventSubscriptions", EVENT_SUBSCRIPTIONS)
            })
        }
        socket.send(identify.toString())

        // 3. Identified
        val identified = receive(socket, HANDSHAKE_TIMEOUT_MS) ?: return socket.outcome("OBS closed the connection")
        if (identified.int("op") != OP_IDENTIFIED) return Outcome.Lost("Unexpected answer from OBS")
        onIdentified()
        if (gen != generation) return Outcome.Lost("Replaced by a newer connection")
        active = socket
        setState(
            gen,
            State.Connected(config, obsVersion = h.str("obsStudioVersion") ?: "", webSocketVersion = h.str("obsWebSocketVersion") ?: ""),
        )

        // 4. Events and responses until the socket closes
        while (true) {
            val text = socket.incoming.receiveCatching().getOrNull() ?: return socket.outcome("Connection to OBS lost")
            val message = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
            val d = message["d"] as? JsonObject ?: continue
            when (message.int("op")) {
                OP_EVENT -> _events.emit(parseEvent(d))
                OP_REQUEST_RESPONSE -> d.str("requestId")?.let { pending[it]?.complete(d) }
            }
        }
    }

    private suspend fun receive(socket: TextSocket, timeoutMs: Long): JsonObject? {
        val text = try {
            withTimeout(timeoutMs) { socket.incoming.receiveCatching().getOrNull() }
        } catch (_: TimeoutCancellationException) {
            throw ObsNotConnectedException("OBS didn't answer in time")
        } ?: return null
        return JSON.parseToJsonElement(text).jsonObject
    }

    private fun TextSocket.outcome(fallback: String): Outcome {
        val reason = when (val e = end) {
            is TextSocket.End.Closed -> e.text.ifBlank { null }
            is TextSocket.End.Failed -> e.error.message ?: e.error.toString()
            is TextSocket.End.Local -> e.text
            null -> null
        }
        return when (closeCode) {
            CLOSE_AUTH_FAILED -> Outcome.Fatal(State.Reason.AUTH_FAILED, reason ?: "Wrong password")
            CLOSE_UNSUPPORTED_RPC -> Outcome.Fatal(State.Reason.UNSUPPORTED, reason ?: "Unsupported RPC version")
            else -> Outcome.Lost(reason?.takeIf { it.isNotBlank() } ?: fallback)
        }
    }

    private fun failPending(reason: String) {
        val all = pending.values.toList()
        pending.clear()
        all.forEach { it.completeExceptionally(ObsNotConnectedException(reason)) }
    }


    companion object {
        const val RPC_VERSION = 1
        private const val OP_HELLO = 0
        private const val OP_IDENTIFY = 1
        private const val OP_IDENTIFIED = 2
        private const val OP_EVENT = 5
        private const val OP_REQUEST = 6
        private const val OP_REQUEST_RESPONSE = 7
        private const val CLOSE_AUTH_FAILED = 4009
        private const val CLOSE_UNSUPPORTED_RPC = 4010
        private const val HANDSHAKE_TIMEOUT_MS = 10_000L

        /**
         * General (1) | Scenes (4) | Inputs (8) | Transitions (16) | Outputs (64) | SceneItems (128) | Ui (1024): no
         * high-volume events such as volume meters.
         */
        const val EVENT_SUBSCRIPTIONS = 1 or 4 or 8 or 16 or 64 or 128 or 1024

        const val MIN_VOLUME_DB = -100.0
        const val MAX_VOLUME_DB = 26.0
        const val MIN_TRANSITION_MS = 50
        const val MAX_TRANSITION_MS = 20_000

        private val JSON = Json { ignoreUnknownKeys = true }

        /** Decodes an Event message's `d` object. */
        fun parseEvent(d: JsonObject): ObsEvent {
            val type = d.str("eventType") ?: ""
            val data = d["eventData"] as? JsonObject ?: JsonObject(emptyMap())
            return when (type) {
                "CurrentProgramSceneChanged" -> ObsEvent.SceneChanged(data.str("sceneName") ?: "")
                "StreamStateChanged" -> ObsEvent.StreamStateChanged(data.bool("outputActive") ?: false, data.str("outputState") ?: "")
                "RecordStateChanged" ->
                    ObsEvent.RecordStateChanged(data.bool("outputActive") ?: false, data.str("outputState") ?: "", data.str("outputPath"))
                "InputMuteStateChanged" -> ObsEvent.InputMuteChanged(data.str("inputName") ?: "", data.bool("inputMuted") ?: false)
                "SceneListChanged", "SceneCreated", "SceneRemoved", "SceneNameChanged" -> ObsEvent.ScenesChanged
                "InputCreated", "InputRemoved", "InputNameChanged" -> ObsEvent.InputsChanged
                "ExitStarted" -> ObsEvent.Exiting
                "StudioModeStateChanged" -> ObsEvent.StudioModeChanged(data.bool("studioModeEnabled") ?: false)
                "CurrentPreviewSceneChanged" -> ObsEvent.PreviewSceneChanged(data.str("sceneName") ?: "")
                "CurrentSceneTransitionChanged" -> ObsEvent.TransitionChanged(data.str("transitionName") ?: "")
                "CurrentSceneTransitionDurationChanged" -> ObsEvent.TransitionDurationChanged(data.int("transitionDuration") ?: 0)
                "SceneTransitionCreated", "SceneTransitionRemoved", "SceneTransitionNameChanged" -> ObsEvent.TransitionsChanged
                "SceneItemEnableStateChanged" -> ObsEvent.SceneItemEnabledChanged(
                    data.str("sceneName") ?: "", data.int("sceneItemId") ?: -1, data.bool("sceneItemEnabled") ?: true,
                )
                "SceneItemCreated", "SceneItemRemoved", "SceneItemListReindexed" -> ObsEvent.SceneItemsChanged(data.str("sceneName") ?: "")
                "ReplayBufferStateChanged" -> ObsEvent.ReplayBufferStateChanged(data.bool("outputActive") ?: false)
                "ReplayBufferSaved" -> ObsEvent.ReplaySaved(data.str("savedReplayPath"))
                "InputVolumeChanged" -> ObsEvent.InputVolumeChanged(data.str("inputName") ?: "", data.double("inputVolumeDb") ?: 0.0)
                else -> ObsEvent.Other(type, data)
            }
        }

        private fun JsonObject.prim(key: String) = this[key]?.takeUnless { it is JsonNull }?.let { runCatching { it.jsonPrimitive }.getOrNull() }
        private fun JsonObject.str(key: String): String? = prim(key)?.contentOrNull
        private fun JsonObject.double(key: String): Double? = prim(key)?.doubleOrNull
    }
}
