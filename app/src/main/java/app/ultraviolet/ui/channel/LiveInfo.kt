package app.ultraviolet.ui.channel

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.playback.LiveStats
import app.ultraviolet.twitch.playback.CatchUpState
import app.ultraviolet.twitch.playback.VariantRestriction
import java.util.Locale

/**
 * The boxes under the player (portrait) or above chat (landscape): latency, how far behind the target, the
 * catch-up speed, the buffer and the quality. Tap for details. Kept out of the video so the player stays clean.
 */
@Composable
fun LiveInfoBoxes(stats: LiveStats?, onJumpToLive: () -> Unit, modifier: Modifier = Modifier) {
    var details by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable { details = !details }.padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        // With large text or narrow boxes (landscape, beside chat) the texts may not fit: boxFit decides, from the
        // longest each box can show, two lines for the second lines and slightly smaller text, the same for every box
        // and every moment, so the boxes don't change size as the texts change.
        BoxWithConstraints {
            val fit = boxFit(maxWidth)
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(BOX_GAP)) {
                val latency = stats?.latencyMs
                InfoBox(
                    stringResource(R.string.info_latency),
                    latency?.let { LiveInfoText.seconds(it) } ?: DASH,
                    color = latency?.let { latencyColor(it) },
                    fit = fit,
                    modifier = Modifier.weight(1f),
                )
                InfoBox(
                    stringResource(R.string.info_behind),
                    stats?.behindTargetMs?.let { LiveInfoText.signedSeconds(it) } ?: DASH,
                    sub = stats?.let { targetSubtitle(it.target, it.targetMs) },
                    fit = fit,
                    modifier = Modifier.weight(1f),
                )
                InfoBox(
                    stringResource(R.string.info_speed),
                    stats?.let { LiveInfoText.speed(it.speed) } ?: DASH,
                    // While the speed glides, where it's heading; otherwise what it's doing.
                    sub = stats?.let {
                        if (LiveInfoText.speed(it.desiredSpeed) != LiveInfoText.speed(it.speed)) {
                            stringResource(R.string.info_speed_heading, LiveInfoText.speed(it.desiredSpeed))
                        } else {
                            stringResource(stateLabel(it.state))
                        }
                    },
                    color = stats?.let {
                        when {
                            it.speed > 1f -> MaterialTheme.colorScheme.primary
                            it.speed < 1f -> MaterialTheme.colorScheme.tertiary
                            else -> null
                        }
                    },
                    // How much of the catch-up range is in use (or how far it slowed down to refill the buffer).
                    gauge = stats?.let { LiveInfoText.speedGauge(it.speed, it.maxSpeed) },
                    fit = fit,
                    modifier = Modifier.weight(1f),
                )
                InfoBox(
                    stringResource(R.string.info_buffer),
                    stats?.let { LiveInfoText.seconds(it.bufferMs) } ?: DASH,
                    fit = fit,
                    modifier = Modifier.weight(1f),
                )
                InfoBox(
                    stringResource(R.string.info_quality),
                    stats?.let { qualityName(it) } ?: DASH,
                    sub = stats?.bitrate?.let { LiveInfoText.bitrate(it) },
                    fit = fit,
                    modifier = Modifier.weight(QUALITY_WEIGHT),
                )
            }
        }
        if (stats != null && stats.lowLatency && stats.channelLowLatency == false) {
            Text(
                stringResource(R.string.info_channel_not_low_latency),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        stats?.target?.let { LatencyTargetNote(it) }
        stats?.frameDrops?.let { FrameDropNote(it) }
        val behind = stats?.behindTargetMs ?: 0
        if (stats != null && (behind > JUMP_OFFER_MS || stats.state == CatchUpState.FarBehind)) {
            AssistChip(
                onClick = onJumpToLive,
                label = { Text(stringResource(R.string.info_jump_to_live)) },
                leadingIcon = { Icon(Icons.Default.FastForward, null, Modifier.size(AssistChipDefaults.IconSize)) },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        AnimatedVisibility(details && stats != null) {
            if (stats != null) {
                Text(
                    listOfNotNull(
                        stats.bandwidth?.let { stringResource(R.string.info_connection, LiveInfoText.bitrate(it)) },
                        stringResource(R.string.info_dropped_frames, stats.droppedFrames),
                        stringResource(R.string.info_stalls, stats.stalls),
                        stringResource(R.string.info_data, LiveInfoText.bytes(stats.bytesLoaded)),
                        stats.clockCorrectionMs?.let { stringResource(R.string.info_clock, LiveInfoText.signedSeconds(it)) },
                        stringResource(if (stats.prefetch) R.string.info_prefetch_on else R.string.info_prefetch_off),
                    ).joinToString("  ·  "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun InfoBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    /** Lines and text sizes that fit this row (see boxFit). */
    fit: BoxFit = BoxFit(),
    color: Color? = null,
    gauge: Float? = null,
) {
    Column(
        modifier.fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(10.dp))
            .padding(horizontal = BOX_PADDING, vertical = 5.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        val valueStyle = MaterialTheme.typography.titleSmall
        Text(
            value,
            style = valueStyle.copy(fontSize = valueStyle.fontSize * fit.valueScale),
            fontWeight = FontWeight.Bold,
            color = color ?: MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (sub != null) {
            val subStyle = MaterialTheme.typography.labelSmall
            Text(
                keepUnits(sub),
                style = subStyle.copy(fontSize = subStyle.fontSize * fit.subScale),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minLines = fit.subLines,
                maxLines = fit.subLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (gauge != null) {
            val shown by animateFloatAsState(gauge, label = "gauge")
            LinearProgressIndicator(
                progress = { shown },
                color = color ?: MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().padding(top = 3.dp).height(3.dp),
            )
        }
    }
}

/** Shown instead of the video while lurking (if the setting folds it away): chat gets the room. */
@Composable
fun LurkBar(channel: String, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Default.VisibilityOff, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.lurking_in, channel), fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.lurk_explained), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = onStop) { Text(stringResource(R.string.lurk_stop)) }
    }
}

@Composable
private fun latencyColor(ms: Long): Color {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return when {
        ms <= 2_000 -> if (dark) Color(0xFF3FB950) else Color(0xFF1A7F37)
        ms <= 5_000 -> if (dark) Color(0xFFD29922) else Color(0xFF9A6700)
        else -> MaterialTheme.colorScheme.error
    }
}

@Composable
private fun qualityName(s: LiveStats): String = when {
    s.restriction == VariantRestriction.AudioOnly || (s.height == null && s.restriction != VariantRestriction.None) ->
        stringResource(R.string.audio_only)
    s.height != null -> LiveInfoText.resolution(s.height, s.frameRate)
    else -> DASH
}

/** What makes the boxes' texts fit a row (boxFit): lines for the second lines, and text scales (1 = full size). */
private data class BoxFit(val subLines: Int = 1, val subScale: Float = 1f, val valueScale: Float = 1f)

/**
 * How the boxes' texts fit a row [rowWidth] wide, from the longest each box can show (a raised target, the speed it
 * heads for, every catch-up state, a bitrate; values like "+10.5 s" or "1440p60"), not what they show now, so the row
 * keeps its size while they change:
 * - a value that doesn't fit its box makes every value a little smaller, instead of being cut off ("1080…");
 * - a word that doesn't fit a box's width makes every second line a little smaller, instead of breaking it
 *   ("catchin / g up", landscape beside chat);
 * - a second line that still doesn't fit on one line gets two, in every box.
 * Never below [MIN_SCALE] of the theme's size: past that, cut or broken beats unreadable.
 */
@Composable
private fun boxFit(rowWidth: Dp): BoxFit {
    val measurer = rememberTextMeasurer()
    val subStyle = MaterialTheme.typography.labelSmall
    val valueStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
    val density = LocalDensity.current
    val subs = buildList {
        add(keepUnits(stringResource(R.string.info_target_raised, LiveInfoText.seconds(10_000))) to 1f)
        add(stringResource(R.string.info_speed_heading, LiveInfoText.speed(1.15f)) to 1f)
        CatchUpState.entries.forEach { add(stringResource(stateLabel(it)) to 1f) }
        add(keepUnits(LiveInfoText.bitrate(10_000_000)) to QUALITY_WEIGHT)
    }
    val values = listOf(
        LiveInfoText.seconds(10_500) to 1f,
        LiveInfoText.signedSeconds(10_500) to 1f,
        LiveInfoText.speed(1.15f) to 1f,
        LiveInfoText.resolution(1440, 60f) to QUALITY_WEIGHT,
    )
    return remember(rowWidth, subStyle, valueStyle, density, subs, values) {
        val shared = rowWidth - BOX_GAP * 4
        fun boxPx(weight: Float) = with(density) { (shared * (weight / (4 + QUALITY_WEIGHT)) - BOX_PADDING * 2).toPx() }
        fun widthOf(text: String, style: androidx.compose.ui.text.TextStyle) =
            measurer.measure(text, style, softWrap = false, maxLines = 1).size.width.toFloat()
        fun scaleFor(width: Float, box: Float) = if (width <= box || width <= 0f) 1f else box / width
        val valueScale = values.minOf { (text, weight) -> scaleFor(widthOf(text, valueStyle), boxPx(weight)) }
            .coerceAtLeast(MIN_SCALE)
        // Words break only at ordinary spaces (keepUnits joined numbers to their units).
        val subScale = subs.minOf { (text, weight) ->
            text.split(' ').filter { it.isNotEmpty() }.minOf { scaleFor(widthOf(it, subStyle), boxPx(weight)) }
        }.coerceAtLeast(MIN_SCALE)
        val scaled = subStyle.copy(fontSize = subStyle.fontSize * subScale)
        val twoLines = subs.any { (text, weight) -> widthOf(text, scaled) > boxPx(weight) }
        BoxFit(if (twoLines) 2 else 1, subScale, valueScale)
    }
}

private fun stateLabel(state: CatchUpState): Int = when (state) {
    CatchUpState.Steady -> R.string.info_state_steady
    CatchUpState.CatchingUp -> R.string.info_state_catching_up
    CatchUpState.Easing -> R.string.info_state_easing
    CatchUpState.HoldingBack -> R.string.info_state_holding_back
    CatchUpState.FarBehind -> R.string.info_state_far_behind
}

/**
 * [text] with a number kept on the same line as its unit ("2.5 s", "9.5 Mb/s") and an arrow with what's before it,
 * so a box's second line wraps as "target / 2.5 s", never leaving the "s" alone.
 */
private fun keepUnits(text: String): String = UNIT_SPACE.replace(text, "\u00A0")

/** A space after a digit, before a unit or an arrow; or before an arrow. */
private val UNIT_SPACE = Regex("""(?<=\d) (?=[^\s\d])|(?<=\S) (?=[↑↓])""")

/** The smallest the boxes' texts get to fit (see boxFit). */
private const val MIN_SCALE = 0.75f
private val BOX_GAP = 6.dp
private val BOX_PADDING = 7.dp
private const val QUALITY_WEIGHT = 1.1f
private const val DASH = "–"
private const val JUMP_OFFER_MS = 8_000L

/** Number formatting for the info boxes (no Android dependencies, unit-tested). */
object LiveInfoText {
    fun seconds(ms: Long, locale: Locale = Locale.getDefault()): String = String.format(locale, "%.1f s", ms / 1000.0)

    fun signedSeconds(ms: Long, locale: Locale = Locale.getDefault()): String =
        (if (ms > 0) "+" else if (ms < 0) "−" else "") + seconds(kotlin.math.abs(ms), locale)

    fun speed(speed: Float, locale: Locale = Locale.getDefault()): String = String.format(locale, "%.2f×", speed)

    /**
     * 0-1 for the speed box's bar: above 1x, the share of the catch-up range ([max]) in use; below 1x (easing),
     * how far it slowed down towards 0.95x.
     */
    fun speedGauge(speed: Float, max: Float): Float = when {
        speed > 1f && max > 1f -> ((speed - 1f) / (max - 1f)).coerceIn(0f, 1f)
        speed < 1f -> ((1f - speed) / 0.05f).coerceIn(0f, 1f)
        else -> 0f
    }

    fun bitrate(bitsPerSecond: Long, locale: Locale = Locale.getDefault()): String =
        if (bitsPerSecond >= 1_000_000) String.format(locale, "%.1f Mb/s", bitsPerSecond / 1_000_000.0)
        else "${bitsPerSecond / 1000} kb/s"

    fun bytes(bytes: Long, locale: Locale = Locale.getDefault()): String = when {
        bytes >= 1_000_000_000 -> String.format(locale, "%.2f GB", bytes / 1e9)
        bytes >= 1_000_000 -> String.format(locale, "%.0f MB", bytes / 1e6)
        else -> "${bytes / 1000} kB"
    }

    /** "1080p60", "720p", "160p". */
    fun resolution(height: Int, frameRate: Float?): String =
        "${height}p" + (frameRate?.takeIf { it > 50 }?.let { "60" } ?: "")
}

/** Why the picture stutters, when the player can tell (FrameDrops): the likely source and the number behind it. */
@Composable
private fun FrameDropNote(v: app.ultraviolet.playback.FrameDropVerdict) {
    val pct = { f: Float -> (f * 100).toInt() }
    val text = when (v.source) {
        app.ultraviolet.playback.FrameDropSource.Connection ->
            v.loadRatio?.let { stringResource(R.string.info_drops_connection_ratio, pct(it)) } ?: stringResource(R.string.info_drops_connection)
        app.ultraviolet.playback.FrameDropSource.Twitch ->
            v.arrivalSpreadMs?.let { stringResource(R.string.info_drops_twitch_spread, LiveInfoText.seconds(it)) } ?: stringResource(R.string.info_drops_twitch)
        app.ultraviolet.playback.FrameDropSource.Broadcaster ->
            v.streamFps?.let { stringResource(R.string.info_drops_broadcaster_fps, it.toInt()) } ?: stringResource(R.string.info_drops_broadcaster)
        app.ultraviolet.playback.FrameDropSource.Device ->
            v.devicePercent?.let { stringResource(R.string.info_drops_device_percent, it.toInt().coerceAtLeast(1)) } ?: stringResource(R.string.info_drops_device)
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 4.dp))
}
