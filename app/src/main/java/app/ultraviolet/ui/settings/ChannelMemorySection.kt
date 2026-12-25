package app.ultraviolet.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelPlayback
import app.ultraviolet.playback.StreamLevel
import app.ultraviolet.playback.VolumeScale
import app.ultraviolet.settings.PlaybackSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

@HiltViewModel
class ChannelMemoryViewModel @Inject constructor(private val channels: ChannelPlayback, private val playback: PlaybackSettings) : ViewModel() {
    val memory = channels.memory
    val volume = playback.prefs.map { it.volume }.stateIn(viewModelScope, SharingStarted.Eagerly, 1f)
    fun setOn(on: Boolean) = viewModelScope.launch { channels.setOn(on) }
    fun setVolume(volume: Float) = viewModelScope.launch { playback.setVolume(volume) }
    fun forgetAll() = viewModelScope.launch { channels.forgetAll() }
}

/** Settings › Player: whether each channel keeps its volume and quality (ChannelPlayback), and the volume for the others. */
@Composable
internal fun ChannelMemorySettings(vm: ChannelMemoryViewModel = hiltViewModel()) {
    val memory by vm.memory.collectAsStateWithLifecycle()
    val volume by vm.volume.collectAsStateWithLifecycle()
    Heading(stringResource(R.string.settings_heading_volume))
    SwitchRow(stringResource(R.string.channel_memory), stringResource(R.string.channel_memory_summary), memory.on, vm::setOn)
    val name = stringResource(if (memory.on) R.string.channel_memory_others else R.string.channel_memory_all)
    Label(name, stringResource(if (memory.on) R.string.channel_memory_others_summary else R.string.channel_memory_all_summary))
    // The player's scale: 100% at two thirds, the boost after it. A local value while dragging, saved when let go.
    var level by remember(volume) { mutableFloatStateOf(volume) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
        Slider(
            value = VolumeScale.position(level),
            onValueChange = { level = VolumeScale.level(it).coerceAtLeast(StreamLevel.MIN) },
            onValueChangeFinished = { vm.setVolume(level) },
            modifier = Modifier.weight(1f).semantics { contentDescription = name },
        )
        Text(
            "${(level * 100).roundToInt()}%",
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(start = 12.dp).widthIn(min = 52.dp),
        )
    }
    val count = memory.channels.size
    if (count > 0) {
        var asking by remember { mutableStateOf(false) }
        SettingText(
            stringResource(R.string.channel_memory_forget),
            pluralStringResource(R.plurals.channel_memory_count, count, count),
            Modifier.fillMaxWidth().clickable { asking = true }.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        if (asking) {
            AlertDialog(
                onDismissRequest = { asking = false },
                title = { Text(stringResource(R.string.channel_memory_forget)) },
                text = { Text(stringResource(R.string.channel_memory_forget_question)) },
                confirmButton = {
                    TextButton(onClick = {
                        vm.forgetAll()
                        asking = false
                    }) { Text(stringResource(R.string.channel_memory_forget_confirm)) }
                },
                dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.cancel)) } },
            )
        }
    }
}
