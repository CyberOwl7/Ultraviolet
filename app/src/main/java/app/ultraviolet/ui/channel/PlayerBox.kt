package app.ultraviolet.ui.channel

import android.widget.Toast
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.ui.platform.LocalDensity
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import app.ultraviolet.R
import androidx.compose.ui.res.painterResource
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.playback.AdBreak
import app.ultraviolet.playback.AdBreakMode
import app.ultraviolet.settings.CutoutMode
import app.ultraviolet.settings.GestureAction
import app.ultraviolet.settings.ResizeMode
import app.ultraviolet.twitch.playback.VideoCodec
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.WhileOpen
import app.ultraviolet.ui.common.canTurnScreen
import app.ultraviolet.ui.player.ClipDialog
import app.ultraviolet.ui.player.ClipViewModel
import app.ultraviolet.ui.player.PlaybackStatusOverlay
import app.ultraviolet.ui.player.VideoSurface
import app.ultraviolet.ui.player.playerGestures
import app.ultraviolet.ui.player.rememberPlayerUiViewModel
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ultraviolet.ui.theme.SupportPink
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SliderState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.unit.DpSize
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.ultraviolet.ui.theme.LiveRed
import kotlin.math.roundToInt
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.ChoiceMenuItem

/** The player menu's switches (besides the qualities). */
data class PlayerMenu(
    val audioOnly: Boolean,
    val lowLatency: Boolean,
    val showStats: Boolean,
    val lurking: Boolean,
    val onAudioOnly: (Boolean) -> Unit,
    val onLowLatency: (Boolean) -> Unit,
    val onShowStats: (Boolean) -> Unit,
    val onLurk: (Boolean) -> Unit,
    /** Adds this channel to the multi-view and opens it. */
    val onMultiView: (() -> Unit)? = null,
    /** Rewind into the stream's past broadcast (Rewind.kt). */
    val onRewind: (() -> Unit)? = null,
)

