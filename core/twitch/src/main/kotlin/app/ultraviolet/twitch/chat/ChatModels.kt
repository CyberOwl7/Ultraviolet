package app.ultraviolet.twitch.chat

/** A chat message, ready for display. */
data class ChatMessage(
    val id: String,
    val channelId: String,
    val userId: String,
    val login: String,
    val displayName: String,
    /** "#RRGGBB", or empty when the user never picked a color. */
    val color: String,
    val badges: List<Badge>,
    val fragments: List<Fragment>,
    val text: String,
    /** "text", "channel_points_highlighted", "user_intro", "power_ups_message_effect", ... */
    val messageType: String,
    val bits: Int,
    val reply: Reply?,
    /** Set when the message came from another channel in a Shared Chat session. */
    val sourceChannelId: String?,
    val timestamp: String,
    /** Shared Chat: the message's ID in the channel it was sent in (deletions there may name this one). */
    val sourceMessageId: String? = null,
    /** Shared Chat: the sender's badges in the channel it was sent in (what Twitch shows for it). */
    val sourceBadges: List<Badge>? = null,
    /** Shared Chat: Twitch only delivered it to its own channel (e.g. it was held back from the others). */
    val sourceOnly: Boolean = false,
    /** The channel point reward this message redeemed (rewards that ask for text show up in chat). */
    val rewardId: String? = null,
    /** The sender's first message ever in this channel (IRC `first-msg`; EventSub only says so for intros). */
    val firstMessage: Boolean = false,
    /** Twitch marks the sender as a returning chatter (IRC `returning-chatter`: back after a while away). */
    val returningChatter: Boolean = false,
    /** A /me message: drawn without the colon after the name, in the "/me messages" style. */
    val action: Boolean = false,
) {
    /** [timestamp] in epoch milliseconds, or null when it isn't an ISO time; parsed once (chat sorts by it a lot). */
    val timestampMillis: Long? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching { java.time.Instant.parse(timestamp).toEpochMilli() }.getOrNull()
    }

    data class Badge(val setId: String, val id: String)

    /** A first-time chatter: Twitch's first-message flag, or a "user intro" (the first message with an intro). */
    val isFirstTimeChat: Boolean get() = firstMessage || messageType == "user_intro"

    /**
     * The channel the message was written in: the source channel in a Shared Chat session, else the room it arrived
     * in ([channelId]). Third-party emotes and channel badges belong to this channel.
     */
    val originChannelId: String get() = sourceChannelId ?: channelId

    /** From another channel of a Shared Chat session. */
    val isFromOtherChannel: Boolean get() = sourceChannelId != null && sourceChannelId != channelId

    /** The badges Twitch shows for it: the source channel's in Shared Chat, else the room's. */
    val shownBadges: List<Badge> get() = if (isFromOtherChannel) sourceBadges ?: badges else badges
    data class Reply(val parentMessageId: String, val parentUserLogin: String, val parentText: String)
}

sealed interface Fragment {
    val text: String

    data class Text(override val text: String) : Fragment
    data class Emote(override val text: String, val id: String, val animated: Boolean) : Fragment {
        /** Twitch's CDN URL for this emote; [scale] is 1.0, 2.0 or 3.0. */
        fun url(dark: Boolean = true, scale: String = "2.0"): String =
            "https://static-cdn.jtvnw.net/emoticons/v2/$id/${if (animated) "default" else "static"}/" +
                "${if (dark) "dark" else "light"}/$scale"
    }
    data class Mention(override val text: String, val userId: String, val login: String) : Fragment
    data class Cheermote(override val text: String, val prefix: String, val bits: Int, val tier: Int) : Fragment
    /**
     * A GIF sent with Twitch's own GIF picker; [text] is its title ("[Yes GIF by Someone]"). [url] is loaded as it is:
     * Twitch's rules don't allow changing it.
     */
    data class Gif(override val text: String, val id: String, val url: String) : Fragment
    /** A 7TV, BTTV or FFZ emote found in the message text (see emotes.EmoteIndex). */
    data class ThirdPartyEmote(override val text: String, val emote: app.ultraviolet.twitch.emotes.Emote) : Fragment
}

