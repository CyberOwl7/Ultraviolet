package app.ultraviolet.playback

import android.os.Bundle
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import app.ultraviolet.twitch.helix.Stream

/** [login]'s live stream at [url] as [PlaybackService] plays it, with what its notification shows: [name], the title, [avatar]. */
internal fun streamMediaItem(login: String, url: String, name: String, stream: Stream?, avatar: String?): MediaItem =
    MediaItem.Builder()
        .setMediaId(login)
        .setUri(url)
        .setMimeType(MimeTypes.APPLICATION_M3U8)
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(url.toUri()).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(name)
                .setArtist(stream?.title)
                .setArtworkUri(avatar?.toUri())
                // For the notification's category picture (NotificationPicture).
                .setExtras(Bundle().apply { stream?.gameId?.let { putString(NotificationPicture.EXTRA_GAME_ID, it) } })
                .build(),
        )
        .build()
