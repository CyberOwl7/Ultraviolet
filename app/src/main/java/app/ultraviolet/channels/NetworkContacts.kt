package app.ultraviolet.channels

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.ultraviolet.twitch.TwitchJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import javax.inject.Inject
import javax.inject.Singleton

/** Someone the user interacts with: replies sent to them in chat, raids either way. Times in epoch ms. */
@Serializable
data class Contact(
    val id: String,
    val login: String,
    val displayName: String = login,
    val replies: Int = 0,
    val raidsIn: Int = 0,
    val raidsOut: Int = 0,
    val lastRaidInAt: Long = 0,
    val lastRaidOutAt: Long = 0,
    val lastAt: Long = 0,
)

private val Context.networkStore by preferencesDataStore("network")

/**
 * Browse › Networking: the people the user replies to a lot and the channels that raided them or they raided.
 * Twitch keeps no such history the app can read, so it is learned on the phone from now on: replies sent from a
 * channel's chat, and raids seen by the stream manager or in the user's own chat.
 */
@Singleton
class NetworkContacts @Inject constructor(@ApplicationContext private val context: Context) {
    private val key = stringPreferencesKey("contacts")
    private val serializer = ListSerializer(Contact.serializer())

    /** The contacts worth listing, best first (see [ranked]). */
    val ranked: Flow<List<Contact>> = context.networkStore.data.map { ranked(read(it[key])) }.distinctUntilChanged()

    /** The user replied to [id] in chat. */
    suspend fun recordReply(id: String, login: String, displayName: String, now: Long = System.currentTimeMillis()) =
        edit { reply(it, id, login, displayName, now) }

    /** A raid from [id] ([incoming]) or to [id]. */
    suspend fun recordRaid(incoming: Boolean, id: String, login: String, displayName: String, now: Long = System.currentTimeMillis()) =
        edit { raid(it, incoming, id, login, displayName, now) }

    private fun read(json: String?): List<Contact> =
        json?.let { runCatching { TwitchJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private suspend fun edit(change: (List<Contact>) -> List<Contact>) {
        context.networkStore.edit { it[key] = TwitchJson.encodeToString(serializer, change(read(it[key]))) }
    }

    companion object {
        /** Replies it takes to count as "a lot". */
        const val MIN_REPLIES = 3
        /** One raid counts as much as this many replies. */
        const val RAID_WEIGHT = 10
        /** The same raid seen twice (stream manager and chat) within this time counts once. */
        const val RAID_DEDUPE_MS = 30 * 60_000L
        private const val MAX_CONTACTS = 300
        const val MAX_LISTED = 50

        fun reply(list: List<Contact>, id: String, login: String, name: String, now: Long): List<Contact> {
            if (id.isBlank()) return list
            return upsert(list, id, login, name) { it.copy(replies = it.replies + 1, lastAt = now) }
        }

        fun raid(list: List<Contact>, incoming: Boolean, id: String, login: String, name: String, now: Long): List<Contact> {
            if (id.isBlank()) return list
            return upsert(list, id, login, name) {
                when {
                    incoming && it.raidsIn > 0 && now - it.lastRaidInAt < RAID_DEDUPE_MS -> it
                    !incoming && it.raidsOut > 0 && now - it.lastRaidOutAt < RAID_DEDUPE_MS -> it
                    incoming -> it.copy(raidsIn = it.raidsIn + 1, lastRaidInAt = now, lastAt = now)
                    else -> it.copy(raidsOut = it.raidsOut + 1, lastRaidOutAt = now, lastAt = now)
                }
            }
        }

        private fun upsert(list: List<Contact>, id: String, login: String, name: String, change: (Contact) -> Contact): List<Contact> {
            val old = list.firstOrNull { it.id == id } ?: Contact(id, login, name.ifBlank { login })
            val updated = change(old.copy(login = login.ifBlank { old.login }, displayName = name.ifBlank { old.displayName }))
            return (listOf(updated) + list.filter { it.id != id }).sortedByDescending { it.lastAt }.take(MAX_CONTACTS)
        }

        fun score(c: Contact): Int = c.replies + RAID_WEIGHT * (c.raidsIn + c.raidsOut)

        /** Anyone raided either way or replied to at least [MIN_REPLIES] times; highest [score], then most recent. */
        fun ranked(list: List<Contact>): List<Contact> = list
            .filter { it.raidsIn + it.raidsOut > 0 || it.replies >= MIN_REPLIES }
            .sortedWith(compareByDescending<Contact> { score(it) }.thenByDescending { it.lastAt })
            .take(MAX_LISTED)
    }
}
