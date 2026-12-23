package app.ultraviolet.ui.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import app.ultraviolet.R
import app.ultraviolet.twitch.obs.ObsClient
import app.ultraviolet.ui.common.LiveBadge
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.common.uptime
import app.ultraviolet.ui.theme.LiveRed
import app.ultraviolet.ui.common.clock
import java.time.Instant

/** Twitch's commercial lengths (the channel's maximum caps the longer ones). */
private val AD_LENGTHS = listOf(30, 60, 90, 120, 150, 180)

/** Live state, viewers, ads, markers and clips at a glance, plus the OBS connection. */
@Composable
internal fun OverviewTab(
    vm: StreamManagerViewModel,
    obsVm: ObsViewModel,
    openObs: () -> Unit,
    shoutsVm: app.ultraviolet.ui.shouts.ShoutsViewModel = hiltViewModel(),
) {
    val canShout = shoutsVm.shouts.access.collected()?.canSend == true
    val state = vm.overview.collected()
    val info = vm.info.collected()
    val obs = obsVm.state.collected()
    var runAdDialog by rememberSaveable { mutableStateOf(false) }
    var markerDialog by rememberSaveable { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard(stringResource(R.string.overview_status)) {
                val stream = state.stream
                when {
                    state.loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    stream != null -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            LiveBadge()
                            Text(pluralStringResource(R.plurals.overview_viewers, stream.viewerCount, compactCount(stream.viewerCount)))
                            Uptime(stream.startedAt)
                        }
                        Text(stream.title, style = MaterialTheme.typography.bodyLarge)
                        if (stream.gameName.isNotBlank()) Text(stream.gameName, color = MaterialTheme.colorScheme.primary)
                    }
                    else -> {
                        Text(stringResource(R.string.overview_offline), fontWeight = FontWeight.Bold)
                        if (info.title.isNotBlank()) Text(info.title, style = MaterialTheme.typography.bodyLarge)
                        info.category?.let { Text(it.name, color = MaterialTheme.colorScheme.primary) }
                    }
                }
                Hint(stringResource(R.string.overview_refresh_hint))
            }
        }

        item {
            SectionCard(stringResource(R.string.overview_ads)) {
                val ads = state.adSchedule
                val now = rememberNow() // here, so the countdown draws only this card again
                val nowSec = now / 1000
                val breakEnds = state.adBreakEndsAt
                if (breakEnds != null && breakEnds > now) {
                    Text(stringResource(R.string.overview_ad_running, clock((breakEnds - now) / 1000)), color = LiveRed)
                }
                if (ads == null) {
                    Hint(stringResource(R.string.overview_ads_unknown))
                } else {
                    LabeledValue(
                        stringResource(R.string.overview_next_ad),
                        if (ads.nextAdAt > nowSec) {
                            stringResource(R.string.overview_next_ad_in, clock(ads.nextAdAt - nowSec), ads.duration)
                        } else {
                            stringResource(R.string.overview_no_ad_scheduled)
                        },
                    )
                    LabeledValue(stringResource(R.string.overview_snoozes_left), ads.snoozeCount.toString())
                    if (ads.snoozeRefreshAt > nowSec) {
                        LabeledValue(stringResource(R.string.overview_next_snooze), clock(ads.snoozeRefreshAt - nowSec))
                    }
                    if (ads.prerollFreeTime > 0) {
                        LabeledValue(stringResource(R.string.overview_preroll_free), clock(ads.prerollFreeTime.toLong()))
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = vm::snoozeAd,
                        enabled = OverviewAction.Snooze !in state.busy && (ads?.snoozeCount ?: 0) > 0 && (ads?.nextAdAt ?: 0) > nowSec,
                    ) { Text(stringResource(R.string.overview_snooze)) }
                    Button(
                        onClick = { runAdDialog = true },
                        enabled = OverviewAction.RunAd !in state.busy && state.stream != null,
                    ) { Text(stringResource(R.string.overview_run_ad)) }
                }
            }
        }

        item {
            SectionCard(stringResource(R.string.overview_moments)) {
                Hint(stringResource(R.string.overview_moments_hint))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { markerDialog = true }, enabled = OverviewAction.Marker !in state.busy && state.stream != null) {
                        Text(stringResource(R.string.overview_add_marker))
                    }
                    OutlinedButton(onClick = vm::createClip, enabled = OverviewAction.Clip !in state.busy && state.stream != null) {
                        Text(stringResource(R.string.overview_create_clip))
                    }
                }
            }
        }

        // Only for streamers Twitch gave Shouts.
        if (canShout) {
            item { SectionCard(stringResource(R.string.shouts_title)) { app.ultraviolet.ui.shouts.StreamerShouts(shoutsVm.shouts) } }
        }

        item {
            SectionCard(stringResource(R.string.obs_title)) {
                if (obs.config == null) {
                    Hint(stringResource(R.string.overview_obs_not_set_up))
                } else {
                    Text(obs.connection.describe())
                    if (obs.connected) {
                        obs.stream?.let {
                            LabeledValue(
                                stringResource(R.string.obs_streaming),
                                if (it.active) stringResource(R.string.obs_on_air) else stringResource(R.string.obs_off_air),
                            )
                        }
                        obs.record?.let {
                            LabeledValue(
                                stringResource(R.string.obs_recording),
                                if (it.active) stringResource(R.string.obs_on_air) else stringResource(R.string.obs_off_air),
                            )
                        }
                        obs.currentScene?.let { LabeledValue(stringResource(R.string.obs_current_scene), it) }
                    }
                }
                OutlinedButton(onClick = openObs) { Text(stringResource(R.string.overview_open_obs)) }
            }
        }
    }

    if (runAdDialog) RunAdDialog(onRun = vm::runAd, onDismiss = { runAdDialog = false })
    if (markerDialog) {
        TextInputDialog(
            title = stringResource(R.string.overview_add_marker),
            label = stringResource(R.string.overview_marker_description),
            confirmLabel = stringResource(R.string.overview_add_marker),
            maxLength = 140,
            allowEmpty = true,
            onConfirm = vm::addMarker,
            onDismiss = { markerDialog = false },
        )
    }
}

