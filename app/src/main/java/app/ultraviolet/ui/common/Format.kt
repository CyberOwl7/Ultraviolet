package app.ultraviolet.ui.common

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.text.format.DateUtils
import androidx.compose.ui.graphics.Color
import app.ultraviolet.language.AppTexts
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

/** 1234 -> "1.2K", 1_500_000 -> "1.5M"; other languages shorten numbers their own way. */
fun compactCount(n: Int): String = AppTexts.compact(n) ?: when {
    n >= 1_000_000 -> String.format(Locale.getDefault(), "%.1fM", n / 1_000_000.0)
    n >= 10_000 -> "${n / 1000}K"
    n >= 1_000 -> String.format(Locale.getDefault(), "%.1fK", n / 1000.0)
    else -> n.toString()
}

/** [compactCount] for a Long, clamped to [Int.MAX_VALUE]. */
fun compactCount(n: Long): String = compactCount(n.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

/** How long a stream has been live, e.g. "3:07" (hours:minutes). Empty if [startedAt] can't be read. */
fun uptime(startedAt: String, now: Instant = Instant.now()): String = runCatching {
    val d = Duration.between(Instant.parse(startedAt), now)
    "%d:%02d".format(d.toHours(), d.toMinutes() % 60)
}.getOrDefault("")

/** An RFC 3339 time from Twitch as epoch millis; null if blank or unreadable. */
fun epochMillis(rfc3339: String?): Long? =
    rfc3339?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

/** "5 minutes ago" for an RFC 3339 time from Twitch; empty if it can't be read. */
fun relativeTime(rfc3339: String?, now: Long = System.currentTimeMillis()): String =
    epochMillis(rfc3339)?.let { relativeTime(it, now) }.orEmpty()

/** "5 min. ago", "in 2 hr.", "now" (the phone's own words for it would be "0 min. ago"). */
fun relativeTime(millis: Long, now: Long = System.currentTimeMillis()): String =
    if (abs(now - millis) < DateUtils.MINUTE_IN_MILLIS) RelativeDateTimeFormatter.getInstance().format(Direction.PLAIN, AbsoluteUnit.NOW)
    else DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** 75 -> "1:15", 3725 -> "1:02:05". Negative counts as 0. */
fun clock(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    return if (s >= 3600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
    } else {
        String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }
}

/** "#1E90FF" (or without the "#") -> that colour, opaque; null unless it's six hex digits. */
fun parseHexColor(hex: String): Color? {
    val digits = hex.removePrefix("#")
    if (digits.length != 6) return null
    return digits.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
}
