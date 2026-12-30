package app.ultraviolet.streaks

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.ultraviolet.channels.channelLogins
import app.ultraviolet.channels.withChannel
import app.ultraviolet.di.AppScope
import app.ultraviolet.session.SessionStore
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.getChannelClips
import app.ultraviolet.ui.common.epochMillis
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

private val Context.watchStreaks by guardedDataStore("watch_streaks")

/** A channel the user wants to keep their watch streak in. */
data class StreakChannel(val id: String, val login: String)

/**
 * The user's own watch streak in a channel: [count] as Twitch last told it (a milestone shared in chat, at
 * [atMillis]; null when none was seen), and when Twitch last paid its watch streak bonus there ([keptAtMillis],
 * from the points events; see StreakEarned).
 */
data class KnownStreak(val count: Int?, val atMillis: Long, val keptAtMillis: Long? = null) {
    /** The bonus came within [KEPT_FOR_MS]: most likely during this stream (Twitch pays it once per stream). */
    fun keptRecently(now: Long = System.currentTimeMillis()): Boolean = keptAtMillis != null && now - keptAtMillis in 0 until KEPT_FOR_MS

    companion object {
        const val KEPT_FOR_MS = 12 * 60 * 60_000L

        /** The shared milestone ([shared], if any) with the last streak bonus time ([keptAt], if any). */
        fun merge(shared: KnownStreak?, keptAt: Long?): KnownStreak? = when {
            shared != null -> shared.copy(keptAtMillis = keptAt)
            keptAt != null -> KnownStreak(null, 0L, keptAt)
            else -> null
        }
    }
}

data class StreakPrefs(
    val channels: List<StreakChannel> = emptyList(),
    /** The reminder offers to start lurk mode (one tap; Android doesn't let an app start playback by itself). */
    val offerLurk: Boolean = false,
    /** A notification when Twitch pays the watch streak bonus (the chat card comes either way). */
    val notifyKept: Boolean = false,
    /** The Following page shows each channel's streak status (see StreakStatus). */
    val showOnFeed: Boolean = true,
    /** A missed stream of a picked channel: play its past broadcast in the background to save the streak (StreakSaver). */
    val autoSave: Boolean = false,
    /** The auto-lurk list: channels lurked in the background by turns while auto-lurk is on (see LurkPlan). */
    val lurkChannels: List<StreakChannel> = emptyList(),
    /** Lurk priorities set by the user, in percent by channel ID (see [lurkPercent]). */
    val lurkPercents: Map<String, Int> = emptyMap(),
) {
    /** [channelId]'s share of the lurking time by turns, against the other channels' (LurkPlan). */
    fun lurkPercent(channelId: String): Int = lurkPercents[channelId] ?: LurkPlan.DEFAULT_PERCENT

    /** Every channel the check looks at: the watch streak list and the auto-lurk list (once each). */
    val allChannels: List<StreakChannel> get() = (channels + lurkChannels).distinctBy { it.id }
}

/**
 * Watch streaks. Twitch has no API for them: the app only learns a streak when a viewer shares a milestone in chat
 * (IRC `viewermilestone`, category `watch-streak`; recent-messages history included), so it remembers the user's
 * own ones per channel. For channels the user marks, a check every ~15 minutes ([StreakWorker]) reminds them when
 * the channel is live and they haven't watched this stream yet. Off by default (no channels marked).
 *
 * How long or how Twitch counts a view for a streak isn't documented; the app counts a stream as watched after
 * [WATCHED_AFTER_MS] of it playing here, and whether a third-party player (anonymous unless the twitch.tv login is
 * set in Settings) counts at all is unknown.
 */
