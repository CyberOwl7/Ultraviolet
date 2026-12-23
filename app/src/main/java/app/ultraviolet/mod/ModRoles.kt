package app.ultraviolet.mod

import app.ultraviolet.mod.db.ModDao
import app.ultraviolet.mod.db.ModeratedChannelRow
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getAllModeratedChannels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where the logged-in user may moderate: their own channel, plus the channels from Twitch's moderated-channels
 * list. The list is cached in the database so the mod UI shows up immediately, and refreshed when it is older
 * than [MAX_AGE_MS], or sooner when a channel isn't on it (the user may have just been made a mod).
 */
@Singleton
class ModRoles @Inject constructor(
    private val helix: HelixClient,
    private val dao: ModDao,
    private val session: SessionStore,
) {
    private val mutex = Mutex()

    /** The cached moderated channels of the logged-in user (without their own channel). */
    fun channels(): Flow<List<ModeratedChannelRow>> =
        session.account?.let { dao.moderatedChannels(it.userId) } ?: flowOf(emptyList())

    /** The cached list right now (without their own channel). */
    suspend fun channelsNow(): List<ModeratedChannelRow> =
        session.account?.let { dao.moderatedChannelsNow(it.userId) }.orEmpty()

    /** True if the user is the broadcaster of [channelId] or one of its moderators. */
    suspend fun canModerate(channelId: String): Boolean {
        val me = session.account ?: return false
        if (me.userId == channelId) return true
        val cached = dao.moderatedChannelsNow(me.userId)
        val listed = cached.any { it.channelId == channelId }
        // Listed: recheck now and then (mod status can be taken away). Not listed: recheck sooner.
        val maxAge = if (listed) MAX_AGE_MS else RECHECK_MS
        if (age(me.userId, cached) <= maxAge) return listed
        // Opening a channel asks from several places at once: those who waited take the list the first one fetched.
        // Offline or failing: keep the cached answer.
        if (runCatching { mutex.withLock { if (age(me.userId, dao.moderatedChannelsNow(me.userId)) > maxAge) fetch() } }.isFailure) return listed
        return dao.moderatedChannelsNow(me.userId).any { it.channelId == channelId }
    }

    /** Fetches the list from Twitch and replaces the cache. */
    suspend fun refresh() = mutex.withLock { fetch() }

    private suspend fun fetch() {
        val me = session.account ?: return
        val now = System.currentTimeMillis()
        val rows = helix.getAllModeratedChannels(me.userId).map {
            ModeratedChannelRow(me.userId, it.broadcasterId, it.broadcasterLogin, it.broadcasterName, now)
        }
        // An empty list leaves no row to carry the time, so remember it here (until the app restarts).
        dao.replaceModeratedChannels(me.userId, rows)
        if (rows.isEmpty()) lastEmptyRefresh = me.userId to now
    }

    /** The account whose list came back empty, and when: another account's empty list says nothing about this one. */
    @Volatile private var lastEmptyRefresh: Pair<String, Long>? = null

    private fun age(ownerId: String, rows: List<ModeratedChannelRow>): Long {
        val fetched = rows.maxOfOrNull { it.fetchedAt } ?: lastEmptyRefresh?.takeIf { it.first == ownerId }?.second ?: 0L
        return System.currentTimeMillis() - fetched
    }

    private companion object {
        const val MAX_AGE_MS = 6 * 3600 * 1000L
        const val RECHECK_MS = 5 * 60 * 1000L
    }
}
