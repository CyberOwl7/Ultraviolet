package app.ultraviolet.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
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
import app.ultraviolet.background.screenScope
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
) : ViewModel(screenScope()) {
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
        Heading(stringResource(R.string.presence_settings_title))
        SwitchRow(stringResource(R.string.presence_enable), stringResource(R.string.presence_enable_summary), s.enabled, vm::setEnabled)
        Hint(stringResource(R.string.presence_explain))
        if (webLogin == null) {
            // The button goes under the text where the two don't fit side by side (large text).
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.presence_needs_web_login),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                FilledTonalButton(onClick = actions.openWebLogin) { Text(stringResource(R.string.presence_set_up_login)) }
            }
        }
        if (!s.enabled) return@Column
        Hint(stringResource(R.string.presence_now, nowText(state.decision, state.runMs)))
        ChoiceRow(R.string.presence_channels, s.channels, PresenceChannels.entries, ::channelsLabel, vm::setChannels)
        if (s.channels == PresenceChannels.Picked) {
            Hint(stringResource(R.string.presence_picked_hint))
            if (s.picked.isEmpty()) Hint(stringResource(R.string.presence_picked_empty))
            s.picked.sorted().forEach { login ->
                ListedChannelRow(Icons.Default.Person, login, stringResource(R.string.presence_remove, login)) { vm.unpick(login) }
            }
        }
        ChoiceRow(R.string.presence_when, s.whenToRun, PresenceWhen.entries, ::whenLabel, vm::setWhen)
        ChoiceRow(R.string.presence_network, s.network, PresenceNetwork.entries, ::networkLabel, vm::setNetwork)
        ChoiceMenuRow(R.string.presence_limit, s.limitMinutes, PresenceSettings.LIMITS, { limitLabel(it) }, vm::setLimit)
        ChoiceRow(R.string.presence_site, s.site, PresenceSite.entries, ::siteLabel, vm::setSite)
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

@StringRes
private fun channelsLabel(v: PresenceChannels): Int = when (v) {
    PresenceChannels.All -> R.string.presence_channels_all
    PresenceChannels.Picked -> R.string.presence_channels_picked
}

@StringRes
private fun whenLabel(v: PresenceWhen): Int = when (v) {
    PresenceWhen.Watching -> R.string.presence_when_watching
    PresenceWhen.Lurking -> R.string.presence_when_lurking
}

@StringRes
private fun networkLabel(v: PresenceNetwork): Int = when (v) {
    PresenceNetwork.WifiOnly -> R.string.presence_network_wifi
    PresenceNetwork.Any -> R.string.presence_network_any
}

@Composable
private fun limitLabel(minutes: Int) =
    if (minutes <= 0) stringResource(R.string.presence_limit_none) else stringResource(R.string.presence_limit_minutes, minutes)

@StringRes
private fun siteLabel(v: PresenceSite): Int = when (v) {
    PresenceSite.Desktop -> R.string.presence_site_desktop
    PresenceSite.Mobile -> R.string.presence_site_mobile
}