/** Video with tap-to-show controls, plus the loading / offline / error states. */
@OptIn(UnstableApi::class)
@Composable
fun PlayerBox(
    player: Player?,
    video: VideoState,
    title: String,
    landscape: Boolean,
    inPip: Boolean,
    chatVisible: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPip: (() -> Unit)?,
    onToggleFullscreen: () -> Unit,
    onToggleChat: () -> Unit,
    adBreak: AdBreak?,
    showSupportToggle: Boolean,
    supportMode: Boolean,
    onSupportMode: (Boolean) -> Unit,
    menu: PlayerMenu,
    onRefresh: () -> Unit,
    /** The volume slider was let go at this level (saved for next time). */
    onVolumeChosen: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /** Leave the channel with the stream going on in the mini player (the chevron; also the swipe down). */
    onMinimize: (() -> Unit)? = null,
    /** Shown next to the title while live, e.g. "12.3K". */
    viewers: String? = null,
    /** Drawn over the video under the controls (landscape stream info); told whether the controls are shown. */
    infoOverlay: (@Composable BoxScope.(controlsVisible: Boolean) -> Unit)? = null,
    /** Along the bottom edge, under the controls, which move up by its height (drop progress). */
    bottomOverlay: @Composable () -> Unit = {},
) {
    val ps = rememberPlayerUiState(player)
    var controls by remember { mutableStateOf(true) }
    var tick by remember { mutableIntStateOf(0) }
    fun poke() { tick++ } // restarts the controls' hide timer
    // The player's menu belongs to the controls and would close with them: they stay while it's open.
    var menuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(controls, tick, menuOpen) {
        if (controls && !menuOpen) {
            delay(3500)
            controls = false
        }
    }
    // Look and gestures from Settings › Player (ui/player); clips for the clip gesture.
    val playerUi = rememberPlayerUiViewModel()
    val uiPrefs by playerUi.prefs.collectAsStateWithLifecycle()
    val clips: ClipViewModel = hiltViewModel()
    var volumeBeforeMute by remember { mutableFloatStateOf(1f) }
    val haptics = LocalHapticFeedback.current
    val canTurn = canTurnScreen()
    val onGesture: (GestureAction) -> Unit = { action ->
        if (uiPrefs.gestureHaptics && action != GestureAction.None) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        when (action) {
            GestureAction.None -> Unit
            GestureAction.ToggleControls -> { controls = !controls; poke() }
            // Chat is always under the video in portrait: there, "hide chat" means fullscreen.
            GestureAction.ToggleChat -> if (landscape) onToggleChat() else onToggleFullscreen()
            // Where the app can't turn the screen, hiding the chat is what makes the video larger.
            GestureAction.ToggleFullscreen -> if (landscape && !canTurn) onToggleChat() else onToggleFullscreen()
            GestureAction.PlayPause -> player?.let { if (it.isPlaying) it.pause() else { it.seekToDefaultPosition(); it.play() } }
            GestureAction.Mute -> player?.let {
                if (it.volume > 0f) { volumeBeforeMute = it.volume; it.volume = 0f } else it.volume = volumeBeforeMute
            }
            GestureAction.ToggleZoom -> { playerUi.toggleZoom() }
            GestureAction.JumpToLive -> playerUi.jumpToLive()
            GestureAction.PictureInPicture -> onPip?.invoke()
            GestureAction.Clip -> if (video is VideoState.Ready) clips.create()
        }
    }
    // The gesture detector lives across recompositions: it calls whatever the handler is now.
    val latestGesture by rememberUpdatedState(onGesture)
    val gestureHandler = remember { { action: GestureAction -> latestGesture(action) } }
    // Landscape: the video (Avoid) or at least the controls (Extend) stay clear of a camera cutout on the screen's
    // edge(s) this box touches.
    val cutout = WindowInsets.displayCutout.only(if (chatVisible) WindowInsetsSides.Start else WindowInsetsSides.Horizontal)
    val avoidCutout = landscape && !inPip && uiPrefs.cutout == CutoutMode.Avoid

    Box(
        modifier.background(Color.Black)
            .then(if (inPip) Modifier else Modifier.playerGestures(uiPrefs, gestureHandler))
            .then(if (avoidCutout) Modifier.windowInsetsPadding(cutout) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (player != null && video is VideoState.Ready) {
            VideoSurface(
                player,
                Modifier.fillMaxSize(),
                resizeMode = if (inPip) ResizeMode.Fit else uiPrefs.resizeMode,
                zoomable = landscape && !inPip,
                pip = LocalPip.current.takeUnless { inPip },
            )
        }

        when (video) {
            VideoState.Loading -> CircularProgressIndicator(color = Color.White)
            VideoState.Offline -> Message(stringResource(R.string.offline), onRetry)
            is VideoState.Failed -> Message(video.message, onRetry)
            is VideoState.NeedsTwitch -> NeedsTwitchMessage(video.login, onRetry)
            is VideoState.Ready -> if (ps.buffering && adBreak?.blocked != true) CircularProgressIndicator(color = Color.White)
        }

        // Where the notes over the video may go without running into the controls: below the top row (or, in
        // landscape, below the stream info under it) and above the bottom row while the controls show.
        val density = LocalDensity.current
        var infoHeight by remember { mutableIntStateOf(0) }
        // The controls' rows as last laid out (their padding included); the usual height until they have been.
        var topRowHeight by remember { mutableIntStateOf(0) }
        var bottomRowHeight by remember { mutableIntStateOf(0) }
        val topRow = if (topRowHeight > 0) with(density) { topRowHeight.toDp() } else CONTROLS_ROW
        val bottomRow = if (bottomRowHeight > 0) with(density) { bottomRowHeight.toDp() } else CONTROLS_ROW
        val showControls = controls && !inPip
        var overlayHeight by remember { mutableIntStateOf(0) }
        val overlayRoom = if (inPip) 0.dp else with(density) { overlayHeight.toDp() }
        // Eased, so a note moves along as the controls come and go rather than jumping.
        val topClear by animateDpAsState(
            when {
                inPip -> 4.dp
                showControls && infoOverlay != null -> maxOf(topRow, with(density) { infoHeight.toDp() }) + NOTE_GAP
                else -> topRow
            },
            label = "noteTop",
        )
        val bottomClear by animateDpAsState((if (showControls) bottomRow + NOTE_GAP else 8.dp) + overlayRoom, label = "noteBottom")
        // Landscape without the "avoid" cutout mode: the controls keep clear of the camera cutout, so do the notes.
        val noteInsets = if (landscape && !avoidCutout && !inPip) Modifier.windowInsetsPadding(cutout) else Modifier

        // A blocked break says so only once the picture really stands still: a moment the backup fills a second
        // later shows nothing, and the stream is never covered (a small note over the frozen frame instead).
        val adStall = heldFor(video is VideoState.Ready && adBreak?.mode == AdBreakMode.Paused && ps.buffering, AD_NOTE_AFTER_STALL_MS)
        // With the controls up, the note takes the middle (in place of the play/pause button, which a cut-out break
        // has no use for), between the top and bottom rows: below the top row, it ran into the button in portrait.
        val adNoteShown = video is VideoState.Ready && adBreak?.mode == AdBreakMode.Paused && (adStall || showControls)
        if (video is VideoState.Ready && adBreak != null) {
            if (adBreak.mode == AdBreakMode.Paused) {
                if (adNoteShown) {
                    Box(Modifier.fillMaxSize().then(noteInsets).padding(top = topClear, bottom = if (inPip) 4.dp else bottomClear)) {
                        AdBlockedNote(
                            adBreak,
                            title,
                            compact = inPip,
                            showSupport = showControls,
                            onSupport = { onSupportMode(true) },
                            modifier = Modifier.align(if (inPip) Alignment.TopCenter else Alignment.Center),
                        )
                    }
                }
            } else if (!inPip && (supportMode || (adBreak.mode == AdBreakMode.Replaced && controls))) {
                // Above the bottom row (volume, lurk, PiP...) while it shows: under it, the note was hidden.
                Text(
                    if (adBreak.mode == AdBreakMode.Replaced) {
                        stringResource(R.string.ad_replaced, adBreak.backupQuality ?: "")
                    } else {
                        stringResource(R.string.ad_supporting, title)
                    },
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).then(noteInsets)
                        .padding(start = 8.dp, end = 8.dp, bottom = bottomClear)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (video is VideoState.Ready) {
            PlaybackStatusOverlay(
                playerUi,
                buffering = ps.buffering,
                controlsVisible = controls,
                compact = inPip,
                topClear = topClear,
                // Its ad-free note fades out with the controls, so it stays put above their row meanwhile.
                bottomClear = bottomRow + NOTE_GAP + overlayRoom,
                modifier = noteInsets,
            )
        }

        if (inPip) return@Box
        AnimatedVisibility(controls, enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit(Motion.MEDIUM)), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                // Soft scrims behind the controls instead of dimming the whole picture. With the info overlay
                // (landscape), its scrim covers the top row too, so there's one smooth gradient rather than two stacked.
                if (infoOverlay == null) Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.TopCenter).background(TOP_SCRIM))
                Box(Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.BottomCenter).background(BOTTOM_SCRIM))
            }
        }
        // Over the scrims (drawn under them, it looked dim) but under the controls' buttons, which keep their taps;
        // it keeps clear of their top row itself.
        // Measured so the notes above can keep below it.
        if (infoOverlay != null) {
            Box(Modifier.align(Alignment.TopStart).fillMaxWidth().onSizeChanged { infoHeight = it.height }) { infoOverlay(this, controls) }
        }
        AnimatedVisibility(controls, enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit(Motion.MEDIUM)), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (landscape && !avoidCutout) Modifier.windowInsetsPadding(cutout) else Modifier)) {
                Row(
                    // Measured with its padding: the notes keep below it.
                    Modifier.fillMaxWidth().align(Alignment.TopStart).onSizeChanged { topRowHeight = it.height }.padding(top = 2.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onMinimize != null) {
                        IconButton(onClick = onMinimize) {
                            Icon(Icons.Default.KeyboardArrowDown, stringResource(R.string.minimize), tint = Color.White)
                        }
                    } else {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back), tint = Color.White) }
                    }
                    // Takes all the room there is, so the buttons after it sit at the edge.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (video is VideoState.Ready) LivePill(viewers, Modifier.padding(start = 8.dp))
                    }
                    if (showSupportToggle) {
                        IconButton(onClick = { onSupportMode(!supportMode); poke() }) {
                            Icon(
                                if (supportMode) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                stringResource(if (supportMode) R.string.support_mode_on else R.string.support_mode_off),
                                tint = if (supportMode) SupportPink else Color.White,
                            )
                        }
                    }
                    if (video is VideoState.Ready && player != null) {
                        IconButton(onClick = { onRefresh(); poke() }) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.refresh_stream), tint = Color.White)
                        }
                        PlayerMenuButton(player, menu) { menuOpen = it }
                    }
                }
                if (video is VideoState.Ready && player != null && !adNoteShown) {
                    FilledIconButton(
                        onClick = { if (player.isPlaying) player.pause() else { player.seekToDefaultPosition(); player.play() }; poke() },
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Color.Black.copy(alpha = 0.45f),
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.align(Alignment.Center).size(56.dp),
                    ) {
                        Icon(
                            if (ps.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            stringResource(if (ps.playing) R.string.pause else R.string.play),
                            modifier = Modifier.size(32.dp),
                        )
                    }
                }
                Row(
                    // Measured with its padding: the notes keep above it.
                    Modifier.fillMaxWidth().align(Alignment.BottomStart).padding(bottom = overlayRoom).onSizeChanged { bottomRowHeight = it.height }.padding(bottom = 2.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f)) {
                        if (player != null) VolumeControl(player = player, ui = ps, onUse = { poke() }, onVolumeChosen = onVolumeChosen)
                    }
                    // Lurk at hand (the same incognito icon as the media notification's, struck through when off).
                    if (video is VideoState.Ready) {
                        IconButton(onClick = { menu.onLurk(!menu.lurking); poke() }) {
                            Icon(
                                painterResource(if (menu.lurking) R.drawable.ic_media_lurk_on else R.drawable.ic_media_lurk_off),
                                stringResource(if (menu.lurking) R.string.notification_stop_lurking else R.string.notification_lurk),
                                tint = Color.White,
                            )
                        }
                    }
                    if (onPip != null) {
                        IconButton(onClick = onPip) { Icon(Icons.Default.PictureInPictureAlt, stringResource(R.string.pip), tint = Color.White) }
                    }
                    if (landscape) {
                        IconButton(onClick = { onToggleChat(); poke() }) {
                            Icon(Icons.AutoMirrored.Filled.Chat, stringResource(if (chatVisible) R.string.hide_chat else R.string.show_chat), tint = Color.White)
                        }
                    }
                    if (canTurn) {
                        IconButton(onClick = onToggleFullscreen) {
                            Icon(
                                if (landscape) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                stringResource(if (landscape) R.string.video_exit_fullscreen else R.string.fullscreen),
                                tint = Color.White,
                            )
                        }
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(noteInsets).onSizeChanged { overlayHeight = it.height }) { bottomOverlay() }
    }
    // A dialog is a window of its own: it would sit over the picture-in-picture window.
    if (!inPip) ClipDialog(clips)
}

