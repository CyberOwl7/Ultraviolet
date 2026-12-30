package app.ultraviolet.mod

import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.auth.Scopes
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.ChatSettings
import app.ultraviolet.twitch.helix.ChatSettingsUpdate
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.ShieldModeStatus
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.helix.banUser
import app.ultraviolet.twitch.helix.deleteChatMessages
import app.ultraviolet.twitch.helix.getChatSettings
import app.ultraviolet.twitch.helix.getShieldMode
import app.ultraviolet.twitch.helix.getUnbanRequests
import app.ultraviolet.twitch.helix.manageHeldAutoModMessage
import app.ultraviolet.twitch.helix.resolveUnbanRequest
import app.ultraviolet.twitch.helix.sendAnnouncement
import app.ultraviolet.twitch.helix.setShieldMode
import app.ultraviolet.twitch.helix.unbanUser
import app.ultraviolet.twitch.helix.updateChatSettings
import app.ultraviolet.twitch.helix.warnUser
import app.ultraviolet.twitch.helix.addBlockedTerm
import app.ultraviolet.twitch.helix.cancelRaid
import app.ultraviolet.twitch.helix.getAllBlockedTerms
import app.ultraviolet.twitch.helix.getAllModerators
import app.ultraviolet.twitch.helix.getAllVips
import app.ultraviolet.twitch.helix.getBannedUsers
import app.ultraviolet.twitch.helix.removeBlockedTerm
import app.ultraviolet.twitch.helix.setModerator
import app.ultraviolet.twitch.helix.setVip
import app.ultraviolet.twitch.helix.startRaid
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.setSuspicion
import app.ultraviolet.twitch.helix.PinnedChatMessage
import app.ultraviolet.twitch.helix.getPinnedChatMessage
import app.ultraviolet.twitch.helix.pinChatMessage
import app.ultraviolet.twitch.helix.unpinChatMessage
import app.ultraviolet.twitch.helix.updatePinnedChatMessage
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.Punishment
import app.ultraviolet.twitch.moderation.with
import app.ultraviolet.twitch.moderation.without
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.publicapi.ViewerGql
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The outcome of a moderation call: the value, or a [ModError] the UI can explain. */
sealed interface ModResult<out T> {
    data class Ok<T>(val value: T) : ModResult<T>
    /** [cause]: what the call ended in, when it got as far as Twitch. */
    data class Failed(val error: ModError, val cause: Throwable? = null) : ModResult<Nothing>
}

/**
 * Every moderation action, as the logged-in user. Never throws (except cancellation): failures come back as
 * [ModResult.Failed] so screens can show one clear message. Bans, timeouts and deletes also update the local
 * history, so the user card shows what was removed.
 */
