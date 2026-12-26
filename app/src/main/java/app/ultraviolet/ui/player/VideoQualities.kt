package app.ultraviolet.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.ultraviolet.ui.channel.LiveInfoText

/** A quality of what plays: a track of [group], named as Twitch does ("1080p60"). */
data class VideoQuality(val group: Tracks.Group, val index: Int, val name: String) {
    val height: Int get() = group.getTrackFormat(index).height
}

/** The qualities [this] player can choose from, the best first: only what the phone can decode. */
@OptIn(UnstableApi::class)
fun Player.videoQualities(): List<VideoQuality> =
    currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }.flatMap { group ->
        (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
            val f = group.getTrackFormat(i)
            VideoQuality(group, i, f.label?.substringBefore(" (")?.takeIf { it.isNotBlank() } ?: LiveInfoText.resolution(f.height, f.frameRate))
        }
    }.sortedByDescending { it.height }
