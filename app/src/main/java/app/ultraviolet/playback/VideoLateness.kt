package app.ultraviolet.playback

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.ultraviolet.chat.ChatDelays
import app.ultraviolet.twitch.playback.ChatDelay
import kotlin.math.abs

/**
 * Tells the chat how late the stream in a player is ([ChatDelay]), so it can wait for the video ([ChatDelays]).
 * One per player; main thread only.
 */
@OptIn(UnstableApi::class)
class VideoLateness(private val delays: ChatDelays, private val ads: AdBlocker, private val speed: LiveSpeedControl) {
    private val delay = ChatDelay()
    private var login: String? = null

    /** Chat waits for the video as of the last [look]: another one is needed, or it would wait on after the video ended. */
    var waiting = false
        private set

    /** A look every second or two at [player], which plays [login]'s stream; null: nothing plays (or nobody watches). */
    fun look(login: String?, player: Player?, lowLatency: Boolean? = null) {
        waiting = false
        if (login != this.login) {
            this.login?.let { delays.set(it, 0) }
            delay.reset()
            this.login = login
        }
        if (login == null || player == null) {
            delay.reset()
            login?.let { delays.set(it, 0) }
            return
        }
        val brk = ads.adBreak.value
        val ms = delay.update(
            ChatDelay.Look(
                now = SystemClock.elapsedRealtime(),
                latencyMs = player.currentLiveOffset.takeIf { it != C.TIME_UNSET }?.let(speed::latencyMs),
                moving = player.isPlaying,
                paused = !player.playWhenReady,
                recording = brk?.recording == true,
                recordingBehindMs = brk?.recordingBehindMs,
                lowLatency = lowLatency,
            ),
        )
        delays.set(login, ms)
        waiting = ms > 0
    }

    /** The player went from [from] to [to] by a seek. */
    fun onSeek(from: Player.PositionInfo, to: Player.PositionInfo) {
        // Nudging a stuck player along isn't a jump.
        if (abs(to.positionMs - from.positionMs) >= JUMP_MS) onJump()
    }

    /** The player plays another moment of the stream now. */
    fun onJump() = delay.onJump(recording = ads.adBreak.value?.recording == true)

    private companion object {
        const val JUMP_MS = 1_000L
    }
}
