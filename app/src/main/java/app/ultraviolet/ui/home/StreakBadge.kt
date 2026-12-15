package app.ultraviolet.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.streaks.StreakStatus

/**
 * How a watch streak status reads on the Following page: only "kept" is Twitch's word; "not confirmed" is the app's
 * own record, "at risk" and "missed" say what is still to do. With the count when it is known.
 */
@Composable
internal fun streakText(status: StreakStatus): String {
    val label = when (status) {
        is StreakStatus.Kept -> stringResource(R.string.streak_status_kept)
        is StreakStatus.Unconfirmed -> stringResource(R.string.streak_status_unconfirmed)
        is StreakStatus.AtRisk -> stringResource(R.string.streak_status_at_risk)
        is StreakStatus.Missed -> stringResource(R.string.streak_status_missed, deadline(status.deadlineMillis))
        is StreakStatus.Saving -> stringResource(R.string.streak_status_saving)
    }
    return status.count?.let { stringResource(R.string.streak_status_count, it, label) } ?: label
}

@Composable
private fun deadline(ms: Long): String = app.ultraviolet.settings.AppDateTime.time(LocalContext.current, ms)

/** Green: safe (Twitch said so); amber: probably, not proven; red: the streak ends unless something is done. */
internal fun streakColor(status: StreakStatus): Color = when (status) {
    is StreakStatus.Kept -> Color(0xFF2E7D32)
    is StreakStatus.Unconfirmed, is StreakStatus.Saving -> Color(0xFFB26A00)
    is StreakStatus.AtRisk, is StreakStatus.Missed -> Color(0xFFC62828)
}
