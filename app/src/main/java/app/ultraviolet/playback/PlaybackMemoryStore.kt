package app.ultraviolet.playback

import android.content.Context
import android.os.SystemClock

/**
 * Keeps [BandwidthMemory] and [LatencyMemory] across launches, so the first stream after the app was closed (or
 * killed in the background) starts at the quality and latency the network managed last time, without probing again.
 * Restored once at app start; saved at most once per [SAVE_EVERY_MS] while they change (an async SharedPreferences
 * write), so a kill loses at most the last minute.
 */
object PlaybackMemoryStore {
    private const val FILE = "playback_memory"
    private const val BANDWIDTH = "bandwidth"
    private const val LATENCY = "latency"
    const val SAVE_EVERY_MS = 60_000L

    @Volatile private var lastSaveMs = Long.MIN_VALUE / 2

    fun install(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val now = SystemClock.elapsedRealtime()
        val wall = System.currentTimeMillis()
        runCatching {
            BandwidthMemory.restore(prefs.getString(BANDWIDTH, null).orEmpty(), now, wall)
            LatencyMemory.restore(prefs.getString(LATENCY, null).orEmpty(), now, wall)
        }
        val save = save@{
            val at = SystemClock.elapsedRealtime()
            if (at - lastSaveMs < SAVE_EVERY_MS) return@save
            lastSaveMs = at
            val w = System.currentTimeMillis()
            prefs.edit()
                .putString(BANDWIDTH, BandwidthMemory.snapshot(at, w))
                .putString(LATENCY, LatencyMemory.snapshot(at, w))
                .apply()
        }
        BandwidthMemory.onChange = save
        LatencyMemory.onChange = save
    }
}
