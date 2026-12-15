package app.ultraviolet.playback

import java.nio.ByteBuffer

/** Where a player's sound goes: both ears, or all of it (both channels mixed down) to one. */
enum class Ear { Both, Left, Right }

/**
 * The ear a player's sound goes to, set from anywhere (the multi-view's audio menu) and read by its
 * [SyncedAudioSink] for every buffer the decoder hands over: a change is heard once the sound already queued in the
 * AudioTrack has played (a fraction of a second).
 */
class EarRouting {
    @Volatile var ear: Ear = Ear.Both
}

/** The mix of [EarRouting] on interleaved 16-bit stereo PCM (pure, for tests). */
object EarMix {
    /**
     * Rewrites the stereo frames of [buffer] between its position and limit, in place: the two channels mixed
     * (their average, so nothing clips) into [ear]'s, silence in the other. [Ear.Both] leaves it as it is.
     */
    fun apply(buffer: ByteBuffer, ear: Ear) {
        if (ear == Ear.Both) return
        var at = buffer.position()
        val end = buffer.limit() - 3
        while (at < end) {
            val mixed = ((buffer.getShort(at) + buffer.getShort(at + 2)) / 2).toShort()
            buffer.putShort(at, if (ear == Ear.Left) mixed else 0)
            buffer.putShort(at + 2, if (ear == Ear.Right) mixed else 0)
            at += 4
        }
    }
}
