package app.ultraviolet.ui.live

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.ui.channel.ChatEventLine
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.common.compactCount

/**
 * How many subs [userId] has gifted in the channel, as far as chat said: Twitch adds the gifter's running total in
 * this channel (`cumulative_total`, IRC `msg-param-sender-count`) to gift notices when the gifter shares it. The
 * realtime `channel-sub-gifts-v1` topic only has each purchase's count, not totals, so it isn't used.
 */
object GiftedSubs {
    fun total(lines: List<ChatLine>, userId: String): Int? {
        if (userId.isEmpty()) return null
        return lines.asSequence()
            .filterIsInstance<ChatEventLine>()
            .filter { it.info.userId == userId }
            .mapNotNull { it.info.params["cumulative_total"]?.toIntOrNull()?.takeIf { n -> n > 0 } }
            .maxOrNull()
    }
}

/** On the user card: "Gifted N subs here", when known. */
@Composable
fun GiftedSubsLine(lines: List<ChatLine>, userId: String) {
    val total = remember(lines.size, userId) { GiftedSubs.total(lines, userId) } ?: return
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CardGiftcard, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
        Text(" " + stringResource(R.string.live_extras_gifted_here, compactCount(total)), style = MaterialTheme.typography.labelLarge)
    }
}
