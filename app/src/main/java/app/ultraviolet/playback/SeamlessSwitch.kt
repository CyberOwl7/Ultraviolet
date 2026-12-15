package app.ultraviolet.playback

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.playback.StreamSwitcher
import app.ultraviolet.twitch.playback.SwitchSide

/** An ExoPlayer of the playback service and its handle on the shared live speed control. */
@UnstableApi
class PlayerEngine(val player: ExoPlayer, val speed: PlayerSpeedGate)

/**
 * The service's side of a seamless whole-stream switch (main stream ⇄ ad-free backup copy, see StreamSwitcher
 * and GaplessSwitch): the second ExoPlayer is built by [build] (same data sources, ad filter, load control and
 * error policy as the first, but without audio focus and with an inactive speed gate), prepared paused and muted
 * without a surface, lined up by program date-time and then handed the surface, the sound and the media session.
 * Two players exist only during that window (a few seconds); the old one is released right after the hand-over.
 */
@UnstableApi
class SeamlessSwitchOps(
    private val host: SwappablePlayer,
    /** The engine playing now. */
    private val current: () -> PlayerEngine,
    /** A new engine, not yet active (no audio focus, speed gate off). */
    private val build: () -> PlayerEngine,
    /** The item for the other copy at [url], from the one playing now (live target set). */
    private val itemFor: (url: String, playing: MediaItem) -> MediaItem,
    private val currentSpeed: () -> Float,
    /** Live minus the latency target, in program time: the switch never lands closer to live (LatencyGovernor). */
    private val maxProgramMs: () -> Long? = { null },
    private val audioAttributes: AudioAttributes,
    /** Whether the playing player takes audio focus (Settings › Player › Pause for other apps' sound). */
    private val audioFocus: () -> Boolean = { true },
    /** Low-RAM devices keep the old switch: two decoders and buffers at once may be too much there. */
    private val lowRam: Boolean,
    /**
     * [next] has taken over (the service updates its own state); called before the old player is released.
     * [inStep]: the old one was playing, so the new one continues from the same moment (else it starts where it
     * stands, at the latency target, like a fresh start).
     */
    private val handedOver: (next: PlayerEngine, jumpMs: Long, inStep: Boolean) -> Unit,
    /** The old switch: load [url] into the playing player. */
    private val inPlaceSwitch: (url: String) -> Unit,
) : StreamSwitcher.Ops<PlayerEngine> {
    override fun plays(url: String): Boolean = current().player.currentMediaItem?.localConfiguration?.uri?.toString() == url

    override fun canSwitchSeamlessly(): Boolean {
        if (lowRam) return false
        val p = current().player
        return p.mediaItemCount > 0 && p.playerError == null &&
            (p.playbackState == Player.STATE_READY || p.playbackState == Player.STATE_BUFFERING)
    }

    override fun prepare(url: String): PlayerEngine {
        val playing = current().player
        val item = playing.currentMediaItem ?: error("nothing playing")
        val next = build()
        next.player.trackSelectionParameters = playing.trackSelectionParameters
        next.player.volume = 0f
        next.player.playWhenReady = false
        next.player.setMediaItem(itemFor(url, item))
        next.player.prepare()
        return next
    }

    override fun outgoing(): SwitchSide = current().player.switchSide()

    override fun side(player: PlayerEngine): SwitchSide = player.player.switchSide()

    override fun speed(): Float = currentSpeed()

    override fun maxProgramMs(): Long? = maxProgramMs.invoke()

    override fun seek(player: PlayerEngine, programMs: Long) {
        val start = player.player.windowStartMs() ?: return
        player.player.seekTo((programMs - start).coerceAtLeast(0))
    }

    override fun handOver(player: PlayerEngine, jumpMs: Long) {
        val old = current()
        val from = old.player
        val to = player.player
        val inStep = from.isPlaying
        // The catch-up (and its state) moves to the new player.
        old.speed.active = false
        player.speed.active = true
        if (to.trackSelectionParameters != from.trackSelectionParameters) to.trackSelectionParameters = from.trackSelectionParameters
        to.volume = from.volume
        to.setAudioAttributes(audioAttributes, /* handleAudioFocus = */ audioFocus())
        // The surface first (the old player lets go of it), then playing: its first frame replaces the old last one.
        host.moveVideoOutputTo(to)
        to.playWhenReady = from.playWhenReady
        host.forwardTo(to)
        handedOver(player, jumpMs, inStep)
        from.release()
    }

    override fun discard(player: PlayerEngine) {
        player.speed.active = false
        player.player.release()
    }

    override fun inPlace(url: String) = inPlaceSwitch(url)

    override fun log(message: String) = DebugLog.log("playback", message)
}

/** Where a player is in the stream's own time (program date-time), for lining two copies up. */
@UnstableApi
internal fun ExoPlayer.switchSide(): SwitchSide {
    val start = windowStartMs()
    val state = playbackState
    return SwitchSide(
        ready = state == Player.STATE_READY,
        playing = isPlaying,
        programMs = start?.let { it + currentPosition },
        bufferedToMs = start?.let { it + bufferedPosition },
        failed = playerError != null || state == Player.STATE_IDLE || state == Player.STATE_ENDED,
    )
}

/** The program date-time of the live window's start (HLS: the first segment's), if the playlist has times. */
internal fun Player.windowStartMs(): Long? {
    val timeline = currentTimeline
    if (timeline.isEmpty) return null
    return timeline.getWindow(currentMediaItemIndex, Timeline.Window()).windowStartTimeMs.takeIf { it != C.TIME_UNSET }
}