/** The red "LIVE" pill next to the title, with the viewer count when known. */
@Composable
private fun LivePill(viewers: String?, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(6.dp)).background(LiveRed).padding(horizontal = 6.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.live), color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        if (viewers != null) {
            Text(
                "  $viewers",
                color = Color.White.copy(alpha = 0.9f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
            )
        }
    }
}

/**
 * Mute button plus a volume slider. Tapping the speaker mutes and unmutes (back to the level before); the slider
 * sets the stream's own volume (on top of the phone's media volume), saved for next time when let go. The video
 * player uses it too, so both look and work the same.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class) // SliderState, SliderDefaults.Track's gap and stop-indicator parameters
@Composable
internal fun VolumeControl(
    player: Player,
    ui: PlayerUiState,
    onUse: () -> Unit,
    onVolumeChosen: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var beforeMute by rememberSaveable { mutableFloatStateOf(1f) }
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = dragging ?: ui.volume
    val volumeLabel = stringResource(R.string.volume)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            if (ui.muted) {
                player.volume = beforeMute.coerceAtLeast(MIN_UNMUTED)
            } else {
                beforeMute = player.volume
                player.volume = 0f
            }
            onUse()
        }) {
            Icon(
                when {
                    shown <= 0f -> Icons.AutoMirrored.Filled.VolumeOff
                    shown < 0.5f -> Icons.AutoMirrored.Filled.VolumeDown
                    else -> Icons.AutoMirrored.Filled.VolumeUp
                },
                stringResource(if (ui.muted) R.string.unmute else R.string.mute),
                tint = Color.White,
            )
        }
        // A slim track and a small thumb: the volume is a detail of the controls, not their centre (Material's
        // default 16 dp track dominated the bar).
        val sliderColors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = Color.White,
            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
        )
        val sliderInteraction = remember { MutableInteractionSource() }
        // The custom thumb/track need the state-based Slider (the value-based one has no thumb/track parameters).
        val volumeState = remember { SliderState(value = ui.volume) }
        LaunchedEffect(ui.volume) { if (dragging == null) volumeState.value = ui.volume }
        Slider(
            state = volumeState,
            onValueChange = {
                volumeState.value = it
                dragging = it
                player.volume = it
                onUse()
            },
            onValueChangeFinished = {
                dragging?.let { if (it > 0f) onVolumeChosen(it) }
                dragging = null
            },
            colors = sliderColors,
            interactionSource = sliderInteraction,
            thumb = {
                SliderDefaults.Thumb(interactionSource = sliderInteraction, colors = sliderColors, thumbSize = DpSize(4.dp, 18.dp))
            },
            track = { state ->
                SliderDefaults.Track(
                    sliderState = state,
                    modifier = Modifier.height(VOLUME_TRACK),
                    colors = sliderColors,
                    drawStopIndicator = null,
                    thumbTrackGapSize = 2.dp,
                )
            },
            // After the button and the number have their room: a narrow player shortens the slider, not the number.
            modifier = Modifier.weight(1f, fill = false).widthIn(max = 120.dp).semantics { contentDescription = volumeLabel },
        )
        Text(
            "${(shown * 100).roundToInt()}%",
            color = Color.White.copy(alpha = 0.85f),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(start = 6.dp).widthIn(min = 32.dp),
        )
    }
}

/** The volume slider's track height. */
private val VOLUME_TRACK = 4.dp

