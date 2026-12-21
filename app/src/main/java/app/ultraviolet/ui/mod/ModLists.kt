package app.ultraviolet.ui.mod

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.mod.ModActions
import app.ultraviolet.mod.ModResult
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.BannedUser
import app.ultraviolet.twitch.helix.BlockedTerm
import app.ultraviolet.twitch.helix.ChannelMember
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The blocked terms and (own channel) banned list, VIPs and moderators of one channel, as the sheet shows them. */
data class ModListsState(
    val terms: List<BlockedTerm>? = null,
    val banned: List<BannedUser>? = null,
    /** The next page of [banned], if there is one. */
    val bannedCursor: String? = null,
    /** The channel's VIPs and moderators (own channel only: Twitch lists them only to the broadcaster). */
    val vips: List<ChannelMember>? = null,
    val mods: List<ChannelMember>? = null,
    /** Twitch shows bans only to the broadcaster. */
    val ownChannel: Boolean = false,
    val error: String? = null,
)

/** Blocked terms (moderators and the broadcaster) and bans and timeouts (the broadcaster) of a channel. */
@HiltViewModel
class ModListsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val actions: ModActions,
    private val session: SessionStore,
) : ViewModel() {
    private val _state = MutableStateFlow(ModListsState())
    val state: StateFlow<ModListsState> = _state.asStateFlow()
    private var channelId: String? = null

    fun load(channel: String) {
        if (channelId == channel) return
        channelId = channel
        val own = session.account?.userId == channel
        _state.value = ModListsState(ownChannel = own)
        viewModelScope.launch {
            when (val r = actions.blockedTerms(channel)) {
                is ModResult.Ok -> _state.update { it.copy(terms = r.value.sortedBy { t -> t.text.lowercase() }) }
                is ModResult.Failed -> _state.update { it.copy(terms = emptyList(), error = describe(context, r.error)) }
            }
        }
        if (own) {
            loadBanned(null)
            loadRoles(channel)
        }
    }

    private fun loadRoles(channel: String) {
        viewModelScope.launch {
            when (val r = actions.vips(channel)) {
                is ModResult.Ok -> _state.update { it.copy(vips = r.value.sortedBy { m -> m.userLogin }) }
                is ModResult.Failed -> _state.update { it.copy(vips = emptyList(), error = describe(context, r.error)) }
            }
        }
        viewModelScope.launch {
            when (val r = actions.moderators(channel)) {
                is ModResult.Ok -> _state.update { it.copy(mods = r.value.sortedBy { m -> m.userLogin }) }
                is ModResult.Failed -> _state.update { it.copy(mods = emptyList(), error = describe(context, r.error)) }
            }
        }
    }

    /** Takes VIP ([vip] true) or moderator status away from [member] in the user's own channel. */
    fun removeRole(member: ChannelMember, vip: Boolean) {
        val channel = channelId ?: return
        viewModelScope.launch {
            val r = if (vip) actions.setVip(channel, member.userId, add = false) else actions.setModerator(channel, member.userId, add = false)
            when (r) {
                is ModResult.Ok -> _state.update { s ->
                    if (vip) s.copy(vips = s.vips.orEmpty().filter { it.userId != member.userId }, error = null)
                    else s.copy(mods = s.mods.orEmpty().filter { it.userId != member.userId }, error = null)
                }
                is ModResult.Failed -> _state.update { it.copy(error = describe(context, r.error)) }
            }
        }
    }

    fun loadBanned(after: String?) {
        val channel = channelId ?: return
        viewModelScope.launch {
            when (val r = actions.banned(channel, after)) {
                is ModResult.Ok -> _state.update {
                    // Each user once: the list is keyed by user, and the same page can arrive twice ("Load more"
                    // tapped twice) or overlap the last one (a ban added meanwhile shifts the pages).
                    val all = ((if (after == null) emptyList() else it.banned.orEmpty()) + r.value.data).distinctBy { b -> b.userId }
                    it.copy(banned = all, bannedCursor = r.value.nextCursor)
                }
                is ModResult.Failed -> _state.update { it.copy(banned = it.banned.orEmpty(), error = describe(context, r.error)) }
            }
        }
    }

    fun addTerm(text: String) {
        val channel = channelId ?: return
        val term = text.trim().takeIf { it.length >= 2 } ?: return
        viewModelScope.launch {
            when (val r = actions.addBlockedTerm(channel, term)) {
                is ModResult.Ok -> _state.update { s -> s.copy(terms = (s.terms.orEmpty().filter { it.id != r.value.id } + r.value).sortedBy { it.text.lowercase() }, error = null) }
                is ModResult.Failed -> _state.update { it.copy(error = describe(context, r.error)) }
            }
        }
    }

    fun removeTerm(term: BlockedTerm) {
        val channel = channelId ?: return
        viewModelScope.launch {
            when (val r = actions.removeBlockedTerm(channel, term.id)) {
                is ModResult.Ok -> _state.update { s -> s.copy(terms = s.terms.orEmpty().filter { it.id != term.id }, error = null) }
                is ModResult.Failed -> _state.update { it.copy(error = describe(context, r.error)) }
            }
        }
    }

    fun unban(user: BannedUser) {
        val channel = channelId ?: return
        viewModelScope.launch {
            when (val r = actions.unban(channel, user.userId)) {
                is ModResult.Ok -> _state.update { s -> s.copy(banned = s.banned.orEmpty().filter { it.userId != user.userId }, error = null) }
                is ModResult.Failed -> _state.update { it.copy(error = describe(context, r.error)) }
            }
        }
    }
}

