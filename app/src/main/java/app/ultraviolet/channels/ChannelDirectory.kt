package app.ultraviolet.channels

import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.SharedLookup
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.helix.BadgeSet
import app.ultraviolet.twitch.helix.Cheermote
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.publicapi.ChannelStats
import app.ultraviolet.twitch.publicapi.TwitchPublic
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Channel data for the screens, with or without a login: logged in, from the official Helix API; in guest mode,
 * from Twitch's public web API (see TwitchPublic). Same models either way.
 */
@Singleton
class ChannelDirectory @Inject constructor(
    private val session: SessionStore,
    private val helix: HelixClient,
    private val public: TwitchPublic,
    @AppScope scope: CoroutineScope,
) {
    private val loggedIn: Boolean get() = session.account != null

    /** (login, logged in) -> the user: a channel screen and its parts look the same channel up at once. */
    private val users = SharedLookup<Pair<String, Boolean>, User?>(scope, USER_TTL_MS) lookup@{ (login, loggedIn) ->
        suspend fun ask() = if (loggedIn) helix.getUsers(logins = listOf(login)).firstOrNull() else public.channel(login)?.user
        // A few quick retries: a blip mustn't leave the channel without chat while its stream plays.
        repeat(USER_ATTEMPTS - 1) { attempt ->
            catching { return@lookup ask() }.orElse { _ -> delay(USER_RETRY_MS * (attempt + 1)) }
        }
        ask()
    }

    /** Twitch's global badges change rarely: asked once per session (again after a failure). */
    private val globalBadges = SharedLookup<Unit, List<BadgeSet>>(scope, GLOBAL_BADGES_TTL_MS) { helix.getGlobalBadges() }
    /** A channel's badges (by ID), asked once for the channel screen and its chat. */
    private val channelBadges = SharedLookup<String, List<BadgeSet>>(scope, USER_TTL_MS) { helix.getChannelBadges(it) }
    /** A channel's cheers (Bits emotes, its own and Twitch's global ones), by ID: once per session and channel. */
    private val channelCheers = SharedLookup<String, List<Cheermote>>(scope, USER_TTL_MS) { helix.getCheermotes(it) }
    /** Guest mode: global and channel badges together, by login. */
    private val publicBadges = SharedLookup<String, List<BadgeSet>>(scope, USER_TTL_MS) { public.badges(it) }

    /** The user [login], or null when there's none; asks up to three times. Throws when Twitch can't be asked. */
    suspend fun user(login: String): User? = users.get(login.lowercase() to loggedIn)

    /**
     * As [user], for what listens as long as its screen is open: while Twitch can't be asked (no network yet), it
     * asks again, less and less often, instead of throwing.
     */
    suspend fun userOnceReachable(login: String): User? {
        var wait = USER_AGAIN_MS
        while (true) {
            catching { return user(login) }.orElse { _ -> delay(wait) }
            wait = (wait * 2).coerceAtMost(USER_AGAIN_MAX_MS)
        }
    }

    suspend fun users(logins: List<String>): List<User> = when {
        logins.isEmpty() -> emptyList()
        loggedIn -> logins.chunked(100).flatMap { helix.getUsers(logins = it) }
        else -> public.channels(logins = logins).map { it.user }
    }

    /** The users with [ids] (a renamed channel is still found by its ID). */
    suspend fun usersById(ids: List<String>): List<User> = when {
        ids.isEmpty() -> emptyList()
        loggedIn -> ids.chunked(100).flatMap { helix.getUsers(ids = it) }
        else -> public.channels(ids = ids).map { it.user }
    }

    /**
     * Size and Partner status of the channels with [ids]. Helix has no follower counts for several channels at once,
     * so Twitch's public web API is asked; if it fails or is slow, Helix still tells who is a Partner. Needs a login.
     */
    suspend fun stats(ids: List<String>): Map<String, ChannelStats> {
        if (ids.isEmpty()) return emptyMap()
        val full = catching { withTimeoutOrNull(STATS_WAIT_MS) { public.stats(ids) } }.orElse { null }
        return full ?: ids.chunked(100).flatMap { helix.getUsers(ids = it) }.associate {
            it.id to ChannelStats(followers = null, partner = it.broadcasterType == "partner", affiliate = it.broadcasterType == "affiliate")
        }
    }

    /** The live stream of [user], or null while offline. */
    suspend fun stream(user: User): Stream? =
        if (loggedIn) helix.getStreams(userIds = listOf(user.id)).firstOrNull() else public.channel(user.login)?.stream

    /** The live streams among [userIds]. */
    suspend fun liveStreams(userIds: List<String>): List<Stream> = when {
        userIds.isEmpty() -> emptyList()
        loggedIn -> userIds.chunked(100).flatMap { helix.getStreams(userIds = it) }
        else -> public.channels(ids = userIds).mapNotNull { it.stream }
    }

    suspend fun topStreams(): List<Stream> = if (loggedIn) helix.getTopStreams().data else public.topStreams()

    /** [user]'s cheers and Twitch's global ones (Helix: a twitch.tv login; none in guest mode). */
    suspend fun cheermotes(user: User): List<Cheermote> = if (loggedIn) channelCheers.get(user.id) else emptyList()

    /** Global and [user]'s chat badges; the channel's own replace global ones (they come last). */
    suspend fun badges(user: User): List<BadgeSet> = if (loggedIn) coroutineScope {
        val global = async { runCatching { globalBadges.get(Unit) }.getOrDefault(emptyList()) }
        val channel = async { runCatching { channelBadges.get(user.id) }.getOrDefault(emptyList()) }
        global.await() + channel.await()
    } else {
        publicBadges.get(user.login)
    }

    private companion object {
        const val STATS_WAIT_MS = 2_500L
        const val USER_TTL_MS = 30_000L
        const val USER_ATTEMPTS = 3
        const val USER_RETRY_MS = 1_000L
        const val USER_AGAIN_MS = 5_000L
        const val USER_AGAIN_MAX_MS = 60_000L
        const val GLOBAL_BADGES_TTL_MS = 6 * 60 * 60_000L
    }
}
