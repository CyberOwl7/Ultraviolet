package app.ultraviolet.twitch.playback

/**
 * The player's buffer sizes (Media3's DefaultLoadControl), made explicit. Times in ms.
 *
 * For a live stream the buffer can never hold more than the distance to the live edge: at Low latency's 1-2 s
 * target that is all there is, whatever is configured, so there **buffer size and latency are the same choice**
 * (Low = latency first; Normal = a 6-10 s cushion). The sizes below matter when there is more to load: in Normal
 * mode, after a pause or an ad break, after a reconnect, and while catching up faster than 1x.
 *
 * - [minBufferMs] close to [maxBufferMs]: the player keeps loading steadily instead of filling up to the maximum
 *   and then waiting until the buffer is almost empty (the old 4 s / 30 s pair did that, which ran dry on slow
 *   connections while catching up).
 * - [bufferForPlaybackMs] / [bufferForPlaybackAfterRebufferMs]: the most that must be loaded to start, and to go
 *   on after a stall. For live streams [startThresholdMs] scales them with the latency target: half of it to start
 *   (Media3's rule), and after a stall what the target leaves buffered (more than at the start: the target was just
 *   raised for that), so a stall waits long enough not to stall again at once.
 * - [backBufferMs] = 0: nothing behind the playhead is kept (there's no rewind), so played segments are freed
 *   right away. [targetBufferBytes] caps the memory: 30 s of 1080p60 is about 32 MB.
 */
data class BufferPolicy(
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val backBufferMs: Int,
    val targetBufferBytes: Int,
) {
    /**
     * How much has to be buffered before a live stream with [liveTargetMs] as its target (LatencyGovernor's) starts,
     * or goes on after a stall ([afterRebuffer]); the playback service's load control (GovernedLoadControl) uses it.
     *
     * - At the start: half the target, at most [bufferForPlaybackMs] (Media3's own rule).
     * - After a stall: what is buffered when playing exactly at the target (the target minus [edgeLagMs], the delay
     *   with which the stream's data arrives; a third of the target while that isn't measured), at least the start
     *   threshold, at most [bufferForPlaybackAfterRebufferMs]. While it waits the latency grows, so this is what
     *   turns a target the governor just raised into real buffer: playback goes on with the headroom the new target
     *   is meant to give, instead of with half a second and the next stall.
     */
    fun startThresholdMs(liveTargetMs: Long, afterRebuffer: Boolean, edgeLagMs: Long? = null): Long {
        val start = minOf(liveTargetMs / 2, bufferForPlaybackMs.toLong())
        if (!afterRebuffer) return start
        val atTarget = liveTargetMs - (edgeLagMs?.coerceIn(0, liveTargetMs) ?: (liveTargetMs / 3))
        return maxOf(start, minOf(atTarget, bufferForPlaybackAfterRebufferMs.toLong()))
    }

    companion object {
        /** The main player (channel screen, mini player, PiP, background audio). */
        val MAIN = BufferPolicy(
            minBufferMs = 20_000, maxBufferMs = 30_000,
            bufferForPlaybackMs = 1_000, bufferForPlaybackAfterRebufferMs = 2_500,
            backBufferMs = 0, targetBufferBytes = 48 * 1024 * 1024,
        )

        /** Each multi-view tile: up to four of them at once, at most 720p for all but one, so less of everything. */
        val TILE = BufferPolicy(
            minBufferMs = 10_000, maxBufferMs = 15_000,
            bufferForPlaybackMs = 1_000, bufferForPlaybackAfterRebufferMs = 2_000,
            backBufferMs = 0, targetBufferBytes = 16 * 1024 * 1024,
        )
    }
}
