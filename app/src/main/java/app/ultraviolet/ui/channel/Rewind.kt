package app.ultraviolet.ui.channel

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.PlayerCommand
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.helix.Video
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.ui.nav.LocalAppActions
import app.ultraviolet.ui.video.VideoRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

/**
 * "Rewind" from the live player's menu: the live playlist only reaches a few seconds back, so this plays the
 * stream's past broadcast (recorded as it goes, when the channel saves them) from its start or some minutes before
 * now, in the video player. The live stream is paused meanwhile and resumes at live when played again.
 */
object Rewind {
    /** Minutes back offered; null = from the start. */
    val CHOICES: List<Int?> = listOf(1, 5, 15, 30, null)

    /** Where to start in a past broadcast made at [vodCreatedMillis], [minutesBack] before [now] (null: its start). */
    fun startSeconds(vodCreatedMillis: Long, minutesBack: Int?, now: Long): Int {
        if (minutesBack == null) return 0
        val elapsed = ((now - vodCreatedMillis) / 1000).coerceAtLeast(0)
        return (elapsed - minutesBack * 60L).coerceAtLeast(0).toInt()
    }
}

@HiltViewModel
class RewindViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val helix: HelixClient,
    private val nowPlaying: NowPlaying,
) : ViewModel() {
    sealed interface Lookup {
        data object Searching : Lookup
        data class Found(val vod: Video, val createdMillis: Long) : Lookup
        data object None : Lookup
    }

    private val _lookup = MutableStateFlow<Lookup>(Lookup.Searching)
    val lookup: StateFlow<Lookup> = _lookup.asStateFlow()

    fun find(user: User, stream: Stream?) = viewModelScope.launch {
        _lookup.value = Lookup.Searching
        val started = stream?.startedAt?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val archives = runCatching { helix.getVideos(user.id, type = "archive", first = 5).data }.getOrNull().orEmpty()
        val vod = StreakStatus.pickVod(archives, listOfNotNull(stream?.id), started)
        val created = vod?.let { runCatching { Instant.parse(it.createdAt).toEpochMilli() }.getOrNull() }
        _lookup.value = if (vod != null && created != null) Lookup.Found(vod, created) else Lookup.None
        DebugLog.log("playback", if (vod != null) "Rewind: past broadcast found" else "Rewind: no past broadcast for this stream")
    }

    /** Pauses the live stream; the video player takes over. */
    fun pauseLive() = nowPlaying.send(PlayerCommand.Pause)
}

/** The rewind choices for [user]'s live [stream]; picking one opens its past broadcast there. */
@Composable
fun RewindDialog(user: User, stream: Stream?, onDismiss: () -> Unit, vm: RewindViewModel = hiltViewModel(key = "rewind:${user.id}")) {
    LaunchedEffect(user.id, stream?.id) { vm.find(user, stream) }
    val lookup by vm.lookup.collectAsStateWithLifecycle()
    val actions = LocalAppActions.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rewind_title)) },
        text = {
            when (val l = lookup) {
                RewindViewModel.Lookup.Searching -> Text(stringResource(R.string.rewind_searching))
                RewindViewModel.Lookup.None -> Text(stringResource(R.string.rewind_none))
                is RewindViewModel.Lookup.Found -> Column {
                    Text(stringResource(R.string.rewind_summary), style = MaterialTheme.typography.bodySmall)
                    Rewind.CHOICES.forEach { minutes ->
                        Text(
                            if (minutes == null) stringResource(R.string.rewind_from_start) else stringResource(R.string.rewind_minutes, minutes),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().clickable {
                                vm.pauseLive()
                                onDismiss()
                                actions.openVideo(
                                    VideoRoute(
                                        VideoRoute.KIND_VIDEO, l.vod.id, user.login, user.displayName, l.vod.title.ifBlank { l.vod.id },
                                        l.vod.createdAt, l.vod.viewCount, user.profileImageUrl,
                                        startSeconds = Rewind.startSeconds(l.createdMillis, minutes, System.currentTimeMillis()),
                                    ),
                                )
                            }.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