@Singleton
class WatchStreaks @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    @AppScope private val scope: CoroutineScope,
    private val creatorSupport: CreatorSupport,
    private val dropsPrefs: app.ultraviolet.drops.DropsPrefs,
) {
    private val channelsKey = stringSetPreferencesKey("channels") // "id:login"
    private val lurkChannelsKey = stringSetPreferencesKey("lurk_channels") // "id:login"
    private val lurkPercentsKey = stringSetPreferencesKey("lurk_percents") // "id:percent", only those changed from the default
    /** Streams the user stopped a background lurk in (from its notification): not lurked again. Latest few. */
    private val lurkStoppedKey = stringSetPreferencesKey("lurk_stopped")
    /** Streams left alone for a while after the user stopped their lurk ([RestingStreams]). */
    private val lurkRestingKey = stringSetPreferencesKey("lurk_resting")
    private fun lurkedKey(channelId: String) = stringPreferencesKey("lurked_$channelId") // "streamId:millis" lurked in it
    /** When the app first saw the channel offline after its session's last stream: "streamId:millis". */
    private fun offlineKey(channelId: String) = stringPreferencesKey("offline_$channelId")
    private val offerLurkKey = booleanPreferencesKey("offer_lurk")
    private val notifyKeptKey = booleanPreferencesKey("notify_kept")
    private val showOnFeedKey = booleanPreferencesKey("show_on_feed")
    private val autoSaveKey = booleanPreferencesKey("auto_save")
    private fun savingKey(channelId: String) = stringPreferencesKey("saving_$channelId") // "streamId:videoId": save started
    private fun savedKey(channelId: String) = stringPreferencesKey("saved_$channelId") // stream ID whose past broadcast was watched
    private fun toldKey(channelId: String) = stringPreferencesKey("missed_told_$channelId") // stream ID: told, its save still tried
    private fun missedKey(channelId: String) = stringPreferencesKey("missed_$channelId") // stream ID: missed, told or handled
    private fun streakKey(channelId: String) = stringPreferencesKey("streak_$channelId") // "count:millis"
    private fun watchedKey(channelId: String) = stringPreferencesKey("watched_$channelId") // "streamId:millis"
    private fun notifiedKey(channelId: String) = stringPreferencesKey("notified_$channelId") // stream ID
    private fun recheckedKey(channelId: String) = stringPreferencesKey("rechecked_$channelId") // stream ID
    private fun sessionKey(channelId: String) = stringPreferencesKey("session_$channelId") // StreakSession.encode
    private fun keptKey(channelId: String) = stringPreferencesKey("kept_$channelId") // millis
    /** Old builds' provisional "1-stream streak" marker (assumed from time watched); only removed now. */
    private fun firstKey(channelId: String) = stringPreferencesKey("first_$channelId")
    /** A "no streak" read that would clear a stored count, waiting for a second one to confirm it; millis. */
    private fun zeroKey(channelId: String) = stringPreferencesKey("zero_$channelId")
    private fun sinceKey(channelId: String) = stringPreferencesKey("streak_since_$channelId") // millis
    /** The count before and when it was last read: "millis:count" (older builds: "millis"). */
    private fun prevKey(channelId: String) = stringPreferencesKey("streak_prev_$channelId")
    /** A few builds kept the count before here; read until the next change of the count moves it to [prevKey]. */
    private fun oldPrevCountKey(channelId: String) = stringPreferencesKey("streak_prevcount_$channelId")
    /** The missed stream StreakSaveService couldn't save (only it writes this; telling the user clears it). */
    private fun saveFailedKey(channelId: String) = stringPreferencesKey("save_failed_$channelId") // stream ID
    /** When the missed stream's save last played through ([savedKey]): "streamId:millis". */
    private fun savedAtKey(channelId: String) = stringPreferencesKey("saved_at_$channelId")
    /** How often the missed stream's save was played without Twitch confirming it: "streamId:count". */
    private fun saveTriesKey(channelId: String) = stringPreferencesKey("save_tries_$channelId")
    /** Twitch's answer read while the channel was offline after its last stream ([AfterStream.encode]). */
    private fun afterKey(channelId: String) = stringPreferencesKey("after_$channelId")
    /** What happened to the streak ([StreakHistory.encode]); empty once cleared, missing before the first event. */
    private fun historyKey(channelId: String) = stringPreferencesKey(HISTORY + channelId)
    private fun bestKey(channelId: String) = stringPreferencesKey("best_$channelId") // the longest count
    /** The channel as last looked up, "login:name": its history stays readable offline and after unfollowing it. */
    private fun nameKey(channelId: String) = stringPreferencesKey("name_$channelId")

    val prefs: Flow<StreakPrefs> = context.watchStreaks.data.map { p ->
        StreakPrefs(
            channels = listed(p[channelsKey]),
            offerLurk = p[offerLurkKey] ?: false,
            notifyKept = p[notifyKeptKey] ?: false,
            showOnFeed = p[showOnFeedKey] ?: true,
            autoSave = p[autoSaveKey] ?: false,
            lurkChannels = listed(p[lurkChannelsKey]),
            lurkPercents = percents(p[lurkPercentsKey]),
        )
    }.distinctUntilChanged()

    private fun listed(stored: Set<String>?): List<StreakChannel> =
        stored.channelLogins().map { (id, login) -> StreakChannel(id, login) }.sortedBy { it.login }

    private fun percents(stored: Set<String>?): Map<String, Int> =
        stored.channelLogins().mapNotNull { (id, percent) -> percent.toIntOrNull()?.let { id to it.coerceIn(0, 100) } }.toMap()

    fun isMarked(channelId: String): Flow<Boolean> = prefs.map { p -> p.channels.any { it.id == channelId } }.distinctUntilChanged()

    fun isLurkListed(channelId: String): Flow<Boolean> = prefs.map { p -> p.lurkChannels.any { it.id == channelId } }.distinctUntilChanged()

    fun streak(channelId: String): Flow<KnownStreak?> = context.watchStreaks.data.map { p ->
        val shared = p[streakKey(channelId)]?.let { v ->
            val count = v.substringBefore(':').toIntOrNull() ?: return@let null
            KnownStreak(count, v.substringAfter(':').toLongOrNull() ?: 0L)
        }
        // 0 is Twitch saying "no streak" (none yet, or broken): nothing to show, not the old number.
        // Only Twitch's count is shown: time watched here is no proof the stream counted.
        val told = shared?.takeIf { (it.count ?: 0) > 0 }
        KnownStreak.merge(told, p[keptKey(channelId)]?.toLongOrNull())
    }.distinctUntilChanged()

    suspend fun setMarked(channelId: String, login: String, on: Boolean) {
        context.watchStreaks.edit { it[channelsKey] = it[channelsKey].withChannel(channelId, login.lowercase(), on) }
        scheduleWorker()
    }

    /** The check runs while a list has channels, creator support is on or Drops › Farm drops is. */
    suspend fun scheduleWorker() =
        StreakWorker.schedule(context, prefs.first().allChannels.isNotEmpty() || creatorSupport.current().enabled || dropsPrefs.current().farm)

    /** Puts [channelId] on the auto-lurk list or takes it off. */
    suspend fun setLurkListed(channelId: String, login: String, on: Boolean) {
        context.watchStreaks.edit { p ->
            p[lurkChannelsKey] = p[lurkChannelsKey].withChannel(channelId, login.lowercase(), on)
            if (!on) {
                p.remove(lurkedKey(channelId))
                p[lurkPercentsKey] = p[lurkPercentsKey].withChannel(channelId, "", on = false)
            }
        }
        scheduleWorker()
    }

    /** Sets the lurk priority of [channelId], on the auto-lurk list, to [percent]. It counts from the next turn on. */
    suspend fun setLurkPercent(channelId: String, percent: Int) {
        var before = 0
        context.watchStreaks.edit { p ->
            before = percents(p[lurkPercentsKey])[channelId] ?: LurkPlan.DEFAULT_PERCENT
            // Taken off the list in the meantime: nothing to keep.
            if (listed(p[lurkChannelsKey]).none { it.id == channelId }) return@edit
            p[lurkPercentsKey] = p[lurkPercentsKey].withChannel(channelId, percent.coerceIn(0, 100).toString(), on = percent != LurkPlan.DEFAULT_PERCENT)
        }
        // It got no turns until now: a lane may be free for it already.
        if (before == 0 && percent > 0) StreakWorker.runSoon(context)
    }

    /** What a record stored as "streamId:value" says about [streamId]; null when there's none or it is another stream's. */
    private fun Preferences.valueFor(key: Preferences.Key<String>, streamId: String): String? =
        this[key]?.takeIf { it.substringBefore(':') == streamId }?.substringAfter(':')

    /** How long the background lurk played [streamId] of each of [channelIds] (0: not lurked in that stream). */
    suspend fun lurked(streamIds: Map<String, String>): Map<String, Long> {
        val p = context.watchStreaks.data.first()
        return streamIds.mapValues { (channelId, streamId) -> p.valueFor(lurkedKey(channelId), streamId)?.toLongOrNull() ?: 0L }
    }

    /** The background lurk played [streamId] of [channelId] for [millis] more. */
    suspend fun addLurked(channelId: String, streamId: String, millis: Long) = context.watchStreaks.edit { p ->
        val before = p.valueFor(lurkedKey(channelId), streamId)?.toLongOrNull() ?: 0L
        p[lurkedKey(channelId)] = "$streamId:${before + millis.coerceAtLeast(0)}"
    }

    /**
     * [channelId] is offline at [now]: when the app first saw it so after [session]'s last stream (noted now if
     * not yet). Clips of that stream were all made by then (see StreakStatus.clipWindow).
     */
    suspend fun sawOffline(channelId: String, session: StreakSession, now: Long = System.currentTimeMillis()): Long {
        val last = session.streamIds.lastOrNull() ?: return now
        val key = offlineKey(channelId)
        context.watchStreaks.data.first().valueFor(key, last)?.toLongOrNull()?.let { return it }
        context.watchStreaks.edit { it[key] = "$last:$now" }
        return now
    }

    /** [sawOffline] for many channels ([sessions]: channel ID -> its last one), written at most once for all of them. */
    suspend fun sawOffline(sessions: Map<String, StreakSession>, now: Long = System.currentTimeMillis()) {
        val p = context.watchStreaks.data.first()
        val new = sessions.mapNotNull { (id, session) ->
            session.streamIds.lastOrNull()?.takeIf { p.valueFor(offlineKey(id), it)?.toLongOrNull() == null }?.let { offlineKey(id) to "$it:$now" }
        }
        if (new.isNotEmpty()) context.watchStreaks.edit { it.putAll(*new.toTypedArray()) }
    }

    /** Streams the user stopped a background lurk in: not lurked (nor reminded of) again, or not yet ([setLurkResting]). */
    suspend fun lurkStopped(now: Long = System.currentTimeMillis()): Set<String> {
        val p = context.watchStreaks.data.first()
        return p[lurkStoppedKey].orEmpty() + RestingStreams.now(p[lurkRestingKey].orEmpty(), now)
    }

    /** [streamId] is left alone until [until]. Stored: the app's process often ends soon after its lurk. */
    suspend fun setLurkResting(streamId: String, until: Long) = context.watchStreaks.edit { p ->
        p[lurkRestingKey] = RestingStreams.add(p[lurkRestingKey].orEmpty(), streamId, until, System.currentTimeMillis())
    }

    suspend fun setLurkStopped(streamId: String) = context.watchStreaks.edit { p ->
        p[lurkStoppedKey] = (p[lurkStoppedKey].orEmpty().toList().takeLast(MAX_STOPPED - 1) + streamId).toSet()
    }

    private fun historyOf(p: Preferences, channelId: String): List<StreakEvent> =
        p[historyKey(channelId)]?.let(StreakHistory::decode)
            ?: StreakHistory.fromRecords(countStateOf(p, channelId), p[keptKey(channelId)]?.toLongOrNull())

    /** Call it before the records [change] is about are written: the first event starts from them. */
    private fun note(p: MutablePreferences, channelId: String, change: (List<StreakEvent>) -> List<StreakEvent>) {
        val before = historyOf(p, channelId)
        val after = change(before)
        if (after == before) return
        p[historyKey(channelId)] = StreakHistory.encode(after)
        StreakHistory.best(before + after)?.let { best -> if (best > (p[bestKey(channelId)]?.toIntOrNull() ?: 0)) p[bestKey(channelId)] = best.toString() }
    }

    /**
     * Every channel with a streak, a streak history or a place on one of the lists, as it changes. [live]: the ones live
     * now (null: not known yet, so no status is told).
     */
    fun records(live: Set<String>?): Flow<List<StreakRecord>> = context.watchStreaks.data.map { p ->
        val now = System.currentTimeMillis()
        val marked = p[channelsKey].channelLogins()
        val listed = marked + p[lurkChannelsKey].channelLogins()
        val known = p.asMap().keys.mapNotNull { key -> RECORD_KEY.matchEntire(key.name)?.groupValues?.get(1) }
        (listed.keys + known).distinct().mapNotNull { id ->
            val state = countStateOf(p, id)
            val count = state?.count?.takeIf { it > 0 }
            val events = historyOf(p, id)
            if (count == null && events.isEmpty() && id !in listed) return@mapNotNull null
            val name = p[nameKey(id)]
            StreakRecord(
                channelId = id,
                login = name?.substringBefore(':') ?: listed[id],
                name = name?.substringAfter(':') ?: listed[id],
                count = count,
                best = listOfNotNull(count, p[bestKey(id)]?.toIntOrNull(), StreakHistory.best(events)).maxOrNull(),
                readAtMillis = state?.readAtMillis?.takeIf { it > 0 },
                keptAtMillis = p[keptKey(id)]?.toLongOrNull(),
                status = live?.let { statusOf(p, id, id in it, id in marked, now) },
                events = events,
            )
        }
    }.distinctUntilChanged()

    /** The channels of [records] as Twitch names them now: ID -> (login, display name). */
    suspend fun rememberNames(names: Map<String, Pair<String, String>>) {
        if (names.isEmpty()) return
        context.watchStreaks.edit { p -> names.forEach { (id, name) -> p[nameKey(id)] = "${name.first}:${name.second}" } }
    }

    /** Deletes what happened to the streaks so far; the streaks themselves, and what keeps them going, stay. */
    suspend fun clearHistory() = context.watchStreaks.edit { p ->
        p.asMap().keys.mapNotNull { key -> RECORD_KEY.matchEntire(key.name)?.groupValues?.get(1) }.toSet().forEach { id ->
            p[historyKey(id)] = ""
            p.remove(bestKey(id))
        }
    }

    suspend fun setOfferLurk(on: Boolean) = context.watchStreaks.edit { it[offerLurkKey] = on }

    suspend fun setNotifyKept(on: Boolean) = context.watchStreaks.edit { it[notifyKeptKey] = on }

    suspend fun setShowOnFeed(on: Boolean) = context.watchStreaks.edit { it[showOnFeedKey] = on }

    suspend fun setAutoSave(on: Boolean) = context.watchStreaks.edit { it[autoSaveKey] = on }

    /** The streak session of [channelId] the app last saw live (see [sawLive]), if any. */
    suspend fun session(channelId: String): StreakSession? =
        context.watchStreaks.data.first()[sessionKey(channelId)]?.let(StreakSession::decode)

    /** The streak sessions of [channelIds] that the app saw live (one read for all of them). */
    suspend fun sessions(channelIds: Collection<String>): Map<String, StreakSession> {
        val p = context.watchStreaks.data.first()
        return channelIds.mapNotNull { id -> p[sessionKey(id)]?.let(StreakSession::decode)?.let { id to it } }.toMap()
    }

    /** What the app can tell about the streak in [channelId] now (see [StreakStatus.of]). */
    suspend fun status(channelId: String, live: Boolean, marked: Boolean, now: Long = System.currentTimeMillis()): StreakStatus? =
        statusOf(context.watchStreaks.data.first(), channelId, live, marked, now)

    /**
     * [status] as it changes: on every change to the streak records (count, bonus, sighting, watch). Time-based
     * moves (a missed stream's deadline passing) need the caller to collect it again now and then.
     */
    fun statusFlow(channelId: String, live: Boolean, marked: Boolean): Flow<StreakStatus?> =
        context.watchStreaks.data.map { p -> statusOf(p, channelId, live, marked, System.currentTimeMillis()) }.distinctUntilChanged()

    /** [recordId]: a channel's, or its [owedId]. */
    private fun statusOf(p: Preferences, recordId: String, live: Boolean, marked: Boolean, now: Long): StreakStatus? {
        val channelId = channelOf(recordId)
        return StreakStatus.of(
            live = live,
            session = p[sessionKey(recordId)]?.let(StreakSession::decode),
            watched = p[watchedKey(recordId)]?.let(Watched::parse),
            keptAtMillis = p[keptKey(channelId)]?.toLongOrNull(),
            countState = countStateOf(p, channelId),
            marked = marked,
            savedStreamId = p[savedKey(recordId)],
            now = now,
            after = p[afterKey(recordId)]?.let(AfterStream::decode),
        )
    }

    /** What is kept of a missed stream and its save, next to its session. */
    private val missedKeys: List<(String) -> Preferences.Key<String>> = listOf(
        ::sessionKey, ::offlineKey, ::afterKey, ::missedKey, ::toldKey, ::savingKey, ::saveFailedKey, ::savedKey, ::savedAtKey, ::saveTriesKey,
    )

    /**
     * [next] becomes [channelId]'s latest session. When the one before it was missed and can still be saved, its records
     * move to the channel's [owedId] first: a new stream doesn't take the time away that Twitch gives to save the last
     * one. Of two missed streams still to save, the earlier one stays there (its time is over first). One watched here
     * moves too while Twitch hasn't said whether it counted, unless that would push out a missed one.
     */
    private fun begin(p: MutablePreferences, channelId: String, next: StreakSession, now: Long) {
        val prev = p[sessionKey(channelId)]?.let(StreakSession::decode)
        val owed = owedId(channelId)
        val moves = prev != null && next.streamIds.none { it in prev.streamIds } && when (statusOf(p, channelId, live = false, marked = true, now)) {
            is StreakStatus.Missed, is StreakStatus.Saving -> !waiting(p, owed, now)
            is StreakStatus.Unconfirmed -> statusOf(p, owed, live = false, marked = true, now).let { it == null || !open(it) }
            else -> false
        }
        if (prev != null && moves) {
            for (key in missedKeys) {
                val value = p[key(channelId)]
                if (value != null) p[key(owed)] = value else p.remove(key(owed))
                p.remove(key(channelId))
            }
            // Copied, not moved: the channel's may be about the new stream already.
            val watched = p[watchedKey(channelId)]?.takeIf { Watched.parse(it).streamId in prev.streamIds }
            if (watched != null) p[watchedKey(owed)] = watched else p.remove(watchedKey(owed))
            // Never seen offline: its clips were made before the new stream began at the latest.
            val last = prev.streamIds.last()
            if (p.valueFor(offlineKey(owed), last) == null) p[offlineKey(owed)] = "$last:${next.startMillis.takeIf { it > 0 } ?: now}"
        }
        p[sessionKey(channelId)] = next.encode()
    }

    /** A save may still be due: missed, saved without Twitch's word yet, or watched here and Twitch not asked whether it counted. */
    private fun open(status: StreakStatus): Boolean =
        status is StreakStatus.Missed || status is StreakStatus.Saving || status is StreakStatus.Unconfirmed

    /** A missed stream whose save hasn't started, nor was the user told. */
    private fun waiting(p: Preferences, recordId: String, now: Long): Boolean {
        val status = statusOf(p, recordId, live = false, marked = true, now) as? StreakStatus.Missed ?: return false
        return !missedMarks(status.streamId, p[missedKey(recordId)], p[saveFailedKey(recordId)]).first
    }

    /**
     * The [owedId] of [channelId] while a stream from before its latest one may still need its save ([open]): what the functions
     * for a missed stream and its save take in place of a channel's ID. Null when there is none (any more).
     */
    suspend fun owed(channelId: String, now: Long = System.currentTimeMillis()): String? {
        val owed = owedId(channelId)
        val p = context.watchStreaks.data.first()
        if (p[sessionKey(owed)] == null) return null
        fun due(p: Preferences) = statusOf(p, owed, live = false, marked = true, now)?.let(::open) == true
        if (due(p)) return owed
        context.watchStreaks.edit { e ->
            if (!due(e)) {
                missedKeys.forEach { e.remove(it(owed)) }
                e.remove(watchedKey(owed))
            }
        }
        return null
    }

    /** Where the records of [channelId]'s missed [streamId] are now: a new stream may have begun while its save played. */
    private fun recordOf(p: Preferences, channelId: String, streamId: String): String =
        owedId(channelId).takeIf { p[sessionKey(it)]?.let(StreakSession::decode)?.streamIds?.contains(streamId) == true } ?: channelId

    /** The missed stream in [channelId] for StreakWorker to handle, if there is one now (one read for all of it). */
    suspend fun missedStream(channelId: String, now: Long = System.currentTimeMillis()): MissedStream? {
        val p = context.watchStreaks.data.first()
        val status = statusOf(p, channelId, live = false, marked = true, now) as? StreakStatus.Missed ?: return null
        val session = p[sessionKey(channelId)]?.let(StreakSession::decode) ?: return null
        val (handled, failed) = missedMarks(status.streamId, p[missedKey(channelId)], p[saveFailedKey(channelId)])
        return MissedStream(
            status = status,
            session = session,
            handled = handled,
            saveFailed = failed,
            videoId = p.valueFor(savingKey(channelId), status.streamId),
        )
    }

    /**
     * The user (or StreakSaver) set out to save the missed [streamId] of [channelId] by watching [videoId]: a past
     * broadcast's ID, or [SaveTarget.encode] of the stream's clips.
     */
    suspend fun startSaving(channelId: String, streamId: String, videoId: String) =
        context.watchStreaks.edit { it[savingKey(channelId)] = "$streamId:$videoId" }

    /**
     * The save waiting for [id] (a past broadcast or one of the clips picked to save a missed streak), as
     * [startSaving] stored it (pass it to [vodWatched]); null: none.
     */
    suspend fun saveTargetFor(id: String): String? = context.watchStreaks.data.first().asMap().entries.firstNotNullOfOrNull { (key, value) ->
        val target = (value as? String)?.takeIf { key.name.startsWith("saving_") }?.substringAfter(':') ?: return@firstNotNullOfOrNull null
        target.takeIf { SaveTarget.decode(it)?.covers(id) == true }
    }

    /**
     * [videoId] played here for [StreakStatus.SAVE_WATCH_MS]: if it is a past broadcast picked to save a missed
     * streak, that stream counts as saved (as far as the app can tell). True when it was one.
     */
    suspend fun vodWatched(videoId: String): Boolean {
        var found = false
        context.watchStreaks.edit { p ->
            p.asMap().entries.toList().forEach { (key, value) ->
                val v = value as? String ?: return@forEach
                if (!key.name.startsWith("saving_") || v.substringAfter(':') != videoId) return@forEach
                val channelId = key.name.removePrefix("saving_")
                val streamId = v.substringBefore(':')
                p[savedKey(channelId)] = streamId
                p[savedAtKey(channelId)] = "$streamId:${System.currentTimeMillis()}"
                // Played through: the save's "not saved" mark (set while it plays, see setSaveFailed) is off.
                if (p[saveFailedKey(channelId)] == streamId) p.remove(saveFailedKey(channelId))
                found = true
            }
        }
        return found
    }

    /** When the save of [channelId]'s missed [streamId] last played through (null: not known). */
    suspend fun savedAt(channelId: String, streamId: String): Long? =
        context.watchStreaks.data.first().valueFor(savedAtKey(channelId), streamId)?.toLongOrNull()

    /** How often the save of [channelId]'s missed [streamId] played without Twitch confirming it. */
    suspend fun saveTries(channelId: String, streamId: String): Int = triesOf(context.watchStreaks.data.first(), channelId, streamId)

    private fun triesOf(p: Preferences, channelId: String, streamId: String): Int = p.valueFor(saveTriesKey(channelId), streamId)?.toIntOrNull() ?: 0

    /**
     * Twitch still has [channelId]'s missed [streamId] suspended after its save played: it is missed again (a new
     * target is picked and played on the next check), and the try is counted.
     */
    suspend fun retrySave(channelId: String, streamId: String) = context.watchStreaks.edit { p ->
        p[saveTriesKey(channelId)] = "$streamId:${triesOf(p, channelId, streamId) + 1}"
        p.remove(savedKey(channelId))
        p.remove(savedAtKey(channelId))
        p.remove(savingKey(channelId))
        p.remove(saveFailedKey(channelId))
        if (p[missedKey(channelId)] == streamId) p.remove(missedKey(channelId))
    }

    /**
     * A stream of [channelId] the check never saw live (it ran between two checks, e.g. while Android held them back),
     * found from its past broadcast: [session] becomes the channel's latest one if [seen] is still the one stored.
     */
    suspend fun adoptUnseen(channelId: String, seen: StreakSession?, session: StreakSession): Boolean {
        var adopted = false
        context.watchStreaks.edit { p ->
            val now = p[sessionKey(channelId)]?.let(StreakSession::decode)
            if (now == seen) {
                begin(p, channelId, session, System.currentTimeMillis())
                adopted = true
            }
        }
        return adopted
    }

    /**
     * StreakWorker is done with the missed [streamId] of [channelId] for now: its save started, or there is nothing to
     * save. A failed save's mark ([setSaveFailed]) stays: that save may fail before this is written.
     */
    suspend fun setMissedHandled(channelId: String, streamId: String) = context.watchStreaks.edit { it[missedKey(recordOf(it, channelId, streamId))] = streamId }

    /** The user was told about the missed [streamId] early ([setMissedToldEarly]). */
    suspend fun missedToldEarly(channelId: String, streamId: String): Boolean = context.watchStreaks.data.first()[toldKey(channelId)] == streamId

    /** The user was told about the missed [streamId] because Android doesn't let its save start: still saved if it can be later. */
    suspend fun setMissedToldEarly(channelId: String, streamId: String) = context.watchStreaks.edit { it[toldKey(channelId)] = streamId }

    /** The user was told about the missed [streamId] (a failed save included): done with it. */
    suspend fun setMissedTold(channelId: String, streamId: String) = context.watchStreaks.edit {
        val record = recordOf(it, channelId, streamId)
        it[missedKey(record)] = streamId
        it.remove(saveFailedKey(record))
    }

    /**
     * StreakSaveService couldn't save the missed [streamId]: the next check tries again or tells the user instead.
     * Also set when its save starts, until it played through ([vodWatched]): a save cut short with the app's process
     * then reads as failed, not as under way.
     */
    suspend fun setSaveFailed(channelId: String, streamId: String) = context.watchStreaks.edit { it[saveFailedKey(recordOf(it, channelId, streamId))] = streamId }

    /**
     * Twitch's answer about the streak in [channelId], [read] while it was offline after a stream: kept with the
     * count it gives (see [AfterStream]). True when it says something else than the one kept before (worth a log line).
     */
    suspend fun recordAfter(channelId: String, read: AfterStream): Boolean {
        var changed = false
        context.watchStreaks.edit { p ->
            val old = p[afterKey(channelId)]?.let(AfterStream::decode)
            changed = old == null || old.streamId != read.streamId || old.outcome != read.outcome
            p[afterKey(channelId)] = read.encode()
            p[sessionKey(channelId)]?.let(StreakSession::decode)?.let { session -> note(p, channelOf(channelId)) { StreakHistory.after(it, session, read) } }
        }
        // A suspended streak keeps its number (Twitch shows it with the save offer); 0 only when it is surely gone.
        val count = if (read.active > 0) read.active else read.all
        if (count != null) recordCount(channelOf(channelId), count, read.readAtMillis)
        return changed
    }

    /** Twitch paid the watch streak bonus of [points] in [channelId] at [atMillis] (see StreakEarned). */
    suspend fun recordKept(channelId: String, atMillis: Long, points: Long) = context.watchStreaks.edit { p ->
        note(p, channelId) { StreakHistory.kept(it, points, atMillis) }
        p[keptKey(channelId)] = atMillis.toString()
    }

    /**
     * Logging out: the account's streaks, what it watched and was reminded of, and the channels picked for reminders
     * go (the reminder check stops); the "offer lurk", "notify when kept", "show on Following" and "save missed
     * streaks" choices stay (settings, not account data).
     */
    suspend fun clearAccountData() {
        context.watchStreaks.edit { p ->
            val settings = listOf(offerLurkKey, notifyKeptKey, showOnFeedKey, autoSaveKey).mapNotNull { key -> p[key]?.let { key to it } }
            p.clear()
            p.putAll(*settings.toTypedArray())
        }
        scheduleWorker()
    }

    /** The user watched [streamId] of [channelId] (long enough to count, as far as the app can tell). */
    suspend fun recordWatched(channelId: String, streamId: String, atMillis: Long = System.currentTimeMillis()) =
        context.watchStreaks.edit { it[watchedKey(channelId)] = "$streamId:$atMillis" }

    suspend fun watched(channelId: String): Watched? = context.watchStreaks.data.first()[watchedKey(channelId)]?.let(Watched::parse)

    /** When Twitch last paid the watch streak bonus in [channelId] (see StreakEarned), if ever. */
    suspend fun keptAt(channelId: String): Long? = context.watchStreaks.data.first()[keptKey(channelId)]?.toLongOrNull()

    suspend fun rechecked(channelId: String): String? = context.watchStreaks.data.first()[recheckedKey(channelId)]

    suspend fun setRechecked(channelId: String, streamId: String) = context.watchStreaks.edit { it[recheckedKey(channelId)] = streamId }

    /** The reminder check saw [streamId] of [channelId] live: the streak session it belongs to (see [StreakSession]). */
    suspend fun sawLive(channelId: String, streamId: String, startedAtMillis: Long, now: Long = System.currentTimeMillis()): StreakSession {
        lateinit var session: StreakSession
        context.watchStreaks.edit { p -> session = noteLive(p, channelId, streamId, startedAtMillis, now) }
        return session
    }

    /**
     * [sawLive] for many [streams], as channel ID -> session. Written once: every write stores the whole file again and
     * wakes everything that shows a streak.
     */
    suspend fun sawLive(streams: List<Stream>, now: Long = System.currentTimeMillis()): Map<String, StreakSession> {
        if (streams.isEmpty()) return emptyMap()
        val sessions = HashMap<String, StreakSession>()
        context.watchStreaks.edit { p ->
            streams.forEach { sessions[it.userId] = noteLive(p, it.userId, it.id, epochMillis(it.startedAt) ?: 0L, now) }
        }
        return sessions
    }

    private fun noteLive(p: MutablePreferences, channelId: String, streamId: String, startedAtMillis: Long, now: Long): StreakSession {
        val prev = p[sessionKey(channelId)]?.let(StreakSession::decode)
        return StreakSession.next(prev, streamId, startedAtMillis, now).also { begin(p, channelId, it, now) }
    }

    suspend fun notified(channelId: String): String? = context.watchStreaks.data.first()[notifiedKey(channelId)]

    suspend fun setNotified(channelId: String, streamId: String) = context.watchStreaks.edit { it[notifiedKey(channelId)] = streamId }

    /** Twitch told the user's current streak in [channelId] directly (website GQL, see ViewerGql.watchStreak). */
    suspend fun recordCount(channelId: String, count: Int, at: Long = System.currentTimeMillis()) {
        context.watchStreaks.edit { p ->
            val stored = p[streakKey(channelId)]?.substringBefore(':')?.toIntOrNull()
            if (count == 0 && stored != null && stored > 0 && p[zeroKey(channelId)] == null) {
                // Twitch says no streak where one was known: the streak broke, or one odd answer. Cleared on the
                // next read that says the same (a few minutes later at most while watching).
                p[zeroKey(channelId)] = at.toString()
                return@edit
            }
            p.remove(zeroKey(channelId))
            storeCount(p, channelId, count, at)
            p.remove(firstKey(channelId))
            // No streak here (confirmed): a "kept" can't be right, e.g. one left by a streak bonus event in a channel
            // with streaks off (StreakEarned checks those now).
            if (count == 0) p.remove(keptKey(channelId))
        }
    }

    /** The stored count, read at `at`; [sinceKey] notes since when it has had this value (see [CountState]). */
    private fun storeCount(p: MutablePreferences, channelId: String, count: Int, at: Long) {
        val old = p[streakKey(channelId)]
        val oldCount = old?.substringBefore(':')?.toIntOrNull()
        val oldAt = old?.substringAfter(':')?.toLongOrNull() ?: 0L
        note(p, channelId) { StreakHistory.counted(it, oldCount, count, at) }
        p[streakKey(channelId)] = "$count:$at"
        when {
            oldCount != count -> {
                p[sinceKey(channelId)] = at.toString()
                if (oldCount != null) p[prevKey(channelId)] = "$oldAt:$oldCount" else p.remove(prevKey(channelId))
                p.remove(oldPrevCountKey(channelId))
            }
            p[sinceKey(channelId)] == null -> p[sinceKey(channelId)] = oldAt.toString() // stored before this was noted
        }
    }

    /** What the app knows of the count's history in [channelId], for the reminder's re-check. */
    suspend fun countState(channelId: String): CountState? = countStateOf(context.watchStreaks.data.first(), channelId)

    private fun countStateOf(p: Preferences, channelId: String): CountState? {
        val stored = p[streakKey(channelId)] ?: return null
        val count = stored.substringBefore(':').toIntOrNull()
        // No usable read time: the count is still known, without a history.
        val readAt = stored.substringAfter(':').toLongOrNull() ?: return CountState(0, 0, count = count)
        val prev = p[prevKey(channelId)]
        return CountState(
            sinceMillis = p[sinceKey(channelId)]?.toLongOrNull() ?: readAt,
            readAtMillis = readAt,
            prevReadAtMillis = prev?.substringBefore(':')?.toLongOrNull(),
            prevCount = prev?.substringAfter(':', "")?.toIntOrNull() ?: p[oldPrevCountKey(channelId)]?.toIntOrNull(),
            count = count,
        )
    }

    /** Every chat event passes here (see ChatSource): the user's own shared watch streak is remembered. */
    fun observe(channelId: String, event: ChatEvent) {
        when (event) {
            is ChatEvent.Notice -> remember(channelId, event)
            is ChatEvent.Backfill -> event.events.filterIsInstance<ChatEvent.Notice>().forEach { remember(channelId, it) }
            else -> Unit
        }
    }

    private fun remember(channelId: String, n: ChatEvent.Notice) {
        if (n.info.category != NoticeCategory.WATCH_STREAK) return
        if (n.info.params["category"]?.let { it != "watch-streak" } == true) return
        val me = session.account ?: return
        if (n.info.userId != me.userId && !n.info.login.equals(me.login, ignoreCase = true)) return
        val count = n.info.params["milestone"]?.toIntOrNull() ?: return
        val at = epochMillis(n.info.timestamp) ?: System.currentTimeMillis()
        scope.launch {
            context.watchStreaks.edit { p ->
                val old = p[streakKey(channelId)]?.substringAfter(':')?.toLongOrNull() ?: 0L
                if (at >= old) storeCount(p, channelId, count, at)
            }
        }
    }

    companion object {
        const val WATCHED_AFTER_MS = 10 * 60_000L

        private const val MAX_STOPPED = 20

        /** Where a missed stream of [channelId] is kept once its next one has begun ([WatchStreaks.owed]). */
        private fun owedId(channelId: String): String = channelOf(channelId) + OWED

        /** The channel of a record: its ID, or its [owedId]. */
        fun channelOf(recordId: String): String = recordId.removeSuffix(OWED)

        private const val OWED = "_owed"

        private const val HISTORY = "history_"

        /** The records that say a channel has, or had, a streak (not the `streak_since_` kind, nor an [owedId]'s). */
        private val RECORD_KEY = Regex("(?:streak_|kept_|$HISTORY)(\\d+)")

        /** How the previous build marked a failed save, in `missed_`. */
        private const val OLD_SAVE_FAILED = "save_failed:"

        /**
         * From the `missed_` mark (StreakWorker's) and the `save_failed_` one (StreakSaveService's), whether the missed
         * [streamId] is handled (its save started, the user was told, or nothing to save) and whether its save failed.
         */
        fun missedMarks(streamId: String, missed: String?, saveFailed: String?): Pair<Boolean, Boolean> {
            val failed = saveFailed == streamId || missed == OLD_SAVE_FAILED + streamId
            return Pair(!failed && missed == streamId, failed)
        }

        /** How long after a stream counted as watched Twitch gets to raise the streak count before the check asks again. */
        const val RECHECK_AFTER_MS = 30 * 60_000L

        /** Twitch starts a new streak count only for a stream at least this long after the previous one ended. */
        const val NEW_STREAK_GAP_MS = 30 * 60_000L

        /**
         * Whether to ask Twitch about a stream watched here that is now [status]: only Unconfirmed, and only once
         * [StreakStatus.of] would use the answer (read at least [NEW_STREAK_GAP_MS] after its last sighting).
         */
        fun asksAfterStream(status: StreakStatus?, session: StreakSession, now: Long = System.currentTimeMillis()): Boolean =
            status is StreakStatus.Unconfirmed && now - session.lastSeenMillis >= NEW_STREAK_GAP_MS

        /** A watched stream is due for its re-check (the worker reads the count first, see [reminderFor]). */
        fun recheckDue(session: StreakSession, watched: Watched?, rechecked: String?, now: Long = System.currentTimeMillis()): Boolean =
            // A watch kept by an older build has no time (0): its grace can't be told, so it isn't re-checked.
            watched != null && watched.atMillis > 0 && watched.streamId in session.streamIds && rechecked !in session.streamIds &&
                now - watched.atMillis >= RECHECK_AFTER_MS

        /**
         * What the reminder check does for the live stream that is the latest of [session] (its restarts count as one
         * stream for Twitch, so watching, reminding and re-checking any of them covers the rest).
         * Watching it here for [WATCHED_AFTER_MS] isn't taken as proof that Twitch counted it. Proof is Twitch's
         * streak bonus during this stream ([keptAtMillis]; paid only at milestones, so its absence proves nothing)
         * or the streak count changing during it ([count]). Once [RECHECK_AFTER_MS] have passed since the watch, a
         * count read since then that still has the value it had before the stream started means Twitch hasn't
         * counted it: the user is reminded once more ([StreakReminder.Recheck]). Without such a read (no twitch.tv
         * login, Twitch didn't answer) or with no count from before the stream, the watch is trusted as before.
         */
        fun reminderFor(
            session: StreakSession,
            watched: Watched?,
            notified: String?,
            rechecked: String?,
            keptAtMillis: Long?,
            count: CountState?,
            now: Long = System.currentTimeMillis(),
        ): StreakReminder {
            val start = if (session.startMillis > 0) session.startMillis else now - KnownStreak.KEPT_FOR_MS
            if (keptAtMillis != null && keptAtMillis >= start) return StreakReminder.None // Twitch counted it
            if (watched == null || watched.streamId !in session.streamIds) {
                return if (notified in session.streamIds) StreakReminder.None else StreakReminder.Remind
            }
            if (!recheckDue(session, watched, rechecked, now)) return StreakReminder.None
            return when {
                count == null || count.readAtMillis - watched.atMillis < RECHECK_AFTER_MS -> StreakReminder.None // no fresh read
                count.sinceMillis < start -> StreakReminder.Recheck // the same count as before the stream
                // Changed during it, but the lower count was last read before it: the rise may be the previous
                // stream's, read late (one reminder too many at worst).
                count.prevReadAtMillis != null && count.prevReadAtMillis < start -> StreakReminder.Recheck
                else -> StreakReminder.None // rose during this stream (or no earlier count known)
            }
        }
    }
}

