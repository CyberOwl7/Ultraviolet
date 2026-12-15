package app.ultraviolet.playback

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Where each channel video was left (the video player resumes there). Only a position worth resuming is kept: not
 * the first or last half minute. The newest [MAX] are kept.
 */
@Singleton
class VideoPositions @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("video_positions", Context.MODE_PRIVATE)

    /** Where video [id] was left, in ms; null to start from the beginning. */
    fun get(id: String): Long? = prefs.getString(id, null)?.substringBefore('|')?.toLongOrNull()

    /** Video [id] is at [positionMs] of [durationMs]. True: kept (worth resuming). */
    fun save(id: String, positionMs: Long, durationMs: Long): Boolean {
        val keep = positionMs > EDGE_MS && (durationMs <= 0 || positionMs < durationMs - EDGE_MS)
        prefs.edit {
            if (keep) putString(id, "$positionMs|${System.currentTimeMillis()}") else remove(id)
        }
        if (keep && prefs.all.size > MAX) trim()
        return keep
    }

    private fun trim() {
        val oldest = prefs.all.entries
            .sortedBy { (it.value as? String)?.substringAfter('|')?.toLongOrNull() ?: 0L }
            .take(prefs.all.size - MAX)
        prefs.edit { oldest.forEach { remove(it.key) } }
    }

    private companion object {
        const val EDGE_MS = 30_000L
        const val MAX = 300
    }
}
