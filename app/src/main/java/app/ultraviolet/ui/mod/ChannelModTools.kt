package app.ultraviolet.ui.mod

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.ui.channel.ChatModHooks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

// The channel screen's hooks into the mod toolkit. ChannelScreen only places these; everything else lives here.

/** Row actions for ChatList, or null while the user isn't known to moderate this channel. */
@Composable
fun rememberChatModHooks(vm: ChannelModViewModel): ChatModHooks? {
    val isMod = vm.channelId.collectAsStateWithLifecycle().value != null
    var banTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var warnTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var pinTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var timeoutTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var actionsTarget by remember { mutableStateOf<ChatMessage?>(null) }
    // Not read here: only the held messages' rows are drawn again when it changes.
    val held = vm.held.collectAsStateWithLifecycle()
    warnTarget?.let { m ->
        WarnDialog(m.displayName, onDismiss = { warnTarget = null }) { reason -> vm.warn(m.userId, m.displayName, reason) }
    }
    pinTarget?.let { m ->
        PinDurationDialog(
            title = stringResource(R.string.mod_pin_title, m.displayName),
            onDismiss = { pinTarget = null },
            onPick = { seconds -> pinTarget = null; vm.pin(m, seconds) },
        )
    }
    banTarget?.let { m ->
        BanDialog(m.displayName, onDismiss = { banTarget = null }) { reason -> vm.ban(m.userId, m.displayName, reason) }
    }
    timeoutTarget?.let { m ->
        CustomTimeoutDialog(m.displayName, onDismiss = { timeoutTarget = null }) { seconds, reason ->
            timeoutTarget = null
            vm.timeout(m.userId, m.displayName, seconds, reason)
        }
    }
    val hooks = remember(vm, isMod) {
        if (!isMod) null else ChatModHooks(
            canAct = vm::canActOn,
            isMine = vm::isMine,
            onUser = { vm.openUserCard(it) },
            onDelete = vm::delete,
            onActions = { actionsTarget = it },
            onTimeout = { m, seconds -> vm.timeout(m.userId, m.displayName, seconds) },
            onCustomTimeout = { timeoutTarget = it },
            onBan = { banTarget = it },
            onBotWave = vm::openBotWave,
            onWarn = { warnTarget = it },
            onPin = { pinTarget = it },
            held = held,
            onHeld = vm::resolveAutoMod,
        )
    }
    actionsTarget?.let { m -> hooks?.let { MessageActionsSheet(m, it, onDismiss = { actionsTarget = null }) } }
    return hooks
}

/**
 * Results of mod actions ("Timed out x for 10 minutes · Undo"); a new one replaces the one showing. [closable]: those
 * without Undo have an × to put them away.
 */
@Composable
fun ModSnackbarHost(snackbar: Flow<ModSnack>, modifier: Modifier = Modifier, closable: Boolean = true) {
    val host = remember { SnackbarHostState() }
    val context = LocalContext.current
    val undo = stringResource(R.string.undo)
    val relogin = stringResource(R.string.relogin_note_action)
    val actions by rememberUpdatedState(app.ultraviolet.ui.nav.LocalAppActions.current)
    LaunchedEffect(snackbar) {
        snackbar.collectLatest { snack ->
            val action = if (snack.relogin) relogin else undo.takeIf { snack.undo != null }
            val result = host.showSnackbar(
                message = snack.text.resolve(context),
                actionLabel = action,
                withDismissAction = closable && action == null,
                duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) if (snack.relogin) actions.openRelogin() else snack.undo?.invoke()
        }
    }
    SnackbarHost(host, modifier)
}

/** The mod bar plus the AutoMod queue sheet it opens; nothing for non-moderators. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelModBar(vm: ChannelModViewModel, modifier: Modifier = Modifier) {
    val channelId = vm.channelId.collectAsStateWithLifecycle().value ?: return
    val bar by vm.bar.collectAsStateWithLifecycle()
    var queue by rememberSaveable { mutableStateOf(false) }
    var lists by rememberSaveable { mutableStateOf(false) }
    var undo by rememberSaveable { mutableStateOf(false) }
    val punished by vm.punished.collectAsStateWithLifecycle()
    // Timeouts that ran out leave the list by themselves.
    val now by produceState(System.currentTimeMillis(), punished) {
        while (punished.isNotEmpty()) {
            value = System.currentTimeMillis()
            delay(UNDO_TICK_MS)
        }
    }
    val undoable = remember(punished, now) { punished.filter { it.lastsAt(now) } }
    ModBar(bar, vm, undoable.size, onOpenUndo = { undo = true }, onOpenQueue = { queue = true }, onOpenLists = { lists = true }, modifier = modifier)
    if (undo) {
        // The last one undone (or run out): nothing left to show.
        if (undoable.isEmpty()) LaunchedEffect(Unit) { undo = false }
        else PunishmentsSheet(undoable, onUndo = { p -> vm.undo(p, onFailed = { undo = false }) }, onDismiss = { undo = false })
    }
    if (lists) ModListsSheet(channelId, onDismiss = { lists = false })
    if (queue) {
        val feed by vm.feed.collectAsStateWithLifecycle()
        ModalBottomSheet(onDismissRequest = { queue = false }) {
            Text(
                stringResource(R.string.mod_tab_automod),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            AutoModQueue(feed.autoMod, vm::resolveAutoMod, Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 520.dp))
        }
    }
}

private const val UNDO_TICK_MS = 5_000L

/** The user card and bot-wave dialog, whenever the view model has one open. */
@Composable
fun ChannelModDialogs(
    vm: ChannelModViewModel,
    cardExtras: @Composable (UserCardState) -> Unit,
    /** Draws a message of the card's history. */
    cardMessage: @Composable (app.ultraviolet.mod.db.StoredMessage) -> Unit,
) {
    val card by vm.card.collectAsStateWithLifecycle()
    val wave by vm.botWave.collectAsStateWithLifecycle()
    card?.let { UserCardSheet(it, vm, cardExtras, cardMessage) }
    wave?.let { BotWaveDialog(it, vm) }
}
