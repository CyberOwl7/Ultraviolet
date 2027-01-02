package app.ultraviolet.ui.multi

import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.automirrored.filled.ViewQuilt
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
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
import app.ultraviolet.multi.MultiGroup
import app.ultraviolet.multi.MultiLayout
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.playback.ConnectionStatus
import app.ultraviolet.playback.Ear
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.ChoiceMenuItem
import app.ultraviolet.ui.common.LabelBadge
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.LightStatusBarIcons
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.channel.rememberPlayerUiState
import app.ultraviolet.ui.live.RaidBanner
import app.ultraviolet.ui.player.VideoNote
import app.ultraviolet.ui.player.adBlockedLine
import app.ultraviolet.ui.player.adReplacedLine
import app.ultraviolet.ui.player.adStall
import app.ultraviolet.ui.theme.LiveRed
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.newyear.videoPicture
import kotlin.math.roundToInt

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
    val undo by vm.undo.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val focus by vm.focus.collectAsStateWithLifecycle()
    // Typing in the chat: the bar goes and the streams shrink so the chat and its box stay above the keyboard.
    val typing = WindowInsets.isImeVisible
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var adding by rememberSaveable { mutableStateOf(false) }
    /** The tile that gets another stream. */
    var switching by rememberSaveable { mutableStateOf<String?>(null) }
    var savingGroup by rememberSaveable { mutableStateOf(false) }
    var showGroups by rememberSaveable { mutableStateOf(false) }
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
    // Not once every stream is over or stopped: the screen would stay on all night.
    val plays by vm.plays.collectAsStateWithLifecycle()
    DisposableEffect(plays) {
        view.keepScreenOn = plays
        onDispose { view.keepScreenOn = false }
    }

    LightStatusBarIcons()
    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().imePadding()
            // Landscape: the camera cutout sits at a side; keep the tiles' names and the chat box clear of it.
            .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
        // Folds as it fades: the streams move up with it instead of jumping when it is gone.
        AnimatedVisibility(
            (chrome || tiles.isEmpty()) && !typing,
            enter = FOLD_IN,
            exit = FOLD_OUT,
        ) {
            // A narrow phone has no room for the reset button: it goes into the menu there.
            val narrow = LocalConfiguration.current.screenWidthDp < NARROW_BAR_DP
            val button = Modifier.size(width = 40.dp, height = 48.dp)
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                // The title only where it fits on one line (landscape, tablets): in portrait the buttons leave it a
                // sliver, and it wrapped into a column of single letters.
                var titleFits by remember { mutableStateOf(false) } // hidden until measured: no clipped flash
                // On the narrowest screens the layouts get smaller buttons instead, or the menu was off the screen.
                val tight = LocalConfiguration.current.screenWidthDp < TIGHT_BAR_DP
                if (!tight) Text(
                    stringResource(R.string.multi_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { titleFits = !it.hasVisualOverflow },
                    modifier = Modifier.weight(1f).alpha(if (titleFits) 1f else 0f),
                )
                SingleChoiceSegmentedButtonRow(if (tight) Modifier.weight(1f) else Modifier) {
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
                IconButton(onClick = { chat = !chat }, enabled = tiles.isNotEmpty(), modifier = button) {
                    Icon(
                        if (chat) Icons.AutoMirrored.Filled.Chat else Icons.AutoMirrored.Outlined.Chat,
                        stringResource(if (chat) R.string.hide_chat else R.string.show_chat),
                    )
                }
                IconButton(onClick = { adding = true }, enabled = tiles.size < MultiStreams.MAX, modifier = button) {
                    Icon(Icons.Default.Add, stringResource(R.string.multi_add))
                }
                val reset = { chat = false; vm.reset() }
                if (!narrow) {
                    IconButton(onClick = reset, enabled = tiles.isNotEmpty(), modifier = button) {
                        Icon(Icons.Default.RestartAlt, stringResource(R.string.multi_reset))
                    }
                }
                MultiMenuButton(
                    streams = tiles.size,
                    linedUp = setup.linedUp,
                    focus = focus,
                    hasGroups = !groups.isNullOrEmpty(),
                    onSaveGroup = { savingGroup = true },
                    onGroups = { showGroups = true },
                    onLineUp = { vm.setLinedUp(!setup.linedUp) },
                    onFocus = { vm.setFocus(!focus) },
                    onReset = reset.takeIf { narrow },
                    modifier = button,
                )
            }
        }
        AnimatedVisibility(
            setup.linedUp && tiles.size > 1 && chrome && !typing,
            enter = FOLD_IN,
            exit = FOLD_OUT,
        ) { LinedUpBar(onOff = { vm.setLinedUp(false) }) }
        Leaving(
            undo,
            enter = FOLD_IN,
            exit = FOLD_OUT,
        ) { done ->
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.inverseSurface).padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (done.name == null) stringResource(done.text) else stringResource(done.text, done.name),
                    color = MaterialTheme.colorScheme.inverseOnSurface,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = vm::undoNow) { Text(stringResource(R.string.undo), color = MaterialTheme.colorScheme.inversePrimary) }
            }
        }
        // Raids out of the channels: here rather than on the tiles, which may be too small for one's buttons.
        if (!(typing && landscape)) tiles.forEachIndexed { i, t ->
            key(t.login) {
                Leaving(
                    t.raid,
                    enter = FOLD_IN,
                    exit = FOLD_OUT,
                ) { r ->
                    RaidBanner(
                        r, onGo = { vm.goWithRaid(t) }, onDismiss = { vm.dismissRaid(t) },
                        from = if (tiles.size > 1) t.displayName to multiColor(i) else null,
                    )
                }
            }
        }
        MultiChatSplit(
            tiles,
            showChat = chat && tiles.isNotEmpty(),
            landscape = landscape,
            typing = typing,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            if (tiles.isEmpty()) {
                EmptyMulti(onAdd = { adding = true }, vm, groups.orEmpty(), modifier = Modifier.align(Alignment.Center))
            } else {
                val heard = setup.heard
                val tile: @Composable (TileUi) -> Unit = { t ->
                    StreamTile(
                        tile = t,
                        vm = vm,
                        heard = t.login in heard,
                        heardCount = heard.size,
                        ear = setup.ear(t.login),
                        index = setup.logins.indexOf(t.login),
                        count = tiles.size,
                        chrome = chrome,
                        focus = focus,
                        onToggleChrome = { chrome = !chrome },
                        delayMs = if (setup.linedUp && tiles.size > 1) setup.delays[t.login] ?: 0 else null,
                        openChannel = openChannel,
                        onSwitch = { switching = t.login },
                    )
                }
                // A shrunk layout leaves black margins: a tap there shows or hides the bar, as a tap on a tile does.
                Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, indication = null) { chrome = !chrome })
                MultiLayoutBox(tiles, setup.layout, landscape, tile)
            }
        }
    }
    if (adding) {
        AddStreamDialog(R.string.multi_add, R.string.add, vm, existing = setup.logins, onPick = { vm.add(it) }, onDismiss = { adding = false })
    }
    switching?.let { login ->
        AddStreamDialog(R.string.multi_switch, R.string.multi_switch_confirm, vm, existing = setup.logins, onPick = { vm.replace(login, it) }, onDismiss = { switching = null })
    }
    if (savingGroup) {
        SaveGroupDialog(setup, tiles.map { it.displayName }, groups.orEmpty(), onSave = { vm.saveGroup(it) }, onDismiss = { savingGroup = false })
    }
    if (showGroups) GroupsDialog(vm, groups.orEmpty(), onDismiss = { showGroups = false })
}

