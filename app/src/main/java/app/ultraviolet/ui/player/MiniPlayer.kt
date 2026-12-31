package app.ultraviolet.ui.player

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import app.ultraviolet.background.screenScope
import app.ultraviolet.ui.common.Avatar
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.rememberNow
import app.ultraviolet.ui.live.MiniRaid
import app.ultraviolet.ui.live.RaidPipNote
import app.ultraviolet.ui.live.StreamLive
import app.ultraviolet.R
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayerCommand
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.playback.StreamChoices
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.ui.channel.pauseOrPlayLive
import app.ultraviolet.ui.channel.rememberPlayerUiState
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.Motion
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.abs
import kotlin.math.roundToInt

/** The app's one player (a MediaController for PlaybackService), for every screen. Null until connected. */
val LocalPlayer = compositionLocalOf<Player?> { null }

/** App-wide player state for the navigation host: what plays, and the mini player's settings. */
@HiltViewModel
class PlayerHostViewModel @Inject constructor(
    private val nowPlaying: NowPlaying,
    settings: PlaybackSettings,
    private val prefetch: app.ultraviolet.playback.StreamPrefetch,
    uiSettings: app.ultraviolet.settings.PlayerUiSettings,
    adBlocker: app.ultraviolet.playback.AdBlocker,
) : ViewModel(screenScope()) {
    val channel = nowPlaying.channel
    /** The playing stream's ad break (the service runs its playlists through the ad blocker on any screen). */
    val adBreak = adBlocker.adBreak
    val choices = nowPlaying.choices
    val prefs = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPrefs())
    /** Settings › Picture-in-picture & background (and the rest of the player's settings). */
    val uiPrefs = uiSettings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, app.ultraviolet.settings.PlayerUiPrefs())

    fun setLurking(on: Boolean, sound: Boolean = false, auto: Boolean = false) = nowPlaying.setLurking(on, sound, auto)
    fun endAutoLurk() = nowPlaying.endAutoLurk()

    /** The stream loaded again at live (after it was stopped on leaving the app). */
    fun restart() = nowPlaying.send(PlayerCommand.Restart)

    /** Channel screens' view models; the playing channel's outlive its screen (its chat stays connected). */
    val channelScreens = app.ultraviolet.ui.channel.ChannelScreenStores()

    /** Holds the view models of the navigation's screens, so they can be let go when the login ends (AppNav). */
    val screens = object : androidx.lifecycle.ViewModelStoreOwner {
        override val viewModelStore = androidx.lifecycle.ViewModelStore()
    }

    init {
        // Watched here, not in the UI, so a stream that ends while the app is out of sight lets its chat go too.
        viewModelScope.launch { nowPlaying.channel.collect { channelScreens.playing(it?.login) } }
        addCloseable {
            channelScreens.clear()
            screens.viewModelStore.clear()
        }
    }

    /** Channel screens no longer in [live] (back-stack entry ids) are let go, except the playing channel's. */
    fun pruneChannelScreens(live: Set<String>) = channelScreens.prune(live, nowPlaying.channel.value?.login)

    fun close() = nowPlaying.send(PlayerCommand.Stop)

    /** Start finding [login]'s stream before its screen asks (a stream card pressed, a channel opened). */
    fun warm(login: String) = prefetch.warm(login)
}

/**
 * The stream in a small window over the rest of the app after leaving its channel screen: drag it anywhere, tap
 * to go back to the channel, or close it (its ×, or pushed off the left or right edge). While lurking it's just a small pill (the video is folded away).
 */
