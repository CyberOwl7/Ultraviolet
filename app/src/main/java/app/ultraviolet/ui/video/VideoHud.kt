package app.ultraviolet.ui.video

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.DpSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import app.ultraviolet.R
import app.ultraviolet.downloads.ClipToSave
import app.ultraviolet.ui.channel.BOTTOM_SCRIM
import app.ultraviolet.ui.channel.TOP_SCRIM
import app.ultraviolet.ui.channel.VolumeControl
import app.ultraviolet.ui.channel.rememberPlayerUiState
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.FullscreenButton
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.WhileOpen
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.downloads.ClipSaveIcon
import app.ultraviolet.ui.player.VideoNote
import app.ultraviolet.ui.player.chatSwipe
import app.ultraviolet.ui.player.controlsTimeout
import app.ultraviolet.ui.player.rememberPlayerUiViewModel
import app.ultraviolet.ui.player.videoQualities
import kotlinx.coroutines.delay
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChoiceMenuItem

/**
 * The video player's controls over the picture, shown by a tap and hidden after a few seconds while it plays: back,
 * the title and channel, saving (a clip), the gear (quality, speed) and PiP at the top; skip back 10 s, play/pause, skip forward
 * 10 s in the middle; the time, a seek bar to scrub, volume and full screen at the bottom. A double tap on the left
 * or right half skips 10 s, holding plays at 2×, and in landscape a swipe sideways shows or hides the chat. Problems (sub-only, gone, refused) show in place of the controls.
 */
