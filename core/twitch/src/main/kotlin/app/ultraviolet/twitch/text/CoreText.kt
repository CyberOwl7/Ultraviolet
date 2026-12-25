package app.ultraviolet.twitch.text

import java.util.Locale

/**
 * The sentences this module writes for the user (mostly lines in chat). It has no Android resources, so each is listed
 * here in English, which is also what the tests see; the app shows the string resource of the same name in the user's
 * language (language/CoreTextResources.kt, strings_core.xml).
 *
 * Whole sentences, with the names and numbers as arguments: other languages order and bend the words differently, so
 * none may be glued together from pieces. Use [CoreCount] where a number changes the words.
 */
enum class CoreText(val english: String) {
    // Lengths of time, put together by durationText.
    HOURS("%1\$s h"),
    MINUTES("%1\$s min"),
    SECONDS("%1\$s s"),

    // Who a line is about, when several did the same (chat.NoticeStacks).
    SOMEONE("Someone"),
    TWO_NAMES("%1\$s and %2\$s"),
    THREE_NAMES("%1\$s, %2\$s and %3\$s"),

    SHARED_CHAT_ENDED("Shared Chat ended"),
    SHARED_CHAT_WITH("Shared Chat: %1\$s"),
    SHARED_CHAT_STARTED("Shared Chat: several channels"),

    // The user's own message, held by AutoMod, and the chat's modes (chat.ChatParser).
    OWN_HELD("Your message is held until a moderator has looked at it"),
    OWN_APPROVED("Your held message was approved"),
    OWN_DENIED("Your held message was denied by a moderator"),
    OWN_EXPIRED("Your held message expired before a moderator saw it"),
    MODES_OFF("Chat modes are off: everyone can chat"),
    // %1$s: the modes that are on, from the MODE_ texts, with commas between.
    MODES_NOW("Chat is now: %1\$s"),
    MODE_SUBS("subscribers only"),
    MODE_FOLLOWERS("followers only"),
    MODE_FOLLOWERS_FOR("followers only (%1\$s)"),
    MODE_EMOTES("emotes only"),
    MODE_SLOW("slow mode"),
    MODE_SLOW_FOR("slow mode (%1\$s)"),
    MODE_UNIQUE("unique messages only"),

    // What Twitch refused (chat.ChatRepository); %1$s: its reason, in English.
    CANT_READ_CHAT("Can't read chat: %1\$s"),
    NO_NOTICES("Subs, raids and announcements won't show here: %1\$s"),

    // Notices Twitch sent no sentence for (chat.NoticeKinds).
    SUBSCRIBED("%1\$s subscribed"),
    RESUBSCRIBED("%1\$s resubscribed"),
    GIFTED_SUB("%1\$s gifted a sub"),
    GIFTED_SUB_TO("%1\$s gifted a sub to %2\$s"),
    GIFTED_SOME_SUBS("%1\$s gifted subs to the community"),
    MODERATOR_ANNIVERSARY("%1\$s is celebrating being a moderator here"),
    GIFTED_DROPS("%1\$s gifted drops"),
    DONATED("%1\$s donated"),
    DONATED_AMOUNT("%1\$s donated %2\$s"),
    DONATED_TO("%1\$s donated to %2\$s"),
    DONATED_AMOUNT_TO("%1\$s donated %2\$s to %3\$s"),
    SOMETHING_NEW("Something new happened in chat"),
    SOMETHING_NEW_BY("Something new happened in chat, by %1\$s"),

