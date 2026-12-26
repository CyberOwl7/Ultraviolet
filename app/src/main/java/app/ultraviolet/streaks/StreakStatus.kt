package app.ultraviolet.streaks

import app.ultraviolet.twitch.helix.Video
import app.ultraviolet.ui.common.epochMillis

/**
 * What the app can tell about the user's watch streak in one channel, for the Following page and the missed-stream
 * check: [count] is Twitch's last known count (null: not known). Only [Kept] is Twitch's word; the rest is the app's
 * own record (what played here) and may be wrong when the user watched elsewhere.
 */
sealed interface StreakStatus {
    val count: Int?

    /** Twitch counted this stream: its streak bonus came, or its streak count went up during it. Safe. */
    data class Kept(override val count: Int?) : StreakStatus

    /** Watched here long enough (live: or the count rose, read too late to be sure why): probably safe, not proven. */
    data class Unconfirmed(override val count: Int?) : StreakStatus

    /** Live and not watched here yet: the streak ends unless this stream is watched. */
    data class AtRisk(override val count: Int?) : StreakStatus

    /**
     * The stream ([streamId], the last of its session) ended without a watch. Twitch lets a streak of
     * [MIN_RECOVERABLE] or more be saved by watching the stream's past broadcast for a few minutes, until about
     * [deadlineMillis] (24 hours after the stream ended; the app only knows when it last saw it live, so earlier).
     */
    data class Missed(override val count: Int?, val streamId: String, val deadlineMillis: Long) : StreakStatus

    /** A missed stream whose past broadcast was watched here: Twitch hasn't confirmed the save (yet). */
    data class Saving(override val count: Int?, val deadlineMillis: Long) : StreakStatus