@OptIn(UnstableApi::class)
@Composable
fun BoxScope.VideoHud(
    player: Player,
    vm: VideoPlayerViewModel,
    onBack: () -> Unit,
    onFullscreen: (() -> Unit)?,
    onPip: (() -> Unit)?,
    onProfile: (() -> Unit)?,
    /** Shows or hides the chat replay beside the picture (landscape). */
    onToggleChat: (() -> Unit)? = null,
    chatShown: Boolean = false,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val ui = rememberPlayerUiState(player)
    val route by vm.info.collectAsStateWithLifecycle()
    val queue by vm.queue.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    var shown by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }
    fun poke() { tick++ }
    val ended = player.playbackState == Player.STATE_ENDED
    var menuOpen by remember { mutableStateOf(false) } // the gear's menu: it would close with the controls
    val hideAfter = controlsTimeout(HIDE_AFTER_MS)
    LaunchedEffect(shown, tick, ui.playing, menuOpen, hideAfter) {
        if (shown && ui.playing && !menuOpen) {
            delay(hideAfter)
            shown = false
        }
    }
    // Where it is, read a few times a second while it plays (the seek bar and the time).
    var position by remember { mutableLongStateOf(player.currentPosition) }
    var duration by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(player, lifecycle) {
        // Not while the app is out of sight: the sound may go on for hours there.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                position = player.currentPosition
                duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
                delay(POSITION_EVERY_MS)
            }
        }
    }
    var skipped by remember { mutableIntStateOf(0) } // −1 / +1: the "10 s" hint on that side, briefly
    LaunchedEffect(skipped) { if (skipped != 0) { delay(600); skipped = 0 } }

    // Held down while it plays: faster until let go (the speed picked in the gear comes back).
    var fast by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val videoSwipes = rememberPlayerUiViewModel().prefs.collectAsStateWithLifecycle().value.videoSwipes
    val picture = stringResource(R.string.player_picture)
    val showOrHide = stringResource(R.string.action_controls)
    Box(
        Modifier.fillMaxSize()
            // The taps below say nothing to a screen reader, which would have no way to bring the controls back.
            .semantics {
                contentDescription = picture
                onClick(showOrHide) { shown = !shown; true }
            }
            // Landscape, as on a live stream: the chat replay comes and goes with a swipe sideways.
            .chatSwipe(enabled = landscape && onToggleChat != null && videoSwipes, chatShown = chatShown, onChat = { onToggleChat?.invoke() })
            .pointerInput(player) {
            detectTapGestures(
                onPress = {
                    try {
                        tryAwaitRelease()
                    } finally {
                        // (Also when the screen turns or the video goes into picture-in-picture under the finger.)
                        if (fast) {
                            fast = false
                            player.setPlaybackSpeed(vm.state.value.speed)
                        }
                    }
                },
                onLongPress = {
                    if (player.isPlaying && vm.state.value.speed < HOLD_SPEED) {
                        fast = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        player.setPlaybackSpeed(HOLD_SPEED)
                    }
                },
                onTap = { shown = !shown },
                onDoubleTap = { at ->
                    if (at.x < size.width / 2f) {
                        player.seekBack()
                        skipped = -1
                    } else {
                        player.seekForward()
                        skipped = 1
                    }
                },
            )
        },
    )
    if (skipped != 0) {
        Text(
            stringResource(if (skipped < 0) R.string.video_skipped_back else R.string.video_skipped_forward),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.align(if (skipped < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 48.dp)
                .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
    AnimatedVisibility(
        fast, Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit(Motion.SHORT)),
    ) {
        Text(
            stringResource(R.string.video_hold_speed, speedLabel(HOLD_SPEED)),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
    // A part Twitch muted, with nothing left of its sound: said as it starts, and along with the controls.
    // (Derived: the position moves four times a second, and only this line of the controls' outer part needs it.)
    val muted by remember(vm) { derivedStateOf { vm.state.value.problem == null && vm.isMutedAt(position) } }
    var justMuted by remember { mutableStateOf(false) }
    LaunchedEffect(muted) {
        justMuted = muted
        delay(MUTED_NOTE_MS)
        justMuted = false
    }
    if (muted && (justMuted || shown)) {
        VideoNote(
            stringResource(R.string.video_part_muted),
            Modifier.align(Alignment.BottomCenter).padding(bottom = if (shown) MUTED_NOTE_ABOVE_CONTROLS else 8.dp),
        )
    }
    if ((state.loading || ui.buffering) && state.problem == null) {
        CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = Color.White)
    }
    state.problem?.let { problem ->
        Problem(problem, route, onRetry = vm::load, onPlayAnyway = vm::playAnyway, modifier = Modifier.align(Alignment.Center))
    }

    AnimatedVisibility(shown || ended, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.4f).align(Alignment.TopCenter).background(TOP_SCRIM))
            Box(Modifier.fillMaxWidth().fillMaxHeight(0.4f).align(Alignment.BottomCenter).background(BOTTOM_SCRIM))
            // Top: back, title and channel, gear, PiP.
            Row(Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White) }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(route.title, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        // One of several clips: which.
                        queue?.let { route.channelName + " · " + stringResource(R.string.catch_up_position, it.index + 1, it.clips.size) } ?: route.channelName,
                        color = Color.White.copy(alpha = 0.8f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        modifier = if (onProfile != null) Modifier.clickable(onClick = onProfile) else Modifier,
                    )
                }
                if (vm.route.isClip && (state.problem == null || state.problem == VideoProblem.DataSaver)) {
                    ClipSaveIcon(ClipToSave(route.id, route.channelName, route.title), onOpen = { menuOpen = it })
                }
                GearMenu(player, vm, state, onOpen = { menuOpen = it })
                if (onPip != null) IconButton(onClick = onPip) { Icon(Icons.Default.PictureInPictureAlt, stringResource(R.string.pip), tint = Color.White) }
                if (landscape && onToggleChat != null) {
                    IconButton(onClick = { onToggleChat(); poke() }) { Icon(Icons.AutoMirrored.Filled.Chat, stringResource(R.string.video_chat_replay), tint = Color.White) }
                }
            }
            // Middle: back 10 s, play/pause (or again from the start), forward 10 s.
            if (state.problem == null && !state.loading) {
                Row(Modifier.align(Alignment.Center), horizontalArrangement = Arrangement.spacedBy(if (queue == null) 32.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    queue?.let { q -> ClipStep(Icons.Default.SkipPrevious, R.string.catch_up_previous, enabled = q.index > 0) { vm.playClip(q.index - 1); poke() } }
                    IconButton(onClick = { player.seekBack(); poke() }) { Icon(Icons.Default.Replay10, stringResource(R.string.video_back_10), tint = Color.White, modifier = Modifier.size(36.dp)) }
                    IconButton(
                        onClick = {
                            when {
                                ended -> { player.seekTo(0); player.play() }
                                ui.playing -> player.pause()
                                else -> player.play()
                            }
                            poke()
                        },
                        modifier = Modifier.size(64.dp).background(Color.Black.copy(alpha = 0.35f), CircleShape),
                    ) {
                        Icon(
                            when {
                                ended -> Icons.Default.Replay
                                ui.playing -> Icons.Default.Pause
                                else -> Icons.Default.PlayArrow
                            },
                            stringResource(if (ui.playing) R.string.pause else R.string.play),
                            tint = Color.White,
                            modifier = Modifier.size(40.dp),
                        )
                    }
                    IconButton(onClick = { player.seekForward(); poke() }) { Icon(Icons.Default.Forward10, stringResource(R.string.video_forward_10), tint = Color.White, modifier = Modifier.size(36.dp)) }
                    queue?.let { q -> ClipStep(Icons.Default.SkipNext, R.string.catch_up_next, enabled = q.hasNext) { vm.playClip(q.index + 1); poke() } }
                }
            }
            // Bottom: time, seek bar, length, volume, full screen.
            Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = if (landscape) 8.dp else 0.dp)) {
                // The bar sits in a 48 dp touch area: nudged down so it hugs the row below rather than floating
                // mid-picture. The row's buttons are drawn after it, so they still get their own taps.
                Box(Modifier.offset(y = SEEK_BAR_DROP)) { SeekBar(player, position, duration, onUse = ::poke) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        clockMs(position) + " / " + clockMs(duration),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 8.dp).weight(1f),
                    )
                    VolumeControl(player, ui, vm.level, onUse = ::poke, onVolumeChosen = vm::saveVolume)
                    if (onFullscreen != null) FullscreenButton(landscape) { onFullscreen(); poke() }
                }
            }
        }
    }
}

