package app.ultraviolet.ui.player

import app.ultraviolet.debug.DebugLog
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.gql.ClipLinks
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.createClip
import app.ultraviolet.ui.common.Browser
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A clip being made from the player (the triple tap by default). */
sealed interface ClipState {
    data object Idle : ClipState
    data object Creating : ClipState
    /** Twitch accepted it; [url] works once Twitch has processed it (a few seconds). */
    data class Created(val url: String, val editUrl: String) : ClipState
    data class Failed(val message: String) : ClipState
}

/**
 * Makes a clip of the stream that plays (Helix `POST /clips`, scope `clips:edit`, which the app asks for at login).
 * Logins from before the scope was added are told to log in again rather than getting a bare 401.
 */
@HiltViewModel
class ClipViewModel @Inject constructor(
    private val helix: HelixClient,
    private val session: SessionStore,
    private val nowPlaying: NowPlaying,
    private val directory: ChannelDirectory,
) : ViewModel() {
    private val _state = MutableStateFlow<ClipState>(ClipState.Idle)
    val state: StateFlow<ClipState> = _state.asStateFlow()

    fun create() {
        if (_state.value == ClipState.Creating) return
        val signedIn = session.state.value as? SessionState.LoggedIn
        if (signedIn == null) {
            _state.value = ClipState.Failed(GUEST)
            return
        }
        if (CLIP_SCOPE in signedIn.missingScopes) {
            _state.value = ClipState.Failed(RELOGIN)
            return
        }
        val login = nowPlaying.channel.value?.login ?: return
        _state.value = ClipState.Creating
        viewModelScope.launch {
            _state.value = try {
                val channel = directory.user(login) ?: throw IllegalStateException("No channel called $login")
                val clip = helix.createClip(channel.id)
                ClipState.Created(ClipLinks.url(clip.id), clip.editUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TwitchApiException) {
                DebugLog.warn("clip", "Clip failed: HTTP ${e.status}")
                ClipState.Failed(
                    when (e.status) {
                        401 -> RELOGIN
                        403 -> "Twitch didn't allow this clip (clips may be off for this channel, or your account can't clip here)."
                        404 -> "Twitch can't clip this channel right now (it has to be live)."
                        429 -> "Too many clips in a short time; try again in a minute."
                        else -> "Couldn't make the clip: ${e.message}"
                    },
                )
            } catch (e: Exception) {
                DebugLog.error("clip", "Clip failed: ${e.javaClass.simpleName}")
                ClipState.Failed("Couldn't make the clip: ${e.message}")
            }
        }
    }

    fun dismiss() {
        _state.value = ClipState.Idle
    }

    private companion object {
        const val CLIP_SCOPE = "clips:edit"
        const val GUEST = "Clips need a Twitch login: log in from the menu."
        const val RELOGIN = "Your login is from before Ultraviolet could make clips. Log out and in again (Menu › Log out) to allow it."
    }
}

/** The clip's progress and result: its link, to copy, share or open (to edit the title / length on Twitch). */
@Composable
fun ClipDialog(vm: ClipViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    when (val s = state) {
        ClipState.Idle -> Unit
        ClipState.Creating -> AlertDialog(
            onDismissRequest = vm::dismiss,
            confirmButton = {},
            title = { Text(stringResource(R.string.clip_creating)) },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(stringResource(R.string.clip_creating_text), Modifier.padding(start = 16.dp))
                }
            },
        )
        is ClipState.Created -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.clip_created)) },
            text = {
                Column {
                    Text(s.url, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    Text(
                        stringResource(R.string.clip_created_text),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    if (s.editUrl.isNotBlank()) {
                        TextButton(onClick = { Browser.open(context, s.editUrl.toUri()) }, modifier = Modifier.padding(top = 4.dp)) {
                            Text(stringResource(R.string.clip_edit))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, s.url)
                    context.startActivity(Intent.createChooser(share, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text(stringResource(R.string.clip_share)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("clip", s.url))) }
                    vm.dismiss()
                }) { Text(stringResource(R.string.clip_copy)) }
            },
        )
        is ClipState.Failed -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.clip_failed)) },
            text = { Text(s.message) },
            confirmButton = { TextButton(onClick = vm::dismiss) { Text(stringResource(android.R.string.ok)) } },
        )
    }
}
