package app.ultraviolet.ui.chat

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [StreamRedeems] per channel ID, kept on the phone, so closing the app (or the channel) doesn't forget the viewer's
 * redemptions and Twitch's refusals in the stream that is still running: a reward whose limit was used stays marked.
 * A new stream starts over anyway ([StreamRedeems.inStream]); entries untouched for [MAX_AGE_MS] are dropped.
 */
@Singleton
class StreamRedeemStore @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("stream_redeems", Context.MODE_PRIVATE)
    private val cache = ConcurrentHashMap<String, StreamRedeems>()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Saved(val savedAt: Long, val seen: StreamRedeems)

    fun get(channelId: String): StreamRedeems {
        if (channelId.isEmpty()) return StreamRedeems()
        cache[channelId]?.let { return it }
        val saved = prefs.getString(channelId, null)
            ?.let { runCatching { json.decodeFromString(Saved.serializer(), it) }.getOrNull() }
            ?.takeIf { System.currentTimeMillis() - it.savedAt < MAX_AGE_MS }
        return (saved?.seen ?: StreamRedeems()).also { cache[channelId] = it }
    }

    fun put(channelId: String, seen: StreamRedeems) {
        if (channelId.isEmpty() || cache[channelId] == seen) return
        cache[channelId] = seen
        prefs.edit { putString(channelId, json.encodeToString(Saved.serializer(), Saved(System.currentTimeMillis(), seen))) }
        trim()
    }

    /** Logging out: another account has its own limits. */
    fun clear() {
        cache.clear()
        prefs.edit { clear() }
    }

    /** Past [MAX_CHANNELS], the channels saved longest ago go. */
    private fun trim() {
        val all = prefs.all
        if (all.size <= MAX_CHANNELS) return
        val oldest = all.entries
            .sortedBy { e -> (e.value as? String)?.let { runCatching { json.decodeFromString(Saved.serializer(), it).savedAt }.getOrNull() } ?: 0L }
            .take(all.size - MAX_CHANNELS)
        prefs.edit { oldest.forEach { remove(it.key) } }
    }

    private companion object {
        /** Longer than any stream: a stream's limits don't outlive it. */
        const val MAX_AGE_MS = 2 * 24 * 3_600_000L
        const val MAX_CHANNELS = 100
    }
}
