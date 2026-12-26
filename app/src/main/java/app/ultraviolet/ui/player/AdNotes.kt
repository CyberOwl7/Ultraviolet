package app.ultraviolet.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.playback.AdBreak
import app.ultraviolet.ui.common.secondsLeft
import kotlinx.coroutines.delay

// What the player, the mini player and the multi-view tiles say about an ad break. A blocked break mostly plays
// through without anything to see, so by itself nothing is said about it: only once the picture really stands still
// does a line at its bottom edge say why. What fills a break is told along with the controls.

/** Whether a blocked break ([waiting]: nothing fills it) has left the player [buffering] long enough to say why. */
@Composable
internal fun adStall(waiting: Boolean, buffering: Boolean): Boolean {
    val stalled = waiting && buffering
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(stalled) {
        held = false
        if (stalled) {
            delay(AD_NOTE_AFTER_STALL_MS)
            held = true
        }
    }
    return held && stalled
}

/** "Ad break blocked · 12 s": in one line, the seconds (when Twitch said how long the break is) ticking down. */
@Composable
internal fun adBlockedLine(endsAtMillis: Long?, preroll: Boolean = false): String {
    val left = secondsLeft(endsAtMillis)
    val title = stringResource(if (preroll) R.string.ad_blocked_preroll else R.string.ad_blocked)
    return if (left != null) title + " · " + stringResource(R.string.ad_mini_left, left) else title
}

/** What plays in place of the ads. */
@Composable
internal fun adReplacedLine(backupQuality: String?, recording: Boolean): String =
    if (recording) stringResource(R.string.ad_from_recording) else stringResource(R.string.ad_replaced, backupQuality.orEmpty()).trimEnd()

/** The stream starts with ads: there is no picture yet that a note could be in the way of. */
internal val AdBreak.beforeStream: Boolean get() = rollType == "PREROLL"

/** A small line of text over the video, along one of its edges. */
@Composable
internal fun VideoNote(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.labelMedium, overflow: TextOverflow = TextOverflow.Ellipsis) {
    Text(
        text,
        color = Color.White,
        style = style,
        maxLines = 1,
        overflow = overflow,
        modifier = modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

/** How long the picture must stand still in a blocked break before a note says why: often it is over before that. */
private const val AD_NOTE_AFTER_STALL_MS = 1_500L
