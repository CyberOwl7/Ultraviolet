package app.ultraviolet.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.follows.Follows
import app.ultraviolet.language.AppTexts
import app.ultraviolet.notify.openInApp
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.Stream
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The "Live now" home-screen widget: up to [ROWS] live channels you follow or saved, most viewers first; a tap on one
 * opens its channel, the title opens the app, ⟳ refreshes. Android updates it every 30 minutes (the least it allows
 * for a widget), each update a [LiveWidgetWorker] run; the app's go-live check draws what it found into it too
 * ([LiveWidget.showFresh]).
 */
class LiveWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) = LiveWidget.refresh(context)

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == LiveWidget.ACTION_REFRESH) LiveWidget.refresh(context)
    }

    /** The last widget was removed: the placeholder work that kept the update loop away can go too. */
    override fun onDisabled(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(LiveWidget.KEEP_WORK)
    }
}

object LiveWidget {
    const val ROWS = 6
    internal const val ACTION_REFRESH = "app.ultraviolet.widget.REFRESH"
    private const val WORK = "live_widget"
    /**
     * Never runs: while it waits, WorkManager always has work queued. Without it, each update's work finishing left
     * none, WorkManager switched its boot receiver off, Android took that package change for a reason to update the
     * widgets (onUpdate), which queued work, switched the receiver back on, and so on: an endless loop of updates
     * (Google issue 115575872; Glance keeps such a placeholder too).
     */
    internal const val KEEP_WORK = "live_widget_keep"

    private val rowIds = intArrayOf(R.id.widget_row0, R.id.widget_row1, R.id.widget_row2, R.id.widget_row3, R.id.widget_row4, R.id.widget_row5)

    fun ids(context: Context): IntArray =
        AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, LiveWidgetProvider::class.java))

    /** Updates the widgets (if any are on the home screen) in the background. */
    fun refresh(context: Context) {
        if (ids(context).isEmpty()) return
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniqueWork(
            KEEP_WORK, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<LiveWidgetWorker>().setInitialDelay(3650, java.util.concurrent.TimeUnit.DAYS).build(),
        )
        wm.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<LiveWidgetWorker>().build())
    }

    /**
     * The go-live check just read who is live ([streams]: followed and saved, each once): drawn into the widgets (if
     * any are placed) as they are, most viewers first, instead of a [refresh] that would ask Twitch for the same again.
     */
    fun showFresh(context: Context, streams: List<Stream>) {
        if (ids(context).isEmpty()) return
        show(context, streams.sortedByDescending { it.viewerCount })
    }

    /** One row's text: "Name · Game · 1.2K". Pure. */
    fun rowText(s: Stream): String = listOf(
        s.userName.ifBlank { s.userLogin },
        s.gameName.takeIf { it.isNotBlank() },
        compact(s.viewerCount),
    ).filterNotNull().joinToString(" · ")

    internal fun compact(n: Int): String = AppTexts.compact(n) ?: when {
        n >= 1_000_000 -> "%.1fM".format(java.util.Locale.ROOT, n / 1_000_000.0)
        n >= 1_000 -> "%.1fK".format(java.util.Locale.ROOT, n / 1_000.0)
        else -> n.toString()
    }.replace(".0", "")

    /** Draws [streams] (null: couldn't be loaded) into every widget. */
    fun show(context: Context, streams: List<Stream>?) {
        val manager = AppWidgetManager.getInstance(context)
        val views = RemoteViews(context.packageName, R.layout.widget_live)
        // The home screen would fill in the layout's texts in the phone's language, whatever the app's is.
        views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_title))
        views.setContentDescription(R.id.widget_refresh, context.getString(R.string.widget_refresh))
        views.setOnClickPendingIntent(R.id.widget_title, open(context, null))
        views.setOnClickPendingIntent(
            R.id.widget_refresh,
            PendingIntent.getBroadcast(
                context, 0,
                Intent(context, LiveWidgetProvider::class.java).setAction(ACTION_REFRESH),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        val shown = streams.orEmpty().take(ROWS)
        rowIds.forEachIndexed { i, id ->
            val s = shown.getOrNull(i)
            if (s == null) {
                views.setViewVisibility(id, View.GONE)
            } else {
                views.setViewVisibility(id, View.VISIBLE)
                views.setTextViewText(id, rowText(s))
                views.setOnClickPendingIntent(id, open(context, s.userLogin))
            }
        }
        val empty = when {
            streams == null -> context.getString(R.string.widget_failed)
            streams.isEmpty() -> context.getString(R.string.widget_nobody_live)
            else -> null
        }
        views.setViewVisibility(R.id.widget_empty, if (empty != null) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.widget_empty, empty.orEmpty())
        manager.updateAppWidget(ids(context), views)
    }

    /** Opens [login]'s channel, or the app (null). */
    private fun open(context: Context, login: String?): PendingIntent {
        if (login != null) return openInApp(context, twitchChannelUrl(login), login.hashCode())
        val app = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return PendingIntent.getActivity(context, 0, app, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

@HiltWorker
class LiveWidgetWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val follows: Follows,
    private val saved: SavedChannels,
    private val directory: ChannelDirectory,
    private val session: SessionStore,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Android's half-hourly update usually starts the app's process for this: the stored login is still being
        // read then, and without it the followed channels would be missing (only saved ones, or "nobody live").
        withTimeoutOrNull(LOGIN_WAIT_MS) { session.state.first { it !is SessionState.Loading } }
        val streams = runCatching {
            val followed = follows.liveStreams()
            val savedLive = directory.liveStreams(saved.current().map { it.id }.filter { id -> followed.none { it.userId == id } })
            (followed + savedLive).distinctBy { it.userId }.sortedByDescending { it.viewerCount }
        }.onFailure { DebugLog.warn("widget", "Live widget update failed (${it.javaClass.simpleName})") }.getOrNull()
        LiveWidget.show(applicationContext, streams)
        return Result.success()
    }

    private companion object {
        /** The stored login is read within a moment of the process starting; this only bounds a broken store. */
        const val LOGIN_WAIT_MS = 10_000L
    }
}
