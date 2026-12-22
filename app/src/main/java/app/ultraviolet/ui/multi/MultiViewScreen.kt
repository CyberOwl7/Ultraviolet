package app.ultraviolet.ui.multi

import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewQuilt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.ContentFrame
import app.ultraviolet.R
import app.ultraviolet.multi.MultiLayout
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.playback.Ear
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.LightStatusBarIcons
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.theme.LiveRed
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

/**
 * Several streams at once: Grid, Focus (one large) or Stack. Tap a stream to hear only it; its speaker icon adds it to
 * what's heard or mutes it, so several can be heard at once, each in both ears or one. Hold it (or its ⋮) for that,
 * to make it the large one, move it, open its channel or remove it.
 */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MultiViewScreen(onBack: () -> Unit, openChannel: (String) -> Unit, vm: MultiViewModel = hiltViewModel()) {
    val setup by vm.setup.collectAsStateWithLifecycle()
    val tiles by vm.tiles.collectAsStateWithLifecycle()
    val undoReset by vm.undoReset.collectAsStateWithLifecycle()
    // Typing in the chat: the bar goes and the streams shrink so the chat and its box stay above the keyboard.
    val typing = WindowInsets.isImeVisible
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var adding by rememberSaveable { mutableStateOf(false) }
    var chrome by rememberSaveable { mutableStateOf(true) }
    // Off by default: four streams are enough work for the phone; the chat button opens it.
    var chat by rememberSaveable { mutableStateOf(false) }

    // Out of sight: the app left or the screen off (the streams go on, per Settings › Picture-in-picture &
    // background), or another screen of the app on top (they pause; its stream plays). Back: as they were.
    val activity = LocalActivity.current
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        when {
            activity == null || activity.isChangingConfigurations -> Unit
            // The activity stops first, then this screen: still started means another screen covers this one.
            (activity as? ComponentActivity)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == true -> vm.onCovered()
            else -> vm.onLeft(screenOff = activity.getSystemService(PowerManager::class.java)?.isInteractive == false)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { vm.onBack() }
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    LightStatusBarIcons(activity)
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().imePadding()
            // Landscape: the camera cutout sits at a side; keep the tiles' names and the chat box clear of it.
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
        // Folds as it fades: the streams move up with it instead of jumping when it is gone.
        AnimatedVisibility(
            (chrome || tiles.isEmpty()) && !typing,
            enter = fadeIn(Motion.enter()) + expandVertically(Motion.enter()),
            exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.move()),
        ) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                // The title only where it fits on one line (landscape, tablets): in portrait the buttons leave it a
                // sliver, and it wrapped into a column of single letters.
                var titleFits by remember { mutableStateOf(false) } // hidden until measured: no clipped flash
                Text(
                    stringResource(R.string.multi_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { titleFits = !it.hasVisualOverflow },
                    modifier = Modifier.weight(1f).alpha(if (titleFits) 1f else 0f),
                )
                SingleChoiceSegmentedButtonRow {
                    val layouts = MultiLayout.entries
                    layouts.forEachIndexed { i, layout ->
                        SegmentedButton(
                            selected = setup.layout == layout,
                            onClick = { vm.setLayout(layout) },
                            shape = SegmentedButtonDefaults.itemShape(i, layouts.size),
                            icon = {},
                            label = { Icon(layout.icon, stringResource(layout.label), Modifier.size(18.dp)) },
                        )
                    }
                }
                IconButton(onClick = { chat = !chat }, enabled = tiles.isNotEmpty()) {
                    Icon(
                        if (chat) Icons.AutoMirrored.Filled.Chat else Icons.AutoMirrored.Outlined.Chat,
                        stringResource(if (chat) R.string.multi_chat_hide else R.string.multi_chat_show),
                    )
                }
                IconButton(onClick = { adding = true }, enabled = tiles.size < MultiStreams.MAX) {
                    Icon(Icons.Default.Add, stringResource(R.string.multi_add))
                }
                IconButton(onClick = { chat = false; vm.reset() }, enabled = tiles.isNotEmpty()) {
                    Icon(Icons.Default.RestartAlt, stringResource(R.string.multi_reset))
                }
            }
        }
        undoReset?.let {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.inverseSurface).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.multi_reset_done),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = vm::undoResetNow) { Text(stringResource(R.string.multi_reset_undo), color = MaterialTheme.colorScheme.inversePrimary) }
            }
        }
        MultiChatSplit(
            showChat = chat && tiles.isNotEmpty(),
            landscape = landscape,
            typing = typing,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            if (tiles.isEmpty()) {
                EmptyMulti(onAdd = { adding = true }, modifier = Modifier.align(Alignment.Center))
            } else {
                val heard = setup.heard
                val tile: @Composable (TileUi, Modifier) -> Unit = { t, modifier ->
                    StreamTile(
                        tile = t,
                        vm = vm,
                        heard = t.login in heard,
                        heardCount = heard.size,
                        ear = setup.ear(t.login),
                        index = setup.logins.indexOf(t.login),
                        count = tiles.size,
                        onToggleChrome = { chrome = !chrome },
                        openChannel = openChannel,
                        modifier = modifier,
                    )
                }
                // A shrunk layout leaves black margins: a tap there shows or hides the bar, as a tap on a tile does.
                Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null) { chrome = !chrome })
                MultiLayoutBox(tiles, setup.layout, landscape, tile)
            }
        }
    }
    if (adding) {
        AddStreamDialog(vm, existing = setup.logins, onDismiss = { adding = false })
    }
}

