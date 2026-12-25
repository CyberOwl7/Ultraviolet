package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.StreamLevel
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.playback.QualityLimits
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

private val Context.channelPlayback by guardedDataStore("channel_playback")

/** What was last chosen on one channel. A quality is its height, or [SOURCE]; null: nothing chosen. */
@Serializable
data class ChannelChoices(
    val login: String,
    val volume: Float? = null,
    val wifiQuality: Int? = null,
    val mobileQuality: Int? = null,
    /** When it was last changed: the oldest go first once there are too many. */
    val at: Long = 0,
) {
    fun quality(metered: Boolean): Int? = if (metered) mobileQuality else wifiQuality

    val isEmpty: Boolean get() = volume == null && wifiQuality == null && mobileQuality == null

    companion object {
        /** The best the stream has, whatever its height. */
        const val SOURCE = 0

        /** The player's limits for a remembered quality: that one, or the best under it when the stream lacks it. */
        fun limits(quality: Int): QualityLimits =
            if (quality == SOURCE) QualityLimits(highest = true) else QualityLimits(maxHeight = quality, highest = true)
    }
}

/** Everything remembered, as the player and the settings read it. */
data class ChannelMemory(
    /** Settings › Player › Remember volume and quality for each channel. Off keeps what is saved, unused. */
    val on: Boolean = true,
    val channels: Map<String, ChannelChoices> = emptyMap(),
) {
    fun of(login: String?): ChannelChoices? = if (on && login != null) channels[login.lowercase()] else null

    fun volume(login: String?): Float? = of(login)?.volume

    fun quality(login: String?, metered: Boolean): Int? = of(login)?.quality(metered)
}

/** The volume and quality chosen on each channel, kept on the phone (and in backups). */
@Singleton
class ChannelPlayback internal constructor(private val store: DataStore<Preferences>, scope: CoroutineScope) {
    @Inject constructor(@ApplicationContext context: Context, @AppScope scope: CoroutineScope) : this(context.channelPlayback, scope)

    private val onKey = booleanPreferencesKey("remember")
    private val list = StoredList(store, "channels", ChannelChoices.serializer())

    /** Emits once the saved choices are read, then on every change. */
    val saved: Flow<ChannelMemory> = combine(store.data.map { it[onKey] ?: true }.distinctUntilChanged(), list.items) { on, items ->
        ChannelMemory(on, items.associateBy { it.login })
    }

    val memory: StateFlow<ChannelMemory> = saved.stateIn(scope, SharingStarted.Eagerly, ChannelMemory())

    suspend fun setOn(on: Boolean) {
        store.edit { it[onKey] = on }
    }

    suspend fun setVolume(login: String, volume: Float) = change(login) { it.copy(volume = StreamLevel.clamp(volume)) }

    /** The slider was let go at [volume] on [login]: kept for that channel, or for all where channels have none of their own. */
    suspend fun chooseVolume(login: String, volume: Float, everywhere: PlaybackSettings) {
        if (login.isNotBlank() && saved.first().on) setVolume(login, volume) else everywhere.setVolume(volume)
    }

    /** [quality] null: back to the setting for that network. */
    suspend fun setQuality(login: String, metered: Boolean, quality: Int?) =
        change(login) { if (metered) it.copy(mobileQuality = quality) else it.copy(wifiQuality = quality) }

    suspend fun forgetAll() = list.edit { emptyList() }

    private suspend fun change(login: String, change: (ChannelChoices) -> ChannelChoices) =
        list.edit { withChange(it, login.lowercase(), System.currentTimeMillis(), change) }

    companion object {
        const val MAX = 500

        /** [items] with [login]'s choices changed, the latest first, at most [MAX]. */
        fun withChange(items: List<ChannelChoices>, login: String, now: Long, change: (ChannelChoices) -> ChannelChoices): List<ChannelChoices> {
            val old = items.firstOrNull { it.login == login } ?: ChannelChoices(login)
            val new = change(old).copy(at = now)
            val others = items.filter { it.login != login }
            return (if (new.isEmpty) others else listOf(new) + others).sortedByDescending { it.at }.take(MAX)
        }
    }
}
