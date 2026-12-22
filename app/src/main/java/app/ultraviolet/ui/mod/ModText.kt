package app.ultraviolet.ui.mod

import android.content.Context
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.text.format.DateUtils
import androidx.annotation.StringRes
import app.ultraviolet.R
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.ModEvent
import java.time.Instant
import app.ultraviolet.ui.common.epochMillis
import kotlin.math.abs

/**
 * A text for the user that view models can build without holding a Context (resolved in the UI with
 * [resolve]): a string resource with arguments, or a moderation error to explain.
 */
sealed interface ModText {
    data class Res(@StringRes val id: Int, val args: List<Any> = emptyList()) : ModText
    /** "[prefix]: explanation of [error]" when [prefix] is set. */
    data class Error(val error: ModError, @StringRes val prefix: Int? = null, val prefixArgs: List<Any> = emptyList()) : ModText
    data class Duration(val seconds: Int) : ModText

    fun resolve(context: Context): String = when (this) {
        is Res -> context.getString(id, *args.map { if (it is ModText) it.resolve(context) else it }.toTypedArray())
        is Error -> {
            val text = describe(context, error)
            if (prefix == null) text else context.getString(R.string.mod_error_with_context, context.getString(prefix, *prefixArgs.toTypedArray()), text)
        }
        is Duration -> formatDuration(context, seconds)
    }
}

/** One clear sentence for a failed moderation call, with Twitch's own words where they help. */
fun describe(context: Context, error: ModError): String = when (error) {
    is ModError.NoPermission -> context.getString(R.string.mod_error_permission)
    is ModError.Protected -> context.getString(R.string.mod_error_protected)
    is ModError.AlreadyBanned -> context.getString(R.string.mod_error_already_banned)
    is ModError.NotBanned -> context.getString(R.string.mod_error_not_banned)
    is ModError.Busy -> context.getString(R.string.mod_error_busy)
    is ModError.RateLimited -> context.getString(R.string.mod_error_rate_limited)
    is ModError.Gone -> context.getString(R.string.mod_error_gone)
    is ModError.TextRejected -> context.getString(R.string.mod_error_text_rejected)
    is ModError.Network -> context.getString(R.string.mod_error_network, error.detail)
    is ModError.Other -> context.getString(R.string.mod_error_other, error.detail)
}

/** "10 minutes", "1 hour 30 minutes", "2 weeks": the largest two units of [seconds]. */
fun formatDuration(context: Context, seconds: Int): String {
    val units = listOf(
        604_800 to R.plurals.mod_weeks,
        86_400 to R.plurals.mod_days,
        3_600 to R.plurals.mod_hours,
        60 to R.plurals.mod_minutes,
        1 to R.plurals.mod_seconds,
    )
    var rest = seconds.coerceAtLeast(0)
    val parts = mutableListOf<String>()
    for ((size, plural) in units) {
        val n = rest / size
        if (n > 0) {
            parts += context.resources.getQuantityString(plural, n, n)
            rest -= n * size
        }
        if (parts.size == 2) break
    }
    return parts.ifEmpty { listOf(context.resources.getQuantityString(R.plurals.mod_seconds, 0, 0)) }.joinToString(" ")
}

/** "5 minutes ago" for an RFC 3339 time from Twitch; empty if it can't be read. */
fun relativeTime(rfc3339: String?, now: Long = System.currentTimeMillis()): String =
    epochMillis(rfc3339)
        ?.let { relativeTime(it, now) }.orEmpty()

/** "5 min. ago", "in 2 hr.", "now" (the phone's own words for it would be "0 min. ago"). */
fun relativeTime(millis: Long, now: Long = System.currentTimeMillis()): String =
    if (abs(now - millis) < DateUtils.MINUTE_IN_MILLIS) RelativeDateTimeFormatter.getInstance().format(Direction.PLAIN, AbsoluteUnit.NOW)
    else DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** How long ago [rfc3339] was, as "3 years", "5 days" (for account and follow age); null if unreadable. */
fun ageOf(context: Context, rfc3339: String, now: Long = System.currentTimeMillis()): String? {
    val then = epochMillis(rfc3339) ?: return null
    val days = ((now - then) / DateUtils.DAY_IN_MILLIS).toInt().coerceAtLeast(0)
    return when {
        days >= 365 -> context.resources.getQuantityString(R.plurals.mod_years, days / 365, days / 365)
        days >= 60 -> context.resources.getQuantityString(R.plurals.mod_months, days / 30, days / 30)
        days >= 1 -> context.resources.getQuantityString(R.plurals.mod_days, days, days)
        else -> {
            val hours = ((now - then) / DateUtils.HOUR_IN_MILLIS).toInt().coerceAtLeast(0)
            context.resources.getQuantityString(R.plurals.mod_hours, hours, hours)
        }
    }
}