private val MultiLayout.icon
    get() = when (this) {
        MultiLayout.Grid -> Icons.Default.GridView
        MultiLayout.Focus -> Icons.Default.ViewQuilt
        MultiLayout.Stack -> Icons.Default.ViewAgenda
    }

private val MultiLayout.label
    get() = when (this) {
        MultiLayout.Grid -> R.string.multi_layout_grid
        MultiLayout.Focus -> R.string.multi_layout_focus
        MultiLayout.Stack -> R.string.multi_layout_stack
    }

/**
 * Arranges the tiles for [layout]; in landscape the Focus strip goes to the side and the Stack becomes a row.
 * Every arrangement but the portrait Stack (which scrolls) keeps its tiles 16:9: the whole group is sized to the
 * largest box of its shape that fits ([fitted]) and centred, so a short space (chat open, keyboard up) scales the
 * layout down instead of squashing the tiles or pushing the small ones out of sight.
 */
@Composable
private fun MultiLayoutBox(
    tiles: List<TileUi>,
    layout: MultiLayout,
    landscape: Boolean,
    tile: @Composable (TileUi, Modifier) -> Unit,
) {
    val gap = Arrangement.spacedBy(2.dp)
    val n = tiles.size
    // The group's shape (null: the portrait Stack scrolls instead).
    val ratio = groupRatio(layout, n, landscape) ?: 0f
    when {
        n == 1 -> tile(tiles[0], fitted(ratio))
        layout == MultiLayout.Focus -> {
            // One large and, beside or under it, a strip with room for FOCUS_SLOTS small ones (each 16:9).
            val main = tiles.first()
            val rest = tiles.drop(1)
            if (landscape) {
                Row(fitted(ratio), horizontalArrangement = gap) {
                    tile(main, Modifier.weight(FOCUS_SLOTS.toFloat()).fillMaxHeight())
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = gap) {
                        StripSlots(rest.size) { rest.forEach { tile(it, Modifier.weight(1f).fillMaxWidth()) } }
                    }
                }
            } else {
                Column(fitted(ratio), verticalArrangement = gap) {
                    tile(main, Modifier.weight(FOCUS_SLOTS.toFloat()).fillMaxWidth())
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = gap) {
                        StripSlots(rest.size) { rest.forEach { tile(it, Modifier.weight(1f).fillMaxHeight()) } }
                    }
                }
            }
        }
        layout == MultiLayout.Stack -> {
            if (landscape) {
                Row(fitted(ratio), horizontalArrangement = gap) {
                    tiles.forEach { tile(it, Modifier.weight(1f).fillMaxHeight()) }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = gap) {
                    tiles.forEach { tile(it, Modifier.fillMaxWidth().aspectRatio(TILE)) }
                }
            }
        }
        // Grid: two in a line (side by side in landscape, stacked in portrait), then 2×2.
        n == 2 -> if (landscape) {
            Row(fitted(ratio), horizontalArrangement = gap) { tiles.forEach { tile(it, Modifier.weight(1f).fillMaxHeight()) } }
        } else {
            Column(fitted(ratio), verticalArrangement = gap) { tiles.forEach { tile(it, Modifier.weight(1f).fillMaxWidth()) } }
        }
        else -> Column(fitted(ratio), verticalArrangement = gap) {
            tiles.chunked(2).forEach { pair ->
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = gap) {
                    pair.forEach { tile(it, Modifier.weight(1f).fillMaxHeight()) }
                    if (pair.size == 1) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

/** The largest box of [ratio] (width / height) that fits the space, centred in it. */
private fun fitted(ratio: Float) = Modifier.fillMaxSize().wrapContentSize(Alignment.Center).aspectRatio(ratio)

/**
 * The Focus strip's [FOCUS_SLOTS] equal slots, [used] of them filled by [content] (weight 1 each) and the rest split as
 * empty space on both sides, so the small tiles stay centred and the same size; Fit letterboxes the 2dp gaps.
 */
@Composable
private fun RowScope.StripSlots(used: Int, content: @Composable RowScope.() -> Unit) {
    val spare = (FOCUS_SLOTS - used) / 2f
    if (spare > 0f) Box(Modifier.weight(spare))
    content()
    if (spare > 0f) Box(Modifier.weight(spare))
}

@Composable
private fun ColumnScope.StripSlots(used: Int, content: @Composable ColumnScope.() -> Unit) {
    val spare = (FOCUS_SLOTS - used) / 2f
    if (spare > 0f) Box(Modifier.weight(spare))
    content()
    if (spare > 0f) Box(Modifier.weight(spare))
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StreamTile(
    tile: TileUi,
    vm: MultiViewModel,
    heard: Boolean,
    heardCount: Int,
    ear: Ear,
    index: Int,
    count: Int,
    onToggleChrome: () -> Unit,
    openChannel: (String) -> Unit,
    modifier: Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val player = vm.player(tile.login)
    Box(
        modifier
            .background(Color.Black)
            // Each channel has its colour (the chat marks its messages with it); the one heard has a thicker frame.
            .border(if (heard && count > 1) 3.dp else 1.dp, if (count > 1) multiColor(index) else Color.Transparent)
            .combinedClickable(
                onClick = { if (heard) onToggleChrome() else vm.listenTo(tile.login) },
                onLongClick = { menu = true },
            ),
    ) {
        if (player != null && tile.status == TileStatus.Playing) {
            ContentFrame(player, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
        when (tile.status) {
            // A pre-roll being cut out keeps a new tile loading: say so rather than spin.
            TileStatus.Loading -> if (tile.adBreak) {
                AdBreakNotice(tile.adEndsAtMillis, Modifier.align(Alignment.Center))
            } else {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(32.dp))
            }
            TileStatus.Offline, TileStatus.Failed -> Column(
                Modifier.align(Alignment.Center).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(if (tile.status == TileStatus.Offline) R.string.multi_offline else R.string.multi_failed, tile.displayName),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { vm.retry(tile.login) }) { Text(stringResource(R.string.try_again), color = Color.White, maxLines = 1) }
            }
            TileStatus.Playing -> if (tile.adBreak) AdBreakNotice(tile.adEndsAtMillis, Modifier.align(Alignment.Center))
        }
        // Along the bottom, side by side so they never overlap on a narrow tile: the backup copy filling an ad break
        // (as the single stream shows) on the left, connection trouble (the tile's PlaybackResilience) or the
        // latency on the right.
        val backupNote = if (tile.status == TileStatus.Playing && tile.onBackup) {
            stringResource(R.string.ad_replaced, tile.backupQuality.orEmpty()).trimEnd()
        } else {
            null
        }
        val connection = tile.connection
        val note = when {
            tile.status != TileStatus.Playing -> null
            connection == app.ultraviolet.playback.ConnectionStatus.Offline -> stringResource(R.string.playback_offline_buffer)
            connection is app.ultraviolet.playback.ConnectionStatus.Reconnecting -> stringResource(R.string.playback_reconnecting)
            else -> null
        }
        val latency = tile.latencyMs?.takeIf { tile.status == TileStatus.Playing && !tile.onBackup }
        val statusNote = note ?: latency?.let { stringResource(R.string.multi_latency, it / 1000.0) }
        if (backupNote != null || statusNote != null) {
            Row(
                Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (backupNote != null) TileNote(backupNote, Modifier.weight(1f, fill = false))
                if (statusNote != null) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { TileNote(statusNote) }
            }
        }
        // Name, live viewers and whether it's the one heard, over a soft gradient.
        Row(
            Modifier.fillMaxWidth().align(Alignment.TopStart)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                .padding(start = 8.dp, top = 4.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(tile.avatarUrl, 20.dp)
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tile.displayName,
                    color = Color.White,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp).weight(1f, fill = false),
                )
                tile.viewers?.let { LabelBadge(compactCount(it), LiveRed) }
            }
            // Heard in one ear: which one.
            if (heard && ear != Ear.Both) {
                Text(
                    stringResource(if (ear == Ear.Left) R.string.multi_ear_left_short else R.string.multi_ear_right_short),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 4.dp).clip(RoundedCornerShape(4.dp))
                        .background(Color.White.copy(alpha = 0.25f)).padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
            // A tap adds the stream to what's heard, or mutes it, leaving the others as they are.
            IconButton(onClick = { vm.setHeard(tile.login, !heard) }, modifier = Modifier.size(32.dp)) {
                Icon(
                    if (heard) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                    stringResource(if (heard) R.string.multi_mute_this else R.string.multi_also_hear),
                    tint = Color.White.copy(alpha = if (heard) 1f else 0.6f),
                    modifier = Modifier.size(18.dp),
                )
            }
            Box {
                IconButton(onClick = { menu = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Default.MoreVert, stringResource(R.string.multi_tile_menu), tint = Color.White)
                }
                TileMenu(menu, onDismiss = { menu = false }, tile, heard, heardCount, ear, index, count, vm, openChannel)
            }
        }
    }
}

@Composable
private fun TileMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    tile: TileUi,
    heard: Boolean,
    heardCount: Int,
    ear: Ear,
    index: Int,
    count: Int,
    vm: MultiViewModel,
    openChannel: (String) -> Unit,
) {
    AppDropdownMenu(expanded, onDismissRequest = onDismiss, fromEdge = 8.dp) {
        if (!heard || heardCount > 1) {
            AppMenuItem(
                text = { Text(stringResource(R.string.multi_listen)) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, null) },
                onClick = { onDismiss(); vm.listenTo(tile.login) },
            )
        }
        if (count > 1) {
            AppMenuItem(
                text = { Text(stringResource(if (heard) R.string.multi_mute_this else R.string.multi_also_hear)) },
                leadingIcon = { Icon(if (heard) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, null) },
                onClick = { onDismiss(); vm.setHeard(tile.login, !heard) },
            )
        }
        // Where its sound goes; picking an ear also makes it heard.
        listOf(
            Ear.Both to R.string.multi_ear_both,
            Ear.Left to R.string.multi_ear_left,
            Ear.Right to R.string.multi_ear_right,
        ).forEach { (option, label) ->
            AppMenuItem(
                text = { Text(stringResource(label)) },
                leadingIcon = { Icon(Icons.Default.Headphones, null) },
                trailingIcon = if (ear == option) ({ Icon(Icons.Default.Check, null) }) else null,
                onClick = { onDismiss(); vm.setEar(tile.login, option) },
            )
        }
        if (heard && heardCount > 1) {
            AppMenuItem(
                text = { Text(stringResource(R.string.multi_split_ears)) },
                leadingIcon = { Icon(Icons.Default.Hearing, null) },
                onClick = { onDismiss(); vm.splitEars() },
            )
        }
        if (index > 0) {
            AppMenuItem(
                text = { Text(stringResource(R.string.multi_make_main)) },
                leadingIcon = { Icon(Icons.Default.Star, null) },
                onClick = { onDismiss(); vm.move(tile.login, 0) },
            )
            AppMenuItem(
                text = { Text(stringResource(R.string.multi_move_earlier)) },
                leadingIcon = { Icon(Icons.Default.ArrowUpward, null) },
                onClick = { onDismiss(); vm.move(tile.login, index - 1) },
            )
        }
        if (index < count - 1) {
            AppMenuItem(
                text = { Text(stringResource(R.string.multi_move_later)) },
                leadingIcon = { Icon(Icons.Default.ArrowDownward, null) },
                onClick = { onDismiss(); vm.move(tile.login, index + 1) },
            )
        }
        AppMenuItem(
            text = { Text(stringResource(R.string.multi_open_channel)) },
            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
            onClick = { onDismiss(); openChannel(tile.login) },
        )
        app.ultraviolet.ui.player.NightModeMenuItem(onPicked = onDismiss)
        app.ultraviolet.ui.player.SleepTimerMenuItem(onPicked = onDismiss)
        AppMenuItem(
            text = { Text(stringResource(R.string.multi_remove)) },
            leadingIcon = { Icon(Icons.Default.Close, null) },
            onClick = { onDismiss(); vm.remove(tile.login) },
        )
    }
}

