package app.ultraviolet.playback

import app.ultraviolet.twitch.playback.LatencyMode

/**
 * Where the latency governor's level settled per kind of network (Wi-Fi / mobile data) and mode, for this run of the
 * app, kept per channel: a stream starts there (LatencyGovernor.restart) instead of a step above the floor, and a
 * switch of network mid-stream moves straight to what that network held before. Only levels the governor had a
 * reason for are kept (a raise for trouble, or a step down after a clean stretch); a session that never got that far
 * says nothing. Forgotten after [MAX_AGE_MS]: conditions on a network drift. Main player only (tiles share the
 * connection and have their own margins).
 *
 * Per channel, because a raise can't tell the viewer's connection from the streamer's: a streamer whose upload
 * struggles delivers segments late, just as a slow connection would. So another channel only starts from what was
 * learned when at least [CONFIRMING_CHANNELS] other channels needed it, and then from the lowest of them (what the
 * connection itself needed); one troubled channel no longer raises the start of the next ones until the level
 * stepped back down (that could take a quarter of an hour). The same channel, opened again, starts where it was.
 *
 * Kept across launches (PlaybackMemoryStore) with the same [MAX_AGE_MS], counted in wall-clock time: an app killed in
 * the background and opened again soon starts where it was.
 */
object LatencyMemory {
    const val MAX_AGE_MS = 30 * 60_000L
    const val CONFIRMING_CHANNELS = 2
    /** Channels remembered per network and mode (the least recently changed one goes first). */
    const val MAX_CHANNELS = 8

    private data class Key(val metered: Boolean, val mode: LatencyMode)
    data class Entry(val levelMs: Long, val atMs: Long)

    private val levels = HashMap<Key, LinkedHashMap<String, Entry>>()

    fun remember(metered: Boolean, mode: LatencyMode, channel: String?, levelMs: Long, nowMs: Long) {
        synchronized(this) {
            val channels = levels.getOrPut(Key(metered, mode)) { LinkedHashMap() }
            val name = channel.orEmpty()
            channels.remove(name) // re-added last: the order is by last change
            channels[name] = Entry(levelMs, nowMs)
            while (channels.size > MAX_CHANNELS) channels.remove(channels.keys.first())
        }
        onChange?.invoke() // outside the lock: the save reads BandwidthMemory too
    }

    /** Called after each change (PlaybackMemoryStore saves, at most once a minute). */
    @Volatile var onChange: (() -> Unit)? = null

    /** One line per level: `metered,mode,channel,levelMs,wallClockMs` ([wallNowMs] for [nowMs]), oldest first. */
    @Synchronized
    fun snapshot(nowMs: Long, wallNowMs: Long): String = levels.flatMap { (key, channels) ->
        channels.filterValues { nowMs - it.atMs <= MAX_AGE_MS }.map { (channel, e) ->
            "${key.metered},${key.mode.name},$channel,${e.levelMs},${wallNowMs - (nowMs - e.atMs)}"
        }
    }.joinToString("\n")

    /** Takes back what [snapshot] wrote, as old as it was (in wall-clock time); bad or expired lines are skipped. */
    @Synchronized
    fun restore(text: String, nowMs: Long, wallNowMs: Long) {
        for (line in text.lineSequence()) {
            val f = line.split(',')
            if (f.size != 5) continue
            val metered = f[0].toBooleanStrictOrNull() ?: continue
            val mode = LatencyMode.entries.firstOrNull { it.name == f[1] } ?: continue
            val level = f[3].toLongOrNull() ?: continue
            val age = wallNowMs - (f[4].toLongOrNull() ?: continue)
            if (age !in 0..MAX_AGE_MS) continue
            val channels = levels.getOrPut(Key(metered, mode)) { LinkedHashMap() }
            if (f[2] in channels) continue // learned in this run: newer
            channels[f[2]] = Entry(level, nowMs - age)
            while (channels.size > MAX_CHANNELS) channels.remove(channels.keys.first())
        }
    }

    @Synchronized
    fun recall(metered: Boolean, mode: LatencyMode, channel: String?, nowMs: Long): Long? {
        val channels = levels[Key(metered, mode)] ?: return null
        channels.values.removeAll { nowMs - it.atMs > MAX_AGE_MS }
        return pick(channels, channel.orEmpty())
    }

    @Synchronized
    fun clear() = levels.clear()

    /** The level to start [channel] from: its own, else the lowest of enough other channels, else none. */
    fun pick(channels: Map<String, Entry>, channel: String): Long? {
        channels[channel]?.let { return it.levelMs }
        val others = channels.filterKeys { it != channel }.values
        return if (others.size >= CONFIRMING_CHANNELS) others.minOf { it.levelMs } else null
    }
}
