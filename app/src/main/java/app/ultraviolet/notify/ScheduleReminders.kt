package app.ultraviolet.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.net.toUri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private val Context.scheduleReminderStore by preferencesDataStore("schedule_reminders")

/**
 * "Remind me" on a channel's scheduled stream (Following › Activity, the channel page's schedule): a notification
 * when it's due to start, from a one-time WorkManager job (no alarms, so it may come a few minutes late in Doze).
 * Reminders are kept by key ([key]) until they've fired or are turned off.
 */
@Singleton
class ScheduleReminders @Inject constructor(@ApplicationContext private val context: Context) {
    private val keysKey = stringSetPreferencesKey("keys")

    /** Keys of the reminders set ([key]). */
    val keys: Flow<Set<String>> = context.scheduleReminderStore.data.map { p ->
        val now = System.currentTimeMillis()
        p[keysKey].orEmpty().filterTo(HashSet()) { k -> (atOf(k) ?: 0) > now - STALE_MS }
    }

    /**
     * The job and the list of keys change together, also when the caller's scope ends in between (the bell's row
     * scrolled away or was reloaded): a job without its key would fire with the bell shown as off, a key without
     * its job would show the bell as on and never fire.
     */
    suspend fun set(channelId: String, login: String, name: String, at: Long, title: String, on: Boolean) = withContext(NonCancellable) {
        val key = key(channelId, at)
        val wm = WorkManager.getInstance(context)
        if (on) {
            val delay = (at - System.currentTimeMillis()).coerceAtLeast(0)
            val request = OneTimeWorkRequestBuilder<ScheduleReminderWorker>()
                .setInitialDelay(delay, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf("login" to login, "name" to name, "title" to title, "key" to key))
                .addTag(TAG)
                .build()
            wm.enqueueUniqueWork(WORK_PREFIX + key, ExistingWorkPolicy.REPLACE, request)
            DebugLog.log("notify", "Schedule reminder set (in ${delay / 60_000} min)")
        } else {
            wm.cancelUniqueWork(WORK_PREFIX + key)
        }
        context.scheduleReminderStore.edit { p ->
            val now = System.currentTimeMillis()
            val kept = p[keysKey].orEmpty().filter { (atOf(it) ?: 0) > now - STALE_MS }.toSet()
            p[keysKey] = if (on) kept + key else kept - key
        }
        Unit
    }

    companion object {
        private const val TAG = "schedule-reminder"
        private const val WORK_PREFIX = "schedule-reminder-"
        /** Reminders older than this are dropped from the list. */
        private const val STALE_MS = 6 * 3600_000L

        fun key(channelId: String, at: Long) = "$channelId|$at"
        private fun atOf(key: String): Long? = key.substringAfter('|', "").toLongOrNull()
    }
}

/** Posts one schedule reminder ([ScheduleReminders]). Not a Hilt worker: it needs nothing but its input. */
class ScheduleReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val login = inputData.getString("login") ?: return Result.success()
        val name = inputData.getString("name").orEmpty().ifBlank { login }
        val title = inputData.getString("title").orEmpty()
        val key = inputData.getString("key").orEmpty()
        runCatching {
            applicationContext.scheduleReminderStore.edit { p ->
                val k = stringSetPreferencesKey("keys")
                p[k] = p[k].orEmpty() - key
            }
        }
        if (!canPostNotifications(applicationContext)) return Result.success()
        val nm = applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, applicationContext.getString(R.string.schedule_reminder_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            applicationContext,
            key.hashCode(),
            Intent(Intent.ACTION_VIEW, twitchChannelUrl(login).toUri(), applicationContext, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.schedule_reminder_title, name))
            .setContentText(title.ifBlank { applicationContext.getString(R.string.schedule_reminder_text) })
            .setContentIntent(open)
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
