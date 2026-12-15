package app.ultraviolet.ui.common

import androidx.compose.ui.graphics.Color
import java.time.Duration
import java.time.Instant
import java.util.Locale

/** 1234 -> "1.2K", 1_500_000 -> "1.5M". */
fun compactCount(n: Int): String = when {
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