/**
 * [condition] has held for [ms] (false again as soon as it doesn't): for notes that would only flicker on a
 * moment's wait.
 */
@Composable
private fun heldFor(condition: Boolean, ms: Long): Boolean {
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(condition) {
        held = false
        if (condition) {
            delay(ms)
            held = true
        }
    }
    return held && condition
}

/** Over the frozen frame while ads are cut out: how long until the stream is back, and a way to watch them instead. */
@Composable
private fun AdBlockedNote(
    adBreak: AdBreak,
    channel: String,
    compact: Boolean,
    showSupport: Boolean,
    onSupport: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(adBreak) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val secondsLeft = adBreak.endsAtMillis?.let { ((it - now) / 1000).coerceAtLeast(0) }
    Column(
        modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(if (adBreak.rollType == "PREROLL") R.string.ad_blocked_preroll else R.string.ad_blocked),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
        )
        if (!compact) {
            Text(
                if (secondsLeft != null && secondsLeft > 0) stringResource(R.string.ad_back_in, secondsLeft)
                else stringResource(R.string.ad_back_soon),
                color = Color.White.copy(alpha = 0.8f),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (showSupport) {
            TextButton(onClick = onSupport) {
                Icon(Icons.Default.Favorite, null, tint = SupportPink, modifier = Modifier.padding(end = 6.dp))
                Text(stringResource(R.string.ad_watch_to_support, channel), color = Color.White)
            }
        }
    }
}

/** The controls' rows' height until they have been laid out (then their measured height is used). */
private val CONTROLS_ROW = 50.dp
/** Space between a note and the controls it keeps clear of. */
private val NOTE_GAP = 6.dp

/** How long the picture must stand still in a blocked break before the note says why. */
private const val AD_NOTE_AFTER_STALL_MS = 1_500L

@Composable
private fun Message(text: String, onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
        Text(text, color = Color.White, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.try_again), color = Color.White) }
    }
}

