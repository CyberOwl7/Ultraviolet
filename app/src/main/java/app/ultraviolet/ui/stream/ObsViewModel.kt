package app.ultraviolet.ui.stream

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.stream.ObsSettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.obs.ObsClient
import app.ultraviolet.twitch.obs.ObsConfig
import app.ultraviolet.twitch.obs.ObsEvent
import app.ultraviolet.twitch.obs.ObsInput
import app.ultraviolet.twitch.obs.ObsRecordStatus
import app.ultraviolet.twitch.obs.ObsScene
import app.ultraviolet.twitch.obs.ObsSceneItem
import app.ultraviolet.twitch.obs.ObsTransitions
import app.ultraviolet.twitch.obs.ObsStreamStatus
import app.ultraviolet.twitch.obs.StreamHealth
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject

data class ObsUiState(
    val configLoaded: Boolean = false,
    /** The saved connection settings; null until the user sets them up. */
    val config: ObsConfig? = null,
    val connection: ObsClient.State = ObsClient.State.Disconnected,
    val scenes: List<ObsScene> = emptyList(),
    val currentScene: String? = null,
    val stream: ObsStreamStatus? = null,
    val record: ObsRecordStatus? = null,
    val inputs: List<ObsInput> = emptyList(),
    val health: StreamHealth? = null,
    val confirmScenesWhileLive: Boolean = false,
    val studioMode: Boolean = false,
    /** Studio mode's preview scene. */
    val previewScene: String? = null,
    val transitions: ObsTransitions? = null,
    /** The sources of [itemsScene] (the preview in studio mode, else the program scene). */
    val sceneItems: List<ObsSceneItem> = emptyList(),
    val itemsScene: String? = null,
    /** The replay buffer runs; null when OBS has none set up. */
    val replayBuffer: Boolean? = null,
    /** Requests in flight ("stream", "record", a scene or input name) so their buttons can't be hit twice. */
    val busy: Set<String> = emptySet(),
) {
    val connected: Boolean get() = connection is ObsClient.State.Connected
}

/**
 * The OBS remote: one [ObsClient] for as long as the stream manager is open (it disconnects when the screen
 * closes, or after [AWAY_MS] with the app out of sight, so no socket or reconnect loop outlives it). State comes from an initial load after each (re)connect and
 * then from OBS's events; stream health is polled every 2 s only while the OBS tab is on screen.
 */
