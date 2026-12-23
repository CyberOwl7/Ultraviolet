package app.ultraviolet.playback

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import app.ultraviolet.debug.DebugLog

/**
 * With audio focus off (Settings › Player › Pause when other apps play sound), the player no longer hears about
 * calls either: this pauses it while the phone rings or a call is on (Android 12+, which reports the audio mode),
 * and plays on when the call ends if it was playing before.
 */
class CallPause(context: Context, private val enabled: () -> Boolean, private val isPlaying: () -> Boolean, private val setPlaying: (Boolean) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var pausedForCall = false
    private val listener: Any? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && audio != null) {
        AudioManager.OnModeChangedListener { mode -> onMode(mode) }.also {
            runCatching { audio.addOnModeChangedListener(ContextCompat.getMainExecutor(context), it) }
        }
    } else null

    private fun onMode(mode: Int) {
        if (inCall(mode)) {
            if (enabled() && isPlaying()) {
                DebugLog.log("playback", "Paused for a call")
                setPlaying(false)
                pausedForCall = true // after the pause: onPlayPause hears that one too
            }
        } else if (pausedForCall) {
            pausedForCall = false
            setPlaying(true)
        }
    }

    /** The player was paused or started: during a call that is the user, whose choice stands when the call ends. */
    fun onPlayPause() {
        pausedForCall = false
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (listener as? AudioManager.OnModeChangedListener)?.let { runCatching { audio?.removeOnModeChangedListener(it) } }
        }
    }

    private companion object {
        fun inCall(mode: Int) = mode == AudioManager.MODE_RINGTONE || mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION || mode == AudioManager.MODE_CALL_SCREENING
    }
}