/**
 * The stored streak [count] (0: Twitch said "no streak"; null: not known) has had its value since [sinceMillis] and
 * was last read or shared at [readAtMillis]; [prevReadAtMillis]: when the count it replaced ([prevCount]) was last
 * read (null: none known).
 */
data class CountState(
    val sinceMillis: Long,
    val readAtMillis: Long,
    val prevReadAtMillis: Long? = null,
    val prevCount: Int? = null,
    val count: Int? = null,
)

/**
 * A missed stream for StreakWorker ([WatchStreaks.missedStream]): its [status] and [session]; [handled]: its save
 * started, the user was told, or there's nothing to save; [saveFailed]: the background save failed, so the user is
 * told; [videoId]: the past broadcast picked for it on an earlier check, if any.
 */
data class MissedStream(
    val status: StreakStatus.Missed,
    val session: StreakSession,
    val handled: Boolean,
    val saveFailed: Boolean,
    val videoId: String?,
)

/**
 * Streams that are one for the watch streak: Twitch counts a stream for a new streak day only if it starts at least
 * [WatchStreaks.NEW_STREAK_GAP_MS] after the previous one ended, so a restart within that gap belongs to the same
 * session. [streamIds] (latest last), the first one's start [startMillis] (0 if unknown), and when the reminder
 * check last saw one of them live ([lastSeenMillis]). The end of a stream isn't known, only that it was still live
 * at [lastSeenMillis], so a restart is joined only when it surely came within the gap; otherwise it counts as new
 * (at worst one reminder too many).
 */
