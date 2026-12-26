package app.ultraviolet.check

import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.twitch.check.AccountChange

enum class CheckGroup(@StringRes val title: Int, @StringRes val note: Int? = null) {
    Login(R.string.check_group_login),
    Browse(R.string.check_group_browse),
    Watch(R.string.check_group_watch),
    Chat(R.string.check_group_chat),
    Points(R.string.check_group_points),
    Changes(R.string.check_group_changes, R.string.check_group_changes_note),
    Own(R.string.check_group_own),
}

/** The login something needs; without it, it isn't checked. */
enum class CheckNeeds { Nothing, Login, WebLogin }

/**
 * What the Twitch check looks at, in the page's order. [use] says what of the app needs it. A feature that asks Twitch for
 * something new gets a line here ([TwitchRequests] does the asking); one that changes something is an [AccountChange].
 */
enum class CheckItem(
    val group: CheckGroup,
    @StringRes val title: Int,
    /** Null for a [change]: its title says it. */
    @StringRes val use: Int?,
    val needs: CheckNeeds = CheckNeeds.Nothing,
    /** Longer for what loads Twitch's page to get past its integrity check. */
    val seconds: Int = 25,
    val change: AccountChange? = null,
) {
    Connection(CheckGroup.Login, R.string.check_connection, R.string.check_connection_needed),
    AppLogin(CheckGroup.Login, R.string.check_app_login, R.string.check_app_login_needed),
    WebLogin(CheckGroup.Login, R.string.check_web_login, R.string.check_web_login_needed),
    Integrity(CheckGroup.Login, R.string.check_integrity, R.string.check_integrity_needed, CheckNeeds.Login, seconds = 45),

    Follows(CheckGroup.Browse, R.string.check_follows, R.string.check_follows_needed, CheckNeeds.Login),
    Browse(CheckGroup.Browse, R.string.check_browse, R.string.check_browse_needed),
    Tags(CheckGroup.Browse, R.string.check_tags, R.string.check_tags_needed),
    ChannelPage(CheckGroup.Browse, R.string.check_channel_page, R.string.check_channel_page_needed),
    ChannelVideos(CheckGroup.Browse, R.string.check_channel_videos, R.string.check_channel_videos_needed, CheckNeeds.Login),

    Live(CheckGroup.Watch, R.string.check_live, R.string.check_live_needed, seconds = 45),
    Video(CheckGroup.Watch, R.string.check_video, R.string.check_video_needed, CheckNeeds.Login),
    Clip(CheckGroup.Watch, R.string.check_clip, R.string.check_clip_needed, CheckNeeds.Login),
    AdFree(CheckGroup.Watch, R.string.check_ad_free, R.string.check_ad_free_needed, CheckNeeds.WebLogin),
    WatchTime(CheckGroup.Watch, R.string.check_watch_time, R.string.check_watch_time_needed, CheckNeeds.WebLogin),

    ChatEvents(CheckGroup.Chat, R.string.check_chat_events, R.string.check_chat_events_needed, CheckNeeds.Login),
    ChatGuest(CheckGroup.Chat, R.string.check_chat_guest, R.string.check_chat_guest_needed),
    TwitchEmotes(CheckGroup.Chat, R.string.check_twitch_emotes, R.string.check_twitch_emotes_needed, CheckNeeds.Login),
    OtherEmotes(CheckGroup.Chat, R.string.check_other_emotes, R.string.check_other_emotes_needed),
    LiveEvents(CheckGroup.Chat, R.string.check_live_events, R.string.check_live_events_needed),
    Events(CheckGroup.Chat, R.string.check_events, R.string.check_events_needed),
    EventList(CheckGroup.Chat, R.string.check_event_list, R.string.check_event_list_needed),
    HypeTrains(CheckGroup.Chat, R.string.check_hype_trains, R.string.check_hype_trains_needed),
    Extensions(CheckGroup.Chat, R.string.check_extensions, R.string.check_extensions_needed),
    History(CheckGroup.Chat, R.string.check_history, R.string.check_history_needed),
    Identity(CheckGroup.Chat, R.string.check_identity, R.string.check_identity_needed, CheckNeeds.WebLogin),
    Whispers(CheckGroup.Chat, R.string.check_whispers, R.string.check_whispers_needed, CheckNeeds.WebLogin),
    Blocked(CheckGroup.Chat, R.string.check_blocked, R.string.check_blocked_needed, CheckNeeds.Login),

    Points(CheckGroup.Points, R.string.check_points, R.string.check_points_needed, CheckNeeds.WebLogin),
    Streak(CheckGroup.Points, R.string.check_streak, R.string.check_streak_needed, CheckNeeds.WebLogin),
    TakePart(CheckGroup.Points, R.string.check_take_part, R.string.check_take_part_needed, CheckNeeds.WebLogin),
    Bits(CheckGroup.Points, R.string.check_bits, R.string.check_bits_needed, CheckNeeds.WebLogin),
    Drops(CheckGroup.Points, R.string.check_drops, R.string.check_drops_needed, CheckNeeds.WebLogin),
    Shouts(CheckGroup.Points, R.string.check_shouts, R.string.check_shouts_needed, CheckNeeds.WebLogin),
    OwnEvents(CheckGroup.Points, R.string.check_own_events, R.string.check_own_events_needed, CheckNeeds.WebLogin),

    Follow(R.string.check_change_follow, AccountChange.Follow),
    ClaimBonus(R.string.check_change_bonus, AccountChange.ClaimBonus),
    Redeem(R.string.check_change_redeem, AccountChange.Redeem),
    PowerUps(R.string.check_change_power_ups, AccountChange.PowerUps),
    ShareStreak(R.string.check_change_streak, AccountChange.ShareStreak),
    ShareResub(R.string.check_change_resub, AccountChange.ShareResub),
    Predict(R.string.check_change_predict, AccountChange.Predict),
    Vote(R.string.check_change_vote, AccountChange.Vote),
    GiveToGoal(R.string.check_change_goal, AccountChange.GiveToGoal),
    JoinRaid(R.string.check_change_raid, AccountChange.Raid),
    Cheer(R.string.check_change_bits, AccountChange.Bits),
    ExtensionBits(R.string.check_change_extension_bits, AccountChange.ExtensionBits),
    ExtensionIdentity(R.string.check_change_extension_identity, AccountChange.ExtensionIdentity),
    ClaimDrop(R.string.check_change_drop, AccountChange.ClaimDrop),
    ChangeIdentity(R.string.check_change_identity, AccountChange.ChatIdentity),
    VideoViewed(R.string.check_change_video_viewed, AccountChange.VideoViewed),
    DeleteMessage(R.string.check_change_delete, AccountChange.DeleteMessage),
    ReadShouts(R.string.check_change_read_shouts, AccountChange.ReadShouts),
    SendShouts(R.string.check_change_send_shouts, AccountChange.SendShouts),

    Moderated(CheckGroup.Own, R.string.check_moderated, R.string.check_moderated_needed, CheckNeeds.Login),
    ModTools(CheckGroup.Own, R.string.check_mod_tools, R.string.check_mod_tools_needed, CheckNeeds.Login),
    UserLogs(CheckGroup.Own, R.string.check_user_logs, R.string.check_user_logs_needed, CheckNeeds.WebLogin),
    StreamTools(CheckGroup.Own, R.string.check_stream_tools, R.string.check_stream_tools_needed, CheckNeeds.Login),
    ChannelEvents(CheckGroup.Own, R.string.check_channel_events, R.string.check_channel_events_needed, CheckNeeds.Login),
    ;

    constructor(@StringRes title: Int, change: AccountChange) : this(CheckGroup.Changes, title, null, CheckNeeds.WebLogin, change = change)

    companion object {
        /** One after the other, before the rest: what is checked after them depends on what they find. */
        val FIRST = listOf(Connection, AppLogin, WebLogin)
    }
}
