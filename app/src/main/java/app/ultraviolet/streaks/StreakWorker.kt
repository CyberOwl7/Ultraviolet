package app.ultraviolet.streaks

import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.QuietMode
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.notify.ensureNotificationChannel
import app.ultraviolet.notify.inQuietHours
import app.ultraviolet.notify.openInApp
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.ui.common.epochMillis
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * Every ~15 minutes (and right after a background lurk or save ends) while any channel is on the watch streak list
 * or the auto-lurk list: which of them are live in a stream the user hasn't watched yet, or watched without Twitch's
 * streak count moving (re-checked once, see WatchStreaks.reminderFor). With auto-lurk on, the background lurk plays
 * them in the order [LurkPlan] gives, then the auto-lurk list by turns; otherwise (or while it can't) the watch
 * streak list gets one reminder per stream, with "Watch" and (when allowed in Settings) "Lurk" — lurk mode is muted
 * and in the lowest quality, but still a whole stream's worth of data and battery. Missed streams are saved in the
 * background where allowed ([StreakSaver]).
 */
@HiltWorker
class StreakWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val streaks: WatchStreaks,
    private val directory: ChannelDirectory,
    private val notificationPrefs: NotificationPrefs,
    private val lurk: BackgroundLurk,
    private val mutedChannels: app.ultraviolet.channels.MutedChannels,
    private val gql: ViewerGql,
    private val helix: app.ultraviolet.twitch.helix.HelixClient,
    private val saver: StreakSaver,
    private val autoLurk: AutoLurk,
    private val player: BackgroundPlayer,
    private val creatorSupport: CreatorSupport,
    private val dropFarm: app.ultraviolet.drops.DropFarm,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = streaks.prefs.first()
        // The auto-lurk list only counts while auto-lurk is on.
        val lurkOn = autoLurk.current().enabled
        val listed = if (lurkOn) prefs.allChannels else prefs.channels
        // Creator support: the creator's channel is lurked like one on the auto-lurk list, with auto-lurk on or off.
        val support = creatorSupport.current()
        val creator = if (support.enabled) creatorSupport.channel() else null
        val channels = (listed + listOfNotNull(creator)).distinctBy { it.id }
        // Drops › Farm drops runs with auto-lurk on even when both lists are empty.
        val farm = lurkOn && dropFarm.wanted()
        if (channels.isEmpty() && !farm) {
            // Farming turned off (or auto-lurk, or the web login went) with both lists empty: a drops lurk ends too.
            farmDrops(false)
            return Result.success()
        }
        val streakIds = prefs.channels.map { it.id }.toSet()
        val lurkIds = (if (lurkOn) prefs.lurkChannels.map { it.id }.toSet() else emptySet()) + listOfNotNull(creator?.id)
        // Only creator support may start a lurk while auto-lurk is off.
        val lurkable = if (lurkOn) null else setOfNotNull(creator?.id)
        val priorityIds = if (creator != null && support.priority) setOf(creator.id) else emptySet()
        // The go-live notifications' quiet hours hold back reminders: one comes at the first check after them (the
        // stream isn't marked as reminded), if it's still live and unwatched. Lurks and saves are muted and go on, so a
        // stream at night isn't lost; only "No checks" (least battery) holds back lurks too, as the auto-lurk dialog says.
        val notify = notificationPrefs.current()
        val quiet = notify.inQuietHours()
        val mayLurk = !quiet || notify.quietMode != QuietMode.NoChecks
        val live = catching {
            directory.liveStreams(channels.map { it.id })
        }.orElse { e ->
            DebugLog.warn("streaks", "Check failed: ${e.javaClass.simpleName}")
            // A "check again right after" run isn't retried: its backoff would hold up the next one (chained behind
            // it), and the periodic check comes anyway. The periodic check is retried a few times close together,
            // then left to the next regular one: WorkManager waits longer after every retry (up to 5 hours) and a
            // periodic job in retry doesn't run on its interval, so retried without end, the first check after a
            // long outage could be hours away and a stream in between would not be seen live.
            return if (NEXT_WORK_NAME in tags || runAttemptCount >= MAX_RETRIES) Result.success() else Result.retry()
        }
        val liveIds = live.map { it.userId }.toSet()
        live.firstOrNull { it.userId == creator?.id }?.let { creatorSupport.sawLogin(it.userId, it.userLogin) }

        // What each live stream needs for its streak (its restarts within 30 minutes are one stream, see StreakSession).
        val sessions = streaks.sawLive(live)
        val plans = live.map { stream ->
            val started = epochMillis(stream.startedAt) ?: 0L
            val session = sessions.getValue(stream.userId)
            val watched = streaks.watched(stream.userId)
            val recheckedStream = streaks.rechecked(stream.userId)
            // Watched here a while ago: ask Twitch for the streak count now rather than trusting the watch.
            if (gql.hasLogin && WatchStreaks.recheckDue(session, watched, recheckedStream)) {
                catching { gql.streakCount(stream.userId, gql.watchStreak(stream.userId)) }
                    .onSuccess { count -> count?.let { streaks.recordCount(stream.userId, it) } }
                    .onFailure { DebugLog.warn("streaks", "Re-check: streak count not available: ${it.javaClass.simpleName}") }
            }
            val keptAt = streaks.keptAt(stream.userId)
            val count = streaks.countState(stream.userId)
            // Reminded or not: what the stream still needs (the lurk plays it either way).
            val need = WatchStreaks.reminderFor(session, watched, null, recheckedStream, keptAt, count)
            val action = WatchStreaks.reminderFor(session, watched, streaks.notified(stream.userId), recheckedStream, keptAt, count)
            StreamPlan(stream, started, need, action)
        }

        // With auto-lurk on, missed streams are saved by themselves too (the auto-lurk list's as well as the streak list's);
        // "Save missed streaks by themselves" is for the streak list.
        fun savesItself(channel: StreakChannel) = (prefs.autoSave && channel.id in streakIds) || lurkOn

        // Live again with the stream before still to save: that one first, and before the lurks take both lanes. Its time
        // runs out, and the new stream only adds to a streak that was saved. (Few channels, so this doesn't hold up the rest.)
        listed.filter { it.id in liveIds }.forEach { saveOwed(it, savesItself(it), quiet, told = it.id in streakIds, Archives(it.id)) }

        // Then the live streams whose streak is still to keep: they can end any minute, and Android may stop the
        // check while it still goes through a long list of offline channels.
        val (atRisk, others) = plans.partition { it.need != StreakReminder.None }
        if (mayLurk) lurkStep(atRisk, streakIds, lurkIds, priorityIds, lurkable, prefs)

        // Then the missed streams, ahead of the lurks by turns, which would take the lane their saves need. Saving one in
        // the background is muted, so quiet hours don't hold that back. Creator support only lurks live streams: its
        // missed ones aren't saved (unless the channel is on a list too).
        val offline = listed.filter { it.id !in liveIds }
        val lastStreams = lastStreams(offline)
        offline.forEach {
            // Past broadcasts are read once per channel and check (finding unseen streams, then picking what to save).
            val archives = Archives(it.id)
            unseen(it, archives, lastStreams)
            saveOwed(it, savesItself(it), quiet, told = it.id in streakIds, archives)
            confirmSave(it.id)
            missed(it, it.id, savesItself(it), quiet, told = it.id in streakIds, archives)
        }

        if (mayLurk) lurkStep(others, streakIds, lurkIds, priorityIds, lurkable, prefs)
        // After the streaks and the auto-lurk list: a free lane (or a lurk by turns) can earn drops. Turned off, a
        // running drops lurk ends here too.
        if (lurk.sessions.value.any { it.purpose == LurkPurpose.Drops } || (farm && mayLurk)) farmDrops(farm)
        val lurks = lurk.sessions.value
        val lurking = lurks.map { it.channelId }.toSet()
        // Background players busy with auto-lurk on: the streams still to keep are lurked in turn, not reminded.
        val queued = lurkOn && (lurking.isNotEmpty() || player.busy)
        // Except those the lurk couldn't play (sub-only, an error): nothing keeps their streak but the user.
        val unplayable = lurk.failedStreams()
        if (quiet) DebugLog.log("streaks", "Reminders skipped: quiet hours")
        var reminded = 0
        var rechecked = 0
        val muted = mutedChannels.current()
        val stopped = streaks.lurkStopped()
        if (!quiet && canNotify()) {
            for (plan in plans) {
                val stream = plan.stream
                if (stream.userId !in streakIds || plan.action == StreakReminder.None) continue
                // Being watched in the app right now: nothing to remind of (looked at again on the next check).
                if (stream.userId in lurking || (queued && stream.id !in unplayable) || player.userHas(stream.userLogin)) continue
                // Its lurk was stopped from the notification: the user knows of the stream.
                if (stream.id in stopped) continue
                val recheck = plan.action == StreakReminder.Recheck
                // Muted (MutedChannels): no reminder; the background lurk still keeps the streak. Posted before
                // it is marked: a check stopped in between reminds once more rather than never.
                val shown = stream.userId !in muted
                if (shown) notify(stream.userLogin, stream.userName, prefs.offerLurk, recheck)
                if (recheck) {
                    streaks.setRechecked(stream.userId, stream.id)
                    DebugLog.log("streaks", "Watched, but Twitch's streak count hasn't moved: reminding again")
                    rechecked++
                } else {
                    streaks.setNotified(stream.userId, stream.id)
                    if (shown) reminded++
                }
            }
        }
        DebugLog.log(
            "streaks",
            "${channels.size} channels (${streakIds.size} streak, ${lurkIds.size} lurk), ${live.size} live, " +
                "$reminded reminded, $rechecked rechecked, " +
                if (lurks.isNotEmpty()) "lurking ${lurks.joinToString { it.purpose.name.lowercase() }}" else "not lurking",
        )
        return Result.success()
    }

    /** Drops › Farm drops: starts or checks its lurk ([farm]), or ends one still playing. */
    private suspend fun farmDrops(farm: Boolean) {
        catching { dropFarm.step(farm) }.onFailure { DebugLog.warn("drops", "Farm step failed: ${it.javaClass.simpleName}") }
    }

    /** A live stream with what its streak needs ([need], reminded or not) and what the reminder does ([action]). */
    private class StreamPlan(val stream: app.ultraviolet.twitch.helix.Stream, val started: Long, val need: StreakReminder, val action: StreakReminder)

    /**
     * Fills the background lurk's lanes (at most [LurkPlan.MAX_CONCURRENT], fewer while the user watches in the app)
     * in [LurkPlan]'s order: streams whose streak is still to keep first, taking over from a lurk by turns when no lane
     * is free. [priorityIds]: creator support with priority; [lurkable]: the only channels that may be lurked (null:
     * any; auto-lurk off, only creator support's); [prefs]: the channels' lurk priorities.
     */
    private suspend fun lurkStep(
        livePlans: List<StreamPlan>,
        streakIds: Set<String>,
        lurkIds: Set<String>,
        priorityIds: Set<String>,
        lurkable: Set<String>?,
        prefs: StreakPrefs,
    ) {
        // The user's own stream in the app isn't lurked as well: that lurk would end at once and the check run again, over and over.
        val plans = livePlans.filter { (lurkable == null || it.stream.userId in lurkable) && !player.userHas(it.stream.userLogin) }
        if (plans.isEmpty()) return
        val lurkedMs = streaks.lurked(plans.associate { it.stream.userId to it.stream.id })
        val candidates = plans.map { p ->
            LurkCandidate(
                channelId = p.stream.userId,
                streamId = p.stream.id,
                startedAtMillis = p.started,
                streakNeeded = p.need != StreakReminder.None,
                streakListed = p.stream.userId in streakIds,
                lurkListed = p.stream.userId in lurkIds,
                lurkedMs = lurkedMs[p.stream.userId] ?: 0L,
                priority = p.stream.userId in priorityIds,
                percent = prefs.lurkPercent(p.stream.userId),
            )
        }
        // In LurkPlan's order: a stream that can't be played (sub-only, an error…) doesn't hold up the others.
        for (pick in LurkPlan.order(candidates, streaks.lurkStopped() + lurk.failedStreams())) {
            val slot = LurkPlan.slotFor(pick, lurk.running(), player.free(), priorityIds) ?: continue
            val plan = plans.first { it.stream.userId == pick.candidate.channelId }
            val replace = (slot as? LurkSlot.Replace)?.channelIds.orEmpty()
            // Not marked as reminded here: a lurk that ends before the stream counted (playback failed, low battery…)
            // leaves it to the next one or to the reminder. A lurk for the re-check is that re-check once it counts.
            lurk.tryStart(plan.stream, pick.purpose, replace, creatorSupport = lurkable != null, recheck = plan.need == StreakReminder.Recheck)
        }
    }

    /** [channelId]'s newest past broadcasts, read from Twitch at most once (null: not available). */
    private inner class Archives(private val channelId: String) {
        private var read = false
        private var videos: List<app.ultraviolet.twitch.helix.Video>? = null

        suspend fun get(): List<app.ultraviolet.twitch.helix.Video>? {
            if (!read) {
                read = true
                videos = catching { helix.getVideos(channelId, type = "archive", first = 5).data }
                    .orElse { e ->
                        DebugLog.warn("streaks", "Past broadcasts not available (${e.javaClass.simpleName})")
                        null
                    }
            }
            return videos
        }
    }

    /**
     * The last stream of each of [offline] (one request for all of them), so that only a channel that streamed since the
     * last check costs more requests. Null: Twitch's website didn't say; then every channel's past broadcasts are read.
     */
    private suspend fun lastStreams(offline: List<StreakChannel>): Map<String, ViewerGql.LastStream>? {
        if (offline.isEmpty()) return emptyMap()
        return catching { gql.lastStreams(offline.map { it.id }) }.orElse { e ->
            DebugLog.warn("streaks", "Last streams not available (${e.javaClass.simpleName})")
            null
        }
    }

    /**
     * [channel] is offline: a stream it had since the last check that the check never saw live (Android holds
     * WorkManager back for a long while in Doze, so a short stream can fall between two checks) is found from Twitch's
     * [lastStreams] and its past broadcast, and becomes its latest session, so [missed] can still save it (or Twitch's
     * answer says it's kept). A channel that keeps no past broadcasts is found too, only without its stream's end.
     */
    private suspend fun unseen(channel: StreakChannel, archives: Archives, lastStreams: Map<String, ViewerGql.LastStream>?) {
        val seen = streaks.session(channel.id)
        // A channel never seen live (just picked): only with Twitch's answer to go by, not to save (or tell about) a
        // stream the user may well have watched elsewhere.
        if (seen == null && !gql.hasLogin) return
        val now = System.currentTimeMillis()
        val last = lastStreams?.let { it[channel.id] ?: return }
        val started = last?.let { epochMillis(it.startedAt) ?: return }
        if (last != null && started != null && !StreakSession.unseen(seen, last.id, started, now)) return
        val videos = archives.get() ?: return
        val video = if (last == null) videos.firstOrNull() else videos.firstOrNull { it.streamId == last.id }
        val found = when {
            video != null -> StreakSession.fromVod(seen, video.streamId, epochMillis(video.createdAt) ?: return, StreakSession.parseDuration(video.duration), now)
            last != null && started != null -> StreakSession.fromVod(seen, last.id, started, durationMs = 0, now)
            else -> null
        } ?: return
        if (streaks.adoptUnseen(channel.id, seen, found)) {
            val from = if (video != null) "from its past broadcast" else "it has no past broadcast"
            DebugLog.log("streaks", "Found a stream the check never saw live ($from): checking it for the streak")
        }
    }

    /** A missed stream of [channel] from before its latest one ([WatchStreaks.owed]): confirmed or saved like the latest. */
    private suspend fun saveOwed(channel: StreakChannel, autoSave: Boolean, quiet: Boolean, told: Boolean, archives: Archives) {
        val record = streaks.owed(channel.id) ?: return
        confirmSave(record)
        missed(channel, record, autoSave, quiet, told, archives)
    }

    /**
     * [record]'s missed stream was saved here (StreakStatus.Saving): asks Twitch again once it had time to count the
     * save. Kept → done. Still suspended → saved again (up to [MAX_SAVE_TRIES]), until Twitch confirms it or the
     * window closes. Without the twitch.tv login Twitch can't be asked; it stays "saving".
     */
    private suspend fun confirmSave(record: String) {
        if (!gql.hasLogin) return
        val saving = streaks.status(record, live = false, marked = true) as? StreakStatus.Saving ?: return
        val session = streaks.session(record) ?: return
        val streamId = session.streamIds.lastOrNull() ?: return
        val savedAt = streaks.savedAt(record, streamId) ?: return
        if (System.currentTimeMillis() - savedAt < SAVE_CONFIRM_AFTER_MS) return
        val outcome = streaks.readAfterStream(gql, record, session)
        if (outcome != AfterStream.Outcome.Suspended) return
        if (System.currentTimeMillis() > saving.deadlineMillis) return
        // Twitch is still asked on later checks (it may count a save late), but saves stop after a few.
        val tries = streaks.saveTries(record, streamId)
        if (tries + 1 >= MAX_SAVE_TRIES) return
        DebugLog.log("streaks", "Twitch still has the streak suspended after the save: saving it again (${tries + 2} of $MAX_SAVE_TRIES)")
        streaks.retrySave(record, streamId)
    }

    /**
     * [channel] is offline, or [record] is its missed stream from before the latest one: if that
     * stream was missed and Twitch can still save the streak (StreakStatus.Missed), its past broadcast is played in the background (Settings › Watch streak, [StreakSaver]) or the user is told
     * once, with the video one tap away (also when the background save failed). Without a past broadcast there is
     * nothing to watch: Twitch can't save it. A stream gone only a little while isn't Missed yet (it may be restarting).
     */
    private suspend fun missed(channel: StreakChannel, record: String, autoSave: Boolean, quiet: Boolean, told: Boolean, archives: Archives) {
        // Noted on every check: the first time it was seen offline bounds when its stream's clips can have been made.
        streaks.session(record)?.let { streaks.sawOffline(record, it) }
        // Its save is playing right now (it reads as not saved until it played through): left to that save. Looked at
        // before the record is read: a save that ends in between has written its result by then.
        if (saver.savingChannel == channel.id) return
        var missed = streaks.missedStream(record)
        if (missed?.handled == true) return
        // Watched here: Twitch may still have suspended the streak (that watch didn't count), which its answer tells.
        val session = missed?.session ?: streaks.session(record)?.takeIf {
            WatchStreaks.asksAfterStream(streaks.status(record, live = false, marked = true), it)
        } ?: return
        // Twitch's word first: watched elsewhere (intact) or already gone (lost) needs no save and no notification.
        if (gql.hasLogin && streaks.readAfterStream(gql, record, session) != null) {
            missed = streaks.missedStream(record)
        }
        if (missed == null || missed.handled) return
        val status = missed.status
        // The background save didn't play through (stalled, stopped by Android…): tried again a few times while
        // there's time, before the user is told.
        if (autoSave && missed.saveFailed && status.deadlineMillis - System.currentTimeMillis() > TELL_BEFORE_DEADLINE_MS &&
            streaks.saveTries(record, status.streamId) + 1 < MAX_SAVE_TRIES
        ) {
            DebugLog.log("streaks", "The background save didn't play through: trying again on the next check")
            streaks.retrySave(record, status.streamId)
            return
        }
        // Picked on an earlier check (held back by quiet hours or the notification permission), or found now.
        val target = missed.videoId?.let(SaveTarget::decode) ?: missedTarget(channel, record, missed.session, status.streamId, archives) ?: return
        val toldEarly = streaks.missedToldEarly(record, status.streamId)
        var needsExemption = false
        // A background save that failed its last try isn't started again: the user is told instead.
        if (autoSave && !missed.saveFailed) {
            if (saver.tryStart(channel.id, channel.login, { displayName(channel) }, status.streamId, target)) {
                streaks.setMissedHandled(record, status.streamId) // StreakSaveService marks it failed if it can't save it
                return
            }
            // Not now (the lanes are busy lurking, low battery…): tried again on the next check, and only told once
            // the window is closing. Telling marks it done, so it mustn't come before the save had its chances. Without
            // the battery exemption every check would be refused: the user is told right away, and the save still
            // starts should Android allow it later.
            if (status.deadlineMillis - System.currentTimeMillis() > TELL_BEFORE_DEADLINE_MS) {
                needsExemption = player.needsExemption()
                if (!needsExemption || toldEarly) return
            }
        }
        if (!told) {
            // Only on the auto-lurk list: no notification; tried again on the next check while it can be saved.
            return
        }
        if (quiet || !canNotify()) return // told after quiet hours, if still in time
        if (needsExemption) streaks.setMissedToldEarly(record, status.streamId) else streaks.setMissedTold(record, status.streamId)
        if (toldEarly && !needsExemption && !missed.saveFailed) return // said before
        if (channel.id in mutedChannels.current()) return
        val context = applicationContext
        ensureNotificationChannel(context, CHANNEL_ID, R.string.streak_channel_name)
        val d = status.deadlineMillis
        val time = app.ultraviolet.settings.AppDateTime.time(context, d)
        val until = if (android.text.format.DateUtils.isToday(d)) time else app.ultraviolet.settings.AppDateTime.dayAndDate(context, d) + " " + time
        val clips = target is SaveTarget.Clips // no past broadcast: one of its clips, watched to its end
        val howTo = if (status.count != null) {
            context.resources.getQuantityString(if (clips) R.plurals.streak_missed_text_clip else R.plurals.streak_missed_text, status.count, status.count, until)
        } else {
            context.getString(if (clips) R.string.streak_missed_text_clip_unknown else R.string.streak_missed_text_unknown, until)
        }
        val text = if (needsExemption) howTo + "\n" + context.getString(R.string.streak_missed_needs_exemption) else howTo
        val open = openInApp(context, target.url(channel.login), ("missed:" + channel.login).hashCode())
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.streak_missed_title, displayName(channel)))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.streak_save_action), open)
            .setAutoCancel(true)
            .build()
        // The channel is live again: apart from the reminder for its new stream.
        val tag = if (record == channel.id) "streak:" else "streak-owed:"
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify((tag + channel.login).hashCode(), notification)
    }

    /**
     * What to watch to save [channel]'s missed [streamId] ([session]), noted for saving: its past broadcast, else its
     * clips. Null: none to watch now (Twitch's lists not available, or neither: then Twitch can't save it and it is
     * marked handled).
     */
    private suspend fun missedTarget(channel: StreakChannel, record: String, session: StreakSession, streamId: String, archives: Archives): SaveTarget? {
        val videos = archives.get() ?: return null
        val vod = StreakStatus.pickVod(videos, session.streamIds, session.startMillis)
        val target = if (vod != null) {
            SaveTarget.Vod(vod.id)
        } else {
            // No past broadcast: a clip of that stream (Twitch counts watching one; it must be that stream's).
            val clips = catching { missedStreamClips(helix, channel.id, session, streaks.sawOffline(record, session)) }
                .orElse { e ->
                    DebugLog.warn("streaks", "Missed stream: clips not available (${e.javaClass.simpleName})")
                    return null
                }
            if (clips.isEmpty()) {
                DebugLog.log("streaks", "Missed stream without a past broadcast or clips of it: Twitch can't save that streak")
                streaks.setMissedHandled(record, streamId)
                return null
            }
            DebugLog.log("streaks", "Missed stream without a past broadcast: saving it with a clip of it (${clips.size} found)")
            SaveTarget.Clips(clips.map { it.id })
        }
        streaks.startSaving(record, streamId, target.encode())
        return target
    }

    /** The channel's display name (a lookup, so only when it is shown), else its login. */
    private suspend fun displayName(channel: StreakChannel): String =
        runCatching { directory.user(channel.login)?.displayName }.getOrNull()?.takeIf { it.isNotBlank() } ?: channel.login

    private fun notify(login: String, name: String, offerLurk: Boolean, recheck: Boolean) {
        val context = applicationContext
        ensureNotificationChannel(context, CHANNEL_ID, R.string.streak_channel_name)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.streak_notify_title, name))
            .setContentText(context.getString(if (recheck) R.string.streak_recheck_text else R.string.streak_notify_text))
            .setContentIntent(open(context, login, lurk = false))
            .setAutoCancel(true)
        if (offerLurk) {
            builder.addAction(0, context.getString(R.string.streak_notify_lurk), open(context, login, lurk = true))
            val text = if (recheck) R.string.streak_recheck_text_lurk else R.string.streak_notify_text_lurk
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(text)))
        }
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(("streak:$login").hashCode(), builder.build())
    }

    private fun canNotify(): Boolean = canPostNotifications(applicationContext)

    companion object {
        private const val CHANNEL_ID = "watch_streak"
        private const val NEXT_WORK_NAME = "watch-streak-next"
        /** Retries of a failed periodic check (30 s, 1 min and 2 min after it) before the next regular one. */
        private const val MAX_RETRIES = 3
        private const val WORK_NAME = "watch-streak-check"
        /** Query parameter on the channel link that starts it in lurk mode (read by ChannelChatViewModel). */
        const val LURK_PARAM = "uv_lurk"

        /** A save that can't start now is tried on every check until this long before Twitch's window closes; then the user is told. */
        private const val TELL_BEFORE_DEADLINE_MS = 3 * 60 * 60_000L

        /** How long Twitch gets to count a save before it is asked whether the streak is kept. */
        private const val SAVE_CONFIRM_AFTER_MS = 20 * 60_000L

        /** Saves played for one missed stream before giving up on Twitch confirming it. */
        private const val MAX_SAVE_TRIES = 3

        fun open(context: Context, login: String, lurk: Boolean): PendingIntent =
            openInApp(context, twitchChannelUrl(login) + if (lurk) "?$LURK_PARAM=1" else "", (login + lurk).hashCode())

        /**
         * One check right away (a background lurk or save just ended: the next one starts without waiting for the
         * ~15-minute check). Runs after one already running, which it doesn't cancel.
         */
        fun runSoon(context: Context) {
            val request = androidx.work.OneTimeWorkRequestBuilder<StreakWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .addTag(NEXT_WORK_NAME)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NEXT_WORK_NAME, androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<StreakWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
