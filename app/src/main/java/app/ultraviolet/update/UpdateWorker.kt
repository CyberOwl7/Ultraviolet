package app.ultraviolet.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.IntentCompat
import androidx.hilt.work.HiltWorker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.ui.common.ForegroundActivity
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/**
 * Settings › Updates › Check automatically: asks GitHub once a day (with a network, not on low battery) and posts one
 * notification per new version; tapping it opens the app's update dialog. Downloading and installing only happen
 * when the user says so.
 */
@HiltWorker
class UpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updates: AppUpdates,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = updates.current()
        if (!prefs.autoCheck || !AppUpdates.supported) return Result.success()
        val found = updates.check(force = true) ?: return Result.success()
        if (updates.markNotified(found.version) || !canNotify(applicationContext)) return Result.success()
        notify(applicationContext, found)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "app-update-check"
        private const val CHANNEL_ID = "app_updates"
        private const val NOTIFICATION_ID = 7300
        private const val CONFIRM_ID = 7301
        /** On the notification's intent: MainActivity asks AppUpdates to show the dialog. */
        const val EXTRA_SHOW_UPDATE = "app.ultraviolet.SHOW_UPDATE"

        /** Starts (keeping a running schedule) or stops the daily check. */
        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled || !AppUpdates.supported) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .setRequiresBatteryNotLow(true)
                        .build(),
                )
                .setInitialDelay(1, TimeUnit.HOURS) // the app checks at start itself
                .build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        private fun canNotify(context: Context): Boolean = app.ultraviolet.notify.canPostNotifications(context)

        private fun ensureChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.update_channel_name), NotificationManager.IMPORTANCE_DEFAULT),
            )
        }

        private fun notify(context: Context, update: AvailableUpdate) {
            ensureChannel(context)
            val open = PendingIntent.getActivity(
                context, NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).putExtra(EXTRA_SHOW_UPDATE, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            @Suppress("MissingPermission")
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.update_notify_title, update.version))
                    .setContentText(context.getString(R.string.update_notify_text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }

        /** The update is installed: Android closed the app and doesn't reopen it, so a notification does. */
        internal fun notifyInstalled(context: Context) {
            if (!canNotify(context)) return
            ensureChannel(context)
            val open = PendingIntent.getActivity(
                context, NOTIFICATION_ID,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            @Suppress("MissingPermission")
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.update_done_title, app.ultraviolet.BuildConfig.VERSION_NAME))
                    .setContentText(context.getString(R.string.update_done_text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }

        /** Android's confirmation screen while the app isn't on screen: a notification that opens it. */
        internal fun notifyConfirm(context: Context, confirm: Intent) {
            if (!canNotify(context)) return
            ensureChannel(context)
            val open = PendingIntent.getActivity(
                context, CONFIRM_ID, confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            @Suppress("MissingPermission")
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.update_confirm_title))
                    .setContentText(context.getString(R.string.update_confirm_text))
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}

/** The installer's answer to [AppUpdates.install]: shows its confirmation screen, or reports a failure. */
@AndroidEntryPoint
class UpdateInstallReceiver : BroadcastReceiver() {
    @Inject lateinit var updates: AppUpdates

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        DebugLog.log("update", "Installer status $status")
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                // Only while the app is on screen: ForegroundActivity keeps the last activity after the app was left
                // too, and Android drops an activity started from the background without a word (no confirmation,
                // no notification, the update left waiting).
                val onScreen = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                val activity = if (onScreen) ForegroundActivity.get() else null
                if (activity != null) {
                    runCatching { activity.startActivity(confirm) }.onFailure { UpdateWorker.notifyConfirm(context, confirm) }
                } else {
                    UpdateWorker.notifyConfirm(context, confirm)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the app is replaced (and closed) by then: see UpdatedReceiver
            PackageInstaller.STATUS_FAILURE_ABORTED -> updates.installFailed(UpdateFailure.Cancelled, sessionId)
            else -> updates.installFailed(UpdateFailure.InstallFailed, sessionId)
        }
    }
}

/**
 * The app was replaced (MY_PACKAGE_REPLACED). After its own in-app update ([AppUpdates.consumeInstalled]) it posts a
 * notification that opens it again, since Android closes the app to update it and doesn't start it afterwards.
 * Updates from elsewhere (Obtainium, a manual install) stay quiet.
 */
@AndroidEntryPoint
class UpdatedReceiver : BroadcastReceiver() {
    @Inject lateinit var updates: AppUpdates

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (updates.consumeInstalled()) UpdateWorker.notifyInstalled(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
