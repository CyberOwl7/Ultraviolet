package app.ultraviolet.emotes

import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Names and pictures of the channels that own Twitch emotes (headers of the picker's "other channels" groups, the
 * emote info sheet). Looked up with Helix `GET /users` 100 at a time and kept in memory for the app's run.
 */
@Singleton
class EmoteOwners @Inject constructor(private val helix: HelixClient, private val session: SessionStore) {
    private val _known = MutableStateFlow<Map<String, User>>(emptyMap())
    val known: StateFlow<Map<String, User>> = _known.asStateFlow()
    private val failed = HashSet<String>()
    private val lock = Mutex()

    /** Looks up those of [ids] not known yet (logged in only). */
    suspend fun load(ids: Collection<String>) {
        if (session.account == null) return
        lock.withLock {
            val missing = ids.filter { it.isNotEmpty() && it !in _known.value && it !in failed }.distinct()
            for (chunk in missing.chunked(100)) {
                catching {
                    val users = helix.getUsers(ids = chunk)
                    _known.update { it + users.associateBy { u -> u.id } }
                    failed += chunk.filter { id -> users.none { it.id == id } } // deleted or banned channels
                }.orElse { _ ->
                    return // try again on the next call
                }
            }
        }
    }

    suspend fun get(id: String): User? {
        load(listOf(id))
        return _known.value[id]
    }
}
