package app.ultraviolet.ui.accounts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.session.Account
import app.ultraviolet.session.AccountSwitcher
import app.ultraviolet.session.OtherAccount
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.ui.common.ChannelRow
import app.ultraviolet.ui.common.ConfirmDialog
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.settings.LinkRow
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

@HiltViewModel
class AccountsViewModel @Inject constructor(session: SessionStore, private val switcher: AccountSwitcher) : ViewModel(screenScope()) {
    val session: StateFlow<SessionState> = session.state
    val others: StateFlow<List<OtherAccount>> = switcher.others
    val switching: StateFlow<Boolean> = switcher.switching

    fun switchTo(account: Account) = switcher.switchTo(account.userId)
    fun add() = switcher.switchTo(null)
    fun remove(account: Account) {
        switcher.remove(account.userId)
    }
}

/** Home menu entry. */
@Composable
fun AccountsMenuItem(close: () -> Unit, onOpen: () -> Unit) {
    MenuEntry(R.string.accounts_title, Icons.Default.SwitchAccount) { close(); onOpen() }
}

/** Settings, on the account card: who is logged in, opening [AccountsDialog]. Nothing for guests, who log in instead. */
@Composable
fun AccountsRow(vm: AccountsViewModel = hiltViewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    val account = (session as? SessionState.LoggedIn)?.account ?: return
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) AccountsDialog(onDismiss = { open = false }, vm)
    LinkRow(stringResource(R.string.accounts_title), stringResource(R.string.accounts_row_summary, account.displayName), Icons.Default.SwitchAccount) { open = true }
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

/** The accounts on this phone: the one in use, the others to switch to or log out, and adding one. */
@Composable
fun AccountsDialog(onDismiss: () -> Unit, vm: AccountsViewModel = hiltViewModel()) {
    val session by vm.session.collectAsStateWithLifecycle()
    val others by vm.others.collectAsStateWithLifecycle()
    val switching by vm.switching.collectAsStateWithLifecycle()
    AccountsDialogContent((session as? SessionState.LoggedIn)?.account, others, switching, vm::switchTo, vm::add, vm::remove, onDismiss)
}

@Composable
internal fun AccountsDialogContent(
    inUse: Account?,
    others: List<OtherAccount>,
    switching: Boolean,
    onSwitch: (Account) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Account) -> Unit,
    onDismiss: () -> Unit,
) {
    var removing by remember { mutableStateOf<Account?>(null) }
    removing?.let { account ->
        ConfirmDialog(
            stringResource(R.string.accounts_remove_title, account.displayName),
            stringResource(R.string.accounts_remove_text),
            stringResource(R.string.log_out),
            onConfirm = { onRemove(account) },
            onDismiss = { removing = null },
        )
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accounts_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (inUse != null) {
                    ChannelRow(inUse.displayName, stringResource(R.string.accounts_in_use), inUse.profileImageUrl, onClick = onDismiss) {
                        Icon(Icons.Default.Check, null, Modifier.padding(12.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
                others.forEach { other ->
                    OtherAccountRow(other, enabled = !switching, onSwitch) {
                        IconButton(onClick = { removing = other.account }, enabled = !switching) {
                            Icon(Icons.AutoMirrored.Filled.Logout, stringResource(R.string.accounts_remove, other.account.displayName))
                        }
                    }
                }
                Text(
                    stringResource(R.string.accounts_explained),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {
            if (switching) {
                Box(Modifier.padding(horizontal = 24.dp, vertical = 12.dp)) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            } else {
                TextButton(onClick = onAdd) {
                    Icon(Icons.Default.Add, null, Modifier.padding(end = 8.dp).size(18.dp))
                    Text(stringResource(R.string.accounts_add))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !switching) { Text(stringResource(R.string.close)) } },
    )
}

/** Tapping the row switches to it. */
@Composable
private fun OtherAccountRow(other: OtherAccount, enabled: Boolean, onSwitch: (Account) -> Unit, trailing: @Composable () -> Unit = {}) =
    ChannelRow(
        other.account.displayName,
        stringResource(if (other.loggedIn) R.string.accounts_tap else R.string.accounts_login_over),
        other.account.profileImageUrl,
        onClick = { if (enabled) onSwitch(other.account) },
        modifier = Modifier.semantics { role = Role.Button },
    ) { trailing() }

/** On the login screen: the accounts that are still logged in here, to go (back) to one of them. */
@Composable
fun SavedAccounts(modifier: Modifier = Modifier, vm: AccountsViewModel = hiltViewModel()) {
    val others by vm.others.collectAsStateWithLifecycle()
    val switching by vm.switching.collectAsStateWithLifecycle()
    SavedAccountsContent(others, switching, vm::switchTo, modifier)
}

@Composable
internal fun SavedAccountsContent(others: List<OtherAccount>, switching: Boolean, onSwitch: (Account) -> Unit, modifier: Modifier = Modifier) {
    if (others.isEmpty()) return
    Column(modifier.padding(bottom = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.accounts_go_on_as), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
        others.forEach { OtherAccountRow(it, enabled = !switching, onSwitch) }
        if (switching) CircularProgressIndicator(Modifier.padding(top = 8.dp).size(24.dp), strokeWidth = 2.dp)
    }
}
