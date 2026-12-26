package app.ultraviolet.ui.settings

import app.ultraviolet.settings.FoldStart
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.twitch.playback.CatchUp
import app.ultraviolet.ui.channel.LiveInfoText

/** Settings › Playback: latency, catching up, the info boxes, the mini player and lurk mode. */
internal fun LazyListScope.playbackSettings(prefs: PlaybackPrefs, vm: SettingsViewModel) {
    item {
        Heading(stringResource(R.string.settings_heading_latency))
        SwitchRow(stringResource(R.string.low_latency), stringResource(R.string.low_latency_summary), prefs.lowLatency, vm::setLowLatency)
        LatencySettingsRows() // LatencySettingsSection.kt
    }
    item {
        Label(stringResource(R.string.catch_up_speed), stringResource(R.string.catch_up_speed_summary))
        // Stepless: a local value while dragging, saved when let go.
        var speed by remember(prefs.catchUpSpeed) { mutableFloatStateOf(prefs.catchUpSpeed) }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
            Slider(
                value = speed,
                onValueChange = { speed = CatchUp.quantize(it) },
                onValueChangeFinished = { vm.setCatchUpSpeed(speed) },
                valueRange = 1f..CatchUp.MAX_SPEED_LIMIT,
                modifier = Modifier.weight(1f),
            )
            Text(
                if (speed <= 1f) stringResource(R.string.catch_up_off) else LiveInfoText.speed(speed),
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 12.dp).widthIn(min = 52.dp),
            )
        }
    }
    item {
        Heading(stringResource(R.string.settings_heading_watching))
        SwitchRow(stringResource(R.string.playback_stats), stringResource(R.string.playback_stats_summary), prefs.showStats, vm::setShowStats)
    }
    item {
        val start by vm.infoStart.collectAsStateWithLifecycle()
        ChoiceRow(R.string.settings_info_start, start, FoldStart.entries, ::foldStartName, vm::setInfoStart, summary = R.string.settings_info_start_summary)
    }
    item {
        SwitchRow(stringResource(R.string.focus_mode), stringResource(R.string.focus_mode_summary), prefs.focus, vm::setFocus)
    }
    item {
        SwitchRow(stringResource(R.string.mini_player), stringResource(R.string.mini_player_summary), prefs.miniPlayer, vm::setMiniPlayer)
    }
    item {
        SwitchRow(stringResource(R.string.pause_for_other_audio), stringResource(R.string.pause_for_other_audio_summary), prefs.pauseForOtherAudio, vm::setPauseForOtherAudio)
    }
    item {
        SwitchRow(stringResource(R.string.lurk_collapses), stringResource(R.string.lurk_collapses_summary), prefs.lurkCollapses, vm::setLurkCollapses)
    }
}

internal fun foldStartName(start: FoldStart): Int = when (start) {
    FoldStart.AsLeft -> R.string.fold_start_as_left
    FoldStart.Shown -> R.string.fold_start_shown
    FoldStart.Folded -> R.string.fold_start_folded
}