    // Polls, predictions, hype trains, pins, raids out and shoutouts (live.LiveEventCards).
    MESSAGE_UNPINNED("Message unpinned"),
    MESSAGE_PINNED("Message pinned"),
    MESSAGE_PINNED_BY("Message pinned by %1\$s"),
    HYPE_CHAT_PINNED("Hype Chat pinned"),
    RAID_ABOUT_TO_START("A raid to %1\$s is about to start"),
    RAID_CALLED_OFF("The raid to %1\$s was called off"),
    SHOUTOUT_TO("Shoutout to %1\$s"),
    POLL("Poll: %1\$s"),
    POLL_ENDED("Poll ended: %1\$s"),
    NO_VOTES("No votes"),
    PREDICTION("Prediction: %1\$s"),
    PREDICTION_CLOSED("Prediction closed: %1\$s"),
    PREDICTION_RESULT("Prediction result: %1\$s"),
    PREDICTION_CANCELED("Prediction canceled, points refunded: %1\$s"),
    // An outcome and its share of the points.
    OUTCOME_SHARE("%1\$s %2\$s%%"),
    HYPE_TRAIN_STARTED("Hype Train started"),
    HYPE_TRAIN_AT_LEVEL("Hype Train at level %1\$s"),
    HYPE_TRAIN_REACHED_LEVEL("Hype Train reached level %1\$s"),
    HYPE_TRAIN_ENDED("Hype Train ended"),
    HYPE_TRAIN_ENDED_AT_LEVEL("Hype Train ended at level %1\$s"),
    HYPE_TRAIN_SOON("A Hype Train is about to start"),
    HYPE_TRAIN_LEADER("%1\$s leads the Hype Train"),
    HYPE_TRAIN_LEADER_SUBS("%1\$s leads the Hype Train with subs"),
    HYPE_TRAIN_LEADER_BITS("%1\$s leads the Hype Train with Bits"),
    HYPE_TRAIN_READY("The next Hype Train can start"),

    // About the channel (live.ChannelEventCards).
    AD_BREAK("Ad break"),
    AD_BREAK_SCHEDULED("Ad break, as scheduled"),
    AD_BREAK_BY("Ad break, started by %1\$s"),
    // %1$s: how long, as in durationText.
    AD_BREAK_OF("Ad break of %1\$s"),
    AD_BREAK_OF_SCHEDULED("Ad break of %1\$s, as scheduled"),
    AD_BREAK_OF_BY("Ad break of %1\$s, started by %2\$s"),
    STREAM_STARTED("The stream started"),
    STREAM_ENDED("The stream ended"),
    NEW_TITLE("Title: %1\$s"),
    NEW_CATEGORY("Category: %1\$s"),
    SUBSCRIBED_AT_TIER("%1\$s subscribed at Tier %2\$s"),
    SUB_ENDED("%1\$s's sub ended"),
    GIFTED_SUB_ENDED("%1\$s's gifted sub ended"),
    REDEMPTION_DONE("%1\$s: done for %2\$s"),
    REDEMPTION_REFUNDED("%1\$s: %2\$s got the points back"),
    CHARITY_STARTED("Charity campaign for %1\$s started"),
    CHARITY_ENDED("Charity campaign for %1\$s ended"),
    CHARITY_GOAL("Goal: %1\$s"),
    CHARITY_RAISED("Raised: %1\$s"),
    SHOUTOUT_FROM("%1\$s gave this channel a shoutout"),
    BONUS_READY("Your channel points bonus is ready"),
    // %2$s: its price, from CoreCount.POINTS.
    REWARD_NEW("New reward: %1\$s (%2\$s)"),
    REWARD_REMOVED("Reward removed: %1\$s"),
    // %2$s: what changed, from the REWARD_ texts below and CoreCount.REWARD_NOW_COSTS, with commas between.
    REWARD_CHANGED("Reward %1\$s: %2\$s"),
    REWARD_WAS("was %1\$s"),
    REWARD_ON("turned on"),
    REWARD_OFF("turned off"),
    REWARD_PAUSED("paused"),
    REWARD_UNPAUSED("no longer paused"),
    COMMUNITY_GOAL_NEW("New community goal: %1\$s (%2\$s)"),
    COMMUNITY_GOAL_REMOVED("Community goal removed: %1\$s"),
    COMMUNITY_GOAL_REACHED("Community goal reached: %1\$s"),
    COMMUNITY_GOAL_OVER("Community goal over: %1\$s"),
    // The goal is from CoreCount.FOLLOWERS, SUBS or NEW_SUBS.
    GOAL_NEW("New goal: %1\$s"),
    GOAL_REACHED("Goal reached: %1\$s"),
    GOAL_OVER("Goal over: %1\$s"),
    GOAL_OVER_AT("Goal over: %1\$s of %2\$s"),

