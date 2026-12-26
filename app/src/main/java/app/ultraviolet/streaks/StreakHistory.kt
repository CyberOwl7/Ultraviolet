package app.ultraviolet.streaks

/**
 * Something that happened to the user's watch streak in a channel, noted at [atMillis] (when the app learnt it, not
 * always when it happened). [count]: the streak's length then; [points]: Twitch's bonus for it.
 */
data class StreakEvent(val atMillis: Long, val kind: Kind, val count: Int? = null, val points: Long? = null) {
    enum class Kind(val code: String) {
        /** Twitch counted a stream: its count changed (first known, up, or down for a new streak), its bonus came, or both. */
        Counted("c"),
        /** A stream was missed and Twitch suspended the streak: it can still be saved for a day. */
        Missed("m"),
        /** A missed stream's streak is intact again. */
        Saved("s"),
        /** Twitch says there is no streak any more; [count] is how long it was. */
        Ended("e"),
    }

    fun encode(): String = "$atMillis:${kind.code}:${count ?: ""}:${points ?: ""}"

    companion object {
        fun decode(v: String): StreakEvent? {
            val parts = v.split(':')
            if (parts.size != 4) return null
            val kind = Kind.entries.firstOrNull { it.code == parts[1] } ?: return null
            return StreakEvent(parts[0].toLongOrNull() ?: return null, kind, parts[2].toIntOrNull(), parts[3].toLongOrNull())
        }
    }
}

/** A channel's streak events, oldest first: what is added to them and how they are stored. Pure. */
object StreakHistory {
    /** Per channel; the best count is kept apart, so it outlives the event that set it. */
    const val KEEP = 100

    /** The count is read some minutes after the bonus for it came: within this they are one event. */
    const val COUNT_AFTER_BONUS_MS = 60 * 60_000L

    /** The bonus comes at once: a count read longer before it is still the last stream's. */
    const val BONUS_AFTER_COUNT_MS = 2 * 60_000L

    /** An end taken back within this wasn't one: Twitch leaves a suspended streak out of its answer until it is saved. */
    private const val TAKEN_BACK_MS = 2 * StreakStatus.RECOVERY_MS

    fun encode(events: List<StreakEvent>): String = events.takeLast(KEEP).joinToString(",") { it.encode() }

    fun decode(v: String): List<StreakEvent> = v.split(',').mapNotNull(StreakEvent::decode)

    /** Twitch's count is [new] at [at], after [old] (null: none known; 0: no streak). */
    fun counted(events: List<StreakEvent>, old: Int?, new: Int, at: Long): List<StreakEvent> {
        if (old == new) return events
        if (new <= 0) return if ((old ?: 0) > 0) events + StreakEvent(at, StreakEvent.Kind.Ended, old) else events
        val last = events.lastOrNull()
        if (last?.kind == StreakEvent.Kind.Ended && new >= maxOf(last.count ?: 0, 2) && at - last.atMillis <= TAKEN_BACK_MS) {
            return counted(events.dropLast(1), last.count, new, at)
        }
        // Suspended and back, it is the same streak.
        if (events.lastOrNull { it.count != null }?.takeIf { it.kind != StreakEvent.Kind.Ended }?.count == new) return events
        return addCounted(events, StreakEvent(at, StreakEvent.Kind.Counted, count = new))
    }

    /** Twitch paid its streak bonus of [points] (null: not known) at [at]. */
    fun kept(events: List<StreakEvent>, points: Long?, at: Long): List<StreakEvent> =
        addCounted(events, StreakEvent(at, StreakEvent.Kind.Counted, points = points))

    /** A count and the bonus for it become one event, whichever came first. */
    private fun addCounted(events: List<StreakEvent>, event: StreakEvent): List<StreakEvent> {
        val last = events.lastOrNull()
        val same = last != null && last.kind == StreakEvent.Kind.Counted &&
            (last.count == null) != (event.count == null) && (last.points == null || event.points == null) &&
            event.atMillis - last.atMillis in 0..(if (last.count == null) COUNT_AFTER_BONUS_MS else BONUS_AFTER_COUNT_MS)
        return if (same) events.dropLast(1) + last.copy(count = last.count ?: event.count, points = last.points ?: event.points) else events + event
    }

    /**
     * What Twitch's answer [read] after [session] adds: the stream was missed, or a missed one's streak was saved. Only
     * an answer read once the stream was surely over; each is noted once.
     */
    fun after(events: List<StreakEvent>, session: StreakSession, read: AfterStream): List<StreakEvent> {
        if (read.streamId !in session.streamIds || read.readAtMillis - session.lastSeenMillis < WatchStreaks.NEW_STREAK_GAP_MS) return events
        val last = events.lastOrNull()
        if (read.outcome == AfterStream.Outcome.Suspended && last?.kind == StreakEvent.Kind.Ended && last.atMillis >= session.lastSeenMillis) {
            return after(events.dropLast(1), session, read) // left out of Twitch's plain answer, not ended
        }
        val told = events.lastOrNull { it.kind != StreakEvent.Kind.Counted }
        return when (read.outcome) {
            AfterStream.Outcome.Suspended ->
                if (told != null && told.atMillis >= session.lastSeenMillis) events else events + StreakEvent(read.readAtMillis, StreakEvent.Kind.Missed, read.all)
            AfterStream.Outcome.Intact ->
                // A streak that starts over later is intact too, but shorter.
                if (told?.kind == StreakEvent.Kind.Missed && told.atMillis >= session.lastSeenMillis && read.active >= (told.count ?: 1)) {
                    events + StreakEvent(read.readAtMillis, StreakEvent.Kind.Saved, read.active)
                } else {
                    events
                }
            else -> events
        }
    }

    /**
     * What the records from before the history was kept still tell: the count, the one before it and the last bonus. The
     * bonus was a stream's, so it goes with the count when that was read about then.
     */
    fun fromRecords(count: CountState?, keptAtMillis: Long?): List<StreakEvent> {
        var events = emptyList<StreakEvent>()
        val prevAt = count?.prevReadAtMillis
        val prev = count?.prevCount?.takeIf { it > 0 && prevAt != null && prevAt > 0 }
        val keptFirst = keptAtMillis != null && (count == null || keptAtMillis < count.sinceMillis)
        if (prev != null && prevAt != null) events = counted(events, null, prev, prevAt)
        if (keptFirst && keptAtMillis != null) events = kept(events, null, keptAtMillis)
        if (count?.count != null && count.sinceMillis > 0) events = counted(events, prev, count.count, count.sinceMillis)
        if (!keptFirst && keptAtMillis != null) events = kept(events, null, keptAtMillis)
        return events.sortedBy { it.atMillis }
    }

    /** The longest of [events]. */
    fun best(events: List<StreakEvent>): Int? = events.mapNotNull { it.count }.maxOrNull()
}

/** What the Watch streaks window shows of one channel. [login] and [name] are null until they were looked up once. */
data class StreakRecord(
    val channelId: String,
    val login: String?,
    val name: String?,
    /** Twitch's last known count; null: none, or not known. */
    val count: Int?,
    /** The longest the app knows of, the current one included. */
    val best: Int?,
    /** When Twitch last told the count (0 included); null: never. */
    val readAtMillis: Long?,
    val keptAtMillis: Long?,
    /** This stream's status; null: nothing to tell, or not known whether the channel is live. */
    val status: StreakStatus?,
    /** Oldest first. */
    val events: List<StreakEvent>,
)
