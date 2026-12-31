package app.ultraviolet.ui.mod

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.ultraviolet.background.screenScope
import app.ultraviolet.mod.ModActions
import app.ultraviolet.mod.ModResult
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.BannedUser
import app.ultraviolet.twitch.helix.BlockedTerm
import app.ultraviolet.twitch.helix.ChannelMember
import app.ultraviolet.ui.common.ErrorNote
import app.ultraviolet.ui.common.Loading
import app.ultraviolet.ui.common.QuietNote
import app.ultraviolet.ui.common.ReadingList
import app.ultraviolet.ui.common.TextTab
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
    /** [error] is about a list that didn't load. */
    val loadFailed: Boolean = false,
)

/** Blocked terms (moderators and the broadcaster) and bans and timeouts (the broadcaster) of a channel. */
@HiltViewModel
class ModListsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val actions: ModActions,
    private val session: SessionStore,
) : ViewModel(screenScope()) {
    private val _state = MutableStateFlow(ModListsState())
    val state: StateFlow<ModListsState> = _state.asStateFlow()
    private var channelId: String? = null

    /** Reads [channel]'s lists, each time the sheet opens; what was there stays up meanwhile. */
    fun load(channel: String) {
        val own = session.account?.userId == channel
        if (channelId != channel) _state.value = ModListsState(ownChannel = own) else _state.update { it.copy(error = null, loadFailed = false) }
        channelId = channel
        ask({ actions.blockedTerms(it) }, failed = { it.copy(terms = it.terms.orEmpty(), loadFailed = true) }) { s, terms -> s.copy(terms = terms.sortedBy { it.text.lowercase() }) }
        if (own) {
            loadBanned(null)
            ask({ actions.vips(it) }, failed = { it.copy(vips = it.vips.orEmpty(), loadFailed = true) }) { s, vips -> s.copy(vips = vips.sortedBy { it.userLogin }) }
            ask({ actions.moderators(it) }, failed = { it.copy(mods = it.mods.orEmpty(), loadFailed = true) }) { s, mods -> s.copy(mods = mods.sortedBy { it.userLogin }) }
        }
    }

    fun loadBanned(after: String?) = ask({ actions.banned(it, after) }, failed = { it.copy(banned = it.banned.orEmpty(), loadFailed = true) }) { s, page ->
        // Each user once: the list is keyed by user, and the same page can arrive twice ("Load more" tapped twice) or
        // overlap the last one (a ban added meanwhile shifts the pages).
        val all = ((if (after == null) emptyList() else s.banned.orEmpty()) + page.data).distinctBy { it.userId }
        s.copy(banned = all, bannedCursor = page.nextCursor)
    }

    /** Takes VIP ([vip] true) or moderator status away from [member] in the user's own channel. */
    fun removeRole(member: ChannelMember, vip: Boolean) = ask({
        if (vip) actions.setVip(it, member.userId, add = false) else actions.setModerator(it, member.userId, add = false)
    }) { s, _ ->
        if (vip) s.copy(vips = s.vips.orEmpty().filter { it.userId != member.userId }, error = null, loadFailed = false)
        else s.copy(mods = s.mods.orEmpty().filter { it.userId != member.userId }, error = null, loadFailed = false)
    }

    fun addTerm(text: String) {
        val term = text.trim().takeIf { it.length >= 2 } ?: return
        ask({ actions.addBlockedTerm(it, term) }) { s, added ->
            s.copy(terms = (s.terms.orEmpty().filter { it.id != added.id } + added).sortedBy { it.text.lowercase() }, error = null, loadFailed = false)
        }
    }

    fun removeTerm(term: BlockedTerm) = ask({ actions.removeBlockedTerm(it, term.id) }) { s, _ ->
        s.copy(terms = s.terms.orEmpty().filter { it.id != term.id }, error = null, loadFailed = false)
    }

    fun unban(user: BannedUser) = ask({ actions.unban(it, user.userId) }) { s, _ ->
        s.copy(banned = s.banned.orEmpty().filter { it.userId != user.userId }, error = null, loadFailed = false)
    }

    /**
     * Asks Twitch with [call] (given the channel's ID) and puts the answer into the state with [ok]. A failure is shown
     * above the list; [failed] says what else it changes (a list that didn't load is empty, not still loading).
     */
    private fun <T> ask(
        call: suspend (channelId: String) -> ModResult<T>,
        failed: (ModListsState) -> ModListsState = { it },
        ok: (ModListsState, T) -> ModListsState,
    ) {
        val channel = channelId ?: return
        viewModelScope.launch {
            val r = call(channel)
            _state.update { s ->
                when (r) {
                    is ModResult.Ok -> ok(s, r.value)
                    is ModResult.Failed -> failed(s).copy(error = describe(context, r.error))
                }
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
    var ask by remember { mutableStateOf<ModAsk?>(null) }
    ModAskDialog(ask) { ask = null }
    val onAsk = { question: ModQuestion, run: () -> Unit -> ask = ModAsk(question) { run() } }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().heightIn(min = 240.dp, max = 560.dp)) {
            val everyones = @Composable {
                TextTab(R.string.mod_blocked_terms, tab == 0) { tab = 0 }
                TextTab(R.string.mod_banned_list, tab == 1) { tab = 1 }
            }
            // Twitch lists VIPs and moderators only to the broadcaster. Four names don't fit side by side in every language.
            if (state.ownChannel) {
                PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                    everyones()
                    TextTab(R.string.mod_vips_list, tab == 2) { tab = 2 }
                    TextTab(R.string.mod_mods_list, tab == 3) { tab = 3 }
                }
            } else {
                PrimaryTabRow(selectedTabIndex = tab) { everyones() }
            }
            state.error?.let {
                if (state.loadFailed) ErrorNote(it, onRetry = { vm.load(channelId) }, Modifier.padding(16.dp, 8.dp))
                else Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp, 8.dp))
            }
            when (tab) {
                0 -> BlockedTermsTab(state, vm, onAsk)
                1 -> BannedTab(state, vm, onAsk)
                2 -> RoleTab(state.vips, vip = true, vm, onAsk)
                else -> RoleTab(state.mods, vip = false, vm, onAsk)
            }
        }
    }
}