@Composable
private fun EmptyMulti(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Default.GridView, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(48.dp))
        Text(
            stringResource(R.string.multi_empty),
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 12.dp),
        )
        FilledTonalButton(onClick = onAdd) {
            Icon(Icons.Default.Add, null, Modifier.padding(end = 6.dp))
            Text(stringResource(R.string.multi_add))
        }
    }
}

/** A channel name, or one of the live channels the user follows (saved ones as a guest). */
@Composable
private fun AddStreamDialog(vm: MultiViewModel, existing: List<String>, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadSuggestions() }
    val add = { login: String ->
        vm.add(login)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.multi_add)) },
        text = {
            Column {
                OutlinedTextField(
                    name,
                    { name = it.trim() },
                    label = { Text(stringResource(R.string.multi_add_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) add(name) }),
                    modifier = Modifier.fillMaxWidth(),
                )
                val live = suggestions?.filter { it.userLogin !in existing }
                when {
                    live == null -> CircularProgressIndicator(Modifier.padding(16.dp).align(Alignment.CenterHorizontally))
                    live.isNotEmpty() -> {
                        Text(
                            stringResource(R.string.multi_live_now),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                        )
                        LazyColumn(Modifier.heightIn(max = 320.dp)) {
                            items(live, key = { it.id }) { s ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { add(s.userLogin) }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text(s.userName, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(s.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Text(compactCount(s.viewerCount), style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { add(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.add)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * What a tile shows while an ad break is cut out of it and no backup copy could fill it: why the picture stopped
 * and, when Twitch said, roughly when it comes back.
 */
@Composable
private fun AdBreakNotice(endsAtMillis: Long?, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAtMillis) {
        while (endsAtMillis != null) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000)
        }
    }
    val left = endsAtMillis?.let { ((it - now) / 1000).toInt() }?.takeIf { it > 0 }
    Column(
        modifier.padding(12.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.ad_blocked), color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        Text(
            if (left != null) stringResource(R.string.ad_back_in, left) else stringResource(R.string.ad_back_soon),
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** A small note along the bottom of a multi-view tile. */
@Composable
private fun TileNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
