package app.ultraviolet.emotes

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import app.ultraviolet.twitch.helix.Cheermote

/**
 * The cheers (Bits emotes) chat can draw as images: Twitch's global ones (Cheer, Uni, Kappa, ...) and each opened
 * channel's own, from Helix `bits/cheermotes` (ChannelDirectory.cheermotes, loaded with the channel's badges). Chat
 * text reads [version] where it caches built lines, so lines drawn before the list arrived redraw with the images.
 * Without a list (guest mode, or Twitch didn't answer), cheers stay text, as before.
 */
object Cheers {
    /** Bumped on every change, for the caches of built chat lines (a Compose state: reading it subscribes). */
    var version by mutableIntStateOf(0)
        private set

    private val global = HashMap<String, Cheermote>()
    private val byChannel = HashMap<String, Map<String, Cheermote>>()

    /** [cheers] as Helix gave them for [channelId]: its own ("channel_custom") and the global ones. */
    fun put(channelId: String, cheers: List<Cheermote>) {
        if (cheers.isEmpty()) return
        synchronized(this) {
            cheers.filter { it.isGlobal }.forEach { global[it.prefix.lowercase()] = it }
            byChannel[channelId] = cheers.filterNot { it.isGlobal }.associateBy { it.prefix.lowercase() }
        }
        version++
    }

    /** The cheer [prefix] (any case) in [roomId]'s chat: the channel's own first, then the global ones. */
    fun find(roomId: String?, prefix: String): Cheermote? = synchronized(this) {
        val key = prefix.lowercase()
        roomId?.let { byChannel[it]?.get(key) } ?: global[key]
    }

    /** Whether any cheer list has arrived (anonymous chat only marks cheers by matching words against them). */
    val loaded: Boolean get() = synchronized(this) { global.isNotEmpty() || byChannel.isNotEmpty() }
}
