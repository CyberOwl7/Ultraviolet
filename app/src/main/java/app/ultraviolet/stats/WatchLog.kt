package app.ultraviolet.stats

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * What was watched in the app, per day (the phone's time zone): seconds any stream played ([Day.total], counted
 * once however many played together) and seconds per channel, with the channel's name and the category it was last
 * seen in that day. Kept on the phone only (WatchTime).
 */
@Serializable
data class WatchLog(val days: Map<String, Day> = emptyMap()) {
    @Serializable
    data class Day(
        @SerialName("t") val total: Long = 0,
        @SerialName("c") val channels: Map<String, Entry> = emptyMap(),
    )

    @Serializable
    data class Entry(
        @SerialName("s") val seconds: Long = 0,
        @SerialName("n") val name: String = "",
        @SerialName("g") val game: String = "",
        @SerialName("gi") val gameId: String = "",
    )

    /** [seconds] more on [day]: [total] once, and each of [channels] (login -> what it was then). */
    fun add(day: LocalDate, seconds: Long, channels: Map<String, Seen>): WatchLog {
        if (channels.isEmpty()) return this
        val key = day.toString()
        val old = days[key] ?: Day()
        val merged = old.channels.toMutableMap()
        channels.forEach { (login, seen) ->
            val e = merged[login] ?: Entry()
            merged[login] = Entry(
                seconds = e.seconds + seconds,
                name = seen.name.ifBlank { e.name },
                game = seen.game.ifBlank { e.game },
                gameId = seen.gameId.ifBlank { e.gameId },
            )
        }
        return copy(days = days + (key to Day(old.total + seconds, merged)))
    }

    /** The newest [keep] days there are. Not those since a date: a phone with a wrong clock would drop everything. */
    fun trimmed(keep: Int): WatchLog =
        if (days.size <= keep) this else copy(days = days.entries.sortedByDescending { it.key }.take(keep).associate { it.toPair() })

    /** What a channel was when counted. */
    data class Seen(val name: String = "", val game: String = "", val gameId: String = "")

    companion object {
        fun parse(day: String): LocalDate? = runCatching { LocalDate.parse(day) }.getOrNull()
    }
}

/** A summary of [WatchLog] over some days: for the stats screen, the recap and recommendations. */
data class WatchSummary(
    val totalSeconds: Long,
    val daysWatched: Int,
    /** Login, name, seconds: most watched first. */
    val channels: List<ChannelTime>,
    /** Category ID, name, seconds: most watched first (categories with no ID known left out). */
    val categories: List<CategoryTime>,
    /** The most days in a row with something watched, within the range. */
    val longestRun: Int,
    /** Seconds per day of the week (Monday first). */
    val byWeekday: List<Long>,
) {
    data class ChannelTime(val login: String, val name: String, val seconds: Long)
    data class CategoryTime(val id: String, val name: String, val seconds: Long)

    companion object {
        /** [log] from [from] to [to], both days included. */
        fun of(log: WatchLog, from: LocalDate, to: LocalDate): WatchSummary {
            val inRange = log.days.mapNotNull { (k, d) -> WatchLog.parse(k)?.takeIf { !it.isBefore(from) && !it.isAfter(to) }?.let { it to d } }
                .filter { it.second.total > 0 }
                .sortedBy { it.first }
            val channels = HashMap<String, ChannelTime>()
            val categories = HashMap<String, CategoryTime>()
            val weekday = LongArray(7)
            inRange.forEach { (date, d) ->
                weekday[date.dayOfWeek.value - DayOfWeek.MONDAY.value] += d.total
                d.channels.forEach { (login, e) ->
                    val c = channels[login]
                    channels[login] = ChannelTime(login, e.name.ifBlank { c?.name ?: login }, (c?.seconds ?: 0) + e.seconds)
                    if (e.gameId.isNotBlank()) {
                        val g = categories[e.gameId]
                        categories[e.gameId] = CategoryTime(e.gameId, e.game.ifBlank { g?.name.orEmpty() }, (g?.seconds ?: 0) + e.seconds)
                    }
                }
            }
            var longest = 0
            var run = 0
            var previous: LocalDate? = null
            inRange.forEach { (date, _) ->
                run = if (previous?.plusDays(1) == date) run + 1 else 1
                longest = maxOf(longest, run)
                previous = date
            }
            return WatchSummary(
                totalSeconds = inRange.sumOf { it.second.total },
                daysWatched = inRange.size,
                channels = channels.values.sortedByDescending { it.seconds },
                categories = categories.values.sortedByDescending { it.seconds },
                longestRun = longest,
                byWeekday = weekday.toList(),
            )
        }
    }
}
