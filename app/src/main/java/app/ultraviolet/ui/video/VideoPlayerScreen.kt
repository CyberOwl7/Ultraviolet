package app.ultraviolet.ui.video

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import app.ultraviolet.R
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.ui.channel.ChatDecor
import app.ultraviolet.ui.channel.ChatList
import app.ultraviolet.ui.channel.rememberPlayerUiState
import app.ultraviolet.ui.common.Avatar
import app.ultraviolet.ui.common.LightStatusBarIcons
import app.ultraviolet.ui.common.LocalPip
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.rememberIsInPip
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.player.VideoSurface
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.ui.common.FullscreenSystemBars

/**
 * A channel's video or clip: the picture with its own controls (VideoHud), and under it in portrait the title and
 * the channel (its page a tap away). Landscape is full screen; PiP shows the picture only. Opening it ends the live
 * stream (one thing plays at a time); leaving the app without PiP pauses it.
 */
@Composable
fun VideoPlayerScreen(onBack: () -> Unit, vm: VideoPlayerViewModel = hiltViewModel()) {
    val route by vm.info.collectAsStateWithLifecycle()
    val player = vm.player
    val actions = LocalAppActions.current
    val activity = LocalActivity.current
    val pip = LocalPip.current
    val inPip = rememberIsInPip()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val ui = rememberPlayerUiState(player)

    LaunchedEffect(Unit) { actions.stopStream() }
    // Out of sight without a PiP window (Home, another app, the screen off): paused.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (activity?.isChangingConfigurations != true) player.pause() }
    // PiP: the window has the video's shape, and leaving the app goes into it while the video plays.
    DisposableEffect(player, pip) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                pip?.setVideoSize(videoSize.width, videoSize.height)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            pip?.setVideoPlaying(false)
        }
    }
    LaunchedEffect(ui.playing) { pip?.setVideoPlaying(ui.playing) }
    val view = LocalView.current
    DisposableEffect(ui.playing) {
        view.keepScreenOn = ui.playing
        onDispose { view.keepScreenOn = false }
    }
    FullscreenSystemBars(activity, landscape)
    // Read at the tap (the surface below keeps the first lambda it was given).
    val toggleFullscreen = {
        val nowLandscape = activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE
        activity?.requestedOrientation =
            if (nowLandscape) ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
    }
    val openProfile = { actions.openProfile(route.login) }.takeIf { route.login.isNotBlank() }

    // Landscape: the chat replay beside the picture, shown or hidden from the controls.
    var chatShown by rememberSaveable { mutableStateOf(true) }
    val replay = vm.replay
    // One surface for the screen's life (no black flash when rotating or going into PiP).
    val video = remember(player) {
        movableContentOf { modifier: Modifier, hud: Boolean ->
            Box(modifier.background(Color.Black)) {
                VideoSurface(player, Modifier.fillMaxSize(), pip = pip)
                if (hud) {
                    VideoHud(
                        player = player,
                        vm = vm,
                        onBack = onBack,
                        onFullscreen = toggleFullscreen,
                        onPip = pip?.takeIf { it.supported }?.let { p -> { p.enter() } },
                        onProfile = openProfile,
                        onToggleChat = if (replay != null) ({ chatShown = !chatShown }) else null,
                    )
                }
            }
        }
    }
    when {
        inPip -> video(Modifier.fillMaxSize(), false)
        landscape -> Row(Modifier.fillMaxSize().background(Color.Black)) {
            video(Modifier.weight(1f).fillMaxHeight(), true)
            if (replay != null && chatShown) ReplayPanel(replay, vm, Modifier.width(LANDSCAPE_CHAT_WIDTH).fillMaxHeight())
        }
        else -> Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
            // Black behind the clock, as on the channel screen.
            LightStatusBarIcons(activity)
            Box(Modifier.background(Color.Black).statusBarsPadding()) { video(Modifier.fillMaxWidth().aspectRatio(16f / 9f), true) }
            Details(route, openProfile)
            if (replay != null) ReplayPanel(replay, vm, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/** The chat replay: the messages up to where the video is, or why there are none. */
@Composable
private fun ReplayPanel(replay: ChatReplayController, vm: VideoPlayerViewModel, modifier: Modifier) {
    val ui by replay.ui.collectAsStateWithLifecycle()
    val prefs by vm.chatPrefs.collectAsStateWithLifecycle()
    Column(modifier.background(MaterialTheme.colorScheme.surface)) {
        Text(
            stringResource(R.string.video_chat_replay),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 12.dp, vertical = 6.dp),
        )
        when (ui.status) {
            ReplayStatus.Loading -> if (ui.lines.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else {
                Lines(ui, prefs)
            }
            ReplayStatus.Ready -> Lines(ui, prefs)
            ReplayStatus.Empty -> Note(stringResource(R.string.video_chat_replay_empty))
            ReplayStatus.Unavailable -> Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.video_chat_replay_unavailable), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                TextButton(onClick = replay::retry) { Text(stringResource(R.string.video_retry)) }
            }
        }
    }
}

@Composable
private fun ColumnScope.Lines(ui: ReplayUi, prefs: app.ultraviolet.chat.ChatDisplayPrefs) {
    val decor = remember(prefs) { ChatDecor(prefs = prefs) }
    ChatList(ui.lines, ui.badges, onReply = {}, modifier = Modifier.weight(1f).fillMaxWidth(), fontSize = 13.sp, decor = decor)
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
}

private val LANDSCAPE_CHAT_WIDTH = 340.dp

/** Under the picture in portrait: the title, the channel (its page), views and date. */
@Composable
private fun Details(route: VideoRoute, onProfile: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(route.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        val line = listOfNotNull(
            route.views.takeIf { it > 0 }?.let { stringResource(R.string.video_views, compactCount(it)) },
            epochMillis(route.createdAt)?.let(AppDateTime::date),
        ).joinToString(" · ")
        if (line.isNotEmpty()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.padding(top = 12.dp).clip(CircleShape).then(if (onProfile != null) Modifier.clickable(onClick = onProfile) else Modifier).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(route.avatarUrl, 36.dp)
            Text(route.channelName, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 10.dp))
        }
    }
}
