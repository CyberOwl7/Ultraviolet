package app.ultraviolet.twitch.moderation

/** How unusual chat looks right now. */
enum class SpikeLevel {
    /** Nothing unusual. */
    CALM,
    /** Much faster than usual, but by people who look normal (hype, a big moment). */
    BUSY,
    /** Much faster than usual right after a raid came in: probably the raiders saying hi. */
    RAID,
    /** Much faster than usual and mostly first-time chatters, brand-new accounts or copy-pasted text. */
    SUSPICIOUS,
}

data class SpikeStats(
    val level: SpikeLevel,
    /** Messages per second over the last [SpikeDetector.Config.windowMillis]. */
    val messagesPerSecond: Double,
    /** The usual rate: messages per second over the [SpikeDetector.Config.baselineMillis] before that window. */
    val baselinePerSecond: Double,
    /** Distinct chatters in the window. */
    val chatters: Int,
    /** Share (0..1) of those chatters never seen in this channel before; null when not known yet for any. */
    val firstTimeShare: Double?,
    /** Share of those chatters (whose account age is known) with accounts younger than the threshold. */
    val newAccountShare: Double?,
    /** Share of the window's messages that copy another message in it (see [BotWave.normalize]). */
    val duplicateShare: Double,
    /** The raid that came in recently, if any. */
    val raidFrom: String?,
)

/**
 * Notices raids and bot waves from chat traffic: a burst far above the channel's usual rate, then whether it
 * comes from people who look new (first message here, account days old) or post copies of the same text.
 *
 * Pure and clock-free (callers pass times in milliseconds), so it is easy to test; not thread-safe, so call it
 * from one thread or under a lock. Whether a chatter is first-time and how old their account is arrive later
 * than their message (they need a database or API lookup), hence [markFirstTime] and [setAccountCreated].
 */
class SpikeDetector(private val config: Config = Config()) {
    data class Config(
        val windowMillis: Long = 10_000,
        val baselineMillis: Long = 120_000,
        /** A spike needs at least this many messages in the window... */
        val minMessages: Int = 15,
        /** ...and this rate (messages per second)... */
        val minRate: Double = 1.5,
        /** ...and this many times the usual rate. */
        val rateFactor: Double = 3.0,
        val suspiciousFirstTimeShare: Double = 0.6,
        val suspiciousNewAccountShare: Double = 0.4,
        val suspiciousDuplicateShare: Double = 0.5,
        /** Accounts younger than this count as new. */
        val newAccountMillis: Long = 7L * 24 * 3600 * 1000,
        /** A raid explains a spike for this long. */
        val raidMillis: Long = 3 * 60_000,
        /** No verdict until chat was watched this long before the window: a busy chat just opened isn't a spike. */
        val warmUpMillis: Long = 30_000,
    )

    private class Entry(val atMillis: Long, val userId: String, val key: String)

    private val entries = ArrayDeque<Entry>()
    private val firstTime = HashMap<String, Boolean>()
    private val accountCreated = HashMap<String, Long>()
    private var raid: Pair<Long, String>? = null
    private var startedAt: Long? = null

    fun onMessage(atMillis: Long, userId: String, text: String) {
        if (startedAt == null) startedAt = atMillis
        entries.addLast(Entry(atMillis, userId, BotWave.normalize(text)))
        prune(atMillis)
    }

    /** Whether [userId] chatted here before (from local history). */
    fun markFirstTime(userId: String, isFirstTime: Boolean) {
        firstTime[userId] = isFirstTime
    }

    fun setAccountCreated(userId: String, createdAtMillis: Long) {
        accountCreated[userId] = createdAtMillis
    }

    /** True when the account age of [userId] is still unknown (so the caller can look it up). */
    fun needsAccountAge(userId: String): Boolean = userId !in accountCreated

    fun onRaid(atMillis: Long, fromName: String) {
        raid = atMillis to fromName
    }

    fun stats(nowMillis: Long): SpikeStats {
        prune(nowMillis)
        val windowStart = nowMillis - config.windowMillis
        val baselineStart = windowStart - config.baselineMillis
        val window = entries.filter { it.atMillis > windowStart && it.atMillis <= nowMillis }
        val baselineCount = entries.count { it.atMillis in (baselineStart + 1)..windowStart }
        // Early on there is less history than baselineMillis; measure the usual rate over what there is.
        val oldest = entries.firstOrNull()?.atMillis ?: nowMillis
        val baselineSpan = (windowStart - maxOf(baselineStart, oldest)).coerceAtLeast(config.windowMillis)
        val rate = window.size * 1000.0 / config.windowMillis
        val baseline = baselineCount * 1000.0 / baselineSpan

        val chatters = window.map { it.userId }.distinct()
        val known = chatters.mapNotNull { firstTime[it] }
        val firstShare = if (known.isEmpty()) null else known.count { it } / known.size.toDouble()
        val ages = chatters.mapNotNull { accountCreated[it] }
        val newShare = if (ages.isEmpty()) null else
            ages.count { nowMillis - it < config.newAccountMillis } / ages.size.toDouble()
        // Only longer texts count: short emote spam ("KEKW") from many people is normal hype, ads are long.
        val copies = window.filter { it.key.length >= MIN_COPY_LENGTH }.groupBy { it.key }.values
            .filter { group -> group.map { it.userId }.distinct().size > 1 }
        val duplicateShare = if (window.isEmpty()) 0.0 else copies.sumOf { it.size } / window.size.toDouble()

        val recentRaid = raid?.takeIf { nowMillis - it.first <= config.raidMillis }?.second
        val warmedUp = startedAt?.let { windowStart - it >= config.warmUpMillis } == true
        val spike = warmedUp && window.size >= config.minMessages && rate >= config.minRate &&
            rate >= config.rateFactor * maxOf(baseline, MIN_BASELINE)
        val suspicious = spike && (
            (firstShare ?: 0.0) >= config.suspiciousFirstTimeShare ||
                (newShare ?: 0.0) >= config.suspiciousNewAccountShare ||
                (duplicateShare >= config.suspiciousDuplicateShare && chatters.size >= MIN_COPYING_CHATTERS)
            )
        val level = when {
            !spike -> SpikeLevel.CALM
            // Raiders are first-time chatters by nature; only brand-new accounts or copy-paste stay suspicious.
            recentRaid != null && (newShare ?: 0.0) < config.suspiciousNewAccountShare &&
                duplicateShare < config.suspiciousDuplicateShare -> SpikeLevel.RAID
            suspicious -> SpikeLevel.SUSPICIOUS
            else -> SpikeLevel.BUSY
        }
        return SpikeStats(level, rate, baseline, chatters.size, firstShare, newShare, duplicateShare, recentRaid)
    }

    private fun prune(nowMillis: Long) {
        val keepFrom = nowMillis - config.windowMillis - config.baselineMillis
        while (entries.isNotEmpty() && entries.first().atMillis <= keepFrom) entries.removeFirst()
        // The per-user maps only need users still in the deque; trim them now and then.
        if (firstTime.size + accountCreated.size > MAX_USERS) {
            val active = entries.mapTo(HashSet()) { it.userId }
            firstTime.keys.retainAll(active)
            accountCreated.keys.retainAll(active)
        }
    }

    private companion object {
        /** Treat a near-silent chat as this busy, so three messages after a quiet minute aren't a "spike". */
        const val MIN_BASELINE = 0.2
        const val MIN_COPYING_CHATTERS = 5
        const val MIN_COPY_LENGTH = 20
        const val MAX_USERS = 20_000
    }
}
