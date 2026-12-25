package app.ultraviolet.playback

import androidx.media3.common.Player
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How loud one player plays when it isn't muted: [MIN]..1 is the player's own volume, over 1 (up to [MAX]) is a boost
 * for quiet streams, which the player can't do itself (its volume ends at 1) and [SyncedAudioSink] adds
 * ([BoostLimiter]). Muting is the player's volume at 0 and leaves the level alone, so unmuting comes back to it.
 */
class StreamLevel(initial: Float = 1f) {
    private val _level = MutableStateFlow(clamp(initial))
    val level: StateFlow<Float> = _level.asStateFlow()

    /** What the audio thread multiplies the sound by, read for every buffer. */
    val boost: Float get() = _level.value.coerceAtLeast(1f)

    /** The player's volume for this level. */
    val playerVolume: Float get() = _level.value.coerceAtMost(1f)

    fun set(level: Float) {
        _level.value = clamp(level)
    }

    /** Sets the level and lets [player] sound at it, muted or not. */
    fun hear(player: Player, level: Float = _level.value) {
        set(level)
        player.volume = playerVolume
    }

    /** Another level for [player], which stays muted if it is. */
    fun follow(player: Player, level: Float) {
        set(level)
        if (player.volume > 0f) player.volume = playerVolume
    }

    fun toggleMute(player: Player) {
        if (player.volume > 0f) player.volume = 0f else hear(player)
    }

    companion object {
        const val MIN = 0.05f
        /** 300%, about 10 dB: enough for a streamer who is half as loud as the others. */
        const val MAX = 3f

        fun clamp(level: Float): Float = if (level.isNaN()) 1f else level.coerceIn(MIN, MAX)
    }
}

/**
 * Where a level sits on the volume slider (0..1). The usual 0 to 100% keep most of the track, so turning down stays as
 * precise as it was; the boost takes the rest. The slider catches at 100%, so it isn't passed by accident.
 */
object VolumeScale {
    /** Where 100% is. */
    const val FULL_AT = 0.66f
    private const val CATCH = 0.03f

    fun position(level: Float): Float =
        if (level <= 1f) level.coerceAtLeast(0f) * FULL_AT
        else FULL_AT + (level.coerceAtMost(StreamLevel.MAX) - 1f) / (StreamLevel.MAX - 1f) * (1f - FULL_AT)

    /** 0 is muted; anything else is at least [StreamLevel.MIN]. Whole percents, over 100% in steps of five. */
    fun level(position: Float): Float {
        val p = position.coerceIn(0f, 1f)
        if (kotlin.math.abs(p - FULL_AT) <= CATCH) return 1f
        if (p < FULL_AT) return if (p <= 0.005f) 0f else (kotlin.math.round(p / FULL_AT * 100f) / 100f).coerceIn(StreamLevel.MIN, 1f)
        val over = 1f + (p - FULL_AT) / (1f - FULL_AT) * (StreamLevel.MAX - 1f)
        return (kotlin.math.round(over * 20f) / 20f).coerceIn(1f, StreamLevel.MAX)
    }
}
