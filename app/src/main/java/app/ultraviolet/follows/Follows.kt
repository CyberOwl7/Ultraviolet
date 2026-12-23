package app.ultraviolet.follows

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.gql.FollowResult
import app.ultraviolet.twitch.gql.GqlFollows
import app.ultraviolet.twitch.helix.FollowedChannel
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getAllFollowedChannels
import app.ultraviolet.twitch.helix.isFollowing
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** A followed channel with its profile picture (looked up separately: `/channels/followed` has none). */
data class FollowedEntry(val id: String, val login: String, val displayName: String, val avatarUrl: String)

/**
 * The user's Twitch follows: reading them through Helix (`user:read:follows`), changing them through Twitch's website
 * API ([GqlFollows]; Helix can't). Lists are cached so the start screen doesn't page through hundreds of follows on
 * every refresh: the followed-channel list for [CHANNELS_MAX_AGE_MS], live followed streams for [LIVE_MAX_AGE_MS].
 */
@Singleton
class Follows @Inject constructor(
    private val helix: HelixClient,
    private val session: SessionStore,
    private val gql: GqlFollows,
) {
    private val mutex = Mutex()
    private var channels: Pair<Long, List<FollowedEntry>>? = null
    private var live: Pair<Long, List<Stream>>? = null
    private var cacheOwner: String? = null

    /** Follow changes made in this app session (id -> following), so lists and buttons agree right away. */
    private val _changes = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val changes: StateFlow<Map<String, Boolean>> = _changes.asStateFlow()

    /** Live followed streams, most viewers first. Empty without an account. */
    suspend fun liveStreams(force: Boolean = false): List<Stream> {
        val me = session.account ?: return emptyList()
        mutex.withLock { ownedBy(me.userId); live?.takeIf { !force && now() - it.first < LIVE_MAX_AGE_MS }?.let { return it.second } }
        val streams = helix.getAllFollowedStreams(me.userId).sortedByDescending { it.viewerCount }
        mutex.withLock { if (cacheOwner == me.userId) live = now() to streams } // not another account's, logged in meanwhile
        return streams
    }

    /** Every followed channel, by name. Empty without an account. */
    suspend fun channels(force: Boolean = false): List<FollowedEntry> {
        val me = session.account ?: return emptyList()
        mutex.withLock { ownedBy(me.userId); channels?.takeIf { !force && now() - it.first < CHANNELS_MAX_AGE_MS }?.let { return it.second } }
        val followed: List<FollowedChannel> = helix.getAllFollowedChannels(me.userId)
        // Pictures: one /users request per 100, all at once; a failure only costs the pictures.
        val avatars = runCatching {
            coroutineScope { followed.map { it.broadcasterId }.chunked(100).map { async { helix.getUsers(ids = it) } }.awaitAll() }
                .flatten().associate { it.id to it.profileImageUrl }
        }.getOrDefault(emptyMap())
        val list = followed.map { FollowedEntry(it.broadcasterId, it.broadcasterLogin, it.broadcasterName, avatars[it.broadcasterId].orEmpty()) }
            .sortedBy { it.displayName.lowercase() }
        mutex.withLock { if (cacheOwner == me.userId) channels = now() to list }
        return list
    }

    /** Whether the user follows [channelId]; null without an account or when Twitch can't be asked. */
    suspend fun isFollowing(channelId: String): Boolean? {
        val me = session.account ?: return null
        _changes.value[channelId]?.let { return it }
        return runCatching { helix.isFollowing(me.userId, channelId) }.getOrNull()
    }

    suspend fun follow(channelId: String): FollowResult = change(channelId, true)

    suspend fun unfollow(channelId: String): FollowResult = change(channelId, false)

    private suspend fun change(channelId: String, follow: Boolean): FollowResult {
        val result = if (follow) gql.follow(channelId) else gql.unfollow(channelId)
        DebugLog.log("follows", "${if (follow) "Follow" else "Unfollow"}: ${result.javaClass.simpleName}")
        if (result == FollowResult.Success) changed(channelId, follow)
        return result
    }

    /**
     * After the user may have followed or unfollowed [channelId] somewhere else (Twitch's own page in the app): asks
     * Helix again and, when the answer differs from what the app believed ([before]), records it like a change made
     * here, so buttons, lists and the channel's follower emotes catch up. Helix can take a moment to see a new
     * follow, so an unchanged answer is asked again a few times ([RECHECK_DELAYS_MS]). Returns the answer (null when
     * Helix couldn't be asked).
     */
    suspend fun recheck(channelId: String, before: Boolean): Boolean? {
        val me = session.account ?: return null
        val believed = _changes.value[channelId] ?: before
        var fresh: Boolean? = null
        for (wait in RECHECK_DELAYS_MS) {
            delay(wait)
            fresh = runCatching { helix.isFollowing(me.userId, channelId) }.getOrNull() ?: fresh
            if (fresh != null && fresh != believed) break
        }
        DebugLog.log("follows", "Re-checked after Twitch's page: ${if (fresh == null) "unknown" else if (fresh != believed) "changed" else "unchanged"}")
        if (fresh != null && fresh != believed) changed(channelId, fresh)
        return fresh
    }

    /** [channelId] is followed now, or not any more: known at once, and the lists are read again when next asked for. */
    private suspend fun changed(channelId: String, following: Boolean) {
        _changes.update { it + (channelId to following) }
        mutex.withLock {
            channels = null
            live = null
        }
    }

    /** Logout: forget everything about this account's follows. */
    suspend fun clear() = mutex.withLock {
        channels = null
        live = null
        cacheOwner = null
        _changes.value = emptyMap()
    }

    /** Must hold [mutex]. Another account logged in: drop the old one's lists. */
    private fun ownedBy(userId: String) {
        if (cacheOwner != userId) {
            channels = null
            live = null
            cacheOwner = userId
        }
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val CHANNELS_MAX_AGE_MS = 30 * 60 * 1000L
        const val LIVE_MAX_AGE_MS = 60 * 1000L
        val RECHECK_DELAYS_MS = listOf(0L, 2_000L, 5_000L)
    }
}
