package app.ultraviolet.clips

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import app.ultraviolet.channels.StoredList
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.stats.WatchTime
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.streaks.WatchReporter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import javax.inject.Inject
import javax.inject.Singleton

private val Context.catchUpStore by guardedDataStore("catch_up")

/** When a channel's stream was last watched in the app. */
@Serializable
data class LastWatched(val login: String, val at: Long)

/** What catching up needs to remember: when each channel was last watched, the clips seen, and "I'm caught up". */
@Singleton
class CatchUpStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val watchedList = StoredList(context.catchUpStore, "watched", LastWatched.serializer())
    private val seenList = StoredList(context.catchUpStore, "seen_clips", String.serializer())
    private val caughtUpKey = longPreferencesKey("caught_up_at")

    /** Login -> when it was last watched (epoch ms). */
    suspend fun watched(): Map<String, Long> = watchedList.items.first().associate { it.login to it.at }

    suspend fun setWatched(logins: Collection<String>, now: Long = System.currentTimeMillis()) {
        if (logins.isNotEmpty()) watchedList.edit { withWatched(it, logins, now) }
    }

    /** With the watch stats: they are the same kind of record. */
    suspend fun clearWatched() = watchedList.edit { emptyList() }

    /** IDs of the clips played. */
    val seen: Flow<Set<String>> = seenList.items.map { it.toSet() }

    suspend fun setSeen(clipId: String) = seenList.edit { list -> (list - clipId + clipId).takeLast(MAX_SEEN) }

    /** When the user last said they are caught up (epoch ms); 0: never, or taken back. */
    suspend fun caughtUpAt(): Long = context.catchUpStore.data.first()[caughtUpKey] ?: 0L

    suspend fun setCaughtUpAt(at: Long) {
        context.catchUpStore.edit { it[caughtUpKey] = at }
    }

    companion object {
        /** More than two weeks of clips, after which they are too old to come up again. */
        private const val MAX_SEEN = 1_000
        private const val MAX_CHANNELS = 1_000

        internal fun withWatched(list: List<LastWatched>, logins: Collection<String>, now: Long): List<LastWatched> {
            val names = logins.map { it.lowercase() }.toSet()
            return (names.map { LastWatched(it, now) } + list.filter { it.login !in names }).take(MAX_CHANNELS)
        }
    }
}

/**
 * Notes when a channel was last watched: a stream in the player, the mini player or a multi-view tile that has played
 * for [COUNTS_AFTER_MS]. Not what the app lurks in the background, nor lurk mode without sound: nobody saw those. Off
 * with the watch stats' switch.
 */
@Singleton
class LastWatchedLog @Inject constructor(
    private val reporter: WatchReporter,
    private val nowPlaying: NowPlaying,
    private val watchTime: WatchTime,
    private val store: CatchUpStore,
    @AppScope private val scope: CoroutineScope,
) {
    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch {
            watchTime.enabled.collectLatest { on -> if (on) note() }
        }
    }

    private suspend fun note() {
        val played = HashMap<WatchReporter.Watch, Long>()
        while (true) {
            reporter.watching.first { it }
            delay(TICK_MS)
            val watched = withContext(Dispatchers.Main.immediate) {
                val choices = nowPlaying.choices.value
                val unseen = choices.lurking && !choices.lurkSound
                reporter.playing().filter { w -> w.rank().let { it < WatchReporter.RANK_LURK && !(it == WatchReporter.RANK_PLAYER && unseen) } }
            }
            played.keys.retainAll(reporter.active().toSet())
            watched.forEach { played[it] = (played[it] ?: 0L) + TICK_MS }
            store.setWatched(watched.filter { played.getValue(it) >= COUNTS_AFTER_MS }.map { it.login })
        }
    }

    private companion object {
        const val TICK_MS = 30_000L
        /** A look into a stream for less than this isn't watching it. */
        const val COUNTS_AFTER_MS = 3 * 60_000L
    }
}
