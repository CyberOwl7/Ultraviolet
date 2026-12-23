package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.helix.User
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import javax.inject.Inject
import javax.inject.Singleton

/** A channel saved on this phone (no Twitch account needed). */
@Serializable
data class SavedChannel(val id: String, val login: String, val displayName: String, val avatarUrl: String = "")

private val Context.savedChannelsStore by preferencesDataStore("saved_channels")

/**
 * Channels the user keeps a list of on the phone, independent of Twitch follows: the "Saved" tab, and the guest
 * mode's replacement for following. Stays on the device (backups are off app-wide).
 */
@Singleton
class SavedChannels @Inject constructor(@ApplicationContext context: Context) {
    private val stored = StoredList(context.savedChannelsStore, "channels", SavedChannel.serializer())

    /** In the order they were saved. */
    val channels: Flow<List<SavedChannel>> = stored.items

    suspend fun save(user: User) = save(listOf(user))

    /** Adds [users] (refreshing name and picture of ones already saved). */
    suspend fun save(users: List<User>) = stored.edit { list ->
        val incoming = users.associate { it.id to SavedChannel(it.id, it.login, it.displayName, it.profileImageUrl) }
        // Keep the original order; new ones at the end.
        list.map { incoming[it.id] ?: it } + incoming.values.filter { new -> list.none { it.id == new.id } }
    }

    suspend fun remove(id: String) = stored.edit { list -> list.filterNot { it.id == id } }

    suspend fun current(): List<SavedChannel> = channels.first()

    companion object {
        /** Channel names from pasted text: separated by spaces, commas or new lines; twitch.tv links work too. */
        fun parseLogins(text: String): List<String> = text
            .split(SEPARATORS)
            .map { it.trim().removeSuffix("/").substringAfterLast('/').removePrefix("@").lowercase() }
            .filter { it.matches(LOGIN) }
            .distinct()

        private val SEPARATORS = Regex("[\\s,;]+")
        private val LOGIN = Regex("[a-z0-9_]{3,25}")
    }
}
