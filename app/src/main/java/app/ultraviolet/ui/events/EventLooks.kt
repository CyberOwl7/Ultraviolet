package app.ultraviolet.ui.events

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.twitch.events.CreatorGoal
import app.ultraviolet.twitch.events.EventStyle
import app.ultraviolet.twitch.events.Leaderboard
import app.ultraviolet.twitch.events.LevelReward
import app.ultraviolet.twitch.events.LocalText
import app.ultraviolet.ui.common.clock
import app.ultraviolet.ui.common.compactCount
import app.ultraviolet.ui.common.parseHexColor
import app.ultraviolet.ui.common.rememberCrossfadeImage
import app.ultraviolet.ui.theme.isDark
import coil3.compose.AsyncImage
import java.util.Locale

/** An event's colours, ready to draw. */
@Immutable
internal data class EventColors(val background: Brush, val text: Color, val accent: Color)

/** [style]'s colours, with the app's own for what it doesn't say (letters that can be read on its background). */
@Composable
internal fun eventColors(style: EventStyle): EventColors {
    val scheme = MaterialTheme.colorScheme
    return remember(style, scheme) {
        val from = style.background?.let(::parseHexColor) ?: return@remember EventColors(
            Brush.horizontalGradient(listOf(scheme.primaryContainer, scheme.surfaceContainerHigh)), scheme.onSurface, style.accent?.let(::parseHexColor) ?: scheme.primary,
        )
        val to = style.deep?.let(::parseHexColor) ?: from
        val text = style.text?.let(::parseHexColor) ?: if ((from.luminance() + to.luminance()) / 2 > 0.4f) Color.Black else Color.White
        EventColors(Brush.horizontalGradient(listOf(from, to)), text, style.accent?.let(::parseHexColor) ?: text)
    }
}

/** This colour, made lighter or darker where it couldn't be seen on the app's background. */
@Composable
internal fun Color.readable(): Color {
    val dark = MaterialTheme.colorScheme.isDark
    // Small text is written in these colours too: about 4.5 to 1 on a card.
    return remember(this, dark) {
        (0..10).map { lerp(this, if (dark) Color.White else Color.Black, it / 10f) }
            .first { if (dark) it.luminance() >= 0.27f else it.luminance() <= 0.14f }
    }
}

/** [text] in the app's language. */
@Composable
internal fun localText(text: LocalText): String {
    val tag = stringResource(R.string.language_tag)
    val phone = LocalConfiguration.current.locales
    return remember(text, tag, phone) { text.get(listOf(tag) + (0 until phone.size()).map { phone[it].toLanguageTag() }) }
}

/** "5 days, 3 hr", in the last day "3:12:09". */
@Composable
internal fun timeLeft(endsAtMillis: Long, nowMs: Long): String {
    val tag = stringResource(R.string.language_tag)
    val seconds = ((endsAtMillis - nowMs) / 1000).coerceAtLeast(0)
    if (seconds < 86_400) return clock(seconds)
    val days = seconds / 86_400
    val hours = seconds % 86_400 / 3_600
    return remember(tag, days, hours) {
        val measures = listOfNotNull(Measure(days, MeasureUnit.DAY), Measure(hours, MeasureUnit.HOUR).takeIf { hours > 0 && days < 7 })
        MeasureFormat.getInstance(Locale.forLanguageTag(tag), MeasureFormat.FormatWidth.SHORT).formatMeasures(*measures.toTypedArray())
    }
}

@StringRes
internal fun boardTitle(kind: Leaderboard.Kind): Int = when (kind) {
    Leaderboard.Kind.Gifts -> R.string.events_board_gifts
    Leaderboard.Kind.Bits -> R.string.events_board_bits
    Leaderboard.Kind.Clips -> R.string.events_board_clips
}

@StringRes
internal fun periodTitle(period: Leaderboard.Period): Int? = when (period) {
    Leaderboard.Period.Day -> R.string.events_period_day
    Leaderboard.Period.Week -> R.string.events_period_week
    Leaderboard.Period.Month -> R.string.events_period_month
    Leaderboard.Period.AllTime -> R.string.events_period_all
    Leaderboard.Period.Unknown -> null
}

/** "7 subs", "1.5K Bits". */
@Composable
internal fun boardScore(kind: Leaderboard.Kind, score: Long): String = pluralStringResource(
    when (kind) {
        Leaderboard.Kind.Gifts -> R.plurals.events_subs
        Leaderboard.Kind.Bits -> R.plurals.events_bits
        Leaderboard.Kind.Clips -> R.plurals.events_views
    },
    score.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), compactCount(score),
)

@StringRes
internal fun goalTitle(type: String): Int = when (type) {
    "FOLLOWERS" -> R.string.events_goal_followers
    "SUBS" -> R.string.events_goal_subs
    "SUB_POINTS" -> R.string.events_goal_sub_points
    "NEW_SUBS", "NEW_SUB_POINTS" -> R.string.events_goal_new_subs
    "NEW_BITS", "NEW_CHEERERS" -> R.string.events_goal_bits
    else -> R.string.events_goal_other
}

@Composable
internal fun goalProgress(goal: CreatorGoal): String =
    stringResource(if (goal.reached) R.string.events_goal_reached else R.string.events_goal_progress, compactCount(goal.current), compactCount(goal.target))

/** The pictures of what can be won, with their names under them. */
@Composable
internal fun RewardRow(rewards: List<LevelReward>, modifier: Modifier = Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        rewards.forEach { r ->
            Column(Modifier.width(76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                AsyncImage(
                    rememberCrossfadeImage(r.imageUrl), null,
                    Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.small).padding(6.dp),
                )
                Text(r.name, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
