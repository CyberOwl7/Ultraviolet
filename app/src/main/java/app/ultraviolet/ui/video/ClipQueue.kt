package app.ultraviolet.ui.video

import app.ultraviolet.clips.CatchUpStore
import app.ultraviolet.di.AppScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** A clip to play after another: its [route] for the player, and what its row shows. */
data class QueuedClip(val route: VideoRoute, val thumbnailUrl: String, val seconds: Int)

/** Clips played one after another; [index] is on. */
data class ClipQueueState(val clips: List<QueuedClip>, val index: Int) {
    val current: QueuedClip get() = clips[index]
    val hasNext: Boolean get() = index < clips.lastIndex
}

/**
 * Hands a list of clips to the video player: put here, then the player is opened with one of them. Not stored: after
 * the app was ended in the background, the player has only the clip it was opened with.
 */
@Singleton
class ClipQueue @Inject constructor(
    private val store: CatchUpStore,
    @AppScope private val scope: CoroutineScope,
) {
    @Volatile private var waiting: List<QueuedClip> = emptyList()

    /** [clips] for the player about to open; returns the route to open it with, the clip at [from]. */
    fun put(clips: List<QueuedClip>, from: Int): VideoRoute {
        waiting = clips
        return clips[from].route
    }

    /** From the player opened with [clipId]: the list it is in, once. */
    fun take(clipId: String): ClipQueueState? {
        val clips = waiting
        val index = clips.indexOfFirst { it.route.id == clipId }
        if (index < 0) return null
        waiting = emptyList()
        return ClipQueueState(clips, index)
    }

    /** [clipId] was played: it doesn't come up again when catching up. */
    fun seen(clipId: String) {
        scope.launch { store.setSeen(clipId) }
    }
}