    // For moderators (moderation.ModEventCards).
    A_MODERATOR("A moderator"),
    // %1$s: why, from the next two, "AutoMod" or Twitch's own word; %2$s: whose message.
    HELD_FOR_REVIEW("Held for review (%1\$s): %2\$s"),
    HELD_BLOCKED_TERM("blocked term"),
    HELD_LINK("link"),
    HELD_ALLOWED("%1\$s allowed %2\$s's held message"),
    HELD_ALLOWED_UNKNOWN("%1\$s allowed a held message"),
    HELD_DENIED("%1\$s denied %2\$s's held message"),
    HELD_DENIED_UNKNOWN("%1\$s denied a held message"),
    HELD_EXPIRED("%1\$s's held message expired without a decision"),
    HELD_EXPIRED_UNKNOWN("A held message expired without a decision"),
    UNBAN_ASKED("%1\$s asks to be unbanned"),
    UNBAN_APPROVED("%1\$s approved %2\$s's unban request"),
    UNBAN_DENIED("%1\$s denied %2\$s's unban request"),
    UNBAN_WITHDRAWN("%1\$s withdrew the unban request"),
    MONITORED_BY("%1\$s is having %2\$s monitored"),
    RESTRICTED_BY("%1\$s restricted %2\$s: only moderators see their messages"),
    UNRESTRICTED_BY("%1\$s ended the restrictions on %2\$s"),
    WARNING_READ("%1\$s has read the warning"),
    AUTOMOD_CHANGED("%1\$s changed the AutoMod settings"),
    AUTOMOD_CHANGED_LEVEL("%1\$s changed the AutoMod settings: level %2\$s"),
    SHIELD_ON("%1\$s turned Shield Mode on"),
    SHIELD_OFF("%1\$s turned Shield Mode off"),
    RESTRICTED("Restricted: %1\$s"),
    // %2$s: why, from the three below, with commas between.
    RESTRICTED_BECAUSE("Restricted: %1\$s (%2\$s)"),
    SUSPICIOUS("Suspicious: %1\$s"),
    SUSPICIOUS_BECAUSE("Suspicious: %1\$s (%2\$s)"),
    EVADING_LIKELY("likely evading a ban"),
    EVADING_POSSIBLY("possibly evading a ban"),
    BANNED_ELSEWHERE("banned in a channel that shares bans"),

    // Why something didn't work, inside another sentence of the app: "Couldn't follow X: …".
    UNKNOWN_REASON("unknown reason"),
    NO_ANSWER("No answer from Twitch"),
    NO_DATA("Twitch sent no data"),
    // %1$s: an HTTP status.
    TWITCH_ANSWERED("Twitch answered %1\$s"),
    REFUSED("Twitch refused it"),
    NOT_TAKEN("Twitch didn't take it"),
    SHARE_NOT_CONFIRMED("Twitch didn't confirm the share"),
    NOT_A_CHANNEL_NAME("not a channel name"),
    CANT_REPLY("can't reply to this message"),
    CHAT_SILENT("Twitch's chat didn't answer"),
    CANT_JOIN_CHAT("couldn't join the chat"),
    ;

    operator fun invoke(vararg args: Any): String = CoreTexts.source.text(this, args)
}

/** [CoreText]s with a number in them: `%1$s` is that number, written the language's way. */
enum class CoreCount(val one: String, val other: String) {
    DAYS("%1\$s day", "%1\$s days"),
    MORE_NAMES("%2\$s, %3\$s and %1\$s more", "%2\$s, %3\$s and %1\$s more"),

