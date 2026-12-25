package app.ultraviolet.notify

import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.ChannelSchedule
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.getSchedule
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.common.epochMillis
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.scheduleReminderStore by guardedDataStore("schedule_reminders")

/**
 * "Remind me" on a channel's scheduled stream (Following › Activity, the channel page's schedule): a notification
 * when it's due to start, from a one-time WorkManager job (no alarms, so it may come a few minutes late in Doze). The
 * schedule is read again then: a stream that was moved gets its reminder at the new time, a cancelled one gets none.
 * Reminders are kept by key ([key]) until they've fired or are turned off.
 */
@Singleton
class ScheduleReminders @Inject constructor(@ApplicationContext private val context: Context) {
    private val keysKey = stringSetPreferencesKey("keys")

    /** Keys of the reminders set ([key]). */
    val keys: Flow<Set<String>> = context.scheduleReminderStore.data.map { fresh(it[keysKey]) }

    /**
     * The job and the list of keys change together, also when the caller's scope ends in between (the bell's row
     * scrolled away or was reloaded): a job without its key would fire with the bell shown as off, a key without
     * its job would show the bell as on and never fire.
     */
    suspend fun set(channelId: String, login: String, name: String, at: Long, title: String, on: Boolean, segmentId: String = "") = withContext(NonCancellable) {
        val key = key(channelId, at)
        val wm = WorkManager.getInstance(context)
        if (on) {
            val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
            val request = OneTimeWorkRequestBuilder<ScheduleReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("login" to login, "name" to name, "title" to title, "key" to key, "segment" to segmentId))
                .addTag(TAG)
                .build()
            wm.enqueueUniqueWork(WORK_PREFIX + key, ExistingWorkPolicy.REPLACE, request)
            DebugLog.log("notify", "Schedule reminder set (in ${delay / 60_000} min)")
        } else {
            wm.cancelUniqueWork(WORK_PREFIX + key)
        }
        context.scheduleReminderStore.edit { p ->
            val kept = fresh(p[keysKey])
            p[keysKey] = if (on) kept + key else kept - key
        }
        Unit
    }

    /** Logging out: every reminder is turned off. */
    suspend fun clear() = withContext(NonCancellable) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
        context.scheduleReminderStore.edit { it.clear() }
        Unit
    }

    companion object {
        private const val TAG = "schedule-reminder"
        private const val WORK_PREFIX = "schedule-reminder-"
        /** Reminders older than this are dropped from the list. */
        private const val STALE_MS = 6 * 3600_000L

        fun key(channelId: String, at: Long) = "$channelId|$at"

        /** What has become of the stream planned for [at] ([segmentId]), by the channel's [schedule] now; null: it has none any more. */
        internal fun check(schedule: ChannelSchedule?, at: Long, segmentId: String, now: Long): Planned {
            val vacation = schedule?.vacation
            if (vacation != null && at in (epochMillis(vacation.startTime) ?: Long.MAX_VALUE)..<(epochMillis(vacation.endTime) ?: Long.MAX_VALUE)) return Planned.Cancelled
            val segments = schedule?.segments.orEmpty().mapNotNull { s -> epochMillis(s.startTime)?.let { it to s } }
            val (start, segment) = segments.firstOrNull { (start, s) -> start == at && (segmentId.isEmpty() || s.id == segmentId) }
                ?: segments.firstOrNull { (_, s) -> segmentId.isNotEmpty() && s.id == segmentId }
                ?: segments.firstOrNull { (start, _) -> start == at }
                ?: return Planned.Cancelled
            return when {
                segment.canceledUntil != null -> Planned.Cancelled
                start > now + SOON_MS -> Planned.Later(start, segment.title)
                else -> Planned.Now(segment.title)
            }
        }

        private const val SOON_MS = 5 * 60_000L

        private fun fresh(keys: Set<String>?): Set<String> {
            val oldest = System.currentTimeMillis() - STALE_MS
            return keys.orEmpty().filter { (it.substringAfter('|', "").toLongOrNull() ?: 0) > oldest }.toSet()
        }
    }
}

/** A stream someone asked to be reminded of, by the channel's schedule now ([ScheduleReminders.check]). */
internal sealed interface Planned {
    data class Now(val title: String) : Planned
    data class Later(val at: Long, val title: String) : Planned
    data object Cancelled : Planned
}

/** Posts one schedule reminder ([ScheduleReminders]), if the schedule still has the stream. */
@HiltWorker
class ScheduleReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val reminders: ScheduleReminders,
    private val helix: HelixClient,
    private val session: SessionStore,
) : CoroutineWorker(context, params) {
    /** The schedule read again; the reminder as it was set when that can't be done (no network, no login). */
    private suspend fun planned(key: String, title: String): Planned {
        val at = key.substringAfter('|', "").toLongOrNull() ?: return Planned.Now(title)
        val read = withTimeoutOrNull(READ_WAIT_MS) {
            if (session.state.first { it !is SessionState.Loading } !is SessionState.LoggedIn) return@withTimeoutOrNull null
            // From a while before: one that started a moment ago, or was moved forward, counts too.
            val from = Instant.ofEpochMilli(at - LOOK_BACK_MS).toString()
            catching { helix.getSchedule(key.substringBefore('|'), first = 25, from = from) }.map { listOf(it) }.orElse { null }
        } ?: return Planned.Now(title)
        return ScheduleReminders.check(read.single(), at, inputData.getString("segment").orEmpty(), System.currentTimeMillis())
    }

    override suspend fun doWork(): Result {
        val login = inputData.getString("login") ?: return Result.success()
        val name = inputData.getString("name").orEmpty().ifBlank { login }
        val key = inputData.getString("key").orEmpty()
        val planned = planned(key, inputData.getString("title").orEmpty())
        runCatching {
            applicationContext.scheduleReminderStore.edit { p ->
                val k = stringSetPreferencesKey("keys")
                p[k] = p[k].orEmpty() - key
            }
        }
        val title = when (planned) {
            is Planned.Now -> planned.title
            is Planned.Later -> {
                DebugLog.log("notify", "Schedule reminder: the stream was moved, reminding then")
                reminders.set(key.substringBefore('|'), login, name, planned.at, planned.title, on = true, inputData.getString("segment").orEmpty())
                return Result.success()
            }
            Planned.Cancelled -> {
                DebugLog.log("notify", "Schedule reminder: the stream was cancelled, none posted")
                return Result.success()
            }
        }
        if (!canPostNotifications(applicationContext)) return Result.success()
        ensureNotificationChannel(applicationContext, CHANNEL_ID, R.string.schedule_reminder_channel)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.schedule_reminder_title, name))
            .setContentText(title.ifBlank { applicationContext.getString(R.string.schedule_reminder_text) })
            .setContentIntent(openInApp(applicationContext, twitchChannelUrl(login), key.hashCode()))
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_BASE + (key.hashCode() and 0xFFFF), notification)
        } catch (_: SecurityException) {
            // permission withdrawn meanwhile
        }
        return Result.success()
    }

    private companion object {
        const val CHANNEL_ID = "schedule_reminders"
        const val NOTIFICATION_BASE = 0x5C_0000
        const val READ_WAIT_MS = 20_000L
        const val LOOK_BACK_MS = 12 * 3600_000L
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface ScheduleRemindersEntryPoint {
    fun reminders(): ScheduleReminders
}

/** The app's [ScheduleReminders], for composables without a view model of their own. */
@androidx.compose.runtime.Composable
fun rememberScheduleReminders(): ScheduleReminders {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    return androidx.compose.runtime.remember(context) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(context, ScheduleRemindersEntryPoint::class.java).reminders()
    }
}
