package app.ultraviolet.ui.channel

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.ultraviolet.R
import app.ultraviolet.twitch.chat.ChatMessage

/** Why a chat message stands out, most important first (one per message). */
enum class ChatHighlight {
    Mention, FirstTime, Highlighted, PowerUp, Returning, Reward, Cheer;

    companion object {
        /** The highlight of [m], or null for a plain message. Pure. */
        fun of(m: ChatMessage, mentionsMe: Boolean): ChatHighlight? = when {
            mentionsMe -> Mention
            m.isFirstTimeChat -> FirstTime
            m.messageType == "channel_points_highlighted" -> Highlighted
            m.messageType.startsWith("power_ups") -> PowerUp
            m.returningChatter -> Returning
            m.rewardId != null -> Reward
            m.bits > 0 -> Cheer
            else -> null
        }
    }
}

/**
 * The power-up a message was sent with, as its ChannelPoints.PowerUp type (SEND_HIGHLIGHTED_MESSAGE,
 * GIGANTIFY_AN_EMOTE, ...), or null for none. EventSub's message types; IRC's msg-ids are mapped to them. Pure.
 */
fun powerUpOf(messageType: String): String? = when (messageType) {
    "channel_points_highlighted" -> "SEND_HIGHLIGHTED_MESSAGE"
    "channel_points_sub_only" -> "SINGLE_MESSAGE_BYPASS_SUB_MODE"
    "power_ups_gigantified_emote" -> "GIGANTIFY_AN_EMOTE"
    "power_ups_message_effect" -> "MESSAGE_EFFECT"
    else -> if (messageType.startsWith("power_ups")) messageType.removePrefix("power_ups_").uppercase() else null
}

/** A power-up's price for its label: the Bits the message says it used, else what the channel asks. Pure. */
fun powerUpPrice(type: String, messageBits: Int, prices: Map<String, PowerUpPrice>): PowerUpPrice? {
    val known = prices[type]
    if (type in app.ultraviolet.twitch.publicapi.ChannelPoints.BITS_POWER_UP_TYPES) {
        val bits = messageBits.toLong().takeIf { it > 0 } ?: known?.bits
        return bits?.let { PowerUpPrice(bits = it) }
    }
    return known?.takeIf { it.points != null || it.bits != null }
}

/** Twitch's purple, for first-time chatters (as on twitch.tv). */
private val FirstTimePurple = Color(0xFF9147FF)

@Composable
@ReadOnlyComposable
fun ChatHighlight?.background(): Color {
    val c = MaterialTheme.colorScheme
    return when (this) {
        ChatHighlight.Mention -> c.primaryContainer.copy(alpha = 0.5f)
        ChatHighlight.FirstTime -> FirstTimePurple.copy(alpha = 0.22f)
        ChatHighlight.Highlighted, ChatHighlight.PowerUp -> c.tertiaryContainer.copy(alpha = 0.5f)
        ChatHighlight.Returning -> c.secondaryContainer.copy(alpha = 0.4f)
        ChatHighlight.Reward -> c.tertiaryContainer.copy(alpha = 0.25f)
        ChatHighlight.Cheer -> c.secondaryContainer.copy(alpha = 0.25f)
        null -> Color.Transparent
    }
}

/** The small label above a first-time / returning chatter's message, or nothing. */
@Composable
fun ChatterHeader(m: ChatMessage, fontSize: TextUnit) {
    val (label, color) = when {
        m.isFirstTimeChat -> stringResource(R.string.chat_first_time) to FirstTimePurple
        m.returningChatter -> stringResource(R.string.chat_returning) to MaterialTheme.colorScheme.secondary
        else -> return
    }
    Text(label, fontSize = (fontSize.value * 0.85f).sp, fontWeight = FontWeight.Medium, color = color, maxLines = 1)
}
