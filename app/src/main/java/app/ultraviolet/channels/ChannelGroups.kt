package app.ultraviolet.channels

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.ultraviolet.storage.guardedDataStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.channelGroupsStore by guardedDataStore("channel_groups")

/** Channels the user put together under a [name], to see on their own or as a part of the Following page. */
@Serializable
data class ChannelGroup(
    val id: String,
    val name: String,
    /** Channel IDs. One no longer followed or saved stays in, so it is back in its group when followed again. */
    val members: Set<String> = emptySet(),
)

/** The changes to the list of groups. Pure. */
object GroupList {
    const val MAX = 40
    const val MAX_NAME = 30

    fun cleanName(name: String): String = name.replace(Regex("\\s+"), " ").trim().take(MAX_NAME).trim()

    /** A new group [name] at the end; the list as it was when the name is empty, taken (any case) or there are [MAX]. */
    fun add(list: List<ChannelGroup>, id: String, name: String, members: Set<String> = emptySet()): List<ChannelGroup> {
        val clean = cleanName(name)
        if (clean.isEmpty() || list.size >= MAX || taken(list, clean)) return list
        return list + ChannelGroup(id, clean, members)
    }

    /** Another group than [except] has this [name]. */
    fun taken(list: List<ChannelGroup>, name: String, except: String? = null): Boolean =
        cleanName(name).let { clean -> list.any { it.id != except && it.name.equals(clean, ignoreCase = true) } }

    fun rename(list: List<ChannelGroup>, id: String, name: String): List<ChannelGroup> {
        val clean = cleanName(name)
        if (clean.isEmpty() || taken(list, clean, except = id)) return list
        return list.map { if (it.id == id) it.copy(name = clean) else it }
    }

    /** Puts [channelId] into group [id] or takes it out. */
    fun setMember(list: List<ChannelGroup>, id: String, channelId: String, member: Boolean): List<ChannelGroup> =
        list.map { g -> if (g.id != id) g else g.copy(members = if (member) g.members + channelId else g.members - channelId) }

    /** Moves group [id] by [steps] places (up when negative), as far as the list goes. */
    fun move(list: List<ChannelGroup>, id: String, steps: Int): List<ChannelGroup> {
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return list
        val to = (from + steps).coerceIn(list.indices)
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }
}

/**
 * The user's own groups of channels on the Following page, in their order. Kept on the phone (Twitch has no groups),
 * and like the saved channels they stay at logout.
 */
@Singleton
class ChannelGroups @Inject constructor(@ApplicationContext context: Context) {
    private val stored = StoredList(context.channelGroupsStore, "groups", ChannelGroup.serializer())

    val groups: Flow<List<ChannelGroup>> = stored.items

    /** Adds a group and returns its ID, or null when it couldn't be (see [GroupList.add]). */
    suspend fun add(name: String, members: Set<String> = emptySet()): String? {
        val id = UUID.randomUUID().toString()
        var added = false
        stored.edit { list -> GroupList.add(list, id, name, members).also { added = it.size > list.size } }
        return id.takeIf { added }
    }

    suspend fun rename(id: String, name: String) = stored.edit { GroupList.rename(it, id, name) }

    suspend fun setMember(id: String, channelId: String, member: Boolean) =
        stored.edit { GroupList.setMember(it, id, channelId, member) }

    suspend fun move(id: String, steps: Int) = stored.edit { GroupList.move(it, id, steps) }

    suspend fun delete(id: String) = stored.edit { list -> list.filterNot { it.id == id } }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ChannelGroupsEntryPoint {
    fun channelGroups(): ChannelGroups
}

@Composable
fun rememberChannelGroups(): ChannelGroups {
    val context = LocalContext.current.applicationContext
    return remember(context) { EntryPointAccessors.fromApplication(context, ChannelGroupsEntryPoint::class.java).channelGroups() }
}