/** The mod bar's "Blocked terms & bans" sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModListsSheet(channelId: String, onDismiss: () -> Unit) {
    val vm: ModListsViewModel = hiltViewModel(key = "mod-lists:$channelId")
    LaunchedEffect(channelId) { vm.load(channelId) }
    val state by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 560.dp)) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.mod_blocked_terms)) })
                Tab(tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.mod_banned_list)) })
                // Twitch lists VIPs and moderators only to the broadcaster.
                if (state.ownChannel) {
                    Tab(tab == 2, onClick = { tab = 2 }, text = { Text(stringResource(R.string.mod_vips_list)) })
                    Tab(tab == 3, onClick = { tab = 3 }, text = { Text(stringResource(R.string.mod_mods_list)) })
                }
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 8.dp))
            }
            when (tab) {
                0 -> BlockedTermsTab(state, vm)
                1 -> BannedTab(state, vm)
                2 -> RoleTab(state.vips, vip = true, vm)
                else -> RoleTab(state.mods, vip = false, vm)
            }
        }
    }
}

@Composable
private fun BlockedTermsTab(state: ModListsState, vm: ModListsViewModel) {
    var text by rememberSaveable { mutableStateOf("") }
    val add = { vm.addTerm(text); text = "" }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.take(500) },
            label = { Text(stringResource(R.string.mod_blocked_term_add)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = add, enabled = text.trim().length >= 2) { Icon(Icons.Default.Add, stringResource(R.string.mod_blocked_term_add)) }
    }
    val terms = state.terms
    when {
        terms == null -> Text(stringResource(R.string.mod_card_loading), Modifier.padding(16.dp))
        terms.isEmpty() -> Text(stringResource(R.string.mod_blocked_terms_empty), Modifier.padding(16.dp))
        else -> LazyColumn {
            items(terms, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.text, style = MaterialTheme.typography.bodyLarge)
                        t.expiresAt?.takeIf { it.isNotBlank() }?.let {
                            Text(stringResource(R.string.mod_timeout_until, untilText(it)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    IconButton(onClick = { vm.removeTerm(t) }) { Icon(Icons.Default.Close, null) }
                }
            }
        }
    }
}

@Composable
private fun BannedTab(state: ModListsState, vm: ModListsViewModel) {
    if (!state.ownChannel) {
        Text(stringResource(R.string.mod_banned_own_only), Modifier.padding(16.dp))
        return
    }
    val banned = state.banned
    when {
        banned == null -> Text(stringResource(R.string.mod_card_loading), Modifier.padding(16.dp))
        banned.isEmpty() -> Text(stringResource(R.string.mod_banned_empty), Modifier.padding(16.dp))
        else -> LazyColumn {
            items(banned, key = { it.userId }) { b ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(b.userName.ifBlank { b.userLogin }, style = MaterialTheme.typography.bodyLarge)
                        val by = b.moderatorName.ifBlank { b.moderatorLogin }
                        val what = if (b.isTimeout) stringResource(R.string.mod_card_timed_out_until, untilText(b.expiresAt), by)
                        else stringResource(R.string.mod_card_banned_by, by)
                        Text(what + b.reason.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { vm.unban(b) }) { Text(stringResource(R.string.mod_unban)) }
                }
            }
            if (state.bannedCursor != null) item {
                TextButton(onClick = { vm.loadBanned(state.bannedCursor) }, modifier = Modifier.padding(8.dp)) { Text(stringResource(R.string.mod_load_more)) }
            }
        }
    }
}

/** The broadcaster's VIPs ([vip]) or moderators, each with a button that takes the role away. */
@Composable
private fun RoleTab(members: List<ChannelMember>?, vip: Boolean, vm: ModListsViewModel) {
    when {
        members == null -> Text(stringResource(R.string.mod_card_loading), Modifier.padding(16.dp))
        members.isEmpty() -> Text(stringResource(if (vip) R.string.mod_vips_empty else R.string.mod_mods_empty), Modifier.padding(16.dp))
        else -> LazyColumn {
            items(members, key = { it.userId }) { m ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.userName.ifBlank { m.userLogin }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { vm.removeRole(m, vip) }) {
                        Text(stringResource(if (vip) R.string.mod_vip_remove else R.string.mod_mod_remove))
                    }
                }
            }
        }
    }
}
