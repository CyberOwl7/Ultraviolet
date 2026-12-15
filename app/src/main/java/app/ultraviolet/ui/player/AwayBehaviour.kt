package app.ultraviolet.ui.player

import android.os.SystemClock
import androidx.media3.common.Player
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.settings.AwayAction
import app.ultraviolet.settings.awayAction

/**
 * What the stream does as the app goes out of sight and comes back (Settings › Picture-in-picture & background):
 * leaving without a window (or the screen turning off), closing the PiP window, and being back. Lurk the app
 * switched on itself ends on return if Settings says so; a stream paused or stopped on leaving plays again at live.
 */
class AwayBehaviour(private val host: PlayerHostViewModel) {
    var player: Player? = null
    private var paused = false
    private var stopped = false
    /** When the PiP window last went away: a stop right after it is the window closing, not leaving the app. */
    private var pipExitAt = 0L

    /** The app went out of sight without a window ([screenOff]: the screen turned off). */
    fun onLeft(screenOff: Boolean) {
        if (SystemClock.elapsedRealtime() - pipExitAt < PIP_EXIT_MS) return
        apply(host.uiPrefs.value.awayAction(screenOff), if (screenOff) "screen off" else "left the app")
    }

    /** The PiP window is going away (closed or expanded: [onPipClosed] follows if it was closed). */
    fun onPipExit() {
        pipExitAt = SystemClock.elapsedRealtime()
    }

    fun onPipClosed() = apply(host.uiPrefs.value.pipClosed, "PiP closed")

    /** Into the PiP window: lurk with sound there if Settings says so. */
    fun onPipEntered() {
        val choices = host.choices.value
        if (host.uiPrefs.value.lurkInPip && host.channel.value != null && !choices.lurking) host.setLurking(true, sound = true, auto = true)
    }

    /** Back in the app (shown, or the PiP window expanded). */
    fun onBack() {
        val p = player
        if (paused) {
            paused = false
            if (p != null && host.channel.value != null) { p.seekToDefaultPosition(); p.play() }
        }
        if (stopped) {
            stopped = false
            if (host.channel.value != null) host.restart()
        }
        val choices = host.choices.value
        if (choices.lurking && choices.lurkAuto && host.uiPrefs.value.endAutoLurk) host.setLurking(false)
    }

    private fun apply(action: AwayAction, why: String) {
        val p = player ?: return
        if (host.channel.value == null || p.mediaItemCount == 0) return
        val lurking = host.choices.value.lurking
        when (action) {
            AwayAction.KeepPlaying -> return
            AwayAction.Lurk -> if (!lurking) host.setLurking(true, sound = false, auto = true)
            AwayAction.LurkWithSound -> if (!lurking) host.setLurking(true, sound = true, auto = true)
            AwayAction.Pause -> if (p.playWhenReady) { paused = true; p.pause() }
            AwayAction.Stop -> if (p.playbackState != Player.STATE_IDLE) { stopped = true; p.stop() }
        }
        DebugLog.log("playback", "Away ($why): $action")
    }

    private companion object {
        const val PIP_EXIT_MS = 2_000L
    }
}