private val MultiLayout.icon
    get() = when (this) {
        MultiLayout.Grid -> Icons.Default.GridView
        MultiLayout.Focus -> Icons.AutoMirrored.Filled.ViewQuilt
        MultiLayout.Stack -> Icons.Default.ViewAgenda
    }

private val MultiLayout.label
    get() = when (this) {
        MultiLayout.Grid -> R.string.multi_layout_grid
        MultiLayout.Focus -> R.string.multi_layout_focus
        MultiLayout.Stack -> R.string.multi_layout_stack
    }

/**
 * The tiles where [layout] puts them ([tileRects]). One place in the composition for each stream whatever the
 * arrangement, so its video is never taken down and built up again (black for a moment); they glide to their new places.
 */
@Composable
private fun MultiLayoutBox(
    tiles: List<TileUi>,
    layout: MultiLayout,
    landscape: Boolean,
    tile: @Composable (TileUi) -> Unit,
) {
    val scrolls = groupRatio(layout, tiles.size, landscape) == null
    val scroll = remember(scrolls) { ScrollState(0) }
    // Where each tile was last, for the next arrangement to start from. Not across a rotation: nothing to follow there.
    val places = remember(landscape) { HashMap<String, Rect>() }
    val logins = tiles.map { it.login }
    val from = remember(places, layout, logins) { HashMap(places) }
    val moved = remember(places, layout, logins) { Animatable(if (from.isEmpty()) 1f else 0f) }
    LaunchedEffect(moved) { moved.animateTo(1f, Motion.move()) }
    Layout(
        content = { tiles.forEach { t -> key(t.login) { Box(propagateMinConstraints = true) { tile(t) } } } },
        // (Only where it scrolls: it would keep taps beside the tiles from what is under them.)
        modifier = Modifier.fillMaxSize().then(if (scrolls) Modifier.verticalScroll(scroll) else Modifier),
    ) { measurables, constraints ->
        // (Scrolling, the height is unbounded; the room there is comes as the minimum.)
        val space = Size(constraints.maxWidth.toFloat(), constraints.minHeight.toFloat())
        val targets = tileRects(layout, measurables.size, landscape, space, TILE_GAP.toPx())
        val now = targets.mapIndexed { i, to -> from[logins[i]]?.let { lerp(it, to, moved.value) } ?: to }
        val placeables = measurables.mapIndexed { i, m ->
            m.measure(Constraints.fixed(now[i].width.roundToInt().coerceAtLeast(0), now[i].height.roundToInt().coerceAtLeast(0)))
        }
        layout(constraints.maxWidth, maxOf(constraints.minHeight, targets.maxOfOrNull { it.bottom }?.roundToInt() ?: 0)) {
            places.keys.retainAll(logins.toSet())
            placeables.forEachIndexed { i, p ->
                places[logins[i]] = now[i].translate(0f, -scroll.value.toFloat())
                p.place(now[i].left.roundToInt(), now[i].top.roundToInt())
            }
        }
    }
}