/** To the clip before or after this one. */
@Composable
private fun ClipStep(icon: androidx.compose.ui.graphics.vector.ImageVector, @androidx.annotation.StringRes name: Int, enabled: Boolean, onClick: () -> Unit) =
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, stringResource(name), tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(32.dp))
    }

/** The seek bar: dragging shows where it will go, letting go seeks there. */
@Composable
private fun SeekBar(player: Player, position: Long, duration: Long, onUse: () -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val name = stringResource(R.string.video_seek)
    val buffered = if (duration > 0) (player.bufferedPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Box(Modifier.fillMaxWidth()) {
        SlimSlider(
            value = dragging ?: fraction,
            onValueChange = {
                dragging = it
                onUse()
            },
            onValueChangeFinished = {
                dragging?.let { player.seekTo((it * duration).toLong()) }
                dragging = null
            },
            enabled = duration > 0,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = Color.White.copy(alpha = if (buffered > 0f) 0.45f else 0.3f),
            ),
            modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = name
                stateDescription = clockMs(((dragging ?: fraction) * duration).toLong()) + " / " + clockMs(duration)
            },
        )
        dragging?.let {
            Text(
                clockMs((it * duration).toLong()),
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.TopCenter).offset(y = (-30).dp)
                    .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/**
 * A thin slider (4 dp track, narrow thumb) like the live player's volume bar, instead of Material's thick default.
 * The touch area stays full height, so it is as easy to grab.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class) // SliderState, SliderDefaults.Track's gap and stop-indicator parameters
@Composable
private fun SlimSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    colors: androidx.compose.material3.SliderColors,
    modifier: Modifier = Modifier,
    onValueChangeFinished: () -> Unit = {},
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val state = remember { SliderState(value = value) }
    LaunchedEffect(value) { state.value = value }
    Slider(
        state = state,
        onValueChange = {
            state.value = it
            onValueChange(it)
        },
        onValueChangeFinished = onValueChangeFinished,
        enabled = enabled,
        colors = colors,
        interactionSource = interaction,
        thumb = { SliderDefaults.Thumb(interactionSource = interaction, colors = colors, enabled = enabled, thumbSize = DpSize(4.dp, 16.dp)) },
        track = { s ->
            SliderDefaults.Track(
                sliderState = s,
                modifier = Modifier.height(4.dp),
                colors = colors,
                enabled = enabled,
                drawStopIndicator = null,
                thumbTrackGapSize = 2.dp,
            )
        },
        modifier = modifier,
    )
}

/** The gear: the qualities (the HLS ones of a video, the files of a clip), then the speeds. */
@OptIn(UnstableApi::class)
@Composable
private fun GearMenu(player: Player, vm: VideoPlayerViewModel, state: VideoUiState, onOpen: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    WhileOpen(open, onOpen)
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.Settings, stringResource(R.string.player_menu), tint = Color.White) }
        AppDropdownMenu(open, onDismissRequest = { open = false }) {
            Header(stringResource(R.string.video_quality))
            val indent = !vm.route.isClip // in line with the download rows, which have icons
            if (state.clipQualities.isNotEmpty()) {
                state.clipQualities.forEachIndexed { i, q ->
                    ChoiceMenuItem(q.label, i == state.clipQuality, indent = indent, onClick = { vm.setClipQuality(i); open = false })
                }
            } else {
                val params = player.trackSelectionParameters
                ChoiceMenuItem(stringResource(R.string.quality_auto), params.overrides.isEmpty(), indent = indent, onClick = {
                    player.trackSelectionParameters = params.buildUpon().clearOverrides().build()
                    open = false
                })
                player.videoQualities().distinctBy { it.name }.forEach { (group, i, name) ->
                    val selected = params.overrides[group.mediaTrackGroup]?.trackIndices?.contains(i) == true
                    ChoiceMenuItem(name, selected, indent = indent, onClick = {
                        player.trackSelectionParameters = params.buildUpon().setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i)).build()
                        open = false
                    })
                }
            }
            HorizontalDivider()
            Header(stringResource(R.string.video_speed))
            SPEEDS.forEach { s ->
                ChoiceMenuItem(speedLabel(s), s == state.speed, indent = indent, onClick = { vm.setSpeed(s); open = false })
            }
            // Saving it on the phone (downloads/VideoDownloads): videos only.
            if (!vm.route.isClip) app.ultraviolet.ui.downloads.DownloadMenuSection(vm, close = { open = false })
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
}

