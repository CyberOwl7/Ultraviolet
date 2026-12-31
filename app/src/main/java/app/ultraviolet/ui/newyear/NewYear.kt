package app.ultraviolet.ui.newyear

import java.time.Duration
import java.time.ZonedDateTime

/** When the New Year effect plays, from the phone's clock alone: nothing is stored, and a rotation goes on where it was. */
object NewYear {
    /** It plays for the year's first seconds. */
    const val LASTS_MS = 12_000L

    /** How far into the effect [now] is, or null outside of it. */
    fun elapsed(now: ZonedDateTime): Long? =
        Duration.between(start(now, now.year), now).toMillis().takeIf { it in 0 until LASTS_MS }

    /** How long until the next year starts; at least 1 ms, so waiting for it never spins. */
    fun untilNext(now: ZonedDateTime): Long =
        Duration.between(now, start(now, now.year + 1)).toMillis().coerceAtLeast(1)

    private fun start(now: ZonedDateTime, year: Int): ZonedDateTime =
        now.toLocalDate().withDayOfYear(1).withYear(year).atStartOfDay(now.zone)
}
