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
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.flow.collectLatest

// The channel screen's hooks into the mod toolkit. ChannelScreen only places these; everything else lives here.

/** Row actions for ChatList, or null while the user isn't known to moderate this channel. */
@Composable
fun rememberChatModHooks(vm: ChannelModViewModel): ChatModHooks? {
    val isMod by vm.isMod.collectAsStateWithLifecycle()
    var banTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var warnTarget by remember { mutableStateOf<ChatMessage?>(null) }
    var pinTarget by remember { mutableStateOf<ChatMessage?>(null) }
    warnTarget?.let { m ->
        ReasonDialog(
            title = stringResource(R.string.mod_warn_title, m.displayName),
            text = stringResource(R.string.mod_warn_text),
            confirm = stringResource(R.string.mod_warn),
            reasonRequired = true,
            onDismiss = { warnTarget = null },
            onConfirm = { reason -> warnTarget = null; vm.warn(m.userId, m.displayName, reason) },
        )
    }
    pinTarget?.let { m ->
        PinDurationDialog(
            title = stringResource(R.string.mod_pin_title, m.displayName),
            onDismiss = { pinTarget = null },
            onPick = { seconds -> pinTarget = null; vm.pin(m, seconds) },
        )
    }
    banTarget?.let { m ->
        ReasonDialog(
            title = stringResource(R.string.mod_ban_confirm_title, m.displayName),
            text = stringResource(R.string.mod_ban_confirm_text),
            confirm = stringResource(R.string.mod_ban),
            reasonRequired = false,
            onDismiss = { banTarget = null },
            onConfirm = { reason -> banTarget = null; vm.ban(m.userId, m.displayName, reason) },
        )
    }
    return remember(vm, isMod) {
        if (!isMod) null else ChatModHooks(
            canAct = vm::canActOn,
            onUser = { vm.openUserCard(it) },
            onDelete = vm::delete,
            onTimeout = { vm.timeout(it.userId, it.displayName, ChannelModViewModel.SWIPE_TIMEOUT_SECONDS) },
            onBan = { banTarget = it },
            onBotWave = vm::openBotWave,
            onWarn = { warnTarget = it },
            onPin = { pinTarget = it },
        )
    }
}

/** Results of mod actions ("Timed out x for 10 minutes · Undo"); a new one replaces the one showing. */
@Composable
fun ModSnackbarHost(vm: ChannelModViewModel, modifier: Modifier = Modifier) {
    val host = remember { SnackbarHostState() }
    val context = LocalContext.current
    val undo = stringResource(R.string.mod_undo)
    LaunchedEffect(vm) {
        vm.snackbar.collectLatest { snack ->
            val result = host.showSnackbar(
                message = snack.text.resolve(context),
                actionLabel = if (snack.undo != null) undo else null,
                withDismissAction = snack.undo == null,
                duration = if (snack.undo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) snack.undo?.invoke()
        }
    }
    SnackbarHost(host, modifier)
}

/** The mod bar plus the AutoMod queue sheet it opens; nothing for non-moderators. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelModBar(vm: ChannelModViewModel, modifier: Modifier = Modifier) {
    val isMod by vm.isMod.collectAsStateWithLifecycle()
    if (!isMod) return
    val bar by vm.bar.collectAsStateWithLifecycle()
    var queue by rememberSaveable { mutableStateOf(false) }
    var lists by rememberSaveable { mutableStateOf(false) }
    ModBar(bar, vm, onOpenQueue = { queue = true }, modifier = modifier, onOpenLists = { lists = true })
    val channelId by vm.channelId.collectAsStateWithLifecycle()
    if (lists) channelId?.let { id -> ModListsSheet(id, onDismiss = { lists = false }) }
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

/** The user card and bot-wave dialog, whenever the view model has one open. */
@Composable
fun ChannelModDialogs(
    vm: ChannelModViewModel,
    cardExtras: @Composable (UserCardState) -> Unit = {},
    /** Draws a message of the card's history (null: plain text). */
    cardMessage: (@Composable (app.ultraviolet.mod.db.StoredMessage) -> Unit)? = null,
) {
    val card by vm.card.collectAsStateWithLifecycle()
    val wave by vm.botWave.collectAsStateWithLifecycle()
    card?.let { if (cardMessage != null) UserCardSheet(it, vm, cardExtras, cardMessage) else UserCardSheet(it, vm, cardExtras) }
    wave?.let { BotWaveDialog(it, vm) }
}
