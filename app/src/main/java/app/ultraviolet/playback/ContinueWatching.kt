package app.ultraviolet.playback

import android.content.Context
import androidx.core.content.edit
import app.ultraviolet.ui.video.VideoRoute
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Videos started and not finished, newest first, for the start screen's "Continue watching" row: what's needed to
 * open each again (its [VideoRoute]) and how far along it is. Written with VideoPositions, which keeps the position
 * itself; a video left in its first or last half minute leaves the row. The newest [MAX] are kept.
 */
@Singleton
class ContinueWatching @Inject constructor(@ApplicationContext context: Context) {
    @Serializable
    data class Entry(val route: VideoRoute, val positionMs: Long, val durationMs: Long, val atMs: Long) {
        /** 0..1; 0 when the length isn't known. */
        val progress: Float get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    }

    private val prefs = context.getSharedPreferences("continue_watching", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _entries = MutableStateFlow(read())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    /** [route] is at [positionMs] of [durationMs]; [keep] false (finished, or hardly started) takes it off the row. */
    @Synchronized
    fun update(route: VideoRoute, positionMs: Long, durationMs: Long, keep: Boolean) {
        if (route.isClip) return
        if (!keep) return remove(route.id)
        val entry = Entry(route.copy(startSeconds = 0), positionMs, durationMs, System.currentTimeMillis())
        prefs.edit { putString(route.id, json.encodeToString(Entry.serializer(), entry)) }
        val list = listOf(entry) + _entries.value.filter { it.route.id != route.id }
        list.drop(MAX).takeIf { it.isNotEmpty() }?.let { old -> prefs.edit { old.forEach { remove(it.route.id) } } }
        _entries.value = list.take(MAX)
    }

    @Synchronized
    fun remove(id: String) {
        if (_entries.value.none { it.route.id == id }) return
        prefs.edit { remove(id) }
        _entries.value = _entries.value.filter { it.route.id != id }
    }

    private fun read(): List<Entry> = prefs.all.values.mapNotNull { v ->
        (v as? String)?.let { runCatching { json.decodeFromString(Entry.serializer(), it) }.getOrNull() }
    }.sortedByDescending { it.atMs }.take(MAX)

    private companion object {
        const val MAX = 20
    }
}
