package app.ultraviolet.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Fresh stream previews. Twitch's preview URL for a channel never changes (live_user_<login>-640x360.jpg) and Coil
 * keeps images without asking the server again, so a preview could stay hours old. Previews are therefore kept under
 * "URL#epoch", in memory only (each refresh left a set of files in the disk cache, which pushed out emotes): a new epoch (pull to refresh, the refresh button, coming back after a while)
 * fetches them again; until the new one has loaded, the old one stays on screen. The stream lists themselves are
 * not reloaded for this.
 */
object Thumbnails {
    /** Coming back to a list after this long loads new previews. Twitch renews them about every 5 minutes. */
    const val MAX_AGE_MS = 5 * 60 * 1000L

    private val _epoch = MutableStateFlow(System.currentTimeMillis())
    val epoch: StateFlow<Long> = _epoch.asStateFlow()
    @Volatile private var previous: Long? = null

    /** Load all previews again. */
    fun refresh(now: Long = System.currentTimeMillis()) {
        previous = _epoch.value
        _epoch.value = now
    }

    /** Refreshes if the previews are older than [maxAgeMs]; true if it did. */
    fun refreshIfOlderThan(maxAgeMs: Long = MAX_AGE_MS, now: Long = System.currentTimeMillis()): Boolean {
        if (!isStale(_epoch.value, now, maxAgeMs)) return false
        refresh(now)
        return true
    }

    fun isStale(epoch: Long, now: Long, maxAgeMs: Long): Boolean = now - epoch >= maxAgeMs

    fun key(url: String, epoch: Long): String = "$url#$epoch"

    /** The cache key of the image shown before the last refresh, to keep it as placeholder. */
    fun previousKey(url: String): String? = previous?.let { key(url, it) }
}

/** An image request for a stream preview that follows [Thumbnails.epoch]. */
@Composable
fun rememberThumbnail(url: String): ImageRequest {
    val context = LocalContext.current
    val epoch by Thumbnails.epoch.collectAsStateWithLifecycle()
    return remember(url, epoch) {
        val key = Thumbnails.key(url, epoch)
        ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(key)
            .diskCachePolicy(CachePolicy.DISABLED)
            .placeholderMemoryCacheKey(Thumbnails.previousKey(url))
            // The new preview fades in over the old one (or the empty box) instead of popping in.
            .crossfade(if (Motion.animationsOff(context)) 0 else Motion.CROSSFADE)
            .build()
    }
}
