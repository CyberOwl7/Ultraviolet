package app.ultraviolet.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.R
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.theme.TwitchPurple
import kotlinx.coroutines.delay

/**
 * Rewards and Bits & subs as floating buttons over the chat, on top of the points bar's own buttons (balance and
 * diamond, which stay as they are). They show their names for the first seconds on a channel, then shrink to icons.
 * They sit where no recent line is: below the lines while chat doesn't fill its room yet, else at the top, over the
 * oldest lines in sight. A long press offers to move them into the bar (Settings › Chat has the same switch), and a
 * dialog then says where they went and what they do.
 *
 * [roomBelow]: the empty room under the newest line, in pixels (ChatList's overlay). [hidden]: not now (typing).
 */
@Composable
fun BoxScope.FloatingChatButtons(chatVm: ChannelChatViewModel, roomBelow: () -> Int, hidden: Boolean = false) {
    val prefs by chatVm.prefs.collectAsStateWithLifecycle()
    val points by chatVm.points.collectAsStateWithLifecycle()
    var moved by rememberSaveable { mutableStateOf(false) }
    if (moved) ChatButtonsMovedDialog(onUndo = { chatVm.setFloatingChatButtons(true) }, onDismiss = { moved = false })

    val onRewards = chatVm::openRewards.takeIf { points.canRedeem }
    val onBits = chatVm::openBits.takeIf { points.balance != null }
    // Their names at first, so they're found; then icons only, to cover less of the chat (also after they were away).
    var named by rememberSaveable { mutableStateOf(true) }
    var height by remember { mutableIntStateOf(0) }
    val margin = with(LocalDensity.current) { EDGE.roundToPx() }
    val below by remember { derivedStateOf { height > 0 && roomBelow() >= height + 2 * margin } }
    var menu by remember { mutableStateOf(false) }

    AnimatedVisibility(
        prefs.floatingChatButtons && !hidden && (onRewards != null || onBits != null),
        modifier = Modifier.align(if (below) Alignment.BottomEnd else Alignment.TopEnd).padding(EDGE),
        enter = fadeIn(Motion.enter()),
        exit = fadeOut(Motion.exit()),
    ) {
        LaunchedEffect(Unit) {
            delay(NAMES_SHOWN_MS)
            named = false
        }
        Column(
            Modifier.onSizeChanged { height = it.height },
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            onRewards?.let {
                FloatingChatButton(
                    Icons.Default.Stars, stringResource(R.string.floating_rewards), stringResource(R.string.rewards_open), named,
                    container = MaterialTheme.colorScheme.tertiaryContainer, content = MaterialTheme.colorScheme.onTertiaryContainer,
                    onClick = it, onLongClick = { menu = true },
                )
            }
            onBits?.let {
                FloatingChatButton(
                    Icons.Default.Diamond, stringResource(R.string.floating_bits), stringResource(R.string.bits_open), named,
                    container = TwitchPurple, content = Color.White,
                    onClick = it, onLongClick = { menu = true },
                )
            }
        }
        AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            AppMenuItem(
                text = { Text(stringResource(R.string.floating_move_to_bar)) },
                onClick = {
                    menu = false
                    moved = true
                    chatVm.setFloatingChatButtons(false)
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FloatingChatButton(
    icon: ImageVector,
    name: String,
    description: String,
    named: Boolean,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Surface(
        color = container.copy(alpha = 0.94f),
        contentColor = content,
        shape = shape,
        shadowElevation = 4.dp,
        modifier = Modifier.clip(shape).combinedClickable(
            onClickLabel = description,
            onLongClickLabel = stringResource(R.string.floating_move_to_bar),
            onClick = onClick,
            onLongClick = onLongClick,
        ),
    ) {
        Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, if (named) null else description, Modifier.size(20.dp))
            AnimatedVisibility(named, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, modifier = Modifier.padding(start = 6.dp, end = 2.dp))
            }
        }
    }
}

/** Says where the floating buttons went (the points bar above chat) and what each one there does. */
@Composable
fun ChatButtonsMovedDialog(onUndo: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Stars, null) },
        title = { Text(stringResource(R.string.floating_moved_title)) },
        text = { Text(stringResource(R.string.floating_moved_text)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.floating_moved_ok)) } },
        dismissButton = {
            TextButton(onClick = { onUndo(); onDismiss() }) { Text(stringResource(R.string.undo)) }
        },
    )
}

private const val NAMES_SHOWN_MS = 8_000L
private val EDGE = 8.dp