/** The bars above the streams (its own, the undo's, a raid's): they fold as they fade. */
private val FOLD_IN = fadeIn(Motion.enter()) + expandVertically(Motion.enter())
private val FOLD_OUT = fadeOut(Motion.exit()) + shrinkVertically(Motion.move())

private val TILE_GAP = 2.dp
/** Under this the multi-view's bar can't hold all its buttons. */
private const val NARROW_BAR_DP = 396
/** Narrower than this, the bar has no room for the layouts' buttons at their usual size. */
private const val TIGHT_BAR_DP = 360

/** Why a tile doesn't play ([text]), with a [button] to go on. */
@Composable
private fun TileStopped(text: String, @StringRes button: Int, onClick: () -> Unit, modifier: Modifier, onSwitch: (() -> Unit)? = null) {
    // (Clear of the tile's name along the top, also on a small tile.)
    Column(modifier.padding(start = 12.dp, end = 12.dp, top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text,
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row {
            TextButton(onClick = onClick) { Text(stringResource(button), color = Color.White, maxLines = 1) }
            if (onSwitch != null) TextButton(onClick = onSwitch) { Text(stringResource(R.string.multi_switch), color = Color.White, maxLines = 1) }
        }
    }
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
    chrome: Boolean,
    /** Only the picture while the controls are hidden, and no numbers with them. */
    focus: Boolean,
    onToggleChrome: () -> Unit,
    /** Lined up with the others: how much later than them it plays; null: not lined up. */
    delayMs: Long?,
    openChannel: (String) -> Unit,
    onSwitch: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val player = vm.player(tile.login)
    Box(
        Modifier
            .background(Color.Black)
            // Each channel has its colour (the chat marks its messages with it); the one heard has a thicker frame.
            .border(if (heard && count > 1) 3.dp else 1.dp, if (count > 1) multiColor(index) else Color.Transparent)
            // Which one it is: on the picture only while the controls show.
            .semantics { if (!chrome) contentDescription = tile.displayName }
            .combinedClickable(
                onClickLabel = stringResource(if (heard) R.string.action_controls else R.string.multi_listen),
                onLongClickLabel = stringResource(R.string.multi_tile_menu),
                onClick = { if (heard) onToggleChrome() else vm.listenTo(tile.login) },
                onLongClick = { menu = true },
            ),
    ) {
        if (player != null && tile.status == TileStatus.Playing) {
            ContentFrame(player, Modifier.fillMaxSize().videoPicture(), contentScale = ContentScale.Fit)
        }
        when (tile.status) {
            // A pre-roll being cut out keeps a new tile loading: say so rather than spin.
            TileStatus.Loading -> if (tile.adBreak) {
                VideoNote(adBlockedLine(tile.adEndsAtMillis), Modifier.align(Alignment.Center).padding(horizontal = 6.dp))
            } else {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center).size(32.dp))
            }
            TileStatus.Offline, TileStatus.Failed -> TileStopped(
                stringResource(if (tile.status == TileStatus.Offline) R.string.multi_offline else R.string.multi_failed, tile.displayName),
                R.string.try_again, onClick = { vm.retry(tile.login) }, Modifier.align(Alignment.Center),
                onSwitch = onSwitch,
            )
            TileStatus.Playing -> if (tile.connection == ConnectionStatus.DataSaver) {
                TileStopped(stringResource(R.string.data_saver_paused), R.string.data_saver_play_anyway, onClick = vm::playAnyway, Modifier.align(Alignment.Center))
            }
        }
        // Along the bottom, side by side so they never overlap on a narrow tile: the ad break on the left (as the
        // single stream shows: what fills it with the controls, or why the picture stands still), connection trouble
        // (the tile's PlaybackResilience) or the latency on the right.
        val adStall = adStall(waiting = tile.adBreak, buffering = rememberPlayerUiState(player).buffering)
        val adNote = when {
            tile.status != TileStatus.Playing -> null
            adStall -> adBlockedLine(tile.adEndsAtMillis)
            tile.onBackup && chrome -> adReplacedLine(tile.backupQuality, tile.onRecording)
            else -> null
        }
        val connection = tile.connection
        val note = when {
            tile.status != TileStatus.Playing -> null
            connection == ConnectionStatus.Offline -> stringResource(R.string.playback_offline_buffer)
            connection is ConnectionStatus.Reconnecting -> stringResource(R.string.playback_reconnecting)
            else -> null
        }
        val latency = tile.latencyMs?.takeIf { tile.status == TileStatus.Playing && !tile.onBackup && !focus }
        val statusNote = note ?: latency?.let { stringResource(R.string.multi_latency, it / 1000.0) }
        val delay = delayMs?.takeIf { chrome && adNote == null && tile.status == TileStatus.Playing }
        if (adNote != null || statusNote != null || delay != null) {
            Row(
                Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val small = MaterialTheme.typography.labelSmall
                if (delay != null) DelayPill(tile.displayName, delay) { vm.nudge(tile.login, it) }
                if (adNote != null) VideoNote(adNote, Modifier.weight(1f, fill = false), small)
                if (statusNote != null) Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { VideoNote(statusNote, style = small) }
            }
        }
        // Name, live viewers and whether it's the one heard, over a soft gradient.
        AnimatedVisibility(
            chrome || !focus || menu || tile.status != TileStatus.Playing, Modifier.fillMaxWidth().align(Alignment.TopStart),
            enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit(Motion.MEDIUM)),
        ) { Row(
            Modifier.fillMaxWidth()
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
                tile.viewers?.takeIf { !focus }?.let { LabelBadge(compactCount(it), LiveRed) }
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
                TileMenu(menu, onDismiss = { menu = false }, tile, heard, heardCount, ear, index, count, vm, openChannel, onSwitch)
            }
        } }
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
    onSwitch: () -> Unit,
) {
    AppDropdownMenu(expanded, onDismissRequest = onDismiss, fromEdge = 8.dp) {
        if (heard) TileVolume(vm, tile.login)
        if (!heard || heardCount > 1) {
            MenuEntry(R.string.multi_listen, Icons.AutoMirrored.Filled.VolumeUp) { onDismiss(); vm.listenTo(tile.login) }
        }
        if (count > 1) {
            MenuEntry(if (heard) R.string.multi_mute_this else R.string.multi_also_hear, if (heard) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp) { onDismiss(); vm.setHeard(tile.login, !heard) }
        }
        // Where its sound goes; picking an ear also makes it heard.
        listOf(
            Ear.Both to R.string.multi_ear_both,
            Ear.Left to R.string.multi_ear_left,
            Ear.Right to R.string.multi_ear_right,
        ).forEach { (option, label) ->
            ChoiceMenuItem(stringResource(label), ear == option, onClick = { onDismiss(); vm.setEar(tile.login, option) }, icon = Icons.Default.Headphones)
        }
        if (heard && heardCount > 1) {
            MenuEntry(R.string.multi_split_ears, Icons.Default.Hearing) { onDismiss(); vm.splitEars() }
        }
        if (index > 0) {
            MenuEntry(R.string.multi_make_main, Icons.Default.Star) { onDismiss(); vm.move(tile.login, 0) }
            MenuEntry(R.string.multi_move_earlier, Icons.Default.ArrowUpward) { onDismiss(); vm.move(tile.login, index - 1) }
        }
        if (index < count - 1) {
            MenuEntry(R.string.multi_move_later, Icons.Default.ArrowDownward) { onDismiss(); vm.move(tile.login, index + 1) }
        }
        MenuEntry(R.string.multi_switch, Icons.Default.SwapHoriz) { onDismiss(); onSwitch() }
        MenuEntry(R.string.multi_open_channel, Icons.AutoMirrored.Filled.OpenInNew) { onDismiss(); openChannel(tile.login) }
        app.ultraviolet.ui.player.NightModeMenuItem(onPicked = onDismiss)
        app.ultraviolet.ui.player.SleepTimerMenuItem(onPicked = onDismiss)
        MenuEntry(R.string.multi_remove, Icons.Default.Close) { onDismiss(); vm.remove(tile.login) }
    }
}

@Composable
private fun EmptyMulti(onAdd: () -> Unit, vm: MultiViewModel, groups: List<MultiGroup>, modifier: Modifier = Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
        if (groups.isNotEmpty()) GroupList(vm, groups, Modifier.widthIn(max = 420.dp).padding(top = 24.dp), title = true)
    }
}

/** A channel name, or one of the live channels the user follows (saved ones as a guest). */
@Composable
private fun AddStreamDialog(
    @StringRes title: Int,
    @StringRes confirm: Int,
    vm: MultiViewModel,
    existing: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    val suggestions by vm.suggestions.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadSuggestions() }
    val add = { login: String ->
        onPick(login)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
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
        confirmButton = { TextButton(onClick = { add(name) }, enabled = name.isNotBlank()) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
