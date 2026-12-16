package app.ultraviolet.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.playback.AdBlocker
import app.ultraviolet.playback.ConnectionStatus
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayerCommand
import app.ultraviolet.settings.PlayerUiPrefs
import app.ultraviolet.settings.PlayerUiSettings
import app.ultraviolet.settings.ResizeMode
import app.ultraviolet.twitch.playback.AdFreeReason
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The player's own settings (look, gestures) and the stream's connection / ad-free state, for the player UI. */
@HiltViewModel
class PlayerUiViewModel @Inject constructor(
    private val settings: PlayerUiSettings,
    private val nowPlaying: NowPlaying,
    adBlocker: AdBlocker,
    webLogin: app.ultraviolet.session.WebLoginStore,
    private val dataSaver: app.ultraviolet.settings.DataSaver,
) : ViewModel() {
    val prefs: StateFlow<PlayerUiPrefs> = settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlayerUiPrefs())
    val connection: StateFlow<ConnectionStatus> = nowPlaying.connection
    val adFree: StateFlow<AdFreeReason?> = adBlocker.adFree
    /** The subscription tier while ad-free as a subscriber (SubscriptionTierNote.kt). */
    val subTier: StateFlow<String?> = subscriptionTier(adBlocker.adFree, nowPlaying.channel, webLogin.benefits)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Fit ⇄ Fill (Stretch goes back to Fit); remembered for next time. */
    fun toggleZoom() = viewModelScope.launch {
        settings.setResizeMode(if (prefs.value.resizeMode == ResizeMode.Fit) ResizeMode.Fill else ResizeMode.Fit)
    }

    fun retry() = nowPlaying.send(PlayerCommand.Restart)

    /** Settings › Data saver steps aside on this metered network. */
    fun playAnyway() = dataSaver.allowForNow()

    fun jumpToLive() = nowPlaying.send(PlayerCommand.JumpToLive)
}

/**
 * Over the video: "No connection" / "Reconnecting…" while the network is gone or the stream is being fetched
 * again, "Try again" when that failed, and "Ad-free: subscribed" for a while when the stream started ad-free (and
 * whenever the controls are up). Instead of a frozen picture with no explanation.
 */
@Composable
fun PlaybackStatusOverlay(
    vm: PlayerUiViewModel,
    buffering: Boolean,
    controlsVisible: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    /** Space the top notes leave above them: the player's top row (and the stream info under it, in landscape). */
    topClear: Dp = 48.dp,
    /** Space the bottom note leaves under it: the player's bottom row while it shows. */
    bottomClear: Dp = 52.dp,
) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val adFree by vm.adFree.collectAsStateWithLifecycle()
    val subTier by vm.subTier.collectAsStateWithLifecycle()
    Box(modifier.fillMaxSize()) {
        when (val c = connection) {
            ConnectionStatus.Ok -> Unit
            is ConnectionStatus.Failed -> if (!compact) {
                Column(
                    Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.playback_failed), color = Color.White, textAlign = TextAlign.Center)
                    Text(
                        c.message,
                        color = Color.White.copy(alpha = 0.7f),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                    OutlinedButton(onClick = vm::retry, modifier = Modifier.padding(top = 8.dp)) {
                        Text(stringResource(R.string.try_again), color = Color.White)
                    }
                }
            }
            ConnectionStatus.DataSaver -> if (compact) {
                StatusPill(
                    text = stringResource(R.string.data_saver_paused_short),
                    offline = true,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
                )
            } else {
                Column(
                    Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp)).padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(R.string.data_saver_paused), color = Color.White, textAlign = TextAlign.Center)
                    OutlinedButton(onClick = vm::playAnyway, modifier = Modifier.padding(top = 8.dp)) {
                        Text(stringResource(R.string.data_saver_play_anyway), color = Color.White)
                    }
                }
            }
            ConnectionStatus.Offline, is ConnectionStatus.Reconnecting -> StatusPill(
                text = stringResource(
                    when {
                        c == ConnectionStatus.Offline && buffering -> R.string.playback_offline_waiting
                        c == ConnectionStatus.Offline -> R.string.playback_offline_buffer
                        else -> R.string.playback_reconnecting
                    },
                ),
                offline = c == ConnectionStatus.Offline,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = if (compact) 4.dp else topClear),
            )
        }
        // Ad-free: shown for a few seconds when the stream starts, and with the controls.
        var fresh by remember(adFree) { mutableStateOf(adFree != null) }
        LaunchedEffect(adFree) {
            delay(AD_FREE_NOTE_MS)
            fresh = false
        }
        val reason = adFree
        AnimatedVisibility(
            visible = reason != null && !compact && (fresh || controlsVisible),
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 8.dp, bottom = bottomClear),
        ) {
            if (reason != null) {
                Row(
                    Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Verified, null, tint = Color(0xFFB9A3FF), modifier = Modifier.size(14.dp))
                    Text(
                        when (reason) {
                            AdFreeReason.Subscriber -> adFreeSubscribedText(subTier)
                            AdFreeReason.Turbo -> stringResource(R.string.ad_free_turbo)
                            AdFreeReason.NoAds -> stringResource(R.string.ad_free_account)
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusPill(text: String, offline: Boolean, modifier: Modifier = Modifier) {
    Row(
        modifier.background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(16.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (offline) {
            Icon(Icons.Default.CloudOff, null, tint = Color.White, modifier = Modifier.size(16.dp))
        } else {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
        }
        Text(text, color = Color.White, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
    }
}

/** The player UI's view model, shared by the pieces of one player box. */
@Composable
fun rememberPlayerUiViewModel(): PlayerUiViewModel = hiltViewModel()

private const val AD_FREE_NOTE_MS = 6_000L
