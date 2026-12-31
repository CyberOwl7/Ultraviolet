package app.ultraviolet.streaks

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.ultraviolet.background.BackgroundDownloads
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.ResilientLoadErrorPolicy
import app.ultraviolet.playback.RestingRenderersFactory
import app.ultraviolet.playback.SilentTrackSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The players the app runs by itself in the background: background lurks ([BackgroundLurk], one per channel) and a
 * missed streak's save ([StreakSaver]). Together with the user's own streams in the app they stay within the
 * [LurkPlan.MAX_CONCURRENT] channels Twitch credits at once. All start under the same rules ([AutoLurk.blocked]) and
 * hold their lane while they play.
 */
@Singleton
class BackgroundPlayer @Inject constructor(
    private val autoLurk: AutoLurk,
    private val background: BackgroundDownloads,
    private val nowPlaying: NowPlaying,
    private val multi: MultiStreams,
) {
    enum class Owner { Lurk, StreakSave }

    /** Lane key ("lurk:<channel ID>", [SAVE_KEY]) → who holds it. */
    private val held = Lanes<Owner>()

    /** What the user has open in the app: the player's stream and the multi-view's playing tiles. */
    private fun userLogins(): Set<String> =
        (listOfNotNull(nowPlaying.channel.value?.login) + multi.playingLogins.value).map { it.lowercase() }.toSet()

    /** The user has [login]'s stream open in the app: it isn't lurked as well. */
    fun userHas(login: String): Boolean = login.lowercase() in userLogins()

    /** Each of the user's own streams takes one of Twitch's lanes (background lurks have players of their own). */
    private fun userWatching(): Boolean = userLogins().isNotEmpty()

    /** Lanes the background may still take now; below 0 when the user opened a stream while all were taken. */
    fun free(): Int = capacity() - held.size

    private fun capacity(): Int = (LurkPlan.MAX_CONCURRENT - userLogins().size).coerceAtLeast(0)

    /**
     * The first reason not to start a background player now ([enabled]: the user's setting for it); null = go.
     * While the app is on screen, Android lets it start playback anyway (the Auto-lurk menu entry), so the battery
     * exemption is only needed for starts from the background.
     */
    suspend fun blocked(enabled: Boolean = true): LurkBlock? {
        val visible = withContext(Dispatchers.Main) { appOnScreen() }
        val full = free() <= 0
        return AutoLurk.blocked(
            enabled = enabled,
            exempt = visible || autoLurk.exempt(),
            // No lane left because the user watches streams in the app themselves.
            appInUse = full && userWatching() && held.size < LurkPlan.MAX_CONCURRENT,
            alreadyLurking = full,
            batteryLow = autoLurk.batteryLow(),
            powerSave = autoLurk.powerSave(),
            networkAllowed = background.networkAllowed(),
        )
    }

    /** Android doesn't let the app start playing by itself now: it isn't excluded from battery optimisation (and not on screen). */
    suspend fun needsExemption(): Boolean = blocked() == LurkBlock.NoExemption

    /** A background lurk or save is playing now. */
    val busy: Boolean get() = held.size > 0

    /** A missed streak's save is playing now. */
    val saving: Boolean get() = SAVE_KEY in held

    /** Takes a lane for [who] under [key]; false when none is free (or [key] already has one). */
    fun claim(key: String, who: Owner): Boolean = held.claim(key, who, capacity())

    /** The lane of [from] goes to [to] without being free in between; false when [to] already has one. */
    fun handOver(from: String, to: String): Boolean = held.handOver(from, to)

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

/**
 * An ExoPlayer that plays unseen: muted, in the lowest quality, loading through [http]. Neither picture nor sound is
 * decoded: it loads and follows the stream like any viewer, for a fraction of the battery. A lost connection is waited
 * out (see LurkRetry for real errors).
 */
@OptIn(UnstableApi::class)
internal fun mutedPlayer(context: Context, http: OkHttpClient): ExoPlayer = ExoPlayer.Builder(context, RestingRenderersFactory(context, restAfterMs = 0))
    .setTrackSelector(SilentTrackSelector(context))
    .setMediaSourceFactory(DefaultMediaSourceFactory(OkHttpDataSource.Factory(http)).setLoadErrorHandlingPolicy(ResilientLoadErrorPolicy()))
    .setWakeMode(C.WAKE_MODE_NETWORK) // screen off: keeps the CPU and Wi-Fi up while it plays
    .build()
    .apply {
        volume = 0f
        trackSelectionParameters = trackSelectionParameters.buildUpon().setForceLowestBitrate(true).build()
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

    /** [from]'s lane is [to]'s now, whatever the capacity; false when [from] holds none or [to] has its own. */
    fun handOver(from: String, to: String): Boolean = synchronized(held) {
        if (to in held) return false
        held[to] = held.remove(from) ?: return false
        true
    }

    fun release(key: String) {
        synchronized(held) { held.remove(key) }
    }
}
