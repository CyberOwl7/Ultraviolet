package app.ultraviolet.playback

/**
 * How fast each kind of network (Wi-Fi / mobile data) turned out to be, for this run of the app: the player's
 * bandwidth estimate (LiveBandwidth) and the most it has seen. A new stream on the same network picks its first
 * quality from that instead of Media3's guess for the network type, which can be far too optimistic (a stall right
 * after the start) or too timid (a blurry start); a switch between Wi-Fi and mobile data mid-stream moves to what
 * the new network managed before (see LiveBandwidthMeter.onNetwork). Forgotten after [MAX_AGE_MS], like
 * LatencyMemory: conditions on a network drift.
 *
 * Kept across launches too (PlaybackMemoryStore): a measurement up to [RESTORE_MAX_AGE_MS] old is taken back at the
 * next start, so the first stream of a launch starts at the quality the network managed last time instead of
 * Media3's guess; it then counts as fresh for [MAX_AGE_MS] and the first segments measure the real speed.
 */
object BandwidthMemory {
    const val MAX_AGE_MS = 30 * 60_000L
    /** The oldest measurement taken back at a launch. */
    const val RESTORE_MAX_AGE_MS = 12 * 60 * 60_000L

    data class Known(val estimate: Long, val ceiling: Long)

    /** [olderMs]: how old it was already when it was taken back at a launch ([restore]). */
    private class Entry(val known: Known, val atMs: Long, val olderMs: Long = 0)

    private val byNetwork = HashMap<Boolean, Entry>()

    /** Called after each change (PlaybackMemoryStore saves, at most once a minute). */
    @Volatile var onChange: (() -> Unit)? = null

    fun remember(metered: Boolean, known: Known, nowMs: Long) {
        if (known.estimate <= 0) return
        synchronized(this) { byNetwork[metered] = Entry(known, nowMs) }
        onChange?.invoke() // outside the lock: the save reads LatencyMemory too
    }

    /** One line per network: `metered,estimate,ceiling,wallClockMs` ([wallNowMs] for [nowMs]). */
    @Synchronized
    fun snapshot(nowMs: Long, wallNowMs: Long): String = byNetwork.entries
        .filter { nowMs - it.value.atMs <= MAX_AGE_MS }
        .joinToString("\n") { (metered, e) -> "$metered,${e.known.estimate},${e.known.ceiling},${wallNowMs - (nowMs - e.atMs) - e.olderMs}" }

    /** Takes back what [snapshot] wrote, up to [RESTORE_MAX_AGE_MS] old, as measured at [nowMs]; bad lines are skipped. */
    @Synchronized
    fun restore(text: String, nowMs: Long, wallNowMs: Long) {
        for (line in text.lineSequence()) {
            val f = line.split(',')
            if (f.size != 4) continue
            val metered = f[0].toBooleanStrictOrNull() ?: continue
            val estimate = f[1].toLongOrNull()?.takeIf { it > 0 } ?: continue
            val ceiling = f[2].toLongOrNull() ?: continue
            val age = wallNowMs - (f[3].toLongOrNull() ?: continue)
            if (age !in 0..RESTORE_MAX_AGE_MS || metered in byNetwork) continue
            byNetwork[metered] = Entry(Known(estimate, maxOf(ceiling, estimate)), nowMs, olderMs = age)
        }
    }

    @Synchronized
    fun recall(metered: Boolean, nowMs: Long): Known? {
        val entry = byNetwork[metered] ?: return null
        if (nowMs - entry.atMs > MAX_AGE_MS) {
            byNetwork.remove(metered)
            return null
        }
        return entry.known
    }

    @Synchronized
    fun clear() = byNetwork.clear()

    /**
     * Where the estimate goes when the network changes from [wasMetered] (null: not known yet) to [metered]; null =
     * leave it. Known before: that. Unknown mobile data: no more than [MOBILE_START_BPS] (a quality the handover is
     * unlikely to stall on; the first complete segments measure the real speed). Unknown Wi-Fi: the current
     * estimate, with room to climb to [guessBps] (Media3's guess for the network type).
     */
    fun onSwitch(wasMetered: Boolean?, metered: Boolean, current: Known, guessBps: Long, nowMs: Long): Known? {
        recall(metered, nowMs)?.let { return it }
        return when {
            wasMetered == null -> null // the first network the player hears of: its initial guess stands
            metered -> Known(minOf(current.estimate, MOBILE_START_BPS), minOf(current.ceiling, maxOf(guessBps, MOBILE_START_BPS)))
            else -> Known(current.estimate, maxOf(current.ceiling, guessBps))
        }
    }

    /** About 720p30 / a fast 480p on Twitch: what an unknown mobile connection starts with after a handover. */
    const val MOBILE_START_BPS = 2_500_000L
}
