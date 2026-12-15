package app.ultraviolet.ui.channel

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.ultraviolet.R
import app.ultraviolet.playback.TargetInfo
import app.ultraviolet.twitch.playback.TargetReason

/**
 * Under the info boxes: why the latency target is where it is, when that isn't simply the stream's lowest
 * ("Target 2.5 s · raised after a stall, 40 s ago"; "Target 3.5 s · ad break"). Nothing when it is at its start.
 */
@Composable
fun LatencyTargetNote(info: TargetInfo, modifier: Modifier = Modifier) {
    val target = LiveInfoText.seconds(info.targetMs)
    val raise = info.lastRaise
    val text = when {
        info.raised && raise != null -> stringResource(
            R.string.latency_target_raised,
            target,
            stringResource(raiseLabel(raise.reason)),
            ago(info.nowMs - raise.atMs),
        )
        info.targetMs == info.floorMs -> floorLabel(info.floorReason)?.let { stringResource(R.string.latency_target_floor, target, stringResource(it)) }
        else -> null
    } ?: return
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 4.dp),
    )
}

/** The Behind box's second line: the target, with an arrow when something raised it. */
@Composable
fun targetSubtitle(info: TargetInfo?, targetMs: Long): String =
    if (info?.raised == true) stringResource(R.string.info_target_raised, LiveInfoText.seconds(targetMs))
    else stringResource(R.string.info_target, LiveInfoText.seconds(targetMs))

@Composable
private fun ago(ms: Long): String {
    val seconds = (ms / 1_000).coerceAtLeast(0)
    return if (seconds < 120) stringResource(R.string.latency_ago_seconds, seconds.toInt())
    else stringResource(R.string.latency_ago_minutes, (seconds / 60).toInt())
}

private fun raiseLabel(reason: TargetReason): Int = when (reason) {
    TargetReason.Stall -> R.string.latency_reason_stall
    TargetReason.Arrivals -> R.string.latency_reason_arrivals
    TargetReason.SlowConnection -> R.string.latency_reason_slow
    TargetReason.ThinBuffer -> R.string.latency_reason_thin
    TargetReason.NetworkChange -> R.string.latency_reason_network
    else -> R.string.latency_reason_other
}

/** Floors worth a word (a channel without low latency has its own note already; the stream's own needs none). */
private fun floorLabel(reason: TargetReason): Int? = when (reason) {
    TargetReason.AdBreak -> R.string.latency_floor_ad_break
    TargetReason.Proxy -> R.string.latency_floor_proxy
    TargetReason.MultiView -> R.string.latency_floor_multi
    TargetReason.UserFloor -> R.string.latency_floor_user
    else -> null
}