data class StreakSession(val startMillis: Long, val lastSeenMillis: Long, val streamIds: List<String>) {
    fun encode(): String = "$startMillis:$lastSeenMillis:${streamIds.joinToString(",")}"

    companion object {
        private const val MAX_STREAMS = 8

        fun decode(v: String): StreakSession? {
            val parts = v.split(':', limit = 3)
            if (parts.size < 3) return null
            return StreakSession(parts[0].toLongOrNull() ?: return null, parts[1].toLongOrNull() ?: return null, parts[2].split(',').filter { it.isNotEmpty() })
        }

        /**
         * The session of a stream the check never saw live, from its past broadcast ([streamId], made at
         * [createdAtMillis], [durationMs] long; 0 without a past broadcast: its end isn't known), after [prev]; null when there's nothing new (already known, older
         * than [prev]'s last sighting, or past Twitch's saving window at [now]). A restart within the gap joins [prev].
         */
        fun fromVod(prev: StreakSession?, streamId: String?, createdAtMillis: Long, durationMs: Long, now: Long): StreakSession? {
            if (streamId.isNullOrEmpty() || createdAtMillis <= 0) return null
            if (prev != null && (streamId in prev.streamIds || createdAtMillis <= prev.lastSeenMillis)) return null
            val end = createdAtMillis + durationMs.coerceAtLeast(0)
            if (now - end > StreakStatus.RECOVERY_MS) return null
            return if (prev != null && createdAtMillis - prev.lastSeenMillis < WatchStreaks.NEW_STREAK_GAP_MS) {
                StreakSession(prev.startMillis, maxOf(prev.lastSeenMillis, end), (prev.streamIds + streamId).takeLast(MAX_STREAMS))
            } else {
                StreakSession(createdAtMillis, end, listOf(streamId))
            }
        }

        /**
         * Whether the channel's last stream ([streamId], started at [startedAtMillis]) is one the check hasn't seen, after
         * [seen], that may still be savable at [now]: worth reading more about ([fromVod]).
         */
        fun unseen(seen: StreakSession?, streamId: String, startedAtMillis: Long, now: Long): Boolean =
            (seen == null || (streamId !in seen.streamIds && startedAtMillis > seen.lastSeenMillis)) &&
                now - startedAtMillis <= LONGEST_STREAM_MS + StreakStatus.RECOVERY_MS

        /** Twitch ends a stream after 48 hours. */
        private const val LONGEST_STREAM_MS = 48 * 60 * 60_000L

        /** Twitch's video length ("3h8m33s", "45m2s", "17s") in milliseconds; 0 when it can't be read. */
        fun parseDuration(text: String): Long {
            val m = Regex("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$").matchEntire(text.trim()) ?: return 0L
            val (h, min, sec) = m.destructured
            return ((h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60 + (sec.toLongOrNull() ?: 0)) * 1000
        }

        /** [streamId] (started at [startedAtMillis], 0 if unknown) seen live at [now], after [prev]. */
        fun next(prev: StreakSession?, streamId: String, startedAtMillis: Long, now: Long): StreakSession = when {
            prev != null && streamId in prev.streamIds -> prev.copy(lastSeenMillis = now)
            prev != null && startedAtMillis > 0 && startedAtMillis - prev.lastSeenMillis < WatchStreaks.NEW_STREAK_GAP_MS ->
                StreakSession(prev.startMillis, now, (prev.streamIds + streamId).takeLast(MAX_STREAMS))
            else -> StreakSession(startedAtMillis, now, listOf(streamId))
        }
    }
}

/**
 * Twitch's streak in a channel read while it was offline after the stream [streamId] (the last of its session) at
 * [readAtMillis]: [active] is the plain answer, which leaves out a streak Twitch suspended (a missed stream, still
 * savable), [all] the answer with suspended streaks (null: not asked, or no answer). Together: [Outcome.Intact] (the
 * stream didn't break it: watched, here or elsewhere), [Outcome.Suspended] (missed, savable) or [Outcome.Lost].
 */
data class AfterStream(val streamId: String, val readAtMillis: Long, val active: Int, val all: Int?) {
    enum class Outcome { Intact, Suspended, Lost }

