package app.ultraviolet.emotes

import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.emotes.BttvEmotes
import app.ultraviolet.twitch.emotes.BttvPersonal
import app.ultraviolet.twitch.emotes.BttvSocket
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.emotes.EmoteProvider
import app.ultraviolet.twitch.emotes.EmoteSet
import app.ultraviolet.twitch.live.LiveConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Singleton

/**
 * BetterTTV personal emotes (BTTV Pro): announced on BTTV's documented WebSocket ([BttvSocket]) for the people
 * chatting in a joined channel, and matched only in that person's own messages (through RoomEmotes.personal, like
 * 7TV's; LiveEmotes merges both). Follows the BTTV switch (Settings › Emotes). Bounded to [MAX_USERS] users and
 * forgotten when no chat is open.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class BttvPersonalEmotes @Inject constructor(
    http: OkHttpClient,
    @AppScope scope: CoroutineScope,
    private val settings: SettingsStore,
) {
    private val socket = BttvSocket(http, scope, BttvEmotes(http)::parseEmotes, log = { DebugLog.log(TAG, it) })

    /** BTTV's socket, for [app.ultraviolet.chat.ChatNetworkWatcher]. */
    val connection: LiveConnection get() = socket
    private val lock = Any()
    private val users = object : LinkedHashMap<String, EmoteIndex>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, EmoteIndex>?) = size > MAX_USERS
    }
    private var following = 0

    /** Keeps [roomId] joined on BTTV's socket while collected (emits nothing). */
    fun follow(roomId: String): Flow<Nothing> = settings.emoteProviders
        .map { EmoteProvider.Bttv in it }
        .distinctUntilChanged()
        .flatMapLatest { on -> if (on && roomId.isNotBlank()) followOn(roomId) else emptyFlow() }

    private fun followOn(roomId: String): Flow<Nothing> = flow {
        synchronized(lock) { following++ }
        try {
            socket.join(roomId).collect { take(it) }
        } finally {
            val none = synchronized(lock) { --following == 0 }
            if (none) synchronized(lock) { users.clear() }
        }
    }

    /** The personal emotes of Twitch user [userId], or null. */
    fun index(userId: String): EmoteIndex? = synchronized(lock) { users[userId] }

    internal fun take(p: BttvPersonal) = synchronized(lock) {
        if (p.emotes.isEmpty()) {
            users.remove(p.twitchUserId)
        } else {
            users[p.twitchUserId] = EmoteIndex(listOf(EmoteSet(EmoteProvider.Bttv, channel = true, emotes = p.emotes)))
        }
    }

    private companion object {
        const val TAG = "bttv"
        const val MAX_USERS = 4_000
    }
}

/** A user's personal emotes from two sources as one index (a word both have: EmoteIndex's provider order). */
internal fun mergePersonal(first: EmoteIndex?, second: EmoteIndex?): EmoteIndex? = when {
    first == null -> second
    second == null -> first
    else -> EmoteIndex(first.sets + second.sets)
}
