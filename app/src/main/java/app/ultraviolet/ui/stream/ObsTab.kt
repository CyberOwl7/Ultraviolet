package app.ultraviolet.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import app.ultraviolet.R
import app.ultraviolet.twitch.obs.ObsAuth
import app.ultraviolet.twitch.obs.ObsClient
import app.ultraviolet.twitch.obs.ObsConfig
import app.ultraviolet.twitch.obs.StreamHealth
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.ReadingList
import app.ultraviolet.ui.common.SwitchLine
import app.ultraviolet.ui.common.ValueSlider
import app.ultraviolet.ui.theme.LiveRed

/** Something in OBS that needs a "Sure?" first. */
private enum class ObsConfirm { StartStream, StopStream, StopRecord, ForgetSettings }

/** The OBS remote: connection settings, stream/record controls, health, scenes and audio mutes. */
@Composable
internal fun ObsTab(vm: ObsViewModel) {
    val state = vm.state.collected()
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf<ObsConfirm?>(null) }
    var sceneToConfirm by rememberSaveable { mutableStateOf<String?>(null) }

    // Stream health is polled every 2 s, but only while this tab is on screen.
    LifecycleStartEffect(vm) {
        vm.setHealthVisible(true)
        onStopOrDispose { vm.setHealthVisible(false) }
    }

    if (!state.configLoaded) return
    val config = state.config
    if (config == null || editing) {
        ObsSettingsForm(
            initial = config,
            onSave = { host, port, password ->
                vm.saveAndConnect(host, port, password)
                editing = false
            },
            onCancel = if (config != null) ({ editing = false }) else null,
        )
        return
    }

    val streaming = state.stream?.active == true
    ReadingList(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(stringResource(R.string.obs_connection)) {
                Text(state.connection.describe())
                LabeledValue(stringResource(R.string.obs_host), "${config.host}:${config.port}")
                if (!ObsAuth.isLocalHost(config.host)) Text(stringResource(R.string.obs_not_local_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.connection is ObsClient.State.Disconnected ||
                        state.connection is ObsClient.State.Failed ||
                        state.connection is ObsClient.State.Waiting
                    ) {
                        Button(onClick = vm::reconnect) { Text(stringResource(R.string.obs_connect)) }
                    } else {
                        OutlinedButton(onClick = vm::disconnect) { Text(stringResource(R.string.obs_disconnect)) }
                    }
                    TextButton(onClick = { editing = true }) { Text(stringResource(R.string.obs_edit_settings)) }
                    TextButton(onClick = { confirm = ObsConfirm.ForgetSettings }) { Text(stringResource(R.string.obs_forget)) }
                }
            }
        }
        if (!state.connected) {
            item { Hint(stringResource(R.string.obs_setup_help)) }
            return@ReadingList
        }

        item {
            SectionCard(stringResource(R.string.obs_output)) {
                val stream = state.stream
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.obs_streaming), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    when {
                        stream?.reconnecting == true -> Text(stringResource(R.string.obs_reconnecting), color = MaterialTheme.colorScheme.error)
                        streaming -> Text(stringResource(R.string.obs_live_timecode, stream.timecode.substringBefore('.')), color = LiveRed)
                        else -> Text(stringResource(R.string.obs_off_air))
                    }
                }
                if (streaming) {
                    Button(
                        onClick = { confirm = ObsConfirm.StopStream },
                        enabled = "stream" !in state.busy,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text(stringResource(R.string.obs_stop_stream)) }
                } else {
                    Button(onClick = { confirm = ObsConfirm.StartStream }, enabled = "stream" !in state.busy) { Text(stringResource(R.string.obs_start_stream)) }
                }

                val record = state.record
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.obs_recording), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    when {
                        record?.paused == true -> Text(stringResource(R.string.obs_paused))
                        record?.active == true -> Text(stringResource(R.string.obs_live_timecode, record.timecode.substringBefore('.')), color = LiveRed)
                        else -> Text(stringResource(R.string.obs_off_air))
                    }
                }
                if (record?.active == true) {
                    OutlinedButton(onClick = { confirm = ObsConfirm.StopRecord }, enabled = "record" !in state.busy) {
                        Text(stringResource(R.string.obs_stop_record))
                    }
                } else {
                    OutlinedButton(onClick = vm::startRecord, enabled = "record" !in state.busy) { Text(stringResource(R.string.obs_start_record)) }
                }

                // Only when OBS has a replay buffer set up (Settings › Output › Replay Buffer).
                state.replayBuffer?.let { running ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.obs_replay_buffer), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                        Text(stringResource(if (running) R.string.obs_on_air else R.string.obs_off_air))
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (running) {
                            Button(onClick = vm::saveReplay, enabled = "replay-save" !in state.busy) { Text(stringResource(R.string.obs_replay_save)) }
                            OutlinedButton(onClick = vm::stopReplayBuffer, enabled = "replay" !in state.busy) { Text(stringResource(R.string.obs_replay_stop)) }
                        } else {
                            OutlinedButton(onClick = vm::startReplayBuffer, enabled = "replay" !in state.busy) { Text(stringResource(R.string.obs_replay_start)) }
                        }
                    }
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.obs_health)) {
                val h = state.health
                if (h == null) Hint(stringResource(R.string.obs_health_waiting)) else HealthView(h, streaming)
            }
        }

        item {
            SectionCard(stringResource(R.string.obs_scenes)) {
                SwitchLine(stringResource(R.string.obs_studio_mode), state.studioMode, { vm.setStudioMode(it) })
                if (state.studioMode) {
                    LabeledValue(stringResource(R.string.obs_program_scene), state.currentScene.orEmpty())
                    LabeledValue(stringResource(R.string.obs_preview_scene), state.previewScene.orEmpty())
                    Hint(stringResource(R.string.obs_studio_hint))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.scenes.forEach { scene ->
                        // Studio mode: the buttons pick the preview, which goes live with Transition.
                        val current = scene.name == (if (state.studioMode) state.previewScene else state.currentScene)
                        val onClick = {
                            if (streaming && state.confirmScenesWhileLive && !state.studioMode) sceneToConfirm = scene.name else vm.switchScene(scene.name)
                        }
                        if (current) {
                            Button(onClick = {}) { Text(scene.name) }
                        } else {
                            OutlinedButton(onClick = onClick, enabled = "scene:${scene.name}" !in state.busy) { Text(scene.name) }
                        }
                    }
                }
                if (state.studioMode) {
                    Button(
                        onClick = { if (streaming && state.confirmScenesWhileLive) sceneToConfirm = TRANSITION_NOW else vm.transitionNow() },
                        enabled = "transition" !in state.busy && state.previewScene != null && state.previewScene != state.currentScene,
                    ) { Text(stringResource(R.string.obs_transition_now)) }
                }
                SwitchLine(stringResource(R.string.obs_confirm_scenes), state.confirmScenesWhileLive, { vm.setConfirmScenesWhileLive(it) })
            }
        }

        state.transitions?.takeIf { it.transitions.isNotEmpty() }?.let { t ->
            item {
                SectionCard(stringResource(R.string.obs_transitions)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        t.transitions.forEach { tr ->
                            if (tr.name == t.current) {
                                Button(onClick = {}) { Text(tr.name) }
                            } else {
                                OutlinedButton(onClick = { vm.setTransition(tr.name) }, enabled = "transition:${tr.name}" !in state.busy) { Text(tr.name) }
                            }
                        }
                    }
                    val duration = t.durationMs
                    if (!t.fixed && duration != null) {
                        // Set when the finger lifts: one request, not one per step.
                        var dragged by remember(duration) { mutableFloatStateOf(duration.toFloat()) }
                        val name = stringResource(R.string.obs_transition_duration)
                        val shown = stringResource(R.string.obs_ms, dragged.toInt())
                        LabeledValue(name, shown)
                        ValueSlider(
                            name, shown,
                            value = dragged,
                            onValueChange = { dragged = (it / 50).toInt() * 50f },
                            onDone = { vm.setTransitionDuration(dragged.toInt()) },
                            range = ObsClient.MIN_TRANSITION_MS.toFloat()..MAX_SLIDER_TRANSITION_MS,
                        )
                    }
                }
            }
        }

        if (state.itemsScene != null) {
            item {
                SectionCard(stringResource(R.string.obs_sources, state.itemsScene)) {
                    if (state.sceneItems.isEmpty()) Hint(stringResource(R.string.obs_sources_none))
                    state.sceneItems.forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.sourceName, Modifier.weight(1f))
                            Switch(
                                checked = item.enabled,
                                onCheckedChange = { vm.setItemEnabled(item, it) },
                                enabled = "item:${item.id}" !in state.busy,
                            )
                        }
                    }
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.obs_audio)) {
                if (state.inputs.isEmpty()) Hint(stringResource(R.string.obs_audio_none))
                state.inputs.forEach { input ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(input.name)
                            input.volumeDb?.let { db -> VolumeSlider(input.name, db) { vm.setVolume(input.name, it) } }
                        }
                        IconButton(onClick = { vm.toggleMute(input.name) }, enabled = "input:${input.name}" !in state.busy) {
                            if (input.muted) {
                                Icon(Icons.AutoMirrored.Filled.VolumeOff, stringResource(R.string.obs_unmute_input, input.name), tint = MaterialTheme.colorScheme.error)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.obs_mute_input, input.name))
                            }
                        }
                    }
                }
            }
        }
    }

    when (confirm) {
        null -> Unit
        ObsConfirm.StartStream -> ConfirmDialog(
            stringResource(R.string.obs_start_stream),
            stringResource(R.string.obs_start_stream_text),
            stringResource(R.string.obs_start_stream),
            onConfirm = vm::startStream,
            onDismiss = { confirm = null },
        )
        ObsConfirm.StopStream -> ConfirmDialog(
            stringResource(R.string.obs_stop_stream),
            stringResource(R.string.obs_stop_stream_text),
            stringResource(R.string.obs_stop_stream),
            onConfirm = vm::stopStream,
            onDismiss = { confirm = null },
        )
        ObsConfirm.StopRecord -> ConfirmDialog(
            stringResource(R.string.obs_stop_record),
            stringResource(R.string.obs_stop_record_text),
            stringResource(R.string.obs_stop_record),
            onConfirm = vm::stopRecord,
            onDismiss = { confirm = null },
        )
        ObsConfirm.ForgetSettings -> ConfirmDialog(
            stringResource(R.string.obs_forget),
            stringResource(R.string.obs_forget_text),
            stringResource(R.string.obs_forget),
            onConfirm = vm::forget,
            onDismiss = { confirm = null },
        )
    }
    sceneToConfirm?.let { scene ->
        val target = if (scene == TRANSITION_NOW) state.previewScene.orEmpty() else scene
        ConfirmDialog(
            stringResource(R.string.obs_switch_scene_title),
            stringResource(R.string.obs_switch_scene_text, target),
            stringResource(R.string.obs_switch_scene),
            onConfirm = { if (scene == TRANSITION_NOW) vm.transitionNow() else vm.switchScene(scene) },
            onDismiss = { sceneToConfirm = null },
        )
    }
}