    /** Null: not known (no streak in the plain answer and none asked with suspended ones). */
    val outcome: Outcome? get() = when {
        active > 0 -> Outcome.Intact
        all == null -> null
        all > 0 -> Outcome.Suspended
        else -> Outcome.Lost
    }

    fun encode(): String = "$streamId:$readAtMillis:$active:${all ?: ""}"

    companion object {
        /** What a read after [streamId] learnt, or null if nothing (then a stored answer stays): see [outcome]. */
        fun read(streamId: String?, atMillis: Long, active: Int, all: Int?): AfterStream? =
            if (streamId == null || (active <= 0 && all == null)) null else AfterStream(streamId, atMillis, active, all)

        fun decode(v: String): AfterStream? {
            val parts = v.split(':')
            if (parts.size != 4) return null
            return AfterStream(parts[0], parts[1].toLongOrNull() ?: return null, parts[2].toIntOrNull() ?: return null, parts[3].toIntOrNull())
        }
    }
}

/** A stream the user watched here ([streamId]), counted as watched at [atMillis] (0: before this was kept). */
data class Watched(val streamId: String, val atMillis: Long) {
    companion object {
        fun parse(v: String): Watched = Watched(v.substringBefore(':'), v.substringAfter(':', "").toLongOrNull() ?: 0L)
    }
}

enum class StreakReminder {
    /** Nothing to do: watched and confirmed (or can't be), already reminded, or Twitch gets more time. */
    None,
    /** Not watched yet: the usual reminder. */
    Remind,
    /** Watched here, but Twitch's streak count hasn't moved since before it: remind once more. */
    Recheck,
}

/**
 * Asks Twitch about the streak in [channelId] after its [session] was over (the plain answer, then, when that
 * has no streak, the one with suspended streaks) and records it ([WatchStreaks.recordAfter]). Null: no answer (no
 * twitch.tv login, or Twitch didn't answer).
 */
suspend fun WatchStreaks.readAfterStream(
    gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    channelId: String,
    session: StreakSession,
): AfterStream.Outcome? {
    val active = app.ultraviolet.twitch.catching { gql.watchStreak(WatchStreaks.channelOf(channelId)) }.getOrNull() ?: return null
    val all = if (active.count > 0) null else app.ultraviolet.twitch.catching { gql.watchStreak(WatchStreaks.channelOf(channelId), includeSuspended = true) }.getOrNull()
    val after = AfterStream.read(session.streamIds.lastOrNull(), System.currentTimeMillis(), active.count, all?.count) ?: return null
    if (recordAfter(channelId, after)) {
        app.ultraviolet.debug.DebugLog.log(
            "streaks",
            "After the stream in channel ${WatchStreaks.channelOf(channelId)}, Twitch says: ${after.outcome ?: "unknown"} (streak ${active.count}, with suspended ${all?.count ?: "-"}, state ${all?.state ?: active.state})",
        )
    }
    return after.outcome
}

/**
 * The clips of [channelId]'s missed [session] that can save its streak ([StreakStatus.pickClips]): made while it was
 * live, by [offlineAt] at the latest, and not from another stream's past broadcast. Empty when there are none or
 * the stream's start isn't known. Throws when Twitch can't be asked.
 */
suspend fun missedStreamClips(
    helix: app.ultraviolet.twitch.helix.HelixClient,
    channelId: String,
    session: StreakSession,
    offlineAt: Long,
): List<app.ultraviolet.twitch.helix.Clip> {
    val window = StreakStatus.clipWindow(session, offlineAt) ?: return emptyList()
    // Up to the first offline sighting: the stream may have run on after the app last saw it (those clips come last).
    val wide = StreakStatus.clipWindow(session, offlineAt, capped = false) ?: window
    val clips = helix.getChannelClips(
        channelId,
        startedAt = java.time.Instant.ofEpochMilli(wide.first).toString(),
        endedAt = java.time.Instant.ofEpochMilli(wide.last).toString(),
        first = 20,
    ).data
    return StreakStatus.pickClips(clips, window, wide).map { slug -> clips.first { it.id == slug } }
}
