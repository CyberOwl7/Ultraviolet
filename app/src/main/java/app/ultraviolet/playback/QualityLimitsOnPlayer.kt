package app.ultraviolet.playback

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import app.ultraviolet.twitch.playback.QualityLimits

/**
 * Applies [limits] to the player's track selection. Changes take effect at the next segment, without a reload, in a player
 * with [SteadyTrackSelector] (any other empties its buffer for it: a gap). A quality picked by hand in the player menu (an
 * override) still wins, except over the lowest quality for lurking. Audio only is not handled here: it restricts the master playlist (VariantRestriction).
 */
fun Player.applyQualityLimits(limits: QualityLimits) {
    val current = trackSelectionParameters
    val next = current.withLimits(limits)
    if (next != current) trackSelectionParameters = next
}

/** Lets go of a quality picked by hand in the player menu: the limits decide again. */
fun Player.clearQualityPick() {
    if (trackSelectionParameters.overrides.isEmpty()) return
    trackSelectionParameters = trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
}

fun TrackSelectionParameters.withLimits(limits: QualityLimits): TrackSelectionParameters = buildUpon()
    // Twitch's qualities are named by height; the width is whatever the stream's shape gives.
    .setMaxVideoSize(Int.MAX_VALUE, limits.maxHeight ?: Int.MAX_VALUE)
    .setMaxVideoBitrate(limits.maxBitrate ?: Int.MAX_VALUE)
    .setForceHighestSupportedBitrate(limits.highest && limits.maxBitrate == null && !limits.lowest)
    .setForceLowestBitrate(limits.lowest)
    .build()
