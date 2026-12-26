package app.ultraviolet.ui.streaks

import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.streaks.StreakEvent
import app.ultraviolet.streaks.StreakRecord
import app.ultraviolet.streaks.StreakStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The parts of the window's list, in this order. */
internal enum class StreakGroup(@StringRes val title: Int) {
    /** The streak ends unless something is watched. */
    ToWatch(R.string.streaks_group_to_watch),
    /** Watched, or saved, in the last stream. */
    Safe(R.string.streaks_group_safe),
    /** Nothing to do until the next stream. */
    Waiting(R.string.streaks_group_waiting),
    None(R.string.streaks_group_none);

    companion object {
        fun of(r: StreakRecord): StreakGroup = when (r.status) {
            is StreakStatus.AtRisk, is StreakStatus.Missed -> ToWatch
            is StreakStatus.Kept, is StreakStatus.Unconfirmed, is StreakStatus.Saving -> Safe
            null -> if (r.count != null) Waiting else None
        }

        /** The groups that have channels, each with the longest streaks first. */
        fun list(records: List<StreakRecord>): List<Pair<StreakGroup, List<StreakRecord>>> {
            val byGroup = records.groupBy(::of)
            return entries.mapNotNull { g ->
                byGroup[g]?.let { list -> g to list.sortedWith(compareByDescending<StreakRecord> { it.count ?: 0 }.thenByDescending { it.best ?: 0 }.thenBy { it.name?.lowercase() }) }
            }
        }
    }
}

/** One line of the history: an event in a channel, and the count before it. */
internal data class HistoryLine(val record: StreakRecord, val index: Int) {
    val event: StreakEvent get() = record.events[index]

    val text: HistoryText get() {
        val before = record.events.subList(0, index).lastOrNull { it.count != null }
        val count = event.count
        return when (event.kind) {
            StreakEvent.Kind.Missed -> HistoryText.Missed
            StreakEvent.Kind.Saved -> HistoryText.Saved
            StreakEvent.Kind.Ended -> HistoryText.Ended
            StreakEvent.Kind.Counted -> when {
                count == null -> HistoryText.Kept
                before != null && (before.kind == StreakEvent.Kind.Ended || count < (before.count ?: 0)) -> HistoryText.Started
                else -> HistoryText.Reached
            }
        }
    }
}

internal enum class HistoryText { Reached, Started, Kept, Missed, Saved, Ended }

/** Everything that happened, newest first, by day. */
internal fun historyByDay(records: List<StreakRecord>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, List<HistoryLine>>> =
    records.flatMap { r -> r.events.indices.map { HistoryLine(r, it) } }
        .sortedByDescending { it.event.atMillis }
        .groupBy { Instant.ofEpochMilli(it.event.atMillis).atZone(zone).toLocalDate() }
        .toList()

/** The counts as they went, for the little chart: a streak that ended is a 0. */
internal fun countsOverTime(events: List<StreakEvent>, max: Int): List<Int> = events.mapNotNull {
    when (it.kind) {
        StreakEvent.Kind.Counted -> it.count
        StreakEvent.Kind.Ended -> 0
        else -> null
    }
}.takeLast(max)
