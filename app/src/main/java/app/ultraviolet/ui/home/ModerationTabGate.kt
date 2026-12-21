package app.ultraviolet.ui.home

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.latestArchiveDate
import app.ultraviolet.twitch.orElse
import java.time.Instant
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Whether the start screen gets a Mod tab: the user moderates at least one *active* channel (live now, or a past
 * broadcast in the last [ACTIVE_DAYS] days). With "any time" on ([HomePrefs.modTabAnyTime]) any moderated channel
 * counts. The user's own channel doesn't: that is not moderating someone's channel.
 *
 * Cheap by design: the answer is cached for a day (per account and mode). A check costs one
 * `GET /moderation/channels` (cached by ModRoles); in the 30-day mode also one `GET /streams` per 100 channels, and
 * then `GET /videos?type=archive&first=1` per channel until one counts, at most [MAX_ARCHIVE_LOOKUPS]. Channels with
 * past broadcasts turned off only count while live. The Moderation screen stays in the menu either way.
 */
@Singleton
class ModerationTabGate @Inject constructor(
    private val session: SessionStore,
    private val roles: ModRoles,
    private val helix: HelixClient,
    private val prefs: HomePrefs,
) {
    suspend fun visible(anyTime: Boolean, force: Boolean = false, nowMs: Long = System.currentTimeMillis()): Boolean {
        val me = session.account ?: return false
        val cached = prefs.modTabCache()?.takeIf { it.userId == me.userId }
        if (!force && cached != null && cached.anyTime == anyTime && nowMs - cached.checkedAtMs < CACHE_MS) return cached.visible
        return catching {
            val visible = check(me.userId, anyTime, nowMs)
            prefs.setModTabCache(HomePrefs.ModTabCache(me.userId, visible, nowMs, anyTime))
            DebugLog.log("home", "Moderation tab: ${if (visible) "shown" else "hidden"}")
            visible
        }.orElse { e ->
            DebugLog.warn("home", "Moderation tab check failed (${e.javaClass.simpleName})")
            cached?.takeIf { it.anyTime == anyTime }?.visible ?: false
        }
    }

    private suspend fun check(myId: String, anyTime: Boolean, nowMs: Long): Boolean {
        roles.refresh()
        val moderated = roles.channelsNow().map { it.channelId }.filter { it != myId }
        if (moderated.isEmpty()) return false
        if (anyTime) return true
        val live = moderated.chunked(100).flatMap { helix.getStreams(userIds = it) }.map { it.userId }.toSet()
        if (moderated.any { it in live }) return true
        for (id in moderated.take(MAX_ARCHIVE_LOOKUPS)) {
            if (isRecent(helix.latestArchiveDate(id), nowMs)) return true
        }
        return false
    }

    companion object {
        const val ACTIVE_DAYS = 30L
        const val CACHE_MS = 24 * 3600 * 1000L
        const val MAX_ARCHIVE_LOOKUPS = 25

        /** Whether an ISO-8601 time ([iso], e.g. a video's created_at) is within [days] days before [nowMs]. */
        fun isRecent(iso: String?, nowMs: Long, days: Long = ACTIVE_DAYS): Boolean {
            if (iso.isNullOrBlank()) return false
            val t = try {
                Instant.parse(iso).toEpochMilli()
            } catch (_: DateTimeParseException) {
                return false
            }
            return nowMs - t <= days * 24 * 3600 * 1000L
        }
    }
}
