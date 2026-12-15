package app.ultraviolet.twitch.moderation

import app.ultraviolet.twitch.helix.ChatSettings
import app.ultraviolet.twitch.helix.ChatSettingsUpdate

/**
 * Keeps the mod bar's chat modes current without polling: `channel.moderate` reports every mode change made by
 * anyone (other mods, twitch.tv, bots), so the settings loaded once are updated from those events.
 */
fun ChatSettings.after(event: ModEvent.Action): ChatSettings = when (event.action) {
    "emoteonly" -> copy(emoteMode = true)
    "emoteonlyoff" -> copy(emoteMode = false)
    "followers" -> copy(followerMode = true, followerModeMinutes = event.followMinutes ?: 0)
    "followersoff" -> copy(followerMode = false, followerModeMinutes = null)
    "slow" -> copy(slowMode = true, slowModeSeconds = event.slowSeconds ?: slowModeSeconds)
    "slowoff" -> copy(slowMode = false, slowModeSeconds = null)
    "subscribers" -> copy(subscriberMode = true)
    "subscribersoff" -> copy(subscriberMode = false)
    "uniquechat" -> copy(uniqueChatMode = true)
    "uniquechatoff" -> copy(uniqueChatMode = false)
    else -> this
}

/**
 * The one-tap "lockdown" for a raid or bot wave: followers-only (with a minimum follow age, so accounts that
 * follow just to chat stay out) plus emote-only, and how to undo exactly that afterwards.
 */
object Lockdown {
    const val FOLLOW_MINUTES = 10

    fun apply(): ChatSettingsUpdate =
        ChatSettingsUpdate(followerMode = true, followerModeMinutes = FOLLOW_MINUTES, emoteMode = true)

    /** Puts the two modes back the way they were in [before] (only what [apply] changed). */
    fun restore(before: ChatSettings): ChatSettingsUpdate = ChatSettingsUpdate(
        followerMode = before.followerMode,
        followerModeMinutes = before.followerModeMinutes.takeIf { before.followerMode },
        emoteMode = before.emoteMode,
    )
}
