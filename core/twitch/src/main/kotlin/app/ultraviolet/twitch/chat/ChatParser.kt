package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.arr
import app.ultraviolet.twitch.bool
import app.ultraviolet.twitch.int
import app.ultraviolet.twitch.long
import app.ultraviolet.twitch.obj
import app.ultraviolet.twitch.objects
import app.ultraviolet.twitch.str
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Turns EventSub chat events (channel.chat.*) into [ChatEvent]s. */
object ChatParser {
    fun parse(subscriptionType: String, event: JsonObject, timestamp: String): ChatEvent? = when (subscriptionType) {
        ChatTypes.MESSAGE -> ChatEvent.Message(message(event, timestamp))
        ChatTypes.MESSAGE_DELETE -> event.str("message_id")?.let { ChatEvent.MessageDeleted(it) }
        ChatTypes.CLEAR_USER_MESSAGES -> event.str("target_user_id")?.let { ChatEvent.UserCleared(it) }
        ChatTypes.CLEAR -> ChatEvent.ChatCleared
        ChatTypes.NOTIFICATION -> notice(event, timestamp)
        ChatTypes.SETTINGS -> ChatEvent.Info(
            chatModes(event),
            slowSeconds = event.int("slow_mode_wait_time_seconds")?.takeIf { event.bool("slow_mode") == true } ?: 0,
        )
        ChatTypes.OWN_MESSAGE_HOLD -> ChatEvent.Info(CoreText.OWN_HELD())
        ChatTypes.OWN_MESSAGE_UPDATE -> ownMessageUpdate(event)?.let { ChatEvent.Info(it) }
        in SharedChatEvents.types -> ChatEvent.SharedChatChanged(SharedChatEvents.parse(subscriptionType, event))
        else -> null
    }

    fun message(e: JsonObject, timestamp: String): ChatMessage {
        val msg = e.obj("message")
        // A /me message: its text is "\u0001ACTION ...\u0001" (the fragments already lack the wrapper).
        val raw = msg?.str("text") ?: ""
        val action = raw.startsWith(ACTION_START) && raw.endsWith('\u0001')
        val text = if (action) raw.removePrefix(ACTION_START).removeSuffix("\u0001") else raw
        val fragments = msg?.objects("fragments").orEmpty().mapNotNull(::fragment).let { list ->
            if (!action) list
            else list.map { if (it is Fragment.Text) Fragment.Text(it.text.removePrefix(ACTION_START).replace("\u0001", "")) else it }
        }
        val reply = e.obj("reply")?.let {
            ChatMessage.Reply(
                parentMessageId = it.str("parent_message_id") ?: "",
                parentUserLogin = it.str("parent_user_login") ?: "",
                parentText = it.str("parent_message_body") ?: "",
            )
        }
        return ChatMessage(
            id = e.str("message_id") ?: "",
            channelId = e.str("broadcaster_user_id") ?: "",
            userId = e.str("chatter_user_id") ?: "",
            login = e.str("chatter_user_login") ?: "",
            displayName = e.str("chatter_user_name") ?: e.str("chatter_user_login") ?: "",
            color = e.str("color") ?: "",
            badges = e.objects("badges").map(::badge),
            fragments = fragments.ifEmpty { listOf(Fragment.Text(text)) },
            text = text,
            messageType = e.str("message_type") ?: "text",
            bits = e.obj("cheer")?.int("bits") ?: 0,
            reply = reply,
            sourceChannelId = e.str("source_broadcaster_user_id")?.takeIf { it.isNotEmpty() },
            timestamp = timestamp,
            sourceMessageId = e.str("source_message_id")?.takeIf { it.isNotEmpty() },
            sourceBadges = if (e["source_badges"] is JsonArray) e.objects("source_badges").map(::badge) else null,
            sourceOnly = e.bool("is_source_only") ?: false,
            rewardId = e.str("channel_points_custom_reward_id")?.takeIf { it.isNotEmpty() },
            action = action,
        )
    }

