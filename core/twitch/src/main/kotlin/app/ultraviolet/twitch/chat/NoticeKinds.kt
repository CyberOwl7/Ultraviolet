package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText

/** What a chat notice is about, the same for EventSub's `notice_type` and IRC's `msg-id`. */
enum class NoticeCategory {
    SUB,
    RESUB,
    /** One gifted sub to a named viewer. */
    GIFT,
    /** "X is gifting N subs to the community" (the single gifts that follow are [GIFT]s). */
    COMMUNITY_GIFT,
    /** A gifted or Prime sub turned into a paid one. */
    UPGRADE,
    PAY_IT_FORWARD,
    RAID,
    UNRAID,
    ANNOUNCEMENT,
    BITS_BADGE,
    CHARITY,
    /** A viewer shared their watch streak (EventSub `watch_streak`; IRC `viewermilestone`, category `watch-streak`). */
    WATCH_STREAK,
    /** A shoutout to another channel (`/shoutout`), from the `shoutout` Hermes topic (no chat notice carries it). */
    SHOUTOUT,
    /** A moderator's anniversary (`modiversary`). */
    MODIVERSARY,
    /** Drops a viewer gifted to others (`gifted_drops_summary`). */
    GIFTED_DROPS,

    // The four below come from Hermes topics, like shoutouts: no chat notice carries them (see live.LiveEventCards).
    POLL,
    PREDICTION,
    HYPE_TRAIN,
    /** A raid out of this channel ([RAID] is one that came in). */
    RAID_OUT,
    /** A message was pinned or unpinned. */
    PIN,
    /** A creator goal (followers, subs, ...) was set, reached or ended. */
    GOAL,

    // One plain row each, not a card (see [isQuiet]); from Hermes and EventSub (live.ChannelEventCards).
    /** A viewer followed, or their sub ended. */
    FOLLOW,
    AD_BREAK,
    /** The stream started or ended, or its title or category changed. */
    STREAM,
    /** The streamer changed a channel point reward or community goal, or dealt with a redemption. */
    REWARD,
    /** The channel's 7TV emotes changed. */
    EMOTES,
    /** What moderators and AutoMod do (moderation.ModEventCards), and who was timed out or banned. */
    MODERATION,
    /** Channel points the user earned. */
    POINTS,
    OTHER,
    ;

    /** Gifts come in bursts (a community gift, then one notice per recipient); the app groups them. */
    val isGift: Boolean get() = this == GIFT || this == COMMUNITY_GIFT

    /** A row in small print rather than a card: these come often. */
    val isQuiet: Boolean get() = group != Group.CHAT && group != Group.LIVE && this != GOAL

    val group: Group
        get() = when (this) {
            POLL, PREDICTION, HYPE_TRAIN, RAID_OUT, PIN -> Group.LIVE
            FOLLOW, AD_BREAK, STREAM, REWARD, GOAL, EMOTES -> Group.CHANNEL
            MODERATION -> Group.MODERATION
            POINTS -> Group.POINTS
            else -> Group.CHAT
        }

    /** What Settings › Chat can leave out of the chat, a switch each ([CHAT]: always there, as on Twitch). */
    enum class Group {
        CHAT,
        /** Shown as a banner too. */
        LIVE,
        CHANNEL,
        MODERATION,
        POINTS,
    }
}

/**
 * Maps Twitch's notice names onto [NoticeCategory]. EventSub `channel.chat.notification` uses snake_case
 * (`community_sub_gift`, and `shared_chat_…` copies of the same in a Shared Chat session); IRC USERNOTICE uses its
 * own `msg-id`s (`submysterygift`, `viewermilestone`, and `sharedchatnotice` with the real one in `source-msg-id`).
 */
object NoticeKinds {
    private const val SHARED_PREFIX = "shared_chat_"