/** [sceneToConfirm]'s value for studio mode's Transition (not a scene name: it has a control character). */
private const val TRANSITION_NOW = "\u0000transition"

/** The transition slider's end: OBS allows up to 20 s, but more than 5 s is rarely wanted from a phone. */
private const val MAX_SLIDER_TRANSITION_MS = 5_000f

/**
 * An input's volume in dB, from [MIN_SLIDER_DB] (OBS shows that as nearly silent) to 0 dB (unchanged), as OBS's
 * mixer; set when the finger lifts.
 */
@Composable
private fun VolumeSlider(input: String, db: Double, onSet: (Double) -> Unit) {
    var dragged by remember(db) { mutableFloatStateOf(db.toFloat().coerceIn(MIN_SLIDER_DB, 0f)) }
    val locale = LocalLocale.current.platformLocale
    val shown = stringResource(R.string.obs_db, String.format(locale, "%.1f", dragged))
    Row(verticalAlignment = Alignment.CenterVertically) {
        ValueSlider(
            input + ", " + stringResource(R.string.volume), shown,
            value = dragged,
            onValueChange = { dragged = Math.round(it * 2) / 2f },
            onDone = { onSet(dragged.toDouble()) },
            range = MIN_SLIDER_DB..0f,
            modifier = Modifier.weight(1f),
        )
        Text(
            shown,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

private const val MIN_SLIDER_DB = -60f

@Composable
private fun HealthView(h: StreamHealth, streaming: Boolean) {
    val locale = LocalLocale.current.platformLocale
    fun pct(v: Double) = String.format(locale, "%.1f %%", v)
    if (streaming) {
        LabeledValue(stringResource(R.string.obs_bitrate), h.bitrateKbps?.let { stringResource(R.string.obs_kbps, it) } ?: "–")
        LabeledValue(stringResource(R.string.obs_dropped), "${pct(h.droppedFramesPercent)} (${h.droppedFrames})")
        if (h.congestion > 0) LabeledValue(stringResource(R.string.obs_congestion), pct(h.congestion * 100))
    }
    LabeledValue(stringResource(R.string.obs_skipped), "${pct(h.skippedFramesPercent)} (${h.skippedFrames})")
    LabeledValue(stringResource(R.string.obs_render_lag), "${pct(h.renderLagPercent)} (${h.renderLagFrames})")
    LabeledValue(stringResource(R.string.obs_fps), String.format(locale, "%.1f", h.fps))
    LabeledValue(stringResource(R.string.obs_cpu), pct(h.cpuPercent))
}

/** Host, port and password. Accepts a pasted "ws://host:port" too. */
@Composable
private fun ObsSettingsForm(initial: ObsConfig?, onSave: (String, Int, String) -> Unit, onCancel: (() -> Unit)?) {
    var host by rememberSaveable { mutableStateOf(initial?.host.orEmpty()) }
    var port by rememberSaveable { mutableStateOf((initial?.port ?: ObsConfig.DEFAULT_PORT).toString()) }
    val password = rememberTextFieldState(initial?.password.orEmpty())
    var showPassword by remember { mutableStateOf(false) }

    val (hostOnly, portFromHost) = ObsConfig.parseAddress(host)
    val portValue = (portFromHost ?: port.toIntOrNull())?.takeIf { it in 1..65535 }

    ReadingList(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(stringResource(R.string.obs_settings)) {
                Hint(stringResource(R.string.obs_setup_help))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text(stringResource(R.string.obs_host)) },
                    placeholder = { Text("192.168.1.20") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hostOnly.isNotEmpty() && !ObsAuth.isLocalHost(hostOnly)) {
                    Text(stringResource(R.string.obs_not_local_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                NumberField(port, { port = it }, stringResource(R.string.obs_port), Modifier.fillMaxWidth())
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.obs_password)) },
                    textObfuscationMode = if (showPassword) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                stringResource(if (showPassword) R.string.obs_hide_password else R.string.obs_show_password),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Hint(stringResource(R.string.obs_password_hint))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onSave(hostOnly, portValue ?: ObsConfig.DEFAULT_PORT, password.text.toString()) }, enabled = hostOnly.isNotEmpty() && portValue != null) {
                        Text(stringResource(R.string.obs_save_connect))
                    }
                    onCancel?.let { TextButton(onClick = it) { Text(stringResource(R.string.cancel)) } }
                }
            }
        }
    }
}