@OptIn(UnstableApi::class)
@Composable
fun MiniPlayer(
    player: Player,
    channel: PlayingChannel,
    choices: StreamChoices,
    onExpand: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** The activity is a PiP window: the same video fills it (same surface, so no black flash in or out). */
    inPip: Boolean = false,
    /** The stream's ad break: while it is cut out (nothing fills it), the mini player says so instead of freezing. */
    adBreak: app.ultraviolet.playback.AdBreak? = null,
    /** A raid out of the channel: a row on top of the window, a line in the PiP window. */
    raid: MiniRaid? = null,
) {
    val pip = LocalPip.current
    // One surface for the mini window and the PiP window: moved, not recreated, when PiP starts or ends.
    val video = remember(player) {
        movableContentOf { m: Modifier, inPipWindow: Boolean ->
            VideoSurface(player, m, pip = pip.takeUnless { inPipWindow })
        }
    }
    if (inPip) {
        Box(modifier.fillMaxSize().background(Color.Black)) {
            video(Modifier.fillMaxSize(), true)
            RaidPipNote(raid?.raid, Modifier.align(Alignment.BottomCenter))
        }
        return
    }
    val ui = rememberPlayerUiState(player)
    val density = LocalDensity.current
    // Its place, shared with the channel screen (which shrinks into it): a fraction of the free space, so it stays
    // in the same corner after rotating.
    val dock = LocalMiniDock.current
    val compact = choices.lurking || choices.audioOnly
    // Only once the picture stands still: most blocked breaks play through.
    val adCut = adBreak?.takeIf { it.mode == app.ultraviolet.playback.AdBreakMode.Paused }
        .let { cut -> cut.takeIf { adStall(waiting = cut != null, buffering = ui.buffering) } }
    BoxWithConstraints(modifier.fillMaxSize().navigationBarsPadding().padding(MiniDock.PAD)) {
        val width = if (compact) MiniDock.COMPACT_WIDTH else MiniDock.WIDTH
        // Opens once the window is there: until then it has the size the channel screen shrinks to (MiniDock.bounds).
        var raidOpen by remember { mutableStateOf(false) }
        LaunchedEffect(raid != null) { raidOpen = raid != null }
        val raidRoom by animateDpAsState(if (raidOpen) RAID_ROW else 0.dp, Motion.move(), label = "miniRaid")
        val height = (if (compact) MiniDock.COMPACT_HEIGHT else width * 9f / 16f + MiniDock.BAR) + raidRoom
        val freeX = with(density) { (maxWidth - width).toPx() }.coerceAtLeast(0f)
        val freeY = with(density) { (maxHeight - height).toPx() }.coerceAtLeast(0f)
        val windowWidth = with(density) { width.toPx() }
        // Pushed or flung out over the left or right edge, it closes; let go before that, it comes back in.
        val scope = rememberCoroutineScope()
        val back = remember { arrayOfNulls<Job>(1) }
        val latestClose by rememberUpdatedState(onClose)
        // (Not a key of the gesture: the raid's row coming in would take the window out of the finger's hold.)
        val latestFreeY by rememberUpdatedState(freeY)
        val haptics = LocalHapticFeedback.current
        // (A new window starts where the last one was, not out over the edge it was closed by.)
        DisposableEffect(dock) { onDispose { dock.over = 0f } }
        Surface(
            shape = RoundedCornerShape(MiniDock.CORNER),
            tonalElevation = 6.dp,
            // A hairline edge keeps the floating window crisp over busy pages, in dark and light.
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .offset { IntOffset((dock.fx * freeX + dock.over).roundToInt(), (dock.fy * freeY).roundToInt()) }
                .width(width)
                .shadow(14.dp, RoundedCornerShape(MiniDock.CORNER))
                .pointerInput(freeX, windowWidth) {
                    val fling = MINI_FLING.toPx()
                    val velocity = VelocityTracker()
                    var path = Offset.Zero // the window moves along, so the finger hardly moves on it
                    var startX = 0f
                    val letGo = { speed: Float, mayClose: Boolean ->
                        val out = dock.over
                        val fromEdge = if (out > 0f) startX >= EDGE_FX else startX <= 1f - EDGE_FX
                        if (mayClose && MiniDock.closes(out, speed, windowWidth, fling, fromEdge || freeX == 0f)) {
                            latestClose() // it slides on out from here (AppNav)
                        } else if (out != 0f) {
                            back[0] = scope.launch { animate(out, 0f, animationSpec = Motion.move()) { v, _ -> dock.over = v } }
                        }
                    }
                    detectDragGestures(
                        onDragStart = {
                            back[0]?.cancel()
                            velocity.resetTracking()
                            path = Offset.Zero
                            startX = dock.fx
                        },
                        onDragEnd = { letGo(velocity.calculateVelocity().x, true) },
                        onDragCancel = { letGo(0f, false) },
                    ) { change, drag ->
                        change.consume()
                        path += drag
                        velocity.addPosition(change.uptimeMillis, path)
                        val before = abs(dock.over) >= windowWidth * MiniDock.OUT_FRACTION
                        dock.dragX(drag.x, freeX)
                        if (before != abs(dock.over) >= windowWidth * MiniDock.OUT_FRACTION) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        if (latestFreeY > 0) dock.fy = (dock.fy + drag.y / latestFreeY).coerceIn(0f, 1f)
                    }
                }
                .clickable(onClick = onExpand),
        ) {
            Column {
                MiniRaidRow(raid, raidRoom)
                if (compact) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(MiniDock.COMPACT_HEIGHT).padding(start = 8.dp)) {
                        Avatar(channel.avatarUrl, 36.dp)
                        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                            Text(channel.displayName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (choices.lurking) Icon(Icons.Default.VisibilityOff, null, Modifier.padding(end = 4.dp).size(14.dp))
                                Text(
                                    if (adCut != null) adBlockedLine(adCut.endsAtMillis, adCut.beforeStream) else stringResource(if (choices.lurking) R.string.lurking else R.string.audio_only),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        NightModeButton(tint = MaterialTheme.colorScheme.onSurface, size = 36)
                        PlayPause(player, ui.playing, tint = MaterialTheme.colorScheme.onSurface)
                        IconButton(onClick = onClose) { Icon(Icons.Default.Close, stringResource(R.string.mini_player_close)) }
                    }
                } else {
                    Column {
                        Box(Modifier.aspectRatio(16f / 9f).background(Color.Black)) {
                            video(Modifier.fillMaxSize(), false)
                            if (adCut != null) {
                                VideoNote(
                                    adBlockedLine(adCut.endsAtMillis, adCut.beforeStream),
                                    Modifier.align(Alignment.BottomStart).padding(4.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(MiniDock.BAR).padding(start = 10.dp)) {
                            Text(
                                channel.displayName,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            NightModeButton(tint = MaterialTheme.colorScheme.onSurface, size = 36)
                            PlayPause(player, ui.playing, tint = MaterialTheme.colorScheme.onSurface, size = 40)
                            IconButton(onClick = onClose, modifier = Modifier.size(40.dp)) {
                                Icon(Icons.Default.Close, stringResource(R.string.mini_player_close))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The raid on top of the window, [room] high while it opens and closes. */
@Composable
private fun MiniRaidRow(raid: MiniRaid?, room: Dp) {
    val last = remember { arrayOfNulls<MiniRaid>(1) }
    if (raid != null) last[0] = raid
    val shown = last[0]
    if (shown == null || room <= 0.dp) return
    Box(Modifier.fillMaxWidth().height(room).clipToBounds()) {
        Row(Modifier.fillMaxWidth().requiredHeight(RAID_ROW).padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            // The time on a line of its own: a long name would push it out.
            Column(Modifier.weight(1f)) {
                val r = shown.raid
                Text(
                    stringResource(if (r.gone) R.string.live_extras_raided else R.string.live_extras_raiding, r.raid.targetName),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val left = if (r.gone) null else StreamLive.secondsLeft(r.raid, rememberNow())
                if (left != null) Text(clock(left.toLong()), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = shown.onGo, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(stringResource(R.string.live_extras_go_now), maxLines = 1) }
            IconButton(onClick = shown.onDismiss, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Default.Close, stringResource(R.string.chat_dismiss), Modifier.size(18.dp))
            }
        }
    }
}

private val RAID_ROW = 48.dp

/** At an edge, as far as a finger can tell ([MiniDock.fx], of the free room). */
private const val EDGE_FX = 0.98f
/** A flick at least this fast (per second) out over the edge closes it. */
private val MINI_FLING = 400.dp

@Composable
private fun PlayPause(player: Player, playing: Boolean, tint: Color, size: Int = 48) {
    IconButton(
        onClick = player::pauseOrPlayLive,
        modifier = Modifier.size(size.dp),
    ) {
        Icon(
            if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
            stringResource(if (playing) R.string.pause else R.string.play),
            tint = tint,
        )
    }
}
