package app.ultraviolet.streaks

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.notify.NotificationPrefs
import app.ultraviolet.notify.canPostNotifications
import app.ultraviolet.notify.inQuietHours
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.getVideos
import app.ultraviolet.twitch.orElse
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
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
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
            if (lurk.sessions.value.any { it.purpose == LurkPurpose.Drops }) {
                catching { dropFarm.step(farm = false) }.onFailure { DebugLog.warn("drops", "Farm step failed: ${it.javaClass.simpleName}") }
            }
            return Result.success()
        }
        val streakIds = prefs.channels.map { it.id }.toSet()
        val lurkIds = (if (lurkOn) prefs.lurkChannels.map { it.id }.toSet() else emptySet()) + listOfNotNull(creator?.id)
        // Only creator support may start a lurk while auto-lurk is off.
        val lurkable = if (lurkOn) null else setOfNotNull(creator?.id)
        val priorityIds = if (creator != null && support.priority) setOf(creator.id) else emptySet()
        // The go-live notifications' quiet hours apply to reminders and to the background lurk (as the auto-lurk
        // dialog says). A reminder held back now comes at the first check after them (the stream isn't marked as
        // reminded), if it's still live and unwatched. Saves are muted: they go on.
        val notify = notificationPrefs.current()
        val quiet = notify.inQuietHours()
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
        // Missed streams first: saving one in the background is muted, so quiet hours don't hold that back. With
        // auto-lurk on, missed streams are saved by themselves too (the auto-lurk list's as well as the streak list's);
        // "Save missed streaks by themselves" is for the streak list.
        val liveIds = live.map { it.userId }.toSet()
        live.firstOrNull { it.userId == creator?.id }?.let { creatorSupport.sawLogin(it.userId, it.userLogin) }
        // Creator support only lurks live streams: its missed ones aren't saved (unless the channel is on a list too).
        listed.filter { it.id !in liveIds }.forEach {
            // Past broadcasts are read once per channel and check (finding unseen streams, then picking what to save).
            val archives = Archives(it.id)
            unseen(it, archives)
            confirmSave(it)
            missed(it, (prefs.autoSave && it.id in streakIds) || lurkOn, quiet, told = it.id in streakIds, archives)
        }

        // What each live stream needs for its streak (its restarts within 30 minutes are one stream, see StreakSession).
        val plans = live.map { stream ->
            val started = runCatching { java.time.Instant.parse(stream.startedAt).toEpochMilli() }.getOrDefault(0L)
            val session = streaks.sawLive(stream.userId, stream.id, started)
            val watched = streaks.watched(stream.userId)
            val recheckedStream = streaks.rechecked(stream.userId)
            // Watched here a while ago: ask Twitch for the streak count now rather than trusting the watch.
            if (gql.hasLogin && WatchStreaks.recheckDue(session, watched, recheckedStream)) {
                catching { gql.watchStreak(stream.userId) }
                    .onSuccess { s -> s?.let { streaks.recordCount(stream.userId, it.count) } }
                    .onFailure { DebugLog.warn("streaks", "Re-check: streak count not available: ${it.javaClass.simpleName}") }
            }
            val keptAt = streaks.keptAt(stream.userId)
            val count = streaks.countState(stream.userId)
            // Reminded or not: what the stream still needs (the lurk plays it either way).
            val need = WatchStreaks.reminderFor(session, watched, null, recheckedStream, keptAt, count)
            val action = WatchStreaks.reminderFor(session, watched, streaks.notified(stream.userId), recheckedStream, keptAt, count)
            StreamPlan(stream, started, need, action)
        }

        var lurked = if (quiet) lurk.sessions.value.map { it.purpose } else lurkStep(plans, streakIds, lurkIds, priorityIds, lurkable)
        // After the streaks and the auto-lurk list: a free lane (or a lurk by turns) can earn drops. Turned off, a
        // running drops lurk ends here too.
        if (lurk.sessions.value.any { it.purpose == LurkPurpose.Drops } || (farm && !quiet && canNotify())) {
            catching { dropFarm.step(farm) }.onFailure { DebugLog.warn("drops", "Farm step failed: ${it.javaClass.simpleName}") }
            lurked = lurk.sessions.value.map { it.purpose }
        }
        val lurking = lurk.sessions.value.map { it.channelId }.toSet()
        // Background players busy with auto-lurk on: the streams still to keep are lurked in turn, not reminded.
        val queued = lurkOn && (lurking.isNotEmpty() || player.busy)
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
                if (stream.userId in lurking || queued || lurk.userHas(stream.userLogin)) continue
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
                if (lurked.isNotEmpty()) "lurking ${lurked.joinToString { it.name.lowercase() }}" else "not lurking",
        )
        return Result.success()
    }

    /** A live stream with what its streak needs ([need], reminded or not) and what the reminder does ([action]). */
    private class StreamPlan(val stream: app.ultraviolet.twitch.helix.Stream, val started: Long, val need: StreakReminder, val action: StreakReminder)

    /**
     * Fills the background lurk's lanes (at most [LurkPlan.MAX_CONCURRENT], fewer while the user watches in the app)
     * in [LurkPlan]'s order: streams whose streak is still to keep first, taking over from a lurk by turns when no lane
     * is free. [priorityIds]: creator support with priority; [lurkable]: the only channels that may be lurked (null:
     * any; auto-lurk off, only creator support's). The purposes of the lurks running after it (none: empty).
     */
    private suspend fun lurkStep(
        livePlans: List<StreamPlan>,
        streakIds: Set<String>,
        lurkIds: Set<String>,
        priorityIds: Set<String>,
        lurkable: Set<String>?,
    ): List<LurkPurpose> {
        // The user's own stream in the app isn't lurked as well: that lurk would end at once and the check run again, over and over.
        val plans = livePlans.filter { (lurkable == null || it.stream.userId in lurkable) && !lurk.userHas(it.stream.userLogin) }
        if (!canNotify() || plans.isEmpty()) return lurk.sessions.value.map { it.purpose }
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
        return lurk.sessions.value.map { it.purpose }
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
     * [channel] is offline: a stream it had since the last check that the check never saw live (Android holds
     * WorkManager back for a long while in Doze, so a short stream can fall between two checks) is found from its past
     * broadcast and becomes its latest session, so [missed] can still save it (or Twitch's answer says it's kept).
     */
    private suspend fun unseen(channel: StreakChannel, archives: Archives) {
        val seen = streaks.session(channel.id)
        // A channel never seen live (just picked): only with Twitch's answer to go by, not to save (or tell about) a
        // stream the user may well have watched elsewhere.
        if (seen == null && !gql.hasLogin) return
        val newest = archives.get()?.firstOrNull() ?: return
        val created = runCatching { java.time.Instant.parse(newest.createdAt).toEpochMilli() }.getOrNull() ?: return
        val found = StreakSession.fromVod(seen, newest.streamId, created, StreakSession.parseDuration(newest.duration), System.currentTimeMillis()) ?: return
        if (streaks.adoptUnseen(channel.id, seen, found)) {
            DebugLog.log("streaks", "Found a stream the check never saw live (from its past broadcast): checking it for the streak")
        }
    }

    /**
     * [channel]'s missed stream was saved here (StreakStatus.Saving): asks Twitch again once it had time to count the
     * save. Kept → done. Still suspended → saved again (up to [MAX_SAVE_TRIES]), until Twitch confirms it or the
     * window closes. Without the twitch.tv login Twitch can't be asked; it stays "saving".
     */
    private suspend fun confirmSave(channel: StreakChannel) {
        if (!gql.hasLogin) return
        val saving = streaks.status(channel.id, live = false, marked = true) as? StreakStatus.Saving ?: return
        val session = streaks.session(channel.id) ?: return
        val streamId = session.streamIds.lastOrNull() ?: return
        val savedAt = streaks.savedAt(channel.id, streamId) ?: return
        if (System.currentTimeMillis() - savedAt < SAVE_CONFIRM_AFTER_MS) return
        val outcome = streaks.readAfterStream(gql, channel.id, session)
        if (outcome != AfterStream.Outcome.Suspended) return
        if (System.currentTimeMillis() > saving.deadlineMillis) return
        // Twitch is still asked on later checks (it may count a save late), but saves stop after a few.
        val tries = streaks.saveTries(channel.id, streamId)
        if (tries + 1 >= MAX_SAVE_TRIES) return
        DebugLog.log("streaks", "Twitch still has the streak suspended after the save: saving it again (${tries + 2} of $MAX_SAVE_TRIES)")
        streaks.retrySave(channel.id, streamId)
    }

    /**
     * [channel] is offline: if its last stream was missed and Twitch can still save the streak (StreakStatus.Missed),
     * its past broadcast is played in the background (Settings › Watch streak, [StreakSaver]) or the user is told
     * once, with the video one tap away (also when the background save failed). Without a past broadcast there is
     * nothing to watch: Twitch can't save it. A stream gone only a little while isn't Missed yet (it may be restarting).
     */
    private suspend fun missed(channel: StreakChannel, autoSave: Boolean, quiet: Boolean, told: Boolean, archives: Archives) {
        // Noted on every check: the first time it was seen offline bounds when its stream's clips can have been made.
        streaks.session(channel.id)?.let { streaks.sawOffline(channel.id, it) }
        // Its save is playing right now (it reads as not saved until it played through): left to that save. Looked at
        // before the record is read: a save that ends in between has written its result by then.
        if (saver.savingChannel == channel.id) return
        var missed = streaks.missedStream(channel.id)
        if (missed?.handled == true) return
        // Watched here: Twitch may still have suspended the streak (that watch didn't count), which its answer tells.
        val session = missed?.session ?: streaks.session(channel.id)?.takeIf {
            WatchStreaks.asksAfterStream(streaks.status(channel.id, live = false, marked = true), it)
        } ?: return
        // Twitch's word first: watched elsewhere (intact) or already gone (lost) needs no save and no notification.
        if (gql.hasLogin && streaks.readAfterStream(gql, channel.id, session) != null) {
            missed = streaks.missedStream(channel.id)
        }
        if (missed == null || missed.handled) return
        val status = missed.status
        // The background save didn't play through (stalled, stopped by Android…): tried again a few times while
        // there's time, before the user is told.
        if (autoSave && missed.saveFailed && status.deadlineMillis - System.currentTimeMillis() > TELL_BEFORE_DEADLINE_MS &&
            streaks.saveTries(channel.id, status.streamId) + 1 < MAX_SAVE_TRIES
        ) {
            DebugLog.log("streaks", "The background save didn't play through: trying again on the next check")
            streaks.retrySave(channel.id, status.streamId)
            return
        }
        // Picked on an earlier check (held back by quiet hours or the notification permission), or found now.
        val target = missed.videoId?.let(SaveTarget::decode) ?: missedTarget(channel, missed.session, status.streamId, archives) ?: return
        var looked: String? = null
        val name: suspend () -> String = { looked ?: displayName(channel).also { looked = it } } // one lookup at most
        // A background save that failed its last try isn't started again: the user is told instead.
        if (autoSave && !missed.saveFailed) {
            if (saver.tryStart(channel.id, name, status.streamId, target)) {
                streaks.setMissedHandled(channel.id, status.streamId) // StreakSaveService marks it failed if it can't save it
                return
            }
            // Not now (the lanes are busy lurking, low battery…): tried again on the next check, and only told once
            // the window is closing. Telling marks it done, so it mustn't come before the save had its chances.
            if (status.deadlineMillis - System.currentTimeMillis() > TELL_BEFORE_DEADLINE_MS) return
        }
        if (!told) {
            // Only on the auto-lurk list: no notification; tried again on the next check while it can be saved.
            return
        }
        if (quiet || !canNotify()) return // told after quiet hours, if still in time
        streaks.setMissedTold(channel.id, status.streamId)
        if (channel.id in mutedChannels.current()) return
        val context = applicationContext
        ensureChannel(context)
        val d = status.deadlineMillis
        val time = app.ultraviolet.settings.AppDateTime.time(context, d)
        val until = if (android.text.format.DateUtils.isToday(d)) time else app.ultraviolet.settings.AppDateTime.dayAndDate(context, d) + " " + time
        val clips = target is SaveTarget.Clips // no past broadcast: one of its clips, watched to its end
        val text = if (status.count != null) {
            context.resources.getQuantityString(if (clips) R.plurals.streak_missed_text_clip else R.plurals.streak_missed_text, status.count, status.count, until)
        } else {
            context.getString(if (clips) R.string.streak_missed_text_clip_unknown else R.string.streak_missed_text_unknown, until)
        }
        val open = PendingIntent.getActivity(
            context,
            ("missed:" + channel.login).hashCode(),
            Intent(Intent.ACTION_VIEW, target.url(channel.login).toUri(), context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.streak_missed_title, name()))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.streak_save_action), open)
            .setAutoCancel(true)
            .build()
        @Suppress("MissingPermission")
        NotificationManagerCompat.from(context).notify(("streak:" + channel.login).hashCode(), notification)
    }

    /**
     * What to watch to save [channel]'s missed [streamId] ([session]), noted for saving: its past broadcast, else its
     * clips. Null: none to watch now (Twitch's lists not available, or neither: then Twitch can't save it and it is
     * marked handled).
     */
    private suspend fun missedTarget(channel: StreakChannel, session: StreakSession, streamId: String, archives: Archives): SaveTarget? {
        val videos = archives.get() ?: return null
        val vod = StreakStatus.pickVod(videos, session.streamIds, session.startMillis)
        val target = if (vod != null) {
            SaveTarget.Vod(vod.id)
        } else {
            // No past broadcast: a clip of that stream (Twitch counts watching one; it must be that stream's).
            val clips = catching { missedStreamClips(helix, channel.id, session, streaks.sawOffline(channel.id, session)) }
                .orElse { e ->
                    DebugLog.warn("streaks", "Missed stream: clips not available (${e.javaClass.simpleName})")
                    return null
                }
            if (clips.isEmpty()) {
                DebugLog.log("streaks", "Missed stream without a past broadcast or clips of it: Twitch can't save that streak")
                streaks.setMissedHandled(channel.id, streamId)
                return null
            }
            DebugLog.log("streaks", "Missed stream without a past broadcast: saving it with a clip of it (${clips.size} found)")
            SaveTarget.Clips(clips.map { it.id })
        }
        streaks.startSaving(channel.id, streamId, target.encode())
        return target
    }

    /** The channel's display name (a lookup, so only when it is shown), else its login. */
    private suspend fun displayName(channel: StreakChannel): String =
        runCatching { directory.user(channel.login)?.displayName }.getOrNull()?.takeIf { it.isNotBlank() } ?: channel.login

    private fun notify(login: String, name: String, offerLurk: Boolean, recheck: Boolean) {
        val context = applicationContext
        ensureChannel(context)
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

        fun open(context: Context, login: String, lurk: Boolean): PendingIntent {
            val uri = twitchChannelUrl(login) + if (lurk) "?$LURK_PARAM=1" else ""
            return PendingIntent.getActivity(
                context,
                (login + lurk).hashCode(),
                Intent(Intent.ACTION_VIEW, uri.toUri(), context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }

        private fun ensureChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.streak_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }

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
