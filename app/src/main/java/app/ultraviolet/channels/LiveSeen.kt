package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.emotes.EmoteCacheScheduler
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.helix.Stream
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import javax.inject.Inject
import javax.inject.Singleton

/** A followed or saved channel the app saw live, and when its emotes were last pre-loaded. */
@Serializable
data class SeenChannel(val id: String, val login: String = "", val lastLive: Long = 0, val checkedAt: Long = 0)

private val Context.liveSeenStore by preferencesDataStore("live_seen")

/**
 * When followed and saved channels were last seen live, from what the app learns anyway (the Following and Saved
 * lists, the go-live check, the emote pre-cache job itself). The emote pre-cache job uses it to pick the channels
 * worth downloading emotes for: live in the last [WINDOW_MS] (7 days); the Following page's Offline list puts the most
 * recently seen first. Only for channels in a followed/saved list, not every channel opened. Kept on the phone;
 * entries not seen live for [RETAIN_MS] are dropped.
 */
@Singleton
class LiveSeen @Inject constructor(
    @ApplicationContext private val context: Context,
    private val scheduler: EmoteCacheScheduler,
) {
    private val key = stringPreferencesKey("channels")
    private val globalsKey = longPreferencesKey("globals_checked_at")
    private val serializer = ListSerializer(SeenChannel.serializer())

    /** [streams] (of followed or saved channels) are live now. */
    suspend fun record(streams: List<Stream>, now: Long = System.currentTimeMillis()) {
        scheduler.ensureStarted() // the user has channels worth pre-loading: make sure the job is scheduled
        if (streams.isEmpty()) return
        edit { list -> merge(list, streams.map { SeenChannel(it.userId, it.userLogin, lastLive = now) }, now) }
    }

    /** The emotes of [id] were pre-loaded at [now]. */
    suspend fun markChecked(id: String, now: Long = System.currentTimeMillis()) =
        edit { list -> list.map { if (it.id == id) it.copy(checkedAt = now) else it } }

    suspend fun all(): List<SeenChannel> = read(context.liveSeenStore.data.first()[key])

    /** When the global emote sets were last pre-loaded (0 = never). */
    suspend fun globalsCheckedAt(): Long = context.liveSeenStore.data.first()[globalsKey] ?: 0L

    suspend fun markGlobalsChecked(now: Long = System.currentTimeMillis()) {
        context.liveSeenStore.edit { it[globalsKey] = now }
    }

    private fun read(json: String?): List<SeenChannel> =
        json?.let { runCatching { TwitchJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private suspend fun edit(change: (List<SeenChannel>) -> List<SeenChannel>) {
        context.liveSeenStore.edit { prefs -> prefs[key] = TwitchJson.encodeToString(serializer, change(read(prefs[key]))) }
    }

    companion object {
        const val WINDOW_MS = 7L * 24 * 60 * 60_000
        /** A channel's emotes are checked again at most this often. */
        const val RECHECK_MS = 20L * 60 * 60_000
        /** How long a channel is remembered after it was last seen live (for sorting the offline list). */
        const val RETAIN_MS = 180L * 24 * 60 * 60_000
        private const val MAX_CHANNELS = 1000

        /** [list] with [live] (seen live at [now]) added or updated, and channels not live for a while dropped. */
        fun merge(list: List<SeenChannel>, live: List<SeenChannel>, now: Long): List<SeenChannel> {
            val byId = LinkedHashMap<String, SeenChannel>()
            list.forEach { byId[it.id] = it }
            live.forEach { new -> byId[new.id] = byId[new.id]?.copy(login = new.login.ifEmpty { byId[new.id]!!.login }, lastLive = new.lastLive) ?: new }
            return byId.values.filter { now - it.lastLive <= RETAIN_MS }.sortedByDescending { it.lastLive }.take(MAX_CHANNELS)
        }

        /**
         * Up to [limit] channels whose emotes should be (re-)loaded now: live within [WINDOW_MS], not checked in the
         * last [RECHECK_MS]; never-checked and longest-unchecked first, then the most recently live.
         */
        fun due(list: List<SeenChannel>, now: Long, limit: Int): List<SeenChannel> = list
            .filter { now - it.lastLive <= WINDOW_MS && now - it.checkedAt >= RECHECK_MS }
            .sortedWith(compareBy<SeenChannel> { it.checkedAt }.thenByDescending { it.lastLive })
            .take(limit)
    }
}
