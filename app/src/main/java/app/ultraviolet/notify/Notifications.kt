package app.ultraviolet.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.net.toUri
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.twitch.helix.Stream

/** Makes Android's notification channel [id], or renames it (another language); its [importance] is the user's from then on. */
fun ensureNotificationChannel(context: Context, id: String, @StringRes name: Int, importance: Int = NotificationManager.IMPORTANCE_DEFAULT) {
    context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(id, context.getString(name), importance))
}

/**
 * Puts a service that plays media into the foreground with its [notification]; a failure when Android refuses. First thing in
 * onStartCommand: Android wants it within seconds of the start, also when the service ends right away.
 */
internal fun Service.startMediaForeground(id: Int, notification: () -> Notification): Result<Unit> {
    val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
    return runCatching { ServiceCompat.startForeground(this, id, notification(), type) }
}

/** Opens [url], a twitch.tv link, in this app. */
fun appLinkIntent(context: Context, url: String): Intent = Intent(Intent.ACTION_VIEW, url.toUri(), context, MainActivity::class.java)

/** What a tap on a notification or the widget does: [appLinkIntent]. */
fun openInApp(context: Context, url: String, requestCode: Int): PendingIntent =
    PendingIntent.getActivity(context, requestCode, appLinkIntent(context, url), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

/**
 * A notification about the live stream [s], in Android's channel [channelId]: what is played and the stream's title; a tap opens it.
 * With the streamer's [picture] and the buttons of [LiveAction] ([canLurk]: with Lurk).
 */
internal fun streamNotification(
    context: Context,
    channelId: String,
    title: String,
    s: Stream,
    picture: Bitmap? = null,
    canLurk: Boolean = false,
): NotificationCompat.Builder {
    val text = listOf(s.gameName, s.title).filter { it.isNotBlank() }.joinToString(" · ")
    return NotificationCompat.Builder(context, channelId)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setContentIntent(openInApp(context, twitchChannelUrl(s.userLogin), s.userLogin.hashCode()))
        .setLargeIcon(picture)
        .setAutoCancel(true)
        .apply { liveActions(canLurk).forEach { addAction(0, context.getString(it.label), liveActionIntent(context, it, s)) } }
}
