package app.ultraviolet.twitch.chat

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
    OTHER,
    ;

    /** Gifts come in bursts (a community gift, then one notice per recipient); the app groups them. */
    val isGift: Boolean get() = this == GIFT || this == COMMUNITY_GIFT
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
        "resub" -> NoticeCategory.RESUB
        "sub_gift", "subgift" -> NoticeCategory.GIFT
        "community_sub_gift", "submysterygift" -> NoticeCategory.COMMUNITY_GIFT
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
        else -> NoticeCategory.OTHER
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