    companion object {
        /** Twitch's window to save a missed streak, from the end of the missed stream. */
        const val RECOVERY_MS = 24 * 60 * 60_000L

        /** The shortest streak Twitch offers to save. */
        const val MIN_RECOVERABLE = 3

        /** How long the past broadcast must play here for a save (Twitch asks for 5 minutes; a margin on top). */
        const val SAVE_WATCH_MS = 6 * 60_000L

        /**
         * The status for a channel, [live] now or not, from what the app knows: its streak [session] (the latest
         * one the app saw live), the [watched] stream, the last streak bonus ([keptAtMillis]), the count and its
         * history ([countState]; a count of 0 is Twitch saying "no streak"), whether the channel is [marked] for
         * reminders, which missed stream's past broadcast was watched here ([savedStreamId]) and what Twitch said
         * once the stream was over ([after]). Null: nothing worth showing (no streak known, the missed stream is past
         * saving or Twitch says the streak is gone, or it may only be restarting).
         *
         * Proof that Twitch counted the stream is its bonus during the session, or the count rising during it from
         * a value read during it too (a rise read across the stream's start may be the previous stream's). Offline,
         * Twitch's answer read at least [WatchStreaks.NEW_STREAK_GAP_MS] after the stream was last seen live decides
         * over the app's own record: the streak intact (watched elsewhere too), suspended (missed) or gone.
         */
        fun of(
            live: Boolean,
            session: StreakSession?,
            watched: Watched?,
            keptAtMillis: Long?,
            countState: CountState?,
            marked: Boolean,
            savedStreamId: String?,
            now: Long = System.currentTimeMillis(),
            after: AfterStream? = null,
        ): StreakStatus? {
            val knownCount = countState?.count?.takeIf { it > 0 }
            if (knownCount == null && !marked) return null
            if (session == null) return if (live) AtRisk(knownCount) else null
            // Start unknown: a bonus within KEPT_FOR_MS of the last sighting may be this stream's (as reminderFor).
            val start = if (session.startMillis > 0) session.startMillis else session.lastSeenMillis - KnownStreak.KEPT_FOR_MS
            // The count went up (a drop, e.g. to 0, is no proof of anything); an older build's record has no previous value.
            val rose = knownCount != null && (countState.prevCount?.let { knownCount > it } ?: true)
            // When the count before a rise during the stream was last read (null: no such rise).
            val riseFromReadAt = countState?.takeIf { rose && it.sinceMillis >= start }?.prevReadAtMillis
            val confirmed = (keptAtMillis != null && keptAtMillis >= start) || (riseFromReadAt != null && riseFromReadAt >= start)
            val watchedHere = watched != null && watched.streamId in session.streamIds
            // Live, a rise read across the stream's start (maybe the previous stream's, read late): not proven either way.
            val countMoved = riseFromReadAt != null
            if (live) {
                return when {
                    confirmed -> Kept(knownCount)
                    watchedHere || countMoved -> Unconfirmed(knownCount)
                    else -> AtRisk(knownCount)
                }
            }
            val deadline = session.lastSeenMillis + RECOVERY_MS
            if (now > deadline) return null // the last stream is a day gone: nothing to tell about it any more
            // Twitch's word on this session, read once it was surely over (read earlier, it may not be settled yet).
            val outcome = after?.takeIf { it.streamId in session.streamIds && it.readAtMillis - session.lastSeenMillis >= WatchStreaks.NEW_STREAK_GAP_MS }?.outcome
            val count = after?.takeIf { outcome == AfterStream.Outcome.Suspended }?.all ?: knownCount
            return when {
                confirmed -> Kept(knownCount)
                outcome == AfterStream.Outcome.Intact -> Kept(after.active)
                outcome == AfterStream.Outcome.Lost -> null // nothing left to save
                watchedHere && outcome == null -> Unconfirmed(knownCount) // suspended: the watch here didn't count
                count != null && count < MIN_RECOVERABLE -> null // too short for Twitch to save
                // Twitch said "no streak" during this stream: nothing to save. (Not when it was asked after the stream
                // and still had the streak, suspended: a plain read leaves those out.)
                outcome == null && countState?.count == 0 && countState.readAtMillis >= start -> null
                savedStreamId != null && savedStreamId in session.streamIds -> Saving(count, deadline)
                // Gone only a little while: it may be restarting, the same stream for the streak (see StreakSession).
                now - session.lastSeenMillis < WatchStreaks.NEW_STREAK_GAP_MS -> null
                else -> Missed(count, session.streamIds.last(), deadline)
            }
        }

        /**
         * The past broadcast of a missed session ([streamIds], started at [startMillis]) among a channel's newest
         * [archives]: the one Twitch says recorded one of its streams, else the newest one made since it started
         * that doesn't name another stream.
         */
        fun pickVod(archives: List<Video>, streamIds: List<String>, startMillis: Long): Video? {
            archives.firstOrNull { v -> v.streamId?.let { it in streamIds } == true }?.let { return it }
            if (startMillis <= 0) return null
            return archives.filter { v ->
                if (v.streamId != null) return@filter false // another stream's
                val created = epochMillis(v.createdAt) ?: return@filter false
                created >= startMillis - VOD_START_SLACK_MS
            }.maxByOrNull { it.createdAt }
        }

        /**
         * Clips of a missed session among the channel's [clips], made within [window] ([clipWindow]), oldest first,
         * then those only within the wider [fallback] (`clipWindow(…, capped = false)`: the stream's own when the app
         * stopped seeing it early, though maybe a later stream's), at most [MAX_SAVE_CLIPS]. Twitch counts watching a
         * clip of the missed stream for a save, but only one of that stream: a clip from a past broadcast (a
         * `video_id`) is another stream's, since this one has none.
         */
        fun pickClips(clips: List<app.ultraviolet.twitch.helix.Clip>, window: LongRange, fallback: LongRange? = null): List<String> =
            clips.mapNotNull { c ->
                if (c.id.isBlank() || c.videoId.isNotBlank()) return@mapNotNull null
                val created = epochMillis(c.createdAt) ?: return@mapNotNull null
                when {
                    created in window -> Triple(0, created, c.id)
                    fallback != null && created in fallback -> Triple(1, created, c.id)
                    else -> null
                }
            }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }.distinct().take(MAX_SAVE_CLIPS)

        const val MAX_SAVE_CLIPS = 5

        /**
         * When a clip of the missed [session] can have been made: while it was live, from its start (a little
         * earlier, for clocks) until the app first saw the channel offline after it ([offlineAt]), but no later than
         * [WatchStreaks.NEW_STREAK_GAP_MS] after its last sighting live (past that, a stream the app didn't see may
         * have begun) unless not [capped]. Null when its start isn't known: then no clip can be told to be this stream's.
         */
        fun clipWindow(session: StreakSession, offlineAt: Long, capped: Boolean = true): LongRange? =
            if (session.startMillis <= 0 || offlineAt < session.startMillis) {
                null
            } else {
                // A later stream the app never saw starts NEW_STREAK_GAP_MS after this one ended at the earliest.
                val end = if (capped) minOf(offlineAt, session.lastSeenMillis + WatchStreaks.NEW_STREAK_GAP_MS) else offlineAt
                (session.startMillis - CLIP_CLOCK_SLACK_MS)..end
            }

        /** A clip played to its end: [playedMs] counted while it played, at least its [durationMs] less a tick or two. */
        fun clipWatched(playedMs: Long, durationMs: Long): Boolean = durationMs > 0 && playedMs >= durationMs - CLIP_END_SLACK_MS

        private const val CLIP_CLOCK_SLACK_MS = 2 * 60_000L
        private const val CLIP_END_SLACK_MS = 2_000L

        /** A past broadcast starts when the stream does; allow for clocks and the app's late look. */
        private const val VOD_START_SLACK_MS = 10 * 60_000L
    }
}
