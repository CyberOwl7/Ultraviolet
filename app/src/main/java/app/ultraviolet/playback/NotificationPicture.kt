package app.ultraviolet.playback

import app.ultraviolet.settings.NotificationArtwork

/**
 * The picture the media notification and lock screen show beside the stream (Settings › Player). The media session
 * gets it in place of the item's own artwork (SwappablePlayer.metadataOverride), so the stream isn't touched.
 */
object NotificationPicture {
    /** Twitch renews its stream previews about this often; the video frame is fetched again after it. */
    const val RENEW_MS = 5 * 60 * 1000L

    /** The stream's category ID, in the media item's metadata extras (set by the channel screen). */
    const val EXTRA_GAME_ID = "app.ultraviolet.game_id"

    /**
     * The picture's URL for [choice], or null for none. [renewal] changes every [RENEW_MS]: the preview's URL
     * changes with it, so the session (which keeps the last picture per URL) fetches the new frame.
     */
    fun url(choice: NotificationArtwork, login: String?, avatar: String?, gameId: String?, renewal: Long): String? = when (choice) {
        NotificationArtwork.None -> null
        NotificationArtwork.Avatar -> avatar
        NotificationArtwork.VideoFrame -> login?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?.let { "https://static-cdn.jtvnw.net/previews-ttv/live_user_$it-640x360.jpg?renewal=$renewal" } ?: avatar
        NotificationArtwork.Category -> gameId?.takeIf { it.isNotBlank() && it.all(Char::isDigit) }
            ?.let { "https://static-cdn.jtvnw.net/ttv-boxart/$it-285x380.jpg" } ?: avatar
    }
}
