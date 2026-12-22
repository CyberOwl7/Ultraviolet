package app.ultraviolet.ui.live

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.TvOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.live.Raid
import androidx.compose.runtime.remember
import app.ultraviolet.ui.channel.ChannelViewModel
import app.ultraviolet.ui.channel.VideoState
import app.ultraviolet.ui.chat.BannerFrame
import app.ultraviolet.ui.common.Leaving
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.player.LocalPlayer
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay

/**
 * The channel screen's side of [ChannelLiveViewModel], outside any layout (so it also works in PiP): the live viewer
 * count into the stream info, following a raid when the setting asks for it, and ending playback gracefully when the
 * stream went offline (the player plays out what it has buffered first, then stops instead of retrying).
 * [mayFollow] false: a raid waits (as long as following it still makes sense) until the user is done where they are.
 */
@Composable
fun ChannelLiveEffects(vm: ChannelViewModel, live: ChannelLiveViewModel = hiltViewModel(), mayFollow: Boolean = true) {
    val viewers by live.viewers.collectAsStateWithLifecycle()
    LaunchedEffect(viewers) { viewers?.let(vm::onLiveViewers) }

    val follow by live.follow.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    LaunchedEffect(follow, mayFollow) {
        val f = follow?.takeIf { mayFollow } ?: return@LaunchedEffect
        live.followed()
        // Held while the screen was stopped (app in the background): too late to jump now; the banner stays.
        if (System.currentTimeMillis() - f.atMillis > StreamLive.FOLLOW_WITHIN_MS) return@LaunchedEffect
        // The current stream goes into the mini player or stops, as when opening any channel (ChannelScreen).
        vm.carryChoicesTo(f.login)
        actions.followRaid(f.login, vm.state.value.login)
    }

    val endedAt by live.endedAt.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val player = LocalPlayer.current
    val playing = state.video is VideoState.Ready
    LaunchedEffect(endedAt, playing, player) {
        val at = endedAt ?: return@LaunchedEffect
        if (!playing) return@LaunchedEffect
        // Heard long ago while the screen was closed (kept for the mini player, ChannelScreenStores) and it still
        // plays: that "stream down" didn't end it, so don't stop it now.
        if (System.currentTimeMillis() - at >= StreamEnd.PLAY_OUT_MS && player?.isPlaying == true &&
            player.currentMediaItem?.mediaId == state.login) return@LaunchedEffect
        // What's buffered is the end of the stream: let it play out (or a stall show that it's over), then stop.
        while (System.currentTimeMillis() - at < StreamEnd.PLAY_OUT_MS) {
            val p = player ?: break
            if (p.currentMediaItem?.mediaId != state.login) return@LaunchedEffect // another stream took over
            if (StreamEnd.playedOut(p.playbackState, p.playerError != null)) break
            delay(StreamEnd.CHECK_MS)
        }
        if (player != null && player.currentMediaItem?.mediaId == state.login) {
            player.stop()
            player.clearMediaItems()
            vm.playbackEnded()
        }
        DebugLog.log("live", "Stream ended: playback stopped")
        vm.onStreamEnded()
    }
}

/**
 * The channel screen's live effects for its stream playing on in the mini player without the screen: a raid followed
 * (Settings › Live events › Follow raids) opens the raided channel, a stream that ended plays out and stops. [owner]:
 * the screen's kept view models (ChannelScreenStores.existing); nothing happens if it never made them. [mayFollow]
 * false: the screen on top mustn't be covered now (a twitch.tv page with a purchase or a login under way).
 */
@Composable
fun MiniPlayerLiveEffects(owner: androidx.lifecycle.ViewModelStoreOwner, mayFollow: Boolean) {
    val models = remember(owner) {
        val provider = androidx.lifecycle.ViewModelProvider(owner.viewModelStore, NoNewViewModels)
        runCatching { provider[ChannelViewModel::class.java] to provider[ChannelLiveViewModel::class.java] }.getOrNull()
    } ?: return
    ChannelLiveEffects(models.first, models.second, mayFollow)
}

