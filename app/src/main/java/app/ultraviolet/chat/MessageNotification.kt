package app.ultraviolet.chat

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.ultraviolet.R

/**
 * Messages to the user as one notification ([tag] and [id]): [lines] newest last, [count] of them unread, a tap starts
 * [open]. [channelId] / [channelName]: its notification channel, made if need be. The caller asks
 * [app.ultraviolet.notify.canPostNotifications] first.
 */
internal fun notifyMessages(
    context: Context,
    channelId: String,
    @StringRes channelName: Int,
    tag: String,
    id: Int,
    title: String,
    lines: List<String>,
    count: Int,
    open: Intent,
) {
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(channelId, context.getString(channelName), NotificationManager.IMPORTANCE_HIGH),
    )
    val style = NotificationCompat.InboxStyle()
    lines.forEach { style.addLine(it) }
    @Suppress("MissingPermission")
    NotificationManagerCompat.from(context).notify(
        tag, id,
        NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(lines.lastOrNull().orEmpty())
            .setStyle(style)
            .setNumber(count)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(PendingIntent.getActivity(context, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .build(),
    )
}