/**
 * The user card's "Last live" line: "Live now", "Last live 28 Nov 2026 (3 days ago)", or null (loading, never live,
 * or Twitch didn't say: no line).
 */
fun lastLiveText(context: Context, l: app.ultraviolet.twitch.publicapi.ViewerGql.LastLive?): String? {
    if (l == null) return null
    if (l.liveNow) return context.getString(R.string.card_live_now)
    val at = l.startedAt ?: return null
    val millis = epochMillis(at) ?: return null
    return context.getString(R.string.card_last_live, app.ultraviolet.settings.AppDateTime.date(millis), ageOf(context, at).orEmpty())
}

/** One mod-log line, e.g. "mod_a timed out viewer for 10 minutes: spam". */
fun describeAction(context: Context, a: ModEvent.Action): String {
    val mod = a.moderator.display
    val target = a.target?.display.orEmpty()
    val base = a.action.removePrefix("shared_chat_")
    val line = when (base) {
        "ban" -> context.getString(R.string.mod_log_ban, mod, target)
        "timeout" -> {
            val seconds = a.expiresAt?.let { runCatching { Instant.parse(it).epochSecond }.getOrNull() }
                ?.let { end -> runCatching { (end - Instant.parse(a.timestamp).epochSecond).toInt() }.getOrNull() }
            if (seconds != null && seconds > 0) {
                context.getString(R.string.mod_log_timeout_for, mod, target, formatDuration(context, seconds))
            } else {
                context.getString(R.string.mod_log_timeout, mod, target)
            }
        }
        "unban" -> context.getString(R.string.mod_log_unban, mod, target)
        "untimeout" -> context.getString(R.string.mod_log_untimeout, mod, target)
        "delete" -> context.getString(R.string.mod_log_delete, mod, target, a.messageText.orEmpty())
        "warn" -> context.getString(R.string.mod_log_warn, mod, target)
        "clear" -> context.getString(R.string.mod_log_clear, mod)
        "slow" -> context.getString(R.string.mod_log_slow, mod, a.slowSeconds ?: 0)
        "slowoff" -> context.getString(R.string.mod_log_slowoff, mod)
        "followers" -> context.getString(R.string.mod_log_followers, mod, formatDuration(context, (a.followMinutes ?: 0) * 60))
        "followersoff" -> context.getString(R.string.mod_log_followersoff, mod)
        "subscribers" -> context.getString(R.string.mod_log_subscribers, mod)
        "subscribersoff" -> context.getString(R.string.mod_log_subscribersoff, mod)
        "emoteonly" -> context.getString(R.string.mod_log_emoteonly, mod)
        "emoteonlyoff" -> context.getString(R.string.mod_log_emoteonlyoff, mod)
        "uniquechat" -> context.getString(R.string.mod_log_uniquechat, mod)
        "uniquechatoff" -> context.getString(R.string.mod_log_uniquechatoff, mod)
        "vip" -> context.getString(R.string.mod_log_vip, mod, target)
        "unvip" -> context.getString(R.string.mod_log_unvip, mod, target)
        "mod" -> context.getString(R.string.mod_log_mod, mod, target)
        "unmod" -> context.getString(R.string.mod_log_unmod, mod, target)
        "raid" -> context.getString(R.string.mod_log_raid, mod, target)
        "unraid" -> context.getString(R.string.mod_log_unraid, mod)
        "add_blocked_term" -> context.getString(R.string.mod_log_blocked_add, mod, a.terms.joinToString(", "))
        "remove_blocked_term" -> context.getString(R.string.mod_log_blocked_remove, mod, a.terms.joinToString(", "))
        "add_permitted_term" -> context.getString(R.string.mod_log_permitted_add, mod, a.terms.joinToString(", "))
        "remove_permitted_term" -> context.getString(R.string.mod_log_permitted_remove, mod, a.terms.joinToString(", "))
        "approve_unban_request" -> context.getString(R.string.mod_log_unban_request_approved, mod, target)
        "deny_unban_request" -> context.getString(R.string.mod_log_unban_request_denied, mod, target)
        else -> context.getString(R.string.mod_log_other, mod, a.action)
    }
    val reason = (a.reason ?: a.moderatorMessage)?.takeIf { it.isNotBlank() }
    val withReason = if (reason != null) context.getString(R.string.mod_log_with_reason, line, reason) else line
    return a.sourceChannelLogin?.let { context.getString(R.string.mod_log_shared, withReason, it) } ?: withReason
}