    // By how many people it was; %2$s are their names.
    FOLLOWED("%2\$s followed", "%2\$s followed"),
    WERE_BANNED("%2\$s was banned", "%2\$s were banned"),
    WERE_TIMED_OUT("%2\$s was timed out for %3\$s", "%2\$s were timed out for %3\$s"),
    SHARED_CHAT_JOINED("%2\$s joined the Shared Chat", "%2\$s joined the Shared Chat"),
    SHARED_CHAT_LEFT("%2\$s left the Shared Chat", "%2\$s left the Shared Chat"),

    WHOLE_HOURS("%1\$s hour", "%1\$s hours"),
    POINTS("%1\$s point", "%1\$s points"),
    FOLLOWERS("%1\$s follower", "%1\$s followers"),
    SUBS("%1\$s sub", "%1\$s subs"),
    NEW_SUBS("%1\$s new sub", "%1\$s new subs"),
    SEEN_BY("Seen by %1\$s viewer", "Seen by %1\$s viewers"),
    REWARD_NOW_COSTS("now costs %1\$s point", "now costs %1\$s points"),

    RESUBSCRIBED_MONTHS("%2\$s resubscribed: %1\$s month", "%2\$s resubscribed: %1\$s months"),
    GIFTED_SUBS("%2\$s gifted %1\$s sub to the community", "%2\$s gifted %1\$s subs to the community"),
    MODERATOR_FOR("%2\$s has been a moderator here for %1\$s month", "%2\$s has been a moderator here for %1\$s months"),
    GIFTED_DROPS_TO("%2\$s gifted drops to %1\$s viewer", "%2\$s gifted drops to %1\$s viewers"),

    RAIDING("Raiding %2\$s with %1\$s viewer", "Raiding %2\$s with %1\$s viewers"),
    // %2$s: the choice or choices, %3$s: the share in percent.
    POLL_WINNER("Winner: %2\$s (%3\$s%%, %1\$s vote)", "Winner: %2\$s (%3\$s%%, %1\$s votes)"),
    POLL_TIE("Tie: %2\$s (%3\$s%%, %1\$s vote each)", "Tie: %2\$s (%3\$s%%, %1\$s votes each)"),
    // %2$s: the outcome, %3$s: from POINTS.
    PREDICTION_PAID("%2\$s · %3\$s to %1\$s viewer", "%2\$s · %3\$s to %1\$s viewers"),

    EARNED_WATCHING("You earned %1\$s channel point for watching", "You earned %1\$s channel points for watching"),
    EARNED_BONUS("You earned %1\$s channel point for the bonus", "You earned %1\$s channel points for the bonus"),
    EARNED_RAID("You earned %1\$s channel point for joining a raid", "You earned %1\$s channel points for joining a raid"),
    EARNED_FOLLOWING("You earned %1\$s channel point for following", "You earned %1\$s channel points for following"),
    // %2$s: Twitch's own word for why.
    EARNED_FOR("You earned %1\$s channel point for %2\$s", "You earned %1\$s channel points for %2\$s"),
    ;

    operator fun invoke(n: Long, vararg args: Any): String = CoreTexts.source.count(this, n, args)
    operator fun invoke(n: Int, vararg args: Any): String = invoke(n.toLong(), *args)
}

object CoreTexts {
    interface Source {
        fun text(text: CoreText, args: Array<out Any>): String
        /** [n] is the text's first argument, before [args]. */
        fun count(text: CoreCount, n: Long, args: Array<out Any>): String
        /** [n] the language's way: "1,234". */
        fun number(n: Long): String
    }

    /** Where the texts come from; the app sets its own at start. */
    @Volatile var source: Source = English

    object English : Source {
        override fun text(text: CoreText, args: Array<out Any>): String = String.format(Locale.ROOT, text.english, *args)

        override fun count(text: CoreCount, n: Long, args: Array<out Any>): String =
            String.format(Locale.ROOT, if (n == 1L) text.one else text.other, number(n), *args)

        override fun number(n: Long): String = "%,d".format(Locale.ROOT, n)
    }
}
