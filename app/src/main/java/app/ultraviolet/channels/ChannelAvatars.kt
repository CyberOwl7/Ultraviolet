package app.ultraviolet.channels

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Profile pictures by channel id, for the avatar on stream cards (Get Streams doesn't include them). What the app
 * learns anyway (the followed list) is [remember]ed; the rest is [want]ed by the cards on screen and looked up in
 * batches of up to 100 (one `GET /users` each, after a short pause so a screenful of cards shares one request).
 * In memory only; a channel that failed isn't asked about again until the app restarts.
 */
@Singleton
class ChannelAvatars @Inject constructor(
    private val directory: ChannelDirectory,
    @AppScope private val scope: CoroutineScope,
) {
    private val _urls = MutableStateFlow<Map<String, String>>(emptyMap())
    val urls: StateFlow<Map<String, String>> = _urls.asStateFlow()
    private val asked = HashSet<String>()
    private val queue = LinkedHashMap<String, String>() // id -> login
    private var batch: Job? = null

    /** Avatars known from elsewhere (id -> URL); blank URLs are ignored. */
    fun remember(known: Map<String, String>) {
        val usable = known.filterValues { it.isNotBlank() }
        if (usable.isNotEmpty()) _urls.update { it + usable }
    }

    /** A card for [id] ([login]) wants its avatar. */
    fun want(id: String, login: String) {
        synchronized(this) {
            if (id.isBlank() || login.isBlank() || id in _urls.value || !asked.add(id)) return
            queue[id] = login
            if (batch == null) batch = scope.launch { delay(BATCH_DELAY_MS); drain() }
        }
    }

    private suspend fun drain() {
        while (true) {
            val next = synchronized(this) {
                if (queue.isEmpty()) {
                    batch = null
                    return
                }
                queue.entries.take(MAX_BATCH).map { it.key to it.value }.also { taken -> taken.forEach { queue.remove(it.first) } }
            }
            catching {
                val users = directory.users(next.map { it.second })
                remember(users.associate { it.id to it.profileImageUrl })
            }.orElse { e ->
                DebugLog.warn("avatars", "Avatar lookup failed (${e.javaClass.simpleName})")
            }
        }
    }

    private companion object {
        const val BATCH_DELAY_MS = 150L
        const val MAX_BATCH = 100
    }
}
