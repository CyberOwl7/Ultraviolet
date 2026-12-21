package app.ultraviolet.emotes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.twitchEmoteUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicInteger

/** An emote tapped in chat, and the chat room (channel ID) of the message it was in. */
data class EmoteTap(val emote: Emote, val roomId: String?)

/**
 * Emote taps from chat to the info sheet ([EmoteInfoHost]). A tap is a plain value, so the chat rows (ChatText) need
 * no callback threaded through ChatList; whichever screen shows an [EmoteInfoHost] answers it.
 */
object EmoteTaps {
    private val _tapped = MutableStateFlow<EmoteTap?>(null)
    val tapped: StateFlow<EmoteTap?> = _tapped.asStateFlow()
    /** The [EmoteInfoHost]s on screen now. */
    private val hosts = AtomicInteger(0)

    /** An [EmoteInfoHost] came on screen ([shown]) or left it. */
    fun hostShown(shown: Boolean) {
        if (shown) hosts.incrementAndGet() else hosts.decrementAndGet()
    }

    fun tap(tap: EmoteTap) {
        // No host on this screen (a video's chat replay): nothing would show the tap now, and kept, it opened the
        // sheet on the next screen that has one.
        if (hosts.get() <= 0) return
        _tapped.value = tap
    }

    /** The emote of a chat fragment (Twitch or third-party), or null for text. */
    fun emoteOf(fragment: Fragment): Emote? = when (fragment) {
        is Fragment.ThirdPartyEmote -> fragment.emote
        is Fragment.Emote -> Emote(
            name = fragment.text,
            id = fragment.id,
            provider = EmoteProvider.Twitch,
            animated = fragment.animated,
            zeroWidth = false,
            width = 28,
            height = 28,
            urls = (1..3).map { twitchEmoteUrl(fragment.id, fragment.animated, it) },
        )
        else -> null
    }

    fun dismiss() {
        _tapped.value = null
    }
}

/**
 * A tap that leaves the rest of the row's gestures alone: the press isn't consumed, so a long-press still opens the
 * message menu and a swipe still swipes; only a quick tap (released before the long-press timeout, not moved) is
 * taken, and then the row doesn't see it as its own tap. [key] restarts the detector when what [onTap] does changes.
 */
fun Modifier.onQuickTap(key: Any?, onTap: () -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        val up = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
        if (up != null) {
            up.consume()
            onTap()
        }
    }
}
