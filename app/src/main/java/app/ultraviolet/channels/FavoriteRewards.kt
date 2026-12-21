package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.publicapi.ChannelPoints
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.favoriteRewards by preferencesDataStore("favorite_rewards")

/** One channel's favorite rewards (IDs), and whether its rewards list shows only those. */
data class ChannelFavoriteRewards(val ids: Set<String> = emptySet(), val only: Boolean = false) {
    /** [rewards] as the list shows them. Pure. */
    fun visible(rewards: List<ChannelPoints.Reward>): List<ChannelPoints.Reward> =
        if (only) rewards.filter { it.id in ids } else rewards
}

/**
 * The channel point rewards the user starred in the rewards sheet, per channel, and each channel's "Favorites only"
 * switch. Kept on this device only, in its own DataStore (so it is part of a settings backup). A favorite the
 * streamer paused or removed stays saved: it is back when the reward is.
 */
@Singleton
class FavoriteRewards @Inject constructor(@ApplicationContext private val context: Context) {
    private val favoritesKey = stringSetPreferencesKey("favorites") // "channelId:rewardId"
    private val onlyKey = stringSetPreferencesKey("favorites_only") // channel IDs

    /** Channel ID -> its favorites; channels without any choice are left out. */
    val all: Flow<Map<String, ChannelFavoriteRewards>> =
        context.favoriteRewards.data.map { p -> parse(p[favoritesKey], p[onlyKey]) }.distinctUntilChanged()

    suspend fun setFavorite(channelId: String, rewardId: String, favorite: Boolean) {
        if (channelId.isBlank() || rewardId.isBlank()) return
        context.favoriteRewards.edit { p ->
            val now = p[favoritesKey].orEmpty()
            val entry = "$channelId:$rewardId"
            p[favoritesKey] = if (favorite) now + entry else now - entry
        }
    }

    suspend fun setOnly(channelId: String, only: Boolean) {
        if (channelId.isBlank()) return
        context.favoriteRewards.edit { p ->
            val now = p[onlyKey].orEmpty()
            p[onlyKey] = if (only) now + channelId else now - channelId
        }
    }

    companion object {
        fun parse(favorites: Set<String>?, only: Set<String>?): Map<String, ChannelFavoriteRewards> {
            val ids = favorites.orEmpty().filter { ':' in it }
                .groupBy({ it.substringBefore(':') }, { it.substringAfter(':') })
            return (ids.keys + only.orEmpty()).associateWith { c ->
                ChannelFavoriteRewards(ids[c].orEmpty().toSet(), c in only.orEmpty())
            }
        }
    }
}