    /** The channel's chat modes now, as a line for chat: `channel.chat_settings.update` has them all, on or off. */
    fun chatModes(e: JsonObject): String {
        fun length(seconds: Int) = if (seconds % 60 == 0) CoreText.MINUTES(seconds / 60) else CoreText.SECONDS(seconds)
        fun minutes(m: Int) = when {
            m % (24 * 60) == 0 -> CoreCount.DAYS(m / (24 * 60))
            m % 60 == 0 -> CoreCount.WHOLE_HOURS(m / 60)
            else -> CoreText.MINUTES(m)
        }
        val on = buildList {
            if (e.bool("subscriber_mode") == true) add(CoreText.MODE_SUBS())
            if (e.bool("follower_mode") == true) {
                val since = e.int("follower_mode_duration_minutes")?.takeIf { it > 0 }
                add(if (since == null) CoreText.MODE_FOLLOWERS() else CoreText.MODE_FOLLOWERS_FOR(minutes(since)))
            }
            if (e.bool("emote_mode") == true) add(CoreText.MODE_EMOTES())
            if (e.bool("slow_mode") == true) {
                val wait = e.int("slow_mode_wait_time_seconds")?.takeIf { it > 0 }
                add(if (wait == null) CoreText.MODE_SLOW() else CoreText.MODE_SLOW_FOR(length(wait)))
            }
            if (e.bool("unique_chat_mode") == true) add(CoreText.MODE_UNIQUE())
        }
        return if (on.isEmpty()) CoreText.MODES_OFF() else CoreText.MODES_NOW(on.joinToString(", "))
    }

    /** What became of the user's own message that AutoMod had held. */
    private fun ownMessageUpdate(e: JsonObject): String? = when (e.str("status")) {
        "approved" -> CoreText.OWN_APPROVED()
        "denied" -> CoreText.OWN_DENIED()
        "invalid" -> CoreText.OWN_EXPIRED()
        else -> null
    }

    /** What a /me message's text starts with; it ends with another "\u0001". */
    internal const val ACTION_START = "\u0001ACTION "

    private fun badge(b: JsonObject) = ChatMessage.Badge(b.str("set_id") ?: "", b.str("id") ?: "")

    private fun notice(e: JsonObject, timestamp: String): ChatEvent.Notice {
        val kind = e.str("notice_type") ?: ""
        val userText = e.obj("message")?.str("text").orEmpty()
        val anonymous = e.bool("chatter_is_anonymous") == true
        val name = if (anonymous) "" else e.str("chatter_user_name") ?: ""
        val params = e.obj(kind)?.let(::noticeParams).orEmpty()
        return ChatEvent.Notice(
            id = e.str("message_id") ?: "",
            kind = kind,
            text = e.str("system_message")?.takeIf { it.isNotBlank() } ?: NoticeKinds.fallbackText(kind, name, params),
            userMessage = if (userText.isNotBlank()) message(e, timestamp) else null,
            info = NoticeInfo(
                category = NoticeKinds.categoryOf(kind),
                channelId = e.str("broadcaster_user_id") ?: "",
                sourceChannelId = e.str("source_broadcaster_user_id")?.takeIf { it.isNotEmpty() },
                userId = if (anonymous) "" else e.str("chatter_user_id") ?: "",
                login = if (anonymous) "" else e.str("chatter_user_login") ?: "",
                displayName = name,
                color = e.str("color") ?: "",
                timestamp = timestamp,
                params = params,
            ),
        )
    }