/**
 * Twitch refused the stream with its integrity check (even without the login): say so plainly and hand over to
 * twitch.tv, as the follow and points refusals do. Try again stays: Twitch lifts the check now and then.
 */
@Composable
private fun NeedsTwitchMessage(login: String, onRetry: () -> Unit) {
    val context = LocalContext.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(16.dp)) {
        Text(stringResource(R.string.player_needs_integrity), color = Color.White, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            OutlinedButton(onClick = {
                if (!Browser.open(context, twitchChannelUrl(login, mobile = true))) {
                    Toast.makeText(context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
                }
            }) { Text(stringResource(R.string.player_watch_on_twitch), color = Color.White) }
            OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.try_again), color = Color.White) }
        }
    }
}

/** Auto, each video quality the stream offers, audio only, then the low-latency / stats / lurk switches. */
@Composable
private fun PlayerMenuButton(player: Player, menu: PlayerMenu, onOpen: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    WhileOpen(open, onOpen)
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Default.Settings, stringResource(R.string.player_menu), tint = Color.White) }
        AppDropdownMenu(open, onDismissRequest = { open = false }, fromEdge = 4.dp) {
            val params = player.trackSelectionParameters
            val auto = !menu.audioOnly && params.overrides.isEmpty()
            ChoiceMenuItem(stringResource(R.string.quality_auto), auto, indent = true, onClick = {
                player.trackSelectionParameters = params.buildUpon().clearOverrides().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
                menu.onAudioOnly(false)
                open = false
            })
            // Only what the phone can decode; a quality offered in two codecs (H.264 and H.265) is told apart.
            val tracks = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
                (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
                    val f = group.getTrackFormat(i)
                    val fps = f.frameRate.takeIf { it > 0 }?.let { if (it > 50) "60" else "" } ?: ""
                    Triple(group, i, f.label?.substringBefore(" (")?.takeIf { it.isNotBlank() } ?: "${f.height}p$fps")
                }
            }.sortedByDescending { (group, i, _) -> group.getTrackFormat(i).height }
            val repeated = tracks.groupingBy { it.third }.eachCount().filterValues { it > 1 }.keys
            tracks.forEach { (group, i, name) ->
                val codec = VideoCodec.of(group.getTrackFormat(i).codecs)
                val label = if (name in repeated && codec != VideoCodec.Unknown) "$name · ${codec.label}" else name
                val selected = !menu.audioOnly && params.overrides[group.mediaTrackGroup]?.trackIndices?.contains(i) == true
                ChoiceMenuItem(label, selected, indent = true, onClick = {
                    player.trackSelectionParameters = params.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                        .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, i))
                        .build()
                    open = false
                })
            }
            // Only Twitch's audio rendition is loaded (not just the picture hidden), so it really saves data.
            ChoiceMenuItem(stringResource(R.string.audio_only), menu.audioOnly, icon = Icons.Default.Headphones, onClick = {
                player.trackSelectionParameters = params.buildUpon().clearOverrides().build()
                menu.onAudioOnly(!menu.audioOnly)
                open = false
            })
            HorizontalDivider()
            ChoiceMenuItem(stringResource(R.string.low_latency), menu.lowLatency, icon = Icons.Default.Speed, onClick = {
                menu.onLowLatency(!menu.lowLatency)
                open = false
            })
            ChoiceMenuItem(stringResource(R.string.playback_stats), menu.showStats, icon = Icons.Default.QueryStats, onClick = {
                menu.onShowStats(!menu.showStats)
                open = false
            })
            ChoiceMenuItem(stringResource(R.string.lurk_mode), menu.lurking, icon = Icons.Default.VisibilityOff, onClick = {
                menu.onLurk(!menu.lurking)
                open = false
            })
            app.ultraviolet.ui.player.NightModeMenuItem(onPicked = { open = false })
            app.ultraviolet.ui.player.SleepTimerMenuItem(onPicked = { open = false })
            menu.onRewind?.let { rewind ->
                MenuEntry(R.string.rewind_menu, Icons.Default.FastRewind) {
                    open = false
                    rewind()
                }
            }
            menu.onMultiView?.let { multi ->
                HorizontalDivider()
                MenuEntry(R.string.multi_add_to, Icons.Default.GridView) {
                    open = false
                    multi()
                }
            }
        }
    }
}


private const val MIN_UNMUTED = 0.1f
private val TOP_SCRIM = Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))
private val BOTTOM_SCRIM = Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f)))

data class PlayerUiState(
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val muted: Boolean = false,
    val volume: Float = 1f,
)

@Composable
fun rememberPlayerUiState(player: Player?): PlayerUiState {
    var state by remember { mutableStateOf(PlayerUiState()) }
    DisposableEffect(player) {
        if (player == null) return@DisposableEffect onDispose {}
        fun read() = PlayerUiState(
            playing = player.isPlaying,
            buffering = player.playbackState == Player.STATE_BUFFERING,
            muted = player.volume == 0f,
            volume = player.volume,
        )
        state = read()
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state = read()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return state
}