    fun categoryOf(kind: String): NoticeCategory = when (kind.removePrefix(SHARED_PREFIX)) {
        "sub" -> NoticeCategory.SUB
        "resub", "extendsub" -> NoticeCategory.RESUB
        "sub_gift", "subgift", "anonsubgift" -> NoticeCategory.GIFT
        "community_sub_gift", "submysterygift", "anonsubmysterygift" -> NoticeCategory.COMMUNITY_GIFT
        "gift_paid_upgrade", "prime_paid_upgrade", "giftpaidupgrade", "anongiftpaidupgrade", "primepaidupgrade" ->
            NoticeCategory.UPGRADE
        "pay_it_forward", "standardpayforward", "communitypayforward" -> NoticeCategory.PAY_IT_FORWARD
        "raid" -> NoticeCategory.RAID
        "unraid" -> NoticeCategory.UNRAID
        "announcement" -> NoticeCategory.ANNOUNCEMENT
        "bits_badge_tier", "bitsbadgetier" -> NoticeCategory.BITS_BADGE
        "charity_donation", "charitydonation" -> NoticeCategory.CHARITY
        "watch_streak", "viewermilestone" -> NoticeCategory.WATCH_STREAK
        "shoutout" -> NoticeCategory.SHOUTOUT
        "modiversary" -> NoticeCategory.MODIVERSARY
        "gifted_drops_summary" -> NoticeCategory.GIFTED_DROPS
        else -> NoticeCategory.OTHER
    }

    /**
     * What a notice says when Twitch sent no sentence with it, from its [name] (empty: anonymous) and [params]
     * (see [NoticeInfo.params]), so that none is an empty or cryptic line.
     */
    fun fallbackText(kind: String, name: String, params: Map<String, String>): String {
        val who = name.ifBlank { CoreText.SOMEONE() }
        fun count(key: String): Long? = params[key]?.toLongOrNull()
        return when (categoryOf(kind)) {
            NoticeCategory.SUB -> CoreText.SUBSCRIBED(who)
            NoticeCategory.RESUB -> count("months")?.let { CoreCount.RESUBSCRIBED_MONTHS(it, who) } ?: CoreText.RESUBSCRIBED(who)
            NoticeCategory.GIFT -> params["recipient"]?.let { CoreText.GIFTED_SUB_TO(who, it) } ?: CoreText.GIFTED_SUB(who)
            NoticeCategory.COMMUNITY_GIFT -> count("total")?.let { CoreCount.GIFTED_SUBS(it, who) } ?: CoreText.GIFTED_SOME_SUBS(who)
            NoticeCategory.MODIVERSARY -> count("months")?.let { CoreCount.MODERATOR_FOR(it, who) } ?: CoreText.MODERATOR_ANNIVERSARY(who)
            NoticeCategory.GIFTED_DROPS -> count("total")?.let { CoreCount.GIFTED_DROPS_TO(it, who) } ?: CoreText.GIFTED_DROPS(who)
            NoticeCategory.CHARITY -> {
                val amount = params["amount"]
                val charity = params["charity"]
                when {
                    amount != null && charity != null -> CoreText.DONATED_AMOUNT_TO(who, amount, charity)
                    amount != null -> CoreText.DONATED_AMOUNT(who, amount)
                    charity != null -> CoreText.DONATED_TO(who, charity)
                    else -> CoreText.DONATED(who)
                }
            }
            else -> when (val plain = kind.removePrefix(SHARED_PREFIX)) {
                // EventSub's word for something newer than its own list.
                "", "unknown" -> if (name.isBlank()) CoreText.SOMETHING_NEW() else CoreText.SOMETHING_NEW_BY(name)
                else -> plain.replace('_', ' ').replace('-', ' ').replaceFirstChar { it.uppercase() }
            }
        }
    }

    /** An announcement's colour name (BLUE, GREEN, ORANGE, PURPLE or PRIMARY) as an ARGB value; PRIMARY is the channel's. */
    fun announcementColor(name: String?): Long? = when (name?.uppercase()) {
        "BLUE" -> 0xFF00D6D6
        "GREEN" -> 0xFF00DB84
        "ORANGE" -> 0xFFFFB31A
        "PURPLE" -> 0xFF9147FF
        else -> null
    }
}
