package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.ui.home.streakColor
import app.ultraviolet.ui.home.streakText

private val Flame = Color(0xFFFF7A3D)

/**
 * The watch streak under the player as one chip: the same status and colours as the Following page (green kept,
 * amber not confirmed / saving, red at risk / missed), with the count. Tap: [StreakSheet].
 */
@Composable
internal fun StreakChip(status: StreakStatus, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val color = streakColor(status)
    val text = streakText(status)
    val description = stringResource(R.string.streak_chip_description, text)
    Row(
        modifier
            .heightIn(min = 36.dp)
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .clickable(onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The watch streak in detail: count, this stream's status and why, the two lists (switches, labelled), and Share
 * when Twitch offers it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StreakSheet(
    points: PointsUi,
    onReminder: (Boolean) -> Unit,
    onLurkList: (Boolean) -> Unit,
    onShare: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val status = points.status
    val count = status?.count ?: points.streak?.count
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(28.dp), tint = Flame)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(stringResource(R.string.streak_sheet_title), style = MaterialTheme.typography.titleMedium)
                    if (count != null) {
                        Text(pluralStringResource(R.plurals.streak_sheet_count, count, count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (status != null) StreakChip(status, onClick = {})
            val explain = when {
                points.streaksOff -> stringResource(R.string.streak_off)
                status is StreakStatus.Kept -> points.streak?.keptAtMillis
                    ?.let { stringResource(R.string.streak_sheet_kept_at, AppDateTime.time(context, it)) }
                    ?: stringResource(R.string.streak_sheet_kept)
                status is StreakStatus.Unconfirmed -> stringResource(R.string.streak_sheet_unconfirmed)
                status is StreakStatus.AtRisk -> stringResource(R.string.streak_sheet_at_risk)
                status is StreakStatus.Missed -> stringResource(R.string.streak_sheet_missed, AppDateTime.time(context, status.deadlineMillis))
                status is StreakStatus.Saving -> stringResource(R.string.streak_sheet_saving, AppDateTime.time(context, status.deadlineMillis))
                else -> stringResource(R.string.streak_sheet_unknown)
            }
            Text(explain, style = MaterialTheme.typography.bodyMedium)
            if (onShare != null) {
                FilledTonalButton(onClick = onShare) {
                    Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(16.dp), tint = Flame)
                    Text(" " + stringResource(R.string.streak_share_button))
                }
            }
            ListSwitch(stringResource(R.string.streak_sheet_list), stringResource(R.string.streak_sheet_list_summary), points.streakReminder, onReminder)
            ListSwitch(stringResource(R.string.streak_sheet_lurk), stringResource(R.string.streak_sheet_lurk_summary), points.lurkListed, onLurkList)
            Text(stringResource(R.string.streak_sheet_source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ListSwitch(title: String, summary: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onChange(!on) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = on, onCheckedChange = onChange)
    }
}