@Composable
private fun BlockedTermsTab(state: ModListsState, vm: ModListsViewModel, onAsk: (ModQuestion, () -> Unit) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val term = text.trim()
    val add = { if (term.length >= 2) onAsk(ModQuestions.blockTerm(term, add = true)) { vm.addTerm(term); text = "" } }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            text, { text = it.take(500) },
            label = { Text(stringResource(R.string.mod_blocked_term_add)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { add() }),
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = add, enabled = term.length >= 2) { Icon(Icons.Default.Add, stringResource(R.string.mod_blocked_term_add)) }
    }
    val terms = state.terms
    when {
        terms == null -> Loading()
        terms.isEmpty() -> QuietNote(stringResource(R.string.mod_blocked_terms_empty))
        else -> ReadingList {
            items(terms, key = { it.id }) { t ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(t.text, style = MaterialTheme.typography.bodyLarge)
                        t.expiresAt?.takeIf { it.isNotBlank() }?.let {
                            Text(stringResource(R.string.mod_timeout_until, untilText(it)), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    IconButton(onClick = { onAsk(ModQuestions.blockTerm(t.text, add = false)) { vm.removeTerm(t) } }) { Icon(Icons.Default.Close, stringResource(R.string.mod_unblock_term)) }
                }
            }
        }
    }
}

@Composable
private fun BannedTab(state: ModListsState, vm: ModListsViewModel, onAsk: (ModQuestion, () -> Unit) -> Unit) {
    if (!state.ownChannel) {
        QuietNote(stringResource(R.string.mod_banned_own_only))
        return
    }
    val banned = state.banned
    when {
        banned == null -> Loading()
        banned.isEmpty() -> QuietNote(stringResource(R.string.mod_banned_empty))
        else -> ReadingList {
            items(banned, key = { it.userId }) { b ->
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(b.userName.ifBlank { b.userLogin }, style = MaterialTheme.typography.bodyLarge)
                        Text(banText(b), style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { onAsk(ModQuestions.unban(b.userName.ifBlank { b.userLogin })) { vm.unban(b) } }) { Text(stringResource(R.string.mod_unban)) }
                }
            }
            if (state.bannedCursor != null) item {
                TextButton(onClick = { vm.loadBanned(state.bannedCursor) }, modifier = Modifier.padding(8.dp)) { Text(stringResource(R.string.load_more)) }
            }
        }
    }
}

/** The broadcaster's VIPs ([vip]) or moderators, each with a button that takes the role away. */
@Composable
private fun RoleTab(members: List<ChannelMember>?, vip: Boolean, vm: ModListsViewModel, onAsk: (ModQuestion, () -> Unit) -> Unit) {
    when {
        members == null -> Loading()
        members.isEmpty() -> QuietNote(stringResource(if (vip) R.string.mod_vips_empty else R.string.mod_mods_empty))
        else -> ReadingList {
            items(members, key = { it.userId }) { m ->
                val name = m.userName.ifBlank { m.userLogin }
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onAsk(if (vip) ModQuestions.vip(name, add = false) else ModQuestions.moderator(name, add = false)) { vm.removeRole(m, vip) } }) {
                        Text(stringResource(if (vip) R.string.mod_vip_remove else R.string.mod_mod_remove))
                    }
                }
            }
        }
    }
}
