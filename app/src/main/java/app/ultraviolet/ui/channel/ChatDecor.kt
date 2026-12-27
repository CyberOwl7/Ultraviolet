package app.ultraviolet.ui.channel

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import app.ultraviolet.chat.BadgeKinds
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.live.RewardLabel
import app.ultraviolet.twitch.chat.ChatMessage
import java.util.concurrent.ConcurrentHashMap

/** A channel as chat marks it: in Shared Chat (messages from other channels) and in the multi-view's chat. */
@Immutable
data class ChatChannelTag(
    val id: String,
    val login: String,
    val name: String,
    val avatarUrl: String? = null,
    /** The multi-view tile colour; unspecified outside the multi-view. */
    val color: Color = Color.Unspecified,
)

/** A power-up's price in a channel: points or Bits (null: not known). */
@Immutable
data class PowerUpPrice(val points: Long? = null, val bits: Long? = null)

/**
 * Everything around the chat lines that isn't in them: display settings, badges of other channels, who the
 * channels are, reward names, and what tapping does. ChatList works without it (the defaults are the old look).
 */
@Immutable
data class ChatDecor(
    val prefs: ChatDisplayPrefs = ChatDisplayPrefs(),
    /** Channel ID -> ("setId/version" -> image URL): other channels' badges (Shared Chat, multi-view). */
    val channelBadges: Map<String, Map<String, String>> = emptyMap(),
    /** Channel ID -> who it is, for marking messages from other channels. */
    val channels: Map<String, ChatChannelTag> = emptyMap(),
    /** Mark every message with its channel (multi-view), not only those from other Shared Chat channels. */
    val markAllChannels: Boolean = false,
    /** A Shared Chat session is on: every message gets its channel's mark (Settings › Chat), this channel's too. */
    val sharedChat: Boolean = false,
    /** Channel point reward ID -> name and cost (Twitch's website API with the twitch.tv login, or redemptions seen). */
    val rewards: Map<String, RewardLabel> = emptyMap(),
    /** Power-up type (ChannelPoints.PowerUp.type) -> its price in this channel, when known. */
    val powerUpPrices: Map<String, PowerUpPrice> = emptyMap(),
    /** Tap on a name, for everyone (moderators get their own card through ChatModHooks first). */
    val onUser: ((ChatMessage) -> Unit)? = null,
    /** Tap on a badge: "setId/version" and the channel it belongs to. */
    val onBadge: ((badge: String, channelId: String) -> Unit)? = null,
    /** Dismiss a card (subs, raids, ...) by its key. */
    val onDismiss: ((String) -> Unit)? = null,
    /** A message names a channel nobody looked up yet (Shared Chat source): look it up. */
    val onUnknownChannel: ((String) -> Unit)? = null,
    /** Mention (@name) in the chat box. */
    val onMention: ((ChatMessage) -> Unit)? = null,
    /** Drawn under a message's text (clip previews, ui/live/LiveExtrasWidgets.kt); null: nothing. */
    val messageExtra: (@androidx.compose.runtime.Composable (ChatMessage) -> Unit)? = null,
    /** The chat was pinched to this text size ([ChatDisplayPrefs.textScale]): save it. Null: no pinching. */
    val onTextScale: ((Float) -> Unit)? = null,
    /** The stream's own language as Twitch names it ("es"): a hint for *Translate*. Null where it isn't known. */
    val streamLanguage: String? = null,
) {
    /** The badge images for a message: its own channel's (Shared Chat source, multi-view) over [fallback]. */
    fun badgesFor(m: ChatMessage, fallback: Map<String, String>): Map<String, String> {
        val id = m.originChannelId
        val own = channelBadges[id] ?: return fallback
        if (fallback.isEmpty()) return own
        merged[id]?.let { (over, map) -> if (over === fallback) return map }
        return (fallback + own).also { merged[id] = fallback to it }
    }

    /** Channel ID -> (the fallback it was merged over, the merge): [badgesFor] merges once per channel, not per row. */
    private val merged = ConcurrentHashMap<String, Pair<Map<String, String>, Map<String, String>>>()

    fun showBadge(setId: String): Boolean = BadgeKinds.visible(setId, prefs)

    /** The channel to mark [m] with, if any. */
    fun markFor(m: ChatMessage): String? = when {
        m.isFromOtherChannel -> m.sourceChannelId
        markAllChannels -> m.channelId
        sharedChat -> m.originChannelId
        else -> null
    }
}
