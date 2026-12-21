package app.ultraviolet.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.streaks.AutoLurk
import app.ultraviolet.streaks.CreatorSupport
import app.ultraviolet.streaks.CreatorSupportPrefs
import app.ultraviolet.follows.Follows
import app.ultraviolet.session.SessionStore
import app.ultraviolet.ui.follow.ChannelRef
import app.ultraviolet.ui.follow.FollowActionsViewModel
import app.ultraviolet.ui.follow.FollowDialogs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CreatorSupportViewModel @Inject constructor(
    private val support: CreatorSupport,
    private val autoLurk: AutoLurk,
    private val follows: Follows,
    private val session: SessionStore,
) : ViewModel() {
    val prefs = support.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, CreatorSupportPrefs())
    val login = support.login.stateIn(viewModelScope, SharingStarted.Eagerly, CreatorSupport.CREATOR_LOGIN)

    private val _prompt = MutableStateFlow(false)
    /** The one-time question is due (see CreatorSupport.checkPrompt). */
    val prompt = _prompt.asStateFlow()

    private val _following = MutableStateFlow<Boolean?>(null)

    /**
     * Whether the account follows the creator's channel: null without an account or while not known. A follow made
     * in the app (Follows.changes) counts at once.
     */
    val following: StateFlow<Boolean?> = combine(_following, follows.changes) { asked, changes -> changes[CreatorSupport.CREATOR_ID] ?: asked }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** With an account, following the creator's channel is offered too. */
    val loggedIn: Boolean get() = session.account != null

    /** Asks Twitch whether the account follows the creator's channel. */
    fun checkFollowing() = viewModelScope.launch {
        if (session.account != null) _following.value = follows.isFollowing(CreatorSupport.CREATOR_ID)
    }

    /** The creator's channel for the follow actions (FollowActionsViewModel). */
    fun channelRef() = ChannelRef(CreatorSupport.CREATOR_ID, login.value, login.value)

    fun exempt() = autoLurk.exempt()
    fun setEnabled(on: Boolean) = viewModelScope.launch { support.setEnabled(on) }
    fun setPriority(on: Boolean) = viewModelScope.launch { support.setPriority(on) }

    fun setPinInSearch(on: Boolean) = viewModelScope.launch { support.setPinInSearch(on) }

    /** App start: whether to ask, and keep the background check running while it is on. */
    fun checkPrompt() = viewModelScope.launch {
        support.ensureScheduled()
        val due = support.checkPrompt()
        // Following is offered in the question too: known before it shows, so the box doesn't jump in.
        if (due && session.account != null) _following.value = follows.isFollowing(CreatorSupport.CREATOR_ID)
        _prompt.value = due
    }

    /**
     * The one-time question answered or dismissed: never asked again. [lurk]: the background lurk goes on, with
     * [priority]. Following is done by the caller (FollowActionsViewModel, whose dialogs explain a failed follow).
     */
    fun answer(lurk: Boolean, priority: Boolean) = viewModelScope.launch {
        _prompt.value = false
        support.setPrompted()
        if (lurk) {
            support.setPriority(priority)
            support.setEnabled(true)
        }
    }
}

/**
 * Settings › Creator support: lurk the app creator's channel (CreatorSupport), optionally with priority, and (with an
 * account) follow it; and whether it is shown on top of the search.
 */
internal fun LazyListScope.creatorSupportSettings() {
    item { CreatorSupportSection() }
}

