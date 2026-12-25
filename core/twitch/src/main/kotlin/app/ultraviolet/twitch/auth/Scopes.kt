package app.ultraviolet.twitch.auth

/**
 * The OAuth scopes Ultraviolet asks for at login. Twitch only grants scopes at login time, so the mod and
 * stream-manager scopes are requested now even though those features come later; otherwise every user would have
 * to log in again when they arrive. Adding a scope here means existing users must log in again (the app detects a
 * missing scope through [missingFrom]).
 */
object Scopes {
    /** Watching and chatting. */
    val viewer = listOf(
        "user:read:follows",
        "user:read:chat",
        "user:write:chat",
        "user:read:emotes",
        "user:read:blocked_users",
        "user:manage:blocked_users",
        "user:read:moderated_channels",
        "user:manage:whispers",
        // Helix GET /subscriptions/user: the official "is the viewer subscribed" for ad-free viewing (added later:
        // existing logins lack it and see the re-login banner, which says what it's for).
        SUBSCRIPTIONS,
    )

    const val SUBSCRIPTIONS = "user:read:subscriptions"

    /** Moderating channels where the user is a moderator (or their own). */
    val moderator = listOf(
        "moderator:manage:banned_users",
        "moderator:manage:chat_messages",
        "moderator:manage:chat_settings",
        "moderator:manage:automod",
        "moderator:manage:blocked_terms",
        "moderator:manage:shield_mode",
        "moderator:manage:unban_requests",
        "moderator:manage:warnings",
        "moderator:manage:announcements",
        "moderator:read:chatters",
        "moderator:read:followers",
        "moderator:read:suspicious_users",
        "moderator:read:moderators",
        "moderator:read:vips",
    )

    /** Running the user's own channel (stream manager). */
    val broadcaster = listOf(
        "channel:manage:broadcast",
        "channel:manage:raids",
        "channel:manage:polls",
        "channel:manage:predictions",
        "channel:manage:redemptions",
        "channel:manage:ads",
        "channel:read:ads",
        "channel:read:subscriptions",
        "channel:edit:commercial",
        "clips:edit",
        "bits:read", // channel.cheer in the stream manager's activity feed
    )

    val all: List<String> = (viewer + moderator + broadcaster).distinct()

    /**
     * Chat over IRC, only for sending /me (Twitch's API has no /me). Asked for at login but not required: earlier
     * logins lack them (no re-login banner), and /me then uses the twitch.tv sign-in or asks to log in again.
     */
    val ircChat = listOf("chat:read", "chat:edit")

    /**
     * Changing the name colour through Twitch's API (chat identity), for when the website's way is refused. Asked for
     * at login but not required, like [ircChat].
     */
    val chatColor = listOf("user:manage:chat_color")

    /**
     * Making VIPs and moderators of the user's own channel (/vip, /mod). Asked for at login but not required, like
     * [ircChat]: earlier logins lack them (no re-login banner) and Twitch's refusal says to log in again.
     */
    val channelRoles = listOf("channel:manage:vips", "channel:manage:moderators")

    /**
     * A few more lines in the chat of channels the user owns or moderates (stream.ChannelChanges): shoutouts received,
     * charity campaigns, AutoMod setting changes. Asked for at login but not required, like [ircChat]: earlier logins lack
     * them (no re-login banner) and only miss those lines.
     */
    val chatEvents = listOf("moderator:read:shoutouts", "channel:read:charity", "moderator:read:automod_settings")

    /**
     * Marking users as suspicious where the user moderates. Asked for at login but not required, like [ircChat]: earlier
     * logins lack it (no re-login banner), and the app says to log in again when it is needed.
     */
    val suspicion = listOf("moderator:manage:suspicious_users")

    /** What login asks Twitch for. */
    val requested: List<String> = all + ircChat + chatColor + channelRoles + chatEvents + suspicion

    /** The scopes in [all] that [granted] lacks; non-empty means the user should log in again. */
    fun missingFrom(granted: Collection<String>): List<String> = all.filterNot { it in granted }
}
