package app.ultraviolet.streaks

import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.catching
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Notes the streams the user watched in the app ([WatchStreaks.recordWatched]), so the streak check neither reminds
 * about them nor lurks them: the player's (screen or mini player) and the multi-view's tiles, once the picture moved
 * for [WatchStreaks.WATCHED_AFTER_MS]. Paused time doesn't count, nor do tiles beyond the two channels Twitch credits
 * ([WatchReporter.credited]). Background lurks note theirs themselves ([BackgroundLurk]).
 */
@Singleton
class WatchedStreams @Inject constructor(
    private val reporter: WatchReporter,
    private val directory: ChannelDirectory,
    private val streaks: WatchStreaks,
    @AppScope private val scope: CoroutineScope,
) {
    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch {
            val played = PlayedTime<WatchReporter.Watch>(WatchStreaks.WATCHED_AFTER_MS)
            while (true) {
                reporter.watching.first { it }
                delay(TICK_MS)
                val credited = withContext(Dispatchers.Main.immediate) { reporter.credited() }
                played.keep(reporter.active())
                // A lurk knows its stream (and notes it itself); the user's own players only their channel.
                played.add(credited.filter { it.stream == null }, TICK_MS).forEach { w -> launch { record(w.login) } }
            }
        }
    }

    private suspend fun record(login: String) {
        val user = directory.userOnceReachable(login) ?: return
        // Asked again when the read fails (a dropout in that minute). An answer of "not live" ends it: a stream that
        // starts later hasn't been watched.
        for (attempt in 1..READ_TRIES) {
            val read = catching { directory.stream(user) }
            // For the reminder only; whether the streak grew is Twitch's count alone.
            read.getOrNull()?.let { streaks.recordWatched(user.id, it.id) }
            if (read.isSuccess) return
            delay(READ_RETRY_MS)
        }
    }

    private companion object {
        const val TICK_MS = 5_000L
        const val READ_TRIES = 10
        const val READ_RETRY_MS = 60_000L
    }
}

/** How long each player has played; [add] tells which just reached [goalMs] (each once). */
internal class PlayedTime<T : Any>(private val goalMs: Long) {
    private val played = HashMap<T, Long>()

    /** Forgets every player not in [open]: a channel opened again starts at zero. */
    fun keep(open: Collection<T>) {
        played.keys.retainAll(open.toSet())
    }

    /** [playing] played for [ms] more; those that reached the goal with it. */
    fun add(playing: Collection<T>, ms: Long): List<T> = playing.filter { p ->
        val before = played[p] ?: 0L
        played[p] = before + ms
        before < goalMs && before + ms >= goalMs
    }
}
