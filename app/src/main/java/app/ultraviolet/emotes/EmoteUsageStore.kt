package app.ultraviolet.emotes

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.storage.setAside
import app.ultraviolet.twitch.LruMap
import app.ultraviolet.twitch.TwitchJson
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteUsage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

private val Context.emoteUsageStore by guardedDataStore("emote_usage")

/**
 * What the user does with emotes, kept on the phone: favorites, recently and most used (the emotes in messages
 * they sent), and per channel which emotes its chat uses most (so they are downloaded first when it opens).
 *
 * Everything changes in memory at once and is written in batches: at most every [WRITE_DELAY_MS] for the user's
 * own usage, every [ROOMS_WRITE_DELAY_MS] for the chat statistics, which change with every message.
 */
@Singleton
class EmoteUsageStore @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
) {
    private val usageKey = stringPreferencesKey("usage")
    private val roomsKey = stringPreferencesKey("rooms")

    private val _usage = MutableStateFlow(EmoteUsage())
    /** Favorites, recently used and use counts (keys are Emote.key). Empty until loaded from disk. */
    val usage: StateFlow<EmoteUsage> = _usage.asStateFlow()

    private val loadLock = Mutex()
    @Volatile private var loaded = false
    /** What was stored couldn't be read (favorites are in it): the first write keeps it aside. */
    @Volatile private var unreadable = false

    /** Room (channel ID) -> chat image URL -> times seen in that chat. Guarded by itself. */
    private val rooms = LruMap<String, HashMap<String, Int>>(MAX_ROOMS)

    private val usageDirty = Channel<Unit>(Channel.CONFLATED)
    private val roomsDirty = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { load() }
        scope.launch {
            for (signal in usageDirty) {
                delay(WRITE_DELAY_MS)
                load()
                if (!loaded) continue
                val snapshot = _usage.value
                // A write that fails (disk full) is tried again with the next change, instead of ending this loop.
                catching {
                    context.emoteUsageStore.edit {
                        if (unreadable) it.setAside(usageKey)
                        it[usageKey] = TwitchJson.encodeToString(EmoteUsage.serializer(), snapshot)
                    }
                    unreadable = false
                }
            }
        }
        scope.launch {
            for (signal in roomsDirty) {
                delay(ROOMS_WRITE_DELAY_MS)
                load()
                if (!loaded) continue
                val snapshot = synchronized(rooms) { trimmedRooms() }
                catching { context.emoteUsageStore.edit { it[roomsKey] = TwitchJson.encodeToString(StoredRooms.serializer(), snapshot) } }
            }
        }
    }

    /** Waits until the stored usage is in memory (it loads at start-up; this is for code that runs very early). */
    suspend fun load() {
        if (loaded) return
        loadLock.withLock {
            if (loaded) return
            // Not read: still not loaded, so nothing is written over what is stored (see the loops above).
            val prefs = catching { context.emoteUsageStore.data.first() }.orElse { return }
            val usage = prefs[usageKey]?.let { runCatching { TwitchJson.decodeFromString(EmoteUsage.serializer(), it) }.getOrNull() }
            val stored = prefs[roomsKey]?.let { runCatching { TwitchJson.decodeFromString(StoredRooms.serializer(), it) }.getOrNull() }
            unreadable = usage == null && prefs[usageKey] != null
            // Anything recorded before loading finished is merged on top.
            if (usage != null) _usage.update { now -> usage.merge(now) }
            if (stored != null) synchronized(rooms) {
                for ((room, counts) in stored.rooms) {
                    val live = rooms[room]
                    rooms[room] = HashMap(counts).apply { live?.forEach { (url, n) -> merge(url, n, Int::plus) } }
                }
            }
            loaded = true
        }
    }

    /** The emotes in a message the user sent. */
    fun recordSent(emotes: List<Emote>) {
        if (emotes.isEmpty()) return
        _usage.update { it.used(emotes.map { e -> e.key }, maxRecent = EmotePrefs.MAX_RECENT) }
        usageDirty.trySend(Unit)
    }

    /** [emote] was picked from the suggestions for [typed] (empty: offered unasked, nothing to remember). */
    fun recordPick(typed: String, emote: Emote) {
        if (typed.isEmpty()) return
        _usage.update { it.picked(typed, emote.key) }
        usageDirty.trySend(Unit)
    }

    fun toggleFavorite(emote: Emote) {
        _usage.update { it.toggleFavorite(emote.key) }
        usageDirty.trySend(Unit)
    }

    /** Emote images ([urls], as chat loads them) seen in the chat of [roomId]. Cheap: called for every message. */
    fun seenInChat(roomId: String, urls: List<String>) {
        if (urls.isEmpty() || roomId.isEmpty()) return
        synchronized(rooms) {
            val counts = rooms.getOrPut(roomId) { HashMap() }
            for (url in urls) counts.merge(url, 1, Int::plus)
        }
        roomsDirty.trySend(Unit)
    }

    /** The emote images [roomId]'s chat uses most, most used first. */
    suspend fun hot(roomId: String, limit: Int = HOT_PER_ROOM): List<String> {
        load()
        return synchronized(rooms) {
            rooms[roomId]?.entries?.sortedByDescending { it.value }?.take(limit)?.map { it.key }.orEmpty()
        }
    }

    /** The rooms to store, each cut down to its [KEEP_PER_ROOM] most used images. */
    private fun trimmedRooms(): StoredRooms {
        for ((room, counts) in rooms.entries.toList()) {
            if (counts.size > KEEP_PER_ROOM) {
                val keep = counts.entries.sortedByDescending { it.value }.take(KEEP_PER_ROOM)
                // Halve the counts when trimming, so what the chat uses now can overtake old favorites.
                rooms[room] = HashMap(keep.associate { it.key to (it.value + 1) / 2 })
            }
        }
        return StoredRooms(rooms.mapValues { HashMap(it.value) })
    }

    @Serializable
    private data class StoredRooms(val rooms: Map<String, Map<String, Int>> = emptyMap())

    private fun EmoteUsage.merge(newer: EmoteUsage): EmoteUsage {
        if (newer == EmoteUsage()) return this
        val counts = HashMap(this.counts).apply { newer.counts.forEach { (k, n) -> merge(k, n, Int::plus) } }
        return EmoteUsage(
            favorites = (favorites + newer.favorites).distinct(),
            recent = (newer.recent + recent).distinct(),
            counts = counts,
            picks = picks - newer.picks.keys + newer.picks,
            followers = followers - newer.followers.keys + newer.followers,
        )
    }

    private companion object {
        const val WRITE_DELAY_MS = 5_000L
        const val ROOMS_WRITE_DELAY_MS = 60_000L
        const val MAX_ROOMS = 30
        const val KEEP_PER_ROOM = 40
        const val HOT_PER_ROOM = 40
    }
}
