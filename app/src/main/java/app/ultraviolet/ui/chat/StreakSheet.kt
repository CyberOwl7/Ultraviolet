package app.ultraviolet.ui.chat

import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.scale
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.ui.common.Motion
import app.ultraviolet.ui.common.SwitchLine
import app.ultraviolet.ui.streaks.WatchStreaksDialog
import app.ultraviolet.ui.theme.Flame
import kotlinx.coroutines.delay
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
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.settings.AppDateTime
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.ui.home.streakColor
import app.ultraviolet.ui.home.streakText

/**
 * The watch streak under the player as one chip: the same status and colours as the Following page (green kept,
 * amber not confirmed / saving, red at risk / missed), with the count. Tap: [StreakSheet].
 */
@Composable
internal fun StreakChip(
    status: StreakStatus,
    /** Null: just the status (in the sheet itself). */
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Minutes watched here this stream toward Twitch's watch (0..1), drawn as a ring; null: the plain dot. */
    progress: Float? = null,
    /** Twitch just confirmed the streak: a flame pops in and "Streak kept" shows for a moment. */
    celebrate: Boolean = false,
    /** Twitch offers to share the streak: a small dot on the chip says there's something to do in the sheet. */
    shareDot: Boolean = false,
) {
    val color = streakColor(status)
    val text = streakText(status)
    val description = stringResource(R.string.streak_chip_description, text)
    val style = MaterialTheme.typography.labelMedium
    val full = if (celebrate) stringResource(R.string.streak_chip_kept_now, text) else text
    // Where the words don't fit, the count alone (its color says the rest) instead of a cut-off "🔥4 …".
    val short = status.count?.let { stringResource(R.string.streak_count_short, it) }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val fullWidth = remember(full, style, density) { with(density) { measurer.measure(full, style, maxLines = 1).size.width.toDp() } }
    BoxWithConstraints(modifier) {
    val fits = fullWidth + CHIP_CHROME + (if (shareDot) CHIP_DOT else 0.dp) <= maxWidth
    Row(
        Modifier
            .heightIn(min = 36.dp)
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.16f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            celebrate -> {
                // A short pop (none with animations off: the flame is just there).
                val context = LocalContext.current
                val scale = remember { Animatable(if (Motion.animationsOff(context)) 1f else 0.3f) }
                LaunchedEffect(Unit) { scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy)) }
                Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(16.dp).scale(scale.value), tint = Flame)
            }
            progress != null -> CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.size(12.dp),
                color = color,
                trackColor = color.copy(alpha = 0.25f),
                strokeWidth = 2.dp,
            )
            else -> Box(Modifier.size(8.dp).clip(CircleShape).background(color))
        }
        Spacer(Modifier.width(6.dp))
        Text(
            if (fits || short == null) full else short,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (shareDot) {
            Spacer(Modifier.width(6.dp))
            Box(Modifier.size(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
        }
    }
    }
}

/** The chip's sides, its flame, ring or dot and the space after it: what its words leave free. */
private val CHIP_CHROME = 38.dp
/** The share dot and the space before it. */
private val CHIP_DOT = 12.dp

/**
 * The streak chip as the player shows it (bar under it, or over the video in landscape): a ring for the minutes
 * watched here while the stream isn't counted yet, and a short "kept" moment when Twitch confirms it on screen.
 */
@Composable
internal fun LiveStreakChip(
    status: StreakStatus,
    playingSinceMillis: Long?,
    shareOffered: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // The ring moves every 15 s while it matters (not kept, playing here).
    val counting = playingSinceMillis != null && (status is StreakStatus.AtRisk || status is StreakStatus.Unconfirmed)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(counting) {
        while (counting) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    val progress = if (counting && playingSinceMillis != null) {
        if (status is StreakStatus.Unconfirmed) 1f
        else ((now - playingSinceMillis).toFloat() / WatchStreaks.WATCHED_AFTER_MS).coerceIn(0f, 1f)
    } else null
    // Kept while this chip is on screen (not when it opens already kept): celebrate for a few seconds.
    val kept = status is StreakStatus.Kept
    var wasKept by remember { mutableStateOf(kept) }
    var celebrate by remember { mutableStateOf(false) }
    LaunchedEffect(kept) {
        celebrate = kept && !wasKept
        wasKept = kept
        if (celebrate) {
            delay(CELEBRATE_MS)
            celebrate = false
        }
    }
    StreakChip(status, onClick, modifier, progress = progress, celebrate = celebrate, shareDot = shareOffered)
}

private const val CELEBRATE_MS = 4_000L

/** What a [status] means, in a sentence or two; [keptAtMillis]: when Twitch last paid the streak bonus there. */
@Composable
internal fun streakExplanation(status: StreakStatus?, keptAtMillis: Long?): String {
    val context = LocalContext.current
    return when (status) {
        is StreakStatus.Kept -> keptAtMillis
            ?.let { stringResource(R.string.streak_sheet_kept_at, AppDateTime.time(context, it)) }
            ?: stringResource(R.string.streak_sheet_kept)
        is StreakStatus.Unconfirmed -> stringResource(R.string.streak_sheet_unconfirmed)
        is StreakStatus.AtRisk -> stringResource(R.string.streak_sheet_at_risk)
        is StreakStatus.Missed -> stringResource(R.string.streak_sheet_missed, AppDateTime.time(context, status.deadlineMillis))
        is StreakStatus.Saving -> stringResource(R.string.streak_sheet_saving, AppDateTime.time(context, status.deadlineMillis))
        null -> stringResource(R.string.streak_sheet_unknown)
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
    /** For its history; null while the channel isn't looked up yet. */
    channelId: String?,
    onReminder: (Boolean) -> Unit,
    onLurkList: (Boolean) -> Unit,
    onShare: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val status = points.status
    var showHistory by rememberSaveable { mutableStateOf(false) }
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
            if (status != null) StreakChip(status, onClick = null)
            val explain = if (points.streaksOff) stringResource(R.string.streak_off) else streakExplanation(status, points.streak?.keptAtMillis)
            Text(explain, style = MaterialTheme.typography.bodyMedium)
            if (onShare != null) {
                FilledTonalButton(onClick = onShare) {
                    Icon(Icons.Default.LocalFireDepartment, null, Modifier.size(16.dp), tint = Flame)
                    Text(" " + stringResource(R.string.streak_share_button))
                }
            }
            if (channelId != null) {
                TextButton(onClick = { showHistory = true }) {
                    Icon(Icons.Default.History, null, Modifier.size(18.dp))
                    Text(" " + stringResource(R.string.streaks_open))
                }
            }
            SwitchLine(stringResource(R.string.streak_sheet_list), points.streakReminder, onReminder, summary = stringResource(R.string.streak_sheet_list_summary))
            SwitchLine(stringResource(R.string.streak_sheet_lurk), points.lurkListed, onLurkList, summary = stringResource(R.string.streak_sheet_lurk_summary))
            Text(stringResource(R.string.streak_sheet_source), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            Spacer(Modifier.height(16.dp))
        }
    }
    // After the sheet, to open over it.
    if (showHistory) WatchStreaksDialog(onDismiss = { showHistory = false }, channelId = channelId, onLeave = { showHistory = false; onDismiss() })
}