@Singleton
class ModActions @Inject constructor(
    private val helix: HelixClient,
    private val session: SessionStore,
    private val history: ModHistory,
    private val gql: ViewerGql,
) {
    private suspend fun <T> call(block: suspend (moderatorId: String) -> T): ModResult<T> {
        val me = session.account ?: return ModResult.Failed(ModError.NoPermission("Not logged in"))
        return catching {
            ModResult.Ok(withContext(Dispatchers.IO) { block(me.userId) })
        }.orElse { e ->
            ModResult.Failed(ModError.from(e), e)
        }
    }

    private val _punished = MutableStateFlow<List<Punishment>>(emptyList())
    /** The timeouts and bans given from this app since it started, newest first, for undoing them later. Lifted ones leave it. */
    val punished: StateFlow<List<Punishment>> = _punished.asStateFlow()

    /** [name]: how the list of what can be undone calls them. */
    suspend fun timeout(channelId: String, userId: String, name: String, seconds: Int, reason: String? = null) = call {
        helix.banUser(channelId, it, userId, seconds, reason)
        punished(channelId, it, userId, name, seconds)
        history.markUserCleared(channelId, userId)
    }

    suspend fun ban(channelId: String, userId: String, name: String, reason: String? = null) = call {
        helix.banUser(channelId, it, userId, null, reason)
        punished(channelId, it, userId, name, null)
        history.markUserCleared(channelId, userId)
    }

    /** Notes a timeout ([seconds]) or ban (null) in [punished]; those of a ban wave are given by BulkBan. */
    fun punished(channelId: String, moderatorId: String, userId: String, name: String, seconds: Int?) =
        _punished.update { it.with(Punishment(channelId, moderatorId, userId, name, seconds, System.currentTimeMillis())) }

    /** [userId] may chat again in [channelId], whoever lifted it. */
    fun lifted(channelId: String, userId: String) = _punished.update { it.without(channelId, userId) }

    /** Ends a ban or timeout (also the "undo" of a timeout). */
    suspend fun unban(channelId: String, userId: String): ModResult<*> = call { helix.unbanUser(channelId, it, userId) }.also {
        // Not banned any more also when someone else, or time, was first.
        if (it is ModResult.Ok || (it as? ModResult.Failed)?.error is ModError.NotBanned) lifted(channelId, userId)
    }

    /** [userId]'s current ban or timeout in the user's own channel (Twitch shows it to the broadcaster only); null: none. */
    suspend fun banOf(channelId: String, userId: String) = call {
        helix.getBannedUsers(channelId, listOf(userId)).data.firstOrNull { b -> b.userId == userId }
    }

    /** The first page of bans and timeouts in the user's own channel (newest first); [after]: the next page. */
    suspend fun banned(channelId: String, after: String? = null) = call { helix.getBannedUsers(channelId, after = after) }

    suspend fun blockedTerms(channelId: String) = call { helix.getAllBlockedTerms(channelId, it) }
    suspend fun addBlockedTerm(channelId: String, text: String) = call { helix.addBlockedTerm(channelId, it, text) }
    suspend fun removeBlockedTerm(channelId: String, id: String) = call { helix.removeBlockedTerm(channelId, it, id) }

    /** VIP or moderator status in the user's own channel ([add] false removes it). */
    suspend fun setVip(channelId: String, userId: String, add: Boolean) = call { helix.setVip(channelId, userId, add) }
    suspend fun setModerator(channelId: String, userId: String, add: Boolean) = call { helix.setModerator(channelId, userId, add) }

    /** The VIPs and the moderators of the user's own channel. */
    suspend fun vips(channelId: String) = call { helix.getAllVips(channelId) }
    suspend fun moderators(channelId: String) = call { helix.getAllModerators(channelId) }

    /** A raid from the user's own channel to [targetId]; [cancelRaid] stops the countdown. */
    suspend fun raid(channelId: String, targetId: String) = call { helix.startRaid(channelId, targetId) }
    suspend fun cancelRaid(channelId: String) = call { helix.cancelRaid(channelId) }

    suspend fun warn(channelId: String, userId: String, reason: String) = call { helix.warnUser(channelId, it, userId, reason) }

    /** Marks [userId] as suspicious, or takes the mark off (null). Callers go through ModFeeds, which keeps its lists in step. */
    suspend fun setSuspicion(channelId: String, userId: String, suspicion: Suspicion?): ModResult<Unit> {
        if (!session.hasScopes(Scopes.suspicion)) return ModResult.Failed(ModError.NeedsLogin("Missing scope"))
        return call { helix.setSuspicion(channelId, it, userId, suspicion) }
    }

    suspend fun deleteMessage(channelId: String, messageId: String) = call {
        helix.deleteChatMessages(channelId, it, messageId).also { history.markDeleted(messageId) }
    }

    /**
     * Deletes a message the user wrote where they moderate or stream. When the official API refuses it for being a
     * moderator's or the broadcaster's, it goes the website's way, which allows one's own (with the twitch.tv login).
     */
    suspend fun deleteOwnMessage(channelId: String, messageId: String): ModResult<Unit> {
        val official = deleteMessage(channelId, messageId)
        if ((official as? ModResult.Failed)?.error !is ModError.Protected || !gql.hasLogin) return official
        val refused = withContext(Dispatchers.IO) { gql.deleteMessage(channelId, messageId) }
        if (refused != null) return ModResult.Failed(ModError.Other(refused))
        history.markDeleted(messageId)
        return ModResult.Ok(Unit)
    }

    suspend fun clearChat(channelId: String) = call { helix.deleteChatMessages(channelId, it, null) }

    suspend fun chatSettings(channelId: String): ModResult<ChatSettings> = call { helix.getChatSettings(channelId, it) }

    suspend fun updateChatSettings(channelId: String, update: ChatSettingsUpdate): ModResult<ChatSettings> =
        call { helix.updateChatSettings(channelId, it, update) }

    suspend fun shieldMode(channelId: String): ModResult<ShieldModeStatus> = call { helix.getShieldMode(channelId, it) }

    suspend fun setShieldMode(channelId: String, active: Boolean): ModResult<ShieldModeStatus> =
        call { helix.setShieldMode(channelId, it, active) }

    suspend fun announce(channelId: String, message: String, color: String) =
        call { helix.sendAnnouncement(channelId, it, message, color) }

    suspend fun resolveAutoMod(messageId: String, allow: Boolean) = call { helix.manageHeldAutoModMessage(it, messageId, allow) }

    /** The message pinned in [channelId]'s chat, or null. */
    suspend fun pinned(channelId: String): ModResult<PinnedChatMessage?> = call { helix.getPinnedChatMessage(channelId, it) }

    /** Pins [messageId] for [seconds] (30-1800), or until the stream ends when null. */
    suspend fun pin(channelId: String, messageId: String, seconds: Int?) = call { helix.pinChatMessage(channelId, it, messageId, seconds) }

    suspend fun unpin(channelId: String, messageId: String) = call { helix.unpinChatMessage(channelId, it, messageId) }

    /** How much longer [messageId] stays pinned, from now (null: until the stream ends). */
    suspend fun updatePin(channelId: String, messageId: String, seconds: Int?) =
        call { helix.updatePinnedChatMessage(channelId, it, messageId, seconds) }

    suspend fun pendingUnbanRequests(channelId: String): ModResult<List<UnbanRequest>> = unbanRequests(channelId, "pending")

    /** The first page of the unban requests that are [status] (pending, approved, denied, ...), as Twitch orders them. */
    suspend fun unbanRequests(channelId: String, status: String): ModResult<List<UnbanRequest>> =
        call { helix.getUnbanRequests(channelId, it, status).data }

    suspend fun resolveUnbanRequest(channelId: String, requestId: String, approve: Boolean, note: String?) =
        call { helix.resolveUnbanRequest(channelId, it, requestId, approve, note) }
}
