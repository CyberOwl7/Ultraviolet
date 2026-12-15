package app.ultraviolet.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.presence.IdleReason
import app.ultraviolet.presence.PresenceBudget
import app.ultraviolet.presence.PresenceChannels
import app.ultraviolet.presence.PresenceController
import app.ultraviolet.presence.PresenceDecision
import app.ultraviolet.presence.PresenceNetwork
import app.ultraviolet.presence.PresencePrefs
import app.ultraviolet.presence.PresenceSettings
import app.ultraviolet.presence.PresenceSite
import app.ultraviolet.presence.PresenceWhen
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.ui.nav.LocalAppActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PresenceSettingsViewModel @Inject constructor(
    private val prefs: PresencePrefs,
    webLogin: WebLoginStore,
    controller: PresenceController,
) : ViewModel() {
    val settings = prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, PresenceSettings())
    val webLogin = webLogin.login
    val state = controller.state

    fun setEnabled(on: Boolean) = viewModelScope.launch { prefs.setEnabled(on) }
    fun setChannels(v: PresenceChannels) = viewModelScope.launch { prefs.setChannels(v) }
    fun setWhen(v: PresenceWhen) = viewModelScope.launch { prefs.setWhen(v) }
    fun setNetwork(v: PresenceNetwork) = viewModelScope.launch { prefs.setNetwork(v) }
    fun setLimit(minutes: Int) = viewModelScope.launch { prefs.setLimit(minutes) }
    fun setSite(v: PresenceSite) = viewModelScope.launch { prefs.setSite(v) }
    fun unpick(login: String) = viewModelScope.launch { prefs.setPicked(login, false) }
}

/** Settings › Twitch presence (see presence/PresenceController). */
internal fun LazyListScope.presenceSettings() {
    item { PresenceSettingsSection() }
}

@Composable
private fun PresenceSettingsSection(vm: PresenceSettingsViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val webLogin by vm.webLogin.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    Column {
        Text(
            stringResource(R.string.presence_settings_title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().clickable { vm.setEnabled(!s.enabled) }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.presence_enable), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.presence_enable_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = s.enabled, onCheckedChange = { vm.setEnabled(it) })
        }
        Hint(stringResource(R.string.presence_explain))
        if (webLogin == null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.presence_needs_web_login),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(onClick = actions.openWebLogin) { Text(stringResource(R.string.presence_set_up_login)) }
            }
        }
        if (!s.enabled) return@Column
        Hint(stringResource(R.string.presence_now, nowText(state.decision, state.runMs)))
        ChoiceMenuRow(R.string.presence_channels, s.channels, PresenceChannels.entries, { channelsLabel(it) }, { vm.setChannels(it) })
        if (s.channels == PresenceChannels.Picked) {
            Hint(stringResource(R.string.presence_picked_hint))
            if (s.picked.isEmpty()) Hint(stringResource(R.string.presence_picked_empty))
            s.picked.sorted().forEach { login ->
                Row(Modifier.fillMaxWidth().padding(start = 32.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(login, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { vm.unpick(login) }) { Icon(Icons.Default.Close, stringResource(R.string.presence_remove, login)) }
                }
            }
        }
        ChoiceMenuRow(R.string.presence_when, s.whenToRun, PresenceWhen.entries, { whenLabel(it) }, { vm.setWhen(it) })
        ChoiceMenuRow(R.string.presence_network, s.network, PresenceNetwork.entries, { networkLabel(it) }, { vm.setNetwork(it) })
        ChoiceMenuRow(R.string.presence_limit, s.limitMinutes, PresenceSettings.LIMITS, { limitLabel(it) }, { vm.setLimit(it) })
        ChoiceMenuRow(R.string.presence_site, s.site, PresenceSite.entries, { siteLabel(it) }, { vm.setSite(it) })
        val hour = PresenceBudget.perHour()
        val limit = PresenceBudget.forLimit(s.limitMinutes)
        Hint(
            if (limit == null) {
                stringResource(R.string.presence_data, hour.first, hour.last)
            } else {
                stringResource(R.string.presence_data_limit, hour.first, hour.last, limit.first, limit.last)
            },
        )
        state.separateProfile?.let { Hint(stringResource(if (it) R.string.presence_profile_yes else R.string.presence_profile_no)) }
    }
}

@Composable
private fun nowText(decision: PresenceDecision, runMs: Long): String = when (decision) {
    is PresenceDecision.Run -> stringResource(R.string.presence_now_running, stringResource(R.string.presence_limit_minutes, (runMs / 60_000).toInt()))
    is PresenceDecision.Idle -> stringResource(
        when (decision.reason) {
            IdleReason.Off -> R.string.presence_idle_off
            IdleReason.NoWindow -> R.string.presence_idle_no_window
            IdleReason.NoWebLogin -> R.string.presence_idle_no_web_login
            IdleReason.NothingPlaying -> R.string.presence_idle_nothing_playing
            IdleReason.NotThisChannel -> R.string.presence_idle_not_this_channel
            IdleReason.NotLurking -> R.string.presence_idle_not_lurking
            IdleReason.StoppedByUser -> R.string.presence_idle_stopped
            IdleReason.TimeUp -> R.string.presence_idle_time_up
            IdleReason.Offline -> R.string.presence_idle_offline
            IdleReason.MobileData -> R.string.presence_idle_mobile_data
            IdleReason.OtherWebPage -> R.string.presence_idle_other_page
            IdleReason.Paused -> R.string.presence_idle_paused
        },
    )
}

/** Small grey text under a setting, explaining it. */
@Composable
internal fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
    )
}

@Composable
private fun channelsLabel(v: PresenceChannels) = stringResource(
    when (v) {
        PresenceChannels.All -> R.string.presence_channels_all
        PresenceChannels.Picked -> R.string.presence_channels_picked
    },
)

@Composable
private fun whenLabel(v: PresenceWhen) = stringResource(
    when (v) {
        PresenceWhen.Watching -> R.string.presence_when_watching
        PresenceWhen.Lurking -> R.string.presence_when_lurking
    },
)

@Composable
private fun networkLabel(v: PresenceNetwork) = stringResource(
    when (v) {
        PresenceNetwork.WifiOnly -> R.string.presence_network_wifi
        PresenceNetwork.Any -> R.string.presence_network_any
    },
)

@Composable
private fun limitLabel(minutes: Int) =
    if (minutes <= 0) stringResource(R.string.presence_limit_none) else stringResource(R.string.presence_limit_minutes, minutes)

@Composable
private fun siteLabel(v: PresenceSite) = stringResource(
    when (v) {
        PresenceSite.Desktop -> R.string.presence_site_desktop
        PresenceSite.Mobile -> R.string.presence_site_mobile
    },
)