/** Only view models that already exist are read (the mini player must not start a channel screen's work). */
private object NoNewViewModels : androidx.lifecycle.ViewModelProvider.Factory {
    override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
        throw IllegalStateException("No ${modelClass.simpleName} for the mini player")
}

/** When a stream that went offline has played out. */
internal object StreamEnd {
    /** At most this long after "stream down" the player is stopped, whatever it still has. */
    const val PLAY_OUT_MS = 30_000L
    const val CHECK_MS = 1_000L

    fun playedOut(playbackState: Int, failed: Boolean): Boolean =
        failed || playbackState == Player.STATE_BUFFERING || playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE
}

/** Over the chat: the raid countdown, "stream ended" and "live again". */
@Composable
fun LiveStreamBanners(vm: ChannelViewModel, live: ChannelLiveViewModel = hiltViewModel()) {
    val raid by live.raid.collectAsStateWithLifecycle()
    val ended by live.endedBanner.collectAsStateWithLifecycle()
    val up by live.upBanner.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    val name = state.user?.displayName ?: state.login

    Leaving(raid) { r -> RaidBanner(r, onGo = { live.dismissRaid(); actions.followRaid(r.raid.targetLogin, state.login) }, onDismiss = live::dismissRaid) }
    // Only once the screen shows it as offline (the player played out what it had).
    AnimatedVisibility(ended && raid == null && state.video is VideoState.Offline, enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
        BannerFrame(onDismiss = live::dismissEnded) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.TvOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    stringResource(R.string.live_extras_stream_ended, name),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { actions.openProfile(state.login) }) { Text(stringResource(R.string.live_extras_channel_page)) }
                TextButton(onClick = live::dismissEnded) { Text(stringResource(R.string.live_extras_stay_in_chat)) }
            }
        }
    }
    // The stream came up while this screen doesn't play it: offer to start.
    AnimatedVisibility(
        up && state.video !is VideoState.Ready && state.video !is VideoState.Loading,
        enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit()),
    ) {
        BannerFrame(onDismiss = live::dismissUp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LiveTv, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    stringResource(R.string.live_extras_stream_up, name),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { live.dismissUp(); vm.retry() }) { Text(stringResource(R.string.live_extras_play)) }
            }
        }
    }
}

@Composable
private fun RaidBanner(r: RaidUi, onGo: () -> Unit, onDismiss: () -> Unit) {
    BannerFrame(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (r.raid.targetAvatar.isNotBlank()) {
                AsyncImage(r.raid.targetAvatar, null, Modifier.size(24.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant))
            } else {
                Icon(Icons.Default.Groups, null, Modifier.size(20.dp), tint = RAID_COLOR)
            }
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                val left = rememberRaidSecondsLeft(r.raid)
                Text(
                    when {
                        r.gone -> stringResource(R.string.live_extras_raided, r.raid.targetName)
                        left != null -> stringResource(R.string.live_extras_raiding_in, r.raid.targetName, clock(left.toLong()))
                        else -> stringResource(R.string.live_extras_raiding, r.raid.targetName)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (r.raid.viewers > 0) {
                    Text(
                        pluralStringResource(R.plurals.live_extras_raid_viewers, r.raid.viewers, compactCount(r.raid.viewers)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            TextButton(onClick = onGo) { Text(stringResource(R.string.live_extras_go_now)) }
        }
    }
}

@Composable
private fun rememberRaidSecondsLeft(raid: Raid): Int? {
    val left by produceState(StreamLive.secondsLeft(raid, System.currentTimeMillis()), raid.goesAtMillis) {
        while (true) {
            value = StreamLive.secondsLeft(raid, System.currentTimeMillis())
            delay(1_000)
        }
    }
    return left
}

private val RAID_COLOR = androidx.compose.ui.graphics.Color(0xFFFFB31A)