/** Everything that can happen in a channel's chat. */
sealed interface ChatEvent {
    data class Message(val message: ChatMessage) : ChatEvent
    data class MessageDeleted(val messageId: String) : ChatEvent

    /**
     * Twitch's first-time / returning chatter flags for the message [messageId], which may arrive before or after
     * the message itself (logged in, chat comes from EventSub, which lacks them; they are read from IRC beside it).
     */
    data class MessageFlags(val messageId: String, val firstMessage: Boolean, val returningChatter: Boolean) : ChatEvent
    /**
     * A user's messages were removed. IRC also says why: [name] was [banned], or timed out for [seconds]; EventSub
     * doesn't (then all three are empty). [atMillis]: when, by Twitch's clock; null when it isn't told (EventSub: now).
     */
    data class UserCleared(
        val userId: String,
        val name: String = "",
        val seconds: Int? = null,
        val banned: Boolean = false,
        val atMillis: Long? = null,
    ) : ChatEvent {
        /** Removes a message [userId] sent at [sentAt]: one sent later came after the timeout had ended. */
        fun hits(sentAt: Long?): Boolean = atMillis == null || sentAt == null || sentAt <= atMillis
    }
    data object ChatCleared : ChatEvent
    /** Subs, raids, announcements and other system lines; [info] has what the app needs to show them (see [NoticeInfo]). */
    data class Notice(
        val id: String,
        val kind: String,
        val text: String,
        val userMessage: ChatMessage?,
        val info: NoticeInfo = NoticeInfo(NoticeKinds.categoryOf(kind)),
    ) : ChatEvent
    data object Connected : ChatEvent
    data class Problem(
        val text: String,
        /** When Twitch refused the chat's messages themselves: its reason. */
        val refusal: String? = null,
    ) : ChatEvent

    /** Something about the chat itself, to show as a plain line (its modes changed, a held message was approved). */
    data class Info(
        val text: String,
        /** With the chat's modes: how long to wait between messages in slow mode (0: it is off); null otherwise. */
        val slowSeconds: Int? = null,
    ) : ChatEvent

    /** The connection dropped; it is being re-established (with backoff). Followed by [Connected] once it's back. */
    data class Reconnecting(val reason: String) : ChatEvent

    /** A Shared Chat session started or changed ([session]), or ended (null). */
    data class SharedChatChanged(val session: SharedChatSession?) : ChatEvent

    /**
     * Messages (and deletions) that arrived while the connection was down, fetched after it came back (see
     * [fillGaps]). Oldest first; may contain messages that were already shown, so dedupe by ID.
     */
    data class Backfill(val events: List<ChatEvent>) : ChatEvent

    /** Polls, predictions and redemptions on the user's own channel (EventSub), and redemptions on any (Hermes). */
    data class ChannelActivity(val event: app.ultraviolet.twitch.stream.StreamEvent) : ChatEvent
}

/** A user notice in a form the app can render: what kind it is, who it's about and the numbers Twitch gave. */
data class NoticeInfo(
    val category: NoticeCategory,
    /** The room the notice arrived in. */
    val channelId: String = "",
    /** Shared Chat: the channel where it happened. */
    val sourceChannelId: String? = null,
    val userId: String = "",
    val login: String = "",
    val displayName: String = "",
    /** "#RRGGBB" or empty. */
    val color: String = "",
    val timestamp: String = "",
    /**
     * Details by name: `months`, `streak_months`, `tier`, `total`, `cumulative_total`, `recipient`, `viewers`,
     * `avatar`, `color` (announcements: BLUE, GREEN, ORANGE, PURPLE, PRIMARY), `bits_tier`, `charity`, `amount`,
     * `milestone` (watch streak count), `reward` (points earned)… only what Twitch sent.
     */
    val params: Map<String, String> = emptyMap(),
) {
    val originChannelId: String get() = sourceChannelId ?: channelId

    companion object {
        /** In [params]: rows with the same value here join into one while they come in a row (see [NoticeStacks]). */
        const val STACK = "stack"
        /** In [params]: a sub known from EventSub only, dropped for chat's own notice of it (which has the message). */
        const val UNSHARED = "unshared"
    }
}
