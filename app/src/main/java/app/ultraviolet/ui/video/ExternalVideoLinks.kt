package app.ultraviolet.ui.video

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A clip or video link opened from another app (a clip shared on Reddit): MainActivity puts it here, and the app's
 * screens open it in the player (AppNav) once they're up, so it waits through a cold start or the login screen.
 */
object ExternalVideoLinks {
    val pending = MutableStateFlow<VideoRoute?>(null)
}
