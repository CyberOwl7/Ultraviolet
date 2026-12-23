package app.ultraviolet.ui.channel

import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.VIEW_MODEL_STORE_OWNER_KEY
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.navigation.NavBackStackEntry

/**
 * The view models of the channel screens (stream, chat, moderation), held here instead of in Navigation's back-stack
 * entries, so the channel whose stream goes on without its screen (the mini player, or the PiP window it becomes)
 * keeps them after the screen closed: its chat stays connected meanwhile (once the app is out of sight, for as long
 * as Settings › Chat › "Keep chat connected in the background" says, see BackgroundChat), and it's all there, with
 * nothing missed, when the screen opens again.
 *
 * A channel opened again while its stream plays gets the same store, also when its last screen is still on its way out
 * (the mini player tapped at once) or stands covered in the back stack: chat never starts over under a stream that goes on.
 *
 * Otherwise one store per channel screen in the back stack, plus at most one [kept] for the channel that plays without its
 * screen; it goes as soon as another channel (or nothing) plays. Main thread only. Plain JVM apart from [owner].
 */
class ChannelScreenStores {
    private class Screen(val login: String, val store: ViewModelStore)

    private val screens = HashMap<String, Screen>()
    private var kept: Screen? = null

    /**
     * The store for the channel screen in back-stack entry [entryId] showing [login]: the kept one if it's that
     * channel's, or that of its other screen while its stream is the one [playing].
     */
    fun storeFor(entryId: String, login: String, playing: String? = null): ViewModelStore {
        val channel = login.lowercase()
        return screens.getOrPut(entryId) {
            kept?.takeIf { it.login == channel }?.also { kept = null }
                ?: screens.values.firstOrNull { it.login == channel && channel == playing?.lowercase() }
                ?: Screen(channel, ViewModelStore())
        }.store
    }

    /**
     * Screens whose entries are gone ([live]: the ids in the back stack or still leaving the screen): the one of
     * the channel [playing] is kept, the others' view models are cleared. Ignored while [live] is empty (the back
     * stack isn't set up yet).
     */
    fun prune(live: Set<String>, playing: String?) {
        if (live.isEmpty()) return
        val channel = playing?.lowercase()
        (screens.keys - live).forEach { id ->
            val gone = screens.remove(id) ?: return@forEach
            if (screens.values.any { it === gone }) return@forEach // another screen of the channel has it
            if (gone.login == channel) {
                kept?.store?.clear()
                kept = gone
            } else {
                gone.store.clear()
            }
        }
    }

    /** Now [login] plays (null: nothing): a kept screen of another channel is let go. */
    fun playing(login: String?) {
        val k = kept ?: return
        if (k.login == login?.lowercase()) return
        kept = null
        k.store.clear()
    }

    /** Leaving the app for good (or logging out): everything goes. */
    fun clear() {
        screens.values.forEach { it.store.clear() }
        screens.clear()
        playing(null)
    }

    /**
     * The view models of [login]'s channel screen while its stream plays without it (kept, or a screen covered in
     * the back stack), for the mini player to keep hearing that channel's raids and stream end. Only view models the
     * screen already made can be read through it (it can't make new ones). Null when there is none.
     */
    fun existing(login: String): ViewModelStoreOwner? {
        val channel = login.lowercase()
        val screen = kept?.takeIf { it.login == channel } ?: screens.values.firstOrNull { it.login == channel } ?: return null
        return object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = screen.store
        }
    }

    /** Whether [login]'s screen is kept for its stream (tests). */
    internal fun keeps(login: String): Boolean = kept?.login == login.lowercase()

    /**
     * What a channel screen gets its view models from: [entry]'s factory and arguments (Hilt, the route's
     * SavedStateHandle), with the store from [storeFor].
     */
    fun owner(entry: NavBackStackEntry, login: String, playing: String?): ViewModelStoreOwner =
        Owner(entry, storeFor(entry.id, login, playing))

    private class Owner(private val entry: NavBackStackEntry, override val viewModelStore: ViewModelStore) :
        ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
        override val defaultViewModelProviderFactory: ViewModelProvider.Factory
            get() = entry.defaultViewModelProviderFactory

        // The SavedStateHandles live in this store too, so they last as long as the view models that hold them.
        override val defaultViewModelCreationExtras: CreationExtras
            get() = MutableCreationExtras(entry.defaultViewModelCreationExtras).apply { set(VIEW_MODEL_STORE_OWNER_KEY, this@Owner) }
    }
}
