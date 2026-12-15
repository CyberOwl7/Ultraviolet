package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.helix.Stream
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.mutedChannels by preferencesDataStore("muted_channels")

/**
 * "Mute": channels the user keeps following on Twitch but doesn't want to see. A muted channel is left out of every
 * feed (Following, Browse, categories, tag results) and every notification (go-live, watch streak reminders).
 * Opening it directly (search, a link, its channel screen) still works, and that's where it is unmuted (or in
 * Settings › Start screen). Kept on this device only, in its own DataStore; Twitch doesn't know.
 */
@Singleton
class MutedChannels @Inject constructor(@ApplicationContext private val context: Context) {
    private val key = stringSetPreferencesKey("muted") // "id:login"

    /** Channel ID -> login (for the list in Settings). */
    val muted: Flow<Map<String, String>> = context.mutedChannels.data.map { p -> parse(p[key]) }.distinctUntilChanged()

    val ids: Flow<Set<String>> = muted.map { it.keys }.distinctUntilChanged()

    suspend fun current(): Set<String> = ids.first()

    suspend fun setMuted(channelId: String, login: String, muted: Boolean) = context.mutedChannels.edit { p ->
        if (channelId.isBlank()) return@edit
        val others = p[key].orEmpty().filterNot { it.substringBefore(':') == channelId }.toSet()
        p[key] = if (muted) others + "$channelId:$login" else others
    }

    companion object {
        fun parse(raw: Set<String>?): Map<String, String> =
            raw.orEmpty().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':') }

        /** [streams] without the muted channels. Pure. */
        fun visible(streams: List<Stream>, muted: Set<String>): List<Stream> =
            if (muted.isEmpty()) streams else streams.filter { it.userId !in muted }
    }
}
