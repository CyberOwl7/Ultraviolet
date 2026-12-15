package app.ultraviolet.streaks

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ultraviolet.background.BackgroundDownloads
import app.ultraviolet.playback.NowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The players the app runs by itself in the background: background lurks ([BackgroundLurk], one per channel) and a
 * missed streak's save ([StreakSaver]). Together with the user's own stream in the app they stay within the
 * [LurkPlan.MAX_CONCURRENT] channels Twitch credits at once. All start under the same rules ([AutoLurk.blocked]) and
 * hold their lane while they play.
 */
@Singleton
class BackgroundPlayer @Inject constructor(
    private val autoLurk: AutoLurk,
    private val background: BackgroundDownloads,
    private val nowPlaying: NowPlaying,
) {
    enum class Owner { Lurk, StreakSave }

    /** Lane key ("lurk:<channel ID>", [SAVE_KEY]) → who holds it. */
    private val held = Lanes<Owner>()

    /** The user's own stream in the app's player takes one of Twitch's lanes (background lurks have players of their own). */
    private fun userWatching(): Boolean = nowPlaying.channel.value != null

    /** Lanes the background may still take now. */
    fun free(): Int = (capacity() - held.size).coerceAtLeast(0)

    private fun capacity(): Int = LurkPlan.MAX_CONCURRENT - if (userWatching()) 1 else 0

    /**
     * The first reason not to start a background player now ([enabled]: the user's setting for it); null = go.
     * While the app is on screen, Android lets it start playback anyway (the Auto-lurk menu entry), so the battery
     * exemption is only needed for starts from the background.
     */
    suspend fun blocked(enabled: Boolean = true): LurkBlock? {
        val visible = withContext(Dispatchers.Main) {
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        val full = free() <= 0
        return AutoLurk.blocked(
            enabled = enabled,
            exempt = visible || autoLurk.exempt(),
            // No lane left because the user watches a stream in the app themselves.
            appInUse = full && userWatching() && held.size < LurkPlan.MAX_CONCURRENT,
            alreadyLurking = full,
            batteryLow = autoLurk.batteryLow(),
            powerSave = autoLurk.powerSave(),
            networkAllowed = background.networkAllowed(),
        )
    }

    /** A background lurk or save is playing now. */
    val busy: Boolean get() = held.size > 0

    /** A missed streak's save is playing now. */
    val saving: Boolean get() = SAVE_KEY in held

    /** Takes a lane for [who] under [key]; false when none is free (or [key] already has one). */
    fun claim(key: String, who: Owner): Boolean = held.claim(key, who, capacity())

    /** [key] is done playing. */
    fun release(key: String) = held.release(key)

    /** [block] (null: the claim failed) for the debug log, naming who holds the lanes when that is the reason. */
    fun reason(block: LurkBlock?): String {
        if (block != null && block != LurkBlock.AlreadyLurking) return block.toString()
        val who = held.holders().joinToString { it.name }.ifEmpty { "just ended" }
        return "${LurkBlock.AlreadyLurking} ($who${if (userWatching()) ", plus the app's own stream" else ""})"
    }

    companion object {
        const val SAVE_KEY = "save"

        fun lurkKey(channelId: String) = "lurk:$channelId"
    }
}

/** Lanes held by key, each by one [T], up to a capacity given at each claim. Thread-safe. */
class Lanes<T : Any> {
    private val held = LinkedHashMap<String, T>()

    val size: Int get() = synchronized(held) { held.size }

    operator fun contains(key: String): Boolean = synchronized(held) { key in held }

    fun holders(): List<T> = synchronized(held) { held.values.toList() }

    /** True when [who] now holds [key]: it was free and fewer than [capacity] lanes were held. */
    fun claim(key: String, who: T, capacity: Int): Boolean = synchronized(held) {
        if (key in held || held.size >= capacity) {
            false
        } else {
            held[key] = who
            true
        }
    }

    fun release(key: String) {
        synchronized(held) { held.remove(key) }
    }
}
