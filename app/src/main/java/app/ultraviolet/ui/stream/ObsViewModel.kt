package app.ultraviolet.ui.stream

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
import app.ultraviolet.twitch.obs.ObsStreamStatus
import app.ultraviolet.twitch.obs.StreamHealth
import app.ultraviolet.twitch.orElse
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    /** Requests in flight ("stream", "record", a scene or input name) so their buttons can't be hit twice. */
    val busy: Set<String> = emptySet(),
) {
    val connected: Boolean get() = connection is ObsClient.State.Connected
}

/**
 * The OBS remote: one [ObsClient] for as long as the stream manager is open (it disconnects when the screen
 * closes, so no socket or reconnect loop outlives it). State comes from an initial load after each (re)connect and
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

    fun switchScene(name: String) = command("scene:$name") {
        obs.setCurrentProgramScene(name)
        _state.update { it.copy(currentScene = name) }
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
        _state.update { s -> s.copy(inputs = s.inputs.map { if (it.name == input) it.copy(muted = muted) else it }) }
    }

    private fun command(key: String, block: suspend () -> Unit) {
        if (key in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + key) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.send(e.toUiText())
            } finally {
                _state.update { it.copy(busy = it.busy - key) }
            }
        }
    }

    // ---- State from OBS ----------------------------------------------------------------------------------------

    private suspend fun loadAll() {
        catching {
            val scenes = obs.getSceneList()
            val stream = obs.getStreamStatus()
            val record = obs.getRecordStatus()
            val inputs = obs.getAudioInputs()
            _state.update {
                it.copy(scenes = scenes.scenes, currentScene = scenes.current, stream = stream, record = record, inputs = inputs)
            }
        }.orElse { e ->
            _messages.send(e.toUiText())
        }
    }

    private suspend fun onEvent(event: ObsEvent) {
        when (event) {
            is ObsEvent.SceneChanged -> _state.update { it.copy(currentScene = event.sceneName) }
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
            is ObsEvent.InputMuteChanged -> _state.update { s ->
                s.copy(inputs = s.inputs.map { if (it.name == event.inputName) it.copy(muted = event.muted) else it })
            }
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
}