@Composable
private fun CreatorSupportSection(vm: CreatorSupportViewModel = hiltViewModel()) {
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val login by vm.login.collectAsStateWithLifecycle()
    val following by vm.following.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val followVm: FollowActionsViewModel = hiltViewModel()
    LaunchedEffect(Unit) { vm.checkFollowing() }
    var exempt by remember { mutableStateOf(vm.exempt()) }
    // Back from Android's dialog or settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { exempt = vm.exempt() }
    Column {
        Text(
            stringResource(R.string.creator_support_intro, login),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        SwitchRow(stringResource(R.string.creator_support_switch), stringResource(R.string.creator_support_switch_summary), prefs.enabled) { on ->
            vm.setEnabled(on)
            if (on && !vm.exempt()) requestAutoLurkExemption(context)
        }
        if (prefs.enabled) {
            SwitchRow(stringResource(R.string.creator_support_priority), stringResource(R.string.creator_support_priority_summary), prefs.priority) {
                vm.setPriority(it)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (exempt) Icons.Default.CheckCircle else Icons.Default.BatteryAlert, null,
                    Modifier.size(18.dp),
                    tint = if (exempt) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                Text(
                    stringResource(if (exempt) R.string.autolurk_exempt_ok else R.string.creator_support_exempt_missing),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
                if (!exempt) TextButton(onClick = { requestAutoLurkExemption(context) }) { Text(stringResource(R.string.autolurk_exempt_fix)) }
            }
        }
        SwitchRow(stringResource(R.string.creator_support_pin), stringResource(R.string.creator_support_pin_summary, login), prefs.pinInSearch) {
            vm.setPinInSearch(it)
        }
        if (vm.loggedIn) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.creator_support_follow, login), style = MaterialTheme.typography.titleMedium)
                    Text(
                        stringResource(if (following == true) R.string.creator_support_following else R.string.creator_support_follow_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (following) {
                    true -> Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                    false -> TextButton(onClick = { followVm.setFollowing(vm.channelRef(), true) }) { Text(stringResource(R.string.nav_follow)) }
                    null -> Unit
                }
            }
        }
    }
    FollowDialogs(followVm, confirmUnfollow = null, onConfirmDismiss = {})
}

/**
 * The one-time question, about a week after the app was first opened (CreatorSupport.shouldPrompt): support the
 * creator by lurking their channel (optionally with priority) and, with an account that doesn't follow it yet, by
 * following it. Both start ticked. Any answer, or dismissing it, ends the asking.
 * Returns whether it is showing (the update dialog waits for it rather than opening on top).
 */
@Composable
fun CreatorSupportPrompt(vm: CreatorSupportViewModel = hiltViewModel()): Boolean {
    LaunchedEffect(Unit) { vm.checkPrompt() }
    // Stays after the question closes: a follow Twitch refused is explained (web login, integrity check).
    val followVm: FollowActionsViewModel = hiltViewModel()
    FollowDialogs(followVm, confirmUnfollow = null, onConfirmDismiss = {})
    val show by vm.prompt.collectAsStateWithLifecycle()
    if (!show) return false
    val login by vm.login.collectAsStateWithLifecycle()
    val following by vm.following.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Both ticked to start with; following only offered with an account that doesn't follow yet.
    val offerFollow = vm.loggedIn && following == false
    var lurk by remember { mutableStateOf(true) }
    var priority by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { vm.answer(lurk = false, priority = false) },
        title = { Text(stringResource(R.string.creator_support_prompt_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(if (offerFollow) R.string.creator_support_prompt_text_follow else R.string.creator_support_prompt_text, login))
                PromptCheck(stringResource(R.string.creator_support_prompt_lurk), lurk) { lurk = it }
                if (lurk) PromptCheck(stringResource(R.string.creator_support_prompt_priority), priority, indent = true) { priority = it }
                if (offerFollow) PromptCheck(stringResource(R.string.creator_support_prompt_follow, login), follow) { follow = it }
            }
        },
        confirmButton = {
            TextButton(
                enabled = lurk || (offerFollow && follow),
                onClick = {
                    vm.answer(lurk = lurk, priority = lurk && priority)
                    if (offerFollow && follow) followVm.setFollowing(vm.channelRef(), true)
                    if (lurk && !vm.exempt()) requestAutoLurkExemption(context)
                },
            ) { Text(stringResource(R.string.creator_support_prompt_yes)) }
        },
        dismissButton = { TextButton(onClick = { vm.answer(lurk = false, priority = false) }) { Text(stringResource(R.string.creator_support_prompt_no)) } },
    )
    return true
}

/** A ticked choice in the creator support question; the whole row toggles it. */
@Composable
private fun PromptCheck(label: String, checked: Boolean, indent: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, start = if (indent) 24.dp else 0.dp).clickable { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