/** Why it doesn't play, with what can be done: try again, or watch it on Twitch. */
@Composable
private fun Problem(problem: VideoProblem, route: VideoRoute, onRetry: () -> Unit, onPlayAnyway: () -> Unit, modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(modifier.padding(24.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(
                when (problem) {
                    VideoProblem.NotFound -> R.string.video_not_found
                    VideoProblem.SubscribersOnly -> R.string.video_subs_only
                    VideoProblem.Integrity -> R.string.video_integrity
                    VideoProblem.Failed -> R.string.video_failed
                    VideoProblem.DataSaver -> R.string.data_saver_paused
                },
            ),
            color = Color.White,
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.size(8.dp))
        Row {
            if (problem == VideoProblem.Failed) TextButton(onClick = onRetry) { Text(stringResource(R.string.try_again)) }
            if (problem == VideoProblem.DataSaver) TextButton(onClick = onPlayAnyway) { Text(stringResource(R.string.data_saver_play_anyway)) }
            if (problem != VideoProblem.NotFound && problem != VideoProblem.DataSaver) {
                TextButton(onClick = { Browser.openOrTell(context, twitchUrl(route)) }) { Text(stringResource(R.string.video_on_twitch)) }
            }
        }
    }
}

private fun twitchUrl(route: VideoRoute): String =
    if (route.isClip) "https://clips.twitch.tv/${route.id}" else "https://www.twitch.tv/videos/${route.id}"


private fun speedLabel(s: Float): String = if (s == 1f) "1×" else "${s.toString().trimEnd('0').trimEnd('.')}×"

private fun clockMs(ms: Long): String = clock(ms / 1000)

private val SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
/** The speed while the picture is held down. */
private const val HOLD_SPEED = 2f
private const val HIDE_AFTER_MS = 3500L
private const val POSITION_EVERY_MS = 250L
/** How long the note about a muted part stays by itself. */
private const val MUTED_NOTE_MS = 4_000L
/** Clear of the seek bar and the row under it. */
private val MUTED_NOTE_ABOVE_CONTROLS = 84.dp


private val SEEK_BAR_DROP = 20.dp