    /**
     * The notice's own object (`resub`, `raid`, `shared_chat_resub`, ...) as flat params, under the names the app
     * uses whatever the notice type (see [NoticeInfo.params]).
     */
    private fun noticeParams(o: JsonObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (key in o.keys) out[key] = o.str(key) ?: continue
        fun alias(to: String, vararg from: String) {
            from.firstNotNullOfOrNull { out[it]?.takeIf { v -> v.isNotEmpty() } }?.let { out[to] = it }
        }
        // bits_badge_tier's "tier" is a number of Bits, not a sub tier.
        if (o.containsKey("tier") && !o.containsKey("sub_tier")) out["bits_tier"] = out["tier"] ?: ""
        alias("months", "cumulative_months", "duration_months")
        alias("tier", "sub_tier")
        alias("recipient", "recipient_user_name", "recipient_user_login")
        alias("gifter", "gifter_user_name", "gifter_user_login")
        alias("viewers", "viewer_count")
        alias("avatar", "profile_image_url")
        alias("raider", "user_name", "user_login")
        alias("charity", "charity_name")
        alias("reward", "channel_points_awarded")
        alias("total", "total", "recipient_count")
        alias("milestone", "streak_count") // watch_streak; IRC's msg-param-value becomes the same "milestone"
        o.obj("amount")?.let { a ->
            a.long("value")?.let { out["amount"] = formatAmount(it, a.int("decimal_places") ?: a.int("decimal_place") ?: 0, a.str("currency") ?: "") }
        }
        return out.filterValues { it.isNotEmpty() }
    }

    /** 1500 with 2 decimal places in USD: "15.00 USD". */
    fun formatAmount(value: Long, decimals: Int, currency: String): String {
        val text = if (decimals <= 0) value.toString() else java.math.BigDecimal.valueOf(value, decimals).toPlainString()
        return if (currency.isBlank()) text else "$text $currency"
    }

    private fun fragment(f: JsonObject): Fragment? {
        val text = f.str("text") ?: return null
        return when (f.str("type")) {
            "emote" -> f.obj("emote")?.let { em ->
                Fragment.Emote(text, em.str("id") ?: "", animated = JsonPrimitive("animated") in em.arr("format"))
            } ?: Fragment.Text(text)
            "mention" -> f.obj("mention")?.let { m ->
                Fragment.Mention(text, m.str("user_id") ?: "", m.str("user_login") ?: "")
            } ?: Fragment.Text(text)
            "cheermote" -> f.obj("cheermote")?.let { c ->
                Fragment.Cheermote(text, c.str("prefix") ?: "", c.int("bits") ?: 0, c.int("tier") ?: 0)
            } ?: Fragment.Text(text)
            "gif" -> gif(text, f.obj("gif")?.str("id"), f.obj("gif")?.str("url")) ?: Fragment.Text(text)
            else -> Fragment.Text(text)
        }
    }

    /** A GIF fragment, or null without an address the app may load (https only). */
    internal fun gif(text: String, id: String?, url: String?): Fragment.Gif? =
        url?.takeIf { it.startsWith("https://", ignoreCase = true) }?.let { Fragment.Gif(text, id.orEmpty(), it) }
}

/** EventSub chat subscription types used for reading a channel's chat. */
object ChatTypes {
    const val MESSAGE = "channel.chat.message"
    const val MESSAGE_DELETE = "channel.chat.message_delete"
    const val CLEAR_USER_MESSAGES = "channel.chat.clear_user_messages"
    const val CLEAR = "channel.chat.clear"
    const val NOTIFICATION = "channel.chat.notification"

    /** Chat modes (slow, followers only, ...) changed. IRC says so in a NOTICE, EventSub chat only here. */
    const val SETTINGS = "channel.chat_settings.update"
    /** The reading user's own message was held by AutoMod; and what became of it. */
    const val OWN_MESSAGE_HOLD = "channel.chat.user_message_hold"
    const val OWN_MESSAGE_UPDATE = "channel.chat.user_message_update"

    val all = listOf(MESSAGE, MESSAGE_DELETE, CLEAR_USER_MESSAGES, CLEAR, NOTIFICATION, SETTINGS, OWN_MESSAGE_HOLD, OWN_MESSAGE_UPDATE)
}
