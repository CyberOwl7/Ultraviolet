package app.ultraviolet.playback

import app.ultraviolet.debug.DebugLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The sleep timer (player menu › Sleep timer): after the chosen minutes the stream pauses (PlaybackService) and the
 * multi-view stops (MultiViewModel); background lurks for watch streaks go on. One for the app, in memory only:
 * it is gone when the app's process is. A plain object so any screen can set it without plumbing.
 */
object SleepTimer {
    /** The choices offered, in minutes. */
    val CHOICES = listOf(15, 30, 45, 60, 90, 120)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null

    private val _endsAt = MutableStateFlow<Long?>(null)
    /** When it goes off (wall clock), or null when it isn't set. */
    val endsAt: StateFlow<Long?> = _endsAt.asStateFlow()

    private val _expired = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** Fires once when the time is up. */
    val expired: SharedFlow<Unit> = _expired

    fun set(minutes: Int, now: Long = System.currentTimeMillis()) {
        job?.cancel()
        val ends = now + minutes * 60_000L
        _endsAt.value = ends
        DebugLog.log("playback", "Sleep timer set: $minutes min")
        job = scope.launch {
            delay(ends - System.currentTimeMillis())
            _endsAt.value = null
            DebugLog.log("playback", "Sleep timer: time's up, pausing")
            _expired.tryEmit(Unit)
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _endsAt.value = null
    }

    /** Whole minutes left (rounded up), for the menu; null when not set. */
    fun minutesLeft(endsAt: Long?, now: Long = System.currentTimeMillis()): Int? =
        endsAt?.let { ((it - now + 59_999) / 60_000).toInt().coerceAtLeast(0) }
}