@Composable
private fun Uptime(startedAt: String) {
    val text = uptime(startedAt, Instant.ofEpochMilli(rememberNow()))
    if (text.isNotEmpty()) Text(stringResource(R.string.overview_uptime, text))
}

/** Choosing the length is also the confirmation: running an ad can't be undone. */
@Composable
private fun RunAdDialog(onRun: (Int) -> Unit, onDismiss: () -> Unit) {
    var length by rememberSaveable { mutableIntStateOf(AD_LENGTHS.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.overview_run_ad_title)) },
        text = {
            Column {
                Text(stringResource(R.string.overview_run_ad_text), Modifier.padding(bottom = 8.dp))
                AD_LENGTHS.forEach { seconds ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = length == seconds, role = Role.RadioButton) { length = seconds },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = length == seconds, onClick = null)
                        Text(clock(seconds.toLong()), Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); onRun(length) }) { Text(stringResource(R.string.overview_run_ad_now)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The OBS connection state in words. */
@Composable
internal fun ObsClient.State.describe(): String = when (this) {
    ObsClient.State.Disconnected -> stringResource(R.string.obs_state_disconnected)
    is ObsClient.State.Connecting -> stringResource(R.string.obs_state_connecting, config.host)
    is ObsClient.State.Connected -> stringResource(R.string.obs_state_connected, obsVersion, webSocketVersion)
    is ObsClient.State.Waiting -> stringResource(R.string.obs_state_waiting, retryInSeconds, reason)
    is ObsClient.State.Failed -> when (reason) {
        ObsClient.State.Reason.AUTH_FAILED -> stringResource(R.string.obs_state_auth_failed)
        ObsClient.State.Reason.UNSUPPORTED -> stringResource(R.string.obs_state_unsupported, detail)
    }
}
