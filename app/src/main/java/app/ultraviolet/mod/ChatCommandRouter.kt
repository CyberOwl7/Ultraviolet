package app.ultraviolet.mod

import android.content.Context
import app.ultraviolet.R
import app.ultraviolet.playback.NoteAction
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.ChatSettingsUpdate
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.moderation.ChatCommand
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.twitch.moderation.CommandParse
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.mod.ModQuestion
import app.ultraviolet.ui.mod.ModQuestions
import app.ultraviolet.ui.mod.describe
import app.ultraviolet.ui.mod.formatDuration
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The answer to a chat command: a line for the chat, and whether the command went through (clears the input). */
data class CommandReply(
    val ok: Boolean,
    val text: String,
    /** A button under it. */
    val action: NoteAction? = null,
    /** What the call to Twitch ended in, if it failed: whether the command arrived all the same may be unknown. */
    val cause: Throwable? = null,
)

/**
 * Runs Twitch-style moderator commands (/ban, /timeout, /slow, ...) typed into the chat box. Helix has no
 * "send a command" endpoint, so each command maps to its own API call. Commands only work where the user
 * moderates; elsewhere they get an explanation instead of the message being sent as text. What a command does is asked
 * about first (ui/mod/ModQuestions.kt): a mistyped name or a command picked from the sent messages can't slip through.
 */
@Singleton
class ChatCommandRouter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val helix: HelixClient,
    private val roles: ModRoles,
    private val actions: ModActions,
    private val feeds: ModFeeds,
    private val session: app.ultraviolet.session.SessionStore,
) {
    /** Null when the user, asked by [confirm], didn't want it after all. [channelName]: how the question calls the channel. */
    suspend fun run(channelId: String, channelName: String, input: String, confirm: suspend (ModQuestion) -> Boolean): CommandReply? {
        val command = when (val parsed = ChatCommands.parse(input)) {
            is CommandParse.Unknown -> return fail(R.string.mod_cmd_unknown, "/" + parsed.name)
            is CommandParse.Usage -> return fail(R.string.mod_cmd_usage, parsed.usage)
            is CommandParse.Ok -> parsed.command
        }
        if (!roles.canModerate(channelId)) return fail(R.string.mod_cmd_not_mod)
        // Raids, VIPs and moderators are the broadcaster's own: Twitch refuses them from moderators.
        val ownOnly = command is ChatCommand.Raid || command is ChatCommand.Unraid || command is ChatCommand.Vip || command is ChatCommand.Mod
        if (ownOnly && session.account?.userId != channelId) return fail(R.string.mod_cmd_own_channel)
        ModQuestions.of(command, channelName)?.let { if (!confirm(it)) return null }
        return when (command) {
            is ChatCommand.Raid -> withUser(command.login) { id ->
                actions.raid(channelId, id).reply(R.string.mod_raid_started, command.login)
            }
            ChatCommand.Unraid -> actions.cancelRaid(channelId).reply(R.string.raid_cancelled)
            is ChatCommand.Vip -> withUser(command.login) { id ->
                actions.setVip(channelId, id, command.add).reply(if (command.add) R.string.mod_vip_added else R.string.mod_vip_removed, command.login)
            }
            is ChatCommand.Mod -> withUser(command.login) { id ->
                actions.setModerator(channelId, id, command.add).reply(if (command.add) R.string.mod_mod_added else R.string.mod_mod_removed, command.login)
            }
            is ChatCommand.Ban -> withUser(command.login) { id ->
                actions.ban(channelId, id, command.login, command.reason).reply(R.string.mod_banned, command.login)
            }
            is ChatCommand.Timeout -> withUser(command.login) { id ->
                actions.timeout(channelId, id, command.login, command.seconds, command.reason)
                    .reply(R.string.mod_timed_out, command.login, formatDuration(context, command.seconds))
            }
            is ChatCommand.Unban -> withUser(command.login) { id ->
                actions.unban(channelId, id).reply(R.string.mod_unbanned, command.login)
            }
            is ChatCommand.Warn -> withUser(command.login) { id ->
                actions.warn(channelId, id, command.reason).reply(R.string.mod_warned, command.login)
            }
            is ChatCommand.Suspect -> withUser(command.login) { id ->
                val done = when (command.suspicion) {
                    Suspicion.Monitored -> R.string.mod_monitored
                    Suspicion.Restricted -> R.string.mod_restricted
                    null -> R.string.mod_unsuspected
                }
                feeds.setSuspicion(channelId, id, command.suspicion).reply(done, command.login)
            }
            is ChatCommand.Slow -> settings(channelId, ChatSettingsUpdate(slowMode = command.seconds != null, slowModeSeconds = command.seconds))
            is ChatCommand.Followers -> settings(channelId, ChatSettingsUpdate(followerMode = command.minutes != null, followerModeMinutes = command.minutes))
            is ChatCommand.Subscribers -> settings(channelId, ChatSettingsUpdate(subscriberMode = command.on))
            is ChatCommand.EmoteOnly -> settings(channelId, ChatSettingsUpdate(emoteMode = command.on))
            is ChatCommand.UniqueChat -> settings(channelId, ChatSettingsUpdate(uniqueChatMode = command.on))
            is ChatCommand.Shield -> actions.setShieldMode(channelId, command.on)
                .reply(if (command.on) R.string.mod_shield_on else R.string.mod_shield_off)
            ChatCommand.Clear -> actions.clearChat(channelId).reply(R.string.mod_chat_cleared)
            is ChatCommand.Announce -> actions.announce(channelId, command.message, command.color).reply(R.string.mod_announced)
        }
    }

    private suspend fun settings(channelId: String, update: ChatSettingsUpdate) =
        actions.updateChatSettings(channelId, update).reply(R.string.mod_chat_settings_changed)

    private suspend fun withUser(login: String, block: suspend (String) -> CommandReply): CommandReply {
        val user = catching {
            helix.getUsers(logins = listOf(login)).firstOrNull()
        }.orElse { e ->
            return CommandReply(false, context.getString(R.string.mod_cmd_lookup_failed, login, e.message ?: ""))
        }
        return if (user == null) fail(R.string.mod_cmd_no_such_user, login) else block(user.id)
    }

    private fun ModResult<*>.reply(okText: Int, vararg args: Any): CommandReply = when (this) {
        is ModResult.Ok -> CommandReply(true, context.getString(okText, *args))
        is ModResult.Failed -> CommandReply(false, describe(context, error), NoteAction.Relogin.takeIf { error is ModError.NeedsLogin }, cause)
    }

    private fun fail(text: Int, vararg args: Any) = CommandReply(false, context.getString(text, *args))
}