@HiltViewModel
class ObsViewModel @Inject constructor(
    http: OkHttpClient,
    private val settings: ObsSettingsStore,
) : ViewModel() {
    // Off the main thread: parsing OBS's JSON and the reconnect loop don't belong there.
    private val obs = ObsClient(http, CoroutineScope(viewModelScope.coroutineContext + Dispatchers.Default))

    private val _state = MutableStateFlow(ObsUiState())
    val state: StateFlow<ObsUiState> = _state.asStateFlow()

    private val _messages = Channel<UiText>(Channel.BUFFERED)
    val messages: Flow<UiText> = _messages.receiveAsFlow()

    private var healthJob: Job? = null
    private var previousSample: StreamHealth.Sample? = null

    init {
        viewModelScope.launch {
            val config = settings.current()
            _state.update { it.copy(configLoaded = true, config = config) }
            if (config != null) obs.connect(config)
        }
        viewModelScope.launch {
            settings.confirmScenesWhileLive.collect { on -> _state.update { it.copy(confirmScenesWhileLive = on) } }
        }
        viewModelScope.launch {
            var loading: Job? = null
            obs.state.collect { s ->
                _state.update { it.copy(connection = s) }
                // In its own job, so later state changes still show while the first load waits on OBS.
                if (s is ObsClient.State.Connected) {
                    loading?.cancel()
                    loading = launch { loadAll() }
                }
            }
        }
        viewModelScope.launch { obs.events.collect(::onEvent) }
        viewModelScope.launch { restWhileAway() }
    }

    /** Out of sight for a while: OBS is let go (the socket kept the phone's network busy), and back on return. */
    private suspend fun restWhileAway() {
        var left = false
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { it.isAtLeast(Lifecycle.State.STARTED) }.distinctUntilChanged().collectLatest { shown ->
            if (shown) {
                if (left) reconnect()
                left = false
            } else {
                delay(AWAY_MS)
                val s = obs.state.value
                if (s != ObsClient.State.Disconnected && s !is ObsClient.State.Failed) {
                    left = true
                    obs.disconnect()
                }
            }
        }
    }

    fun saveAndConnect(host: String, port: Int, password: String) {
        val config = ObsConfig(host.trim(), port, password)
        viewModelScope.launch {
            settings.save(config)
            _state.update { it.copy(config = config) }
            obs.connect(config)
        }
    }

    fun reconnect() {
        _state.value.config?.let(obs::connect)
    }

    fun disconnect() = obs.disconnect()

    fun forget() {
        obs.disconnect()
        viewModelScope.launch {
            settings.forget()
            _state.update { ObsUiState(configLoaded = true, confirmScenesWhileLive = it.confirmScenesWhileLive) }
        }
    }

    fun setConfirmScenesWhileLive(on: Boolean) = viewModelScope.launch { settings.setConfirmScenesWhileLive(on) }

    // ---- Commands ----------------------------------------------------------------------------------------------

    /** In studio mode the scene goes to the preview ([transitionNow] puts it live), else live at once. */
    fun switchScene(name: String) = command("scene:$name") {
        if (_state.value.studioMode) {
            obs.setCurrentPreviewScene(name)
            _state.update { it.copy(previewScene = name) }
        } else {
            obs.setCurrentProgramScene(name)
            _state.update { it.copy(currentScene = name) }
        }
        // Its sources come with OBS's scene event (onEvent), as for a change made in OBS itself.
    }

    fun setStudioMode(on: Boolean) = command("studio") {
        obs.setStudioModeEnabled(on)
        // The preview and its sources come with OBS's studio mode event (onEvent).
        _state.update { it.copy(studioMode = on) }
    }

    /** Studio mode: the preview goes live. */
    fun transitionNow() = command("transition") { obs.triggerStudioModeTransition() }

    fun setTransition(name: String) = command("transition:$name") {
        obs.setCurrentTransition(name)
        // The full list comes again with OBS's transition event (onEvent).
        _state.update { s -> s.copy(transitions = s.transitions?.copy(current = name)) }
    }

    fun setTransitionDuration(ms: Int) = command("duration") {
        obs.setTransitionDuration(ms)
        _state.update { s -> s.copy(transitions = s.transitions?.copy(durationMs = ms)) }
    }

    fun setItemEnabled(item: ObsSceneItem, enabled: Boolean) {
        val scene = _state.value.itemsScene ?: return
        command("item:${item.id}") {
            obs.setSceneItemEnabled(scene, item.id, enabled)
            _state.update { s -> s.copy(sceneItems = s.sceneItems.map { if (it.id == item.id) it.copy(enabled = enabled) else it }) }
        }
    }

    fun startReplayBuffer() = command("replay") { obs.startReplayBuffer() }
    fun stopReplayBuffer() = command("replay") { obs.stopReplayBuffer() }
    fun saveReplay() = command("replay-save") { obs.saveReplayBuffer() }

    fun setVolume(input: String, db: Double) = command("volume:$input") {
        obs.setInputVolumeDb(input, db)
        updateInput(input) { it.copy(volumeDb = db) }
    }

    fun startStream() = command("stream") { obs.startStream() }
    fun stopStream() = command("stream") { obs.stopStream() }
    fun startRecord() = command("record") { obs.startRecord() }

    fun stopRecord() = command("record") {
        val path = obs.stopRecord()
        if (!path.isNullOrBlank()) _messages.send(uiText(R.string.obs_record_saved, path))
    }

    fun toggleMute(input: String) = command("input:$input") {
        val muted = obs.toggleInputMute(input)
        updateInput(input) { it.copy(muted = muted) }
    }

    private fun updateInput(name: String, change: (ObsInput) -> ObsInput) =
        _state.update { s -> s.copy(inputs = s.inputs.map { if (it.name == name) change(it) else it }) }

    private fun command(key: String, block: suspend () -> Unit) {
        if (key in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + key) }
        viewModelScope.launch {
            try {
                catching { block() }.orElse { _messages.send(it.toUiText()) }
            } finally {
                _state.update { it.copy(busy = it.busy - key) }
            }
        }
    }

    // ---- State from OBS ----------------------------------------------------------------------------------------

    private suspend fun loadAll() {
        // A connection still settling can miss an answer: without another try the tab stayed connected but empty.
        repeat(LOAD_TRIES - 1) {
            if (catching { loadOnce() }.getOrNull() != null) return
            delay(LOAD_AGAIN_MS)
        }
        catching { loadOnce() }.orElse { e -> _messages.send(e.toUiText()) }
    }

    private suspend fun loadOnce() {
        run {
            // One websocket takes requests side by side: ask everything at once.
            coroutineScope {
                val scenes = async { obs.getSceneList() }
                val stream = async { obs.getStreamStatus() }
                val record = async { obs.getRecordStatus() }
                val inputs = async { obs.getAudioInputs() }
                val studio = async { obs.getStudioModeEnabled() }
                val transitions = async { catching { obs.getTransitions() }.getOrNull() }
                val replay = async { obs.getReplayBufferActive() }
                val preview = if (studio.await()) obs.getCurrentPreviewScene() else null
                awaitAll(scenes, stream, record, inputs, transitions, replay)
                _state.update { // every answer is here: these don't wait
                    it.copy(
                        scenes = scenes.await().scenes, currentScene = scenes.await().current, stream = stream.await(), record = record.await(),
                        inputs = inputs.await(), studioMode = studio.await(), previewScene = preview, transitions = transitions.await(),
                        replayBuffer = replay.await(),
                    )
                }
            }
            loadItems()
        }
    }

    /** The sources of the scene being worked on: the preview in studio mode, else the one on air. */
    private suspend fun loadItems() {
        val s = _state.value
        val scene = (if (s.studioMode) s.previewScene else null) ?: s.currentScene ?: return
        catching { obs.getSceneItems(scene) }.getOrNull()?.let { items ->
            _state.update { it.copy(sceneItems = items, itemsScene = scene) }
        }
    }

    private suspend fun onEvent(event: ObsEvent) {
        when (event) {
            is ObsEvent.SceneChanged -> {
                _state.update { it.copy(currentScene = event.sceneName) }
                if (!_state.value.studioMode) loadItems()
            }
            is ObsEvent.StudioModeChanged -> {
                val preview = if (event.enabled) obs.runCatching { getCurrentPreviewScene() }.getOrNull() else null
                _state.update { it.copy(studioMode = event.enabled, previewScene = preview) }
                loadItems()
            }
            is ObsEvent.PreviewSceneChanged -> {
                _state.update { it.copy(previewScene = event.sceneName) }
                loadItems()
            }
            is ObsEvent.TransitionChanged, ObsEvent.TransitionsChanged -> runCatching { obs.getTransitions() }.getOrNull()?.let { t -> _state.update { it.copy(transitions = t) } }
            is ObsEvent.TransitionDurationChanged -> _state.update { s -> s.copy(transitions = s.transitions?.copy(durationMs = event.ms)) }
            is ObsEvent.SceneItemEnabledChanged -> _state.update { s ->
                if (s.itemsScene != event.sceneName) s
                else s.copy(sceneItems = s.sceneItems.map { if (it.id == event.itemId) it.copy(enabled = event.enabled) else it })
            }
            is ObsEvent.SceneItemsChanged -> if (event.sceneName == _state.value.itemsScene) loadItems()
            is ObsEvent.ReplayBufferStateChanged -> _state.update { it.copy(replayBuffer = event.active) }
            is ObsEvent.ReplaySaved -> _messages.send(uiText(R.string.obs_replay_saved, event.path.orEmpty()))
            is ObsEvent.InputVolumeChanged -> updateInput(event.inputName) { it.copy(volumeDb = event.db) }
            is ObsEvent.StreamStateChanged -> {
                _state.update { it.copy(stream = (it.stream ?: ObsStreamStatus(false)).copy(active = event.active)) }
                if (event.state.endsWith("STARTED") || event.state.endsWith("STOPPED")) {
                    previousSample = null
                    runCatching { obs.getStreamStatus() }.getOrNull()?.let { s -> _state.update { it.copy(stream = s, health = null) } }
                }
            }
            is ObsEvent.RecordStateChanged -> _state.update {
                it.copy(record = (it.record ?: ObsRecordStatus(false)).copy(active = event.active, paused = event.state.endsWith("PAUSED")))
            }
            is ObsEvent.InputMuteChanged -> updateInput(event.inputName) { it.copy(muted = event.muted) }
            ObsEvent.ScenesChanged -> runCatching { obs.getSceneList() }.getOrNull()?.let { l ->
                _state.update { it.copy(scenes = l.scenes, currentScene = l.current ?: it.currentScene) }
            }
            ObsEvent.InputsChanged -> runCatching { obs.getAudioInputs() }.getOrNull()?.let { l -> _state.update { it.copy(inputs = l) } }
            ObsEvent.Exiting -> _messages.send(uiText(R.string.obs_exiting))
            is ObsEvent.Other -> Unit
        }
    }

    /** While the OBS tab is visible: refresh stream/record status and health every 2 seconds. */
    fun setHealthVisible(visible: Boolean) {
        healthJob?.cancel()
        healthJob = null
        if (!visible) return
        healthJob = viewModelScope.launch {
            while (isActive) {
                if (obs.state.value is ObsClient.State.Connected) {
                    catching {
                        val stream = obs.getStreamStatus()
                        val stats = obs.getStats()
                        val record = obs.getRecordStatus()
                        val sample = StreamHealth.Sample(stream, stats, System.currentTimeMillis())
                        val health = StreamHealth.of(previousSample, sample)
                        previousSample = sample
                        _state.update { it.copy(stream = stream, record = record, health = health) }
                    }.orElse { _ ->
                        previousSample = null // connection trouble shows in the connection state
                    }
                }
                delay(2_000)
            }
        }
    }

    override fun onCleared() {
        obs.disconnect()
    }

    private companion object {
        const val AWAY_MS = 5 * 60_000L
        const val LOAD_TRIES = 3
        const val LOAD_AGAIN_MS = 1_500L
    }
}
