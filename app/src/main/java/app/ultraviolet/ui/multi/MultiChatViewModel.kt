package app.ultraviolet.ui.multi

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.chat.ChatSource
import app.ultraviolet.emotes.ChatEmotes
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.multi.MultiViewSetup
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.helix.blockUser
import app.ultraviolet.twitch.helix.getBlockedUsers
import app.ultraviolet.twitch.helix.unblockUser
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.channel.ChatChannelTag
import app.ultraviolet.ui.channel.ChatFeed
import app.ultraviolet.ui.channel.ChatInserts
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.ChatStatus
import app.ultraviolet.ui.channel.resolveEach
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.ultraviolet.ui.channel.BatchQueue
import javax.inject.Inject
import app.ultraviolet.twitch.emotes.RoomEmotes
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The multi-view's tile colours, by position; chat marks each channel's messages with the same colour. */
val MULTI_COLORS = listOf(Color(0xFF9147FF), Color(0xFF00C8AF), Color(0xFFFFB31A), Color(0xFFFF4A80))

fun multiColor(index: Int): Color = MULTI_COLORS[index.coerceAtLeast(0) % MULTI_COLORS.size]

/** One channel of the multi-view's chat. */
data class MultiChatRoom(val login: String, val tag: ChatChannelTag? = null)

/**
 * The multi-view's chat: the chats of all its channels in one list (in the order messages arrive, so interleaved by
 * time), each line keeping its own channel ([app.ultraviolet.twitch.chat.ChatMessage.channelId]), for a unified view
 * or one channel at a time. Cheap on connections: logged in, all channels' subscriptions go over the app's one
 * EventSub socket; as a guest, one anonymous IRC connection JOINs them all (see ChatSource). Chat only runs while
 * the panel is open and the screen is on.
 */
@HiltViewModel
class MultiChatViewModel @Inject constructor(
    private val store: MultiStreams,
    private val directory: ChannelDirectory,
    private val source: ChatSource,
    private val repository: ChatRepository,
    private val session: SessionStore,
    /** Shoutouts per room (Hermes), shown as chat cards. */
    private val streamEvents: app.ultraviolet.live.LiveStreamEvents,
    /** 7TV/BTTV/FFZ emotes per room, shared app-wide: each message gets those of the channel it was written in. */
    private val roomEmotes: RoomEmotes,
    /** Only for the emote info sheet (tap an emote); not started, so "usable here" stays unknown. */
    val emotes: ChatEmotes,
    display: ChatDisplaySettings,
    chatFilters: app.ultraviolet.chat.ChatFilterSettings,
    private val backgroundChat: app.ultraviolet.chat.BackgroundChat,
    private val meCommand: app.ultraviolet.chat.MeCommand,
    /** Earlier messages per room, as the single stream's chat has them (Settings › Chat decides the sources). */
    private val chatHistory: app.ultraviolet.chat.ChatHistory,
    // The user card (tap a name), as in a single stream's chat.
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    private val helix: app.ultraviolet.twitch.helix.HelixClient,
    private val chatLog: app.ultraviolet.chat.ChatLog,
    // Polls, predictions, hype trains and pins per room, as over a single stream's chat (LiveBannersViewModel).
    private val liveEvents: app.ultraviolet.live.LiveChannelEvents,
    private val dismissed: app.ultraviolet.ui.chat.DismissedBanners,
    private val modRoles: app.ultraviolet.mod.ModRoles,
) : ViewModel() {
    /** All channels' lines, oldest first; changed on the main thread only. */
    val lines = mutableStateListOf<ChatLine>()
    private val incoming = BatchQueue<Pair<String?, Any>>()
    private var counter = 0L
    private val feed = ChatFeed(lines) { text, important -> lines += ChatLine.System("s:" + counter++, text, important) }
    val status: StateFlow<ChatStatus> = feed.status
    val inserts = ChatInserts()

    val prefs: StateFlow<ChatDisplayPrefs> = display.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatDisplayPrefs())
    val setup: StateFlow<MultiViewSetup> = store.setup.stateIn(viewModelScope, SharingStarted.Eagerly, MultiViewSetup())

    private val _rooms = MutableStateFlow<List<MultiChatRoom>>(emptyList())
    /** The channels in tile order, with their colour once looked up. */
    val rooms: StateFlow<List<MultiChatRoom>> = _rooms.asStateFlow()

    private val _badges = MutableStateFlow<Map<String, Map<String, String>>>(emptyMap())
    /** Channel ID -> its badges (global ones included). */
    val badges: StateFlow<Map<String, Map<String, String>>> = _badges.asStateFlow()

    /** Channel ID -> its live banners (polls, predictions, hype train, pinned message), as the rooms' states have them. */
    private val roomBanners = MutableStateFlow<Map<String, List<app.ultraviolet.ui.live.LiveBanner>>>(emptyMap())

    /** Channel ID -> its live banners not dismissed (dismissals are shared with the single stream's chat). */
    val banners: StateFlow<Map<String, List<app.ultraviolet.ui.live.LiveBanner>>> =
        kotlinx.coroutines.flow.combine(roomBanners, dismissed.version) { all, _ ->
            all.mapValues { (_, list) -> list.filter { it.key !in dismissed } }.filterValues { it.isNotEmpty() }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun dismissBanner(key: String) = dismissed.add(key)

    /** One channel's connection; [scope] ends when it leaves the multi-view or chat is closed. */
    private class Room(val login: String, val scope: CoroutineScope, var user: User? = null)
    private val connected = LinkedHashMap<String, Room>()
    private var active = false

    /** Settings › Chat: the keyboard stays open after sending (off: the chat box lets go of it). */
    val keepKeyboardAfterSend: StateFlow<Boolean> =
        display.prefs.map { it.keepKeyboardAfterSend }.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    init {
        viewModelScope.launch { setup.collect { sync() } }
        viewModelScope.launch {
            display.prefs.collect { p ->
                feed.reducer.stackRedemptions = p.stackRedemptions
                feed.reducer.eventCards = p.eventCards
            }
        }
        viewModelScope.launch { chatFilters.rules.collect { feed.reducer.filters = it } }
        feed.reducer.me = session.account?.login
        viewModelScope.launch { incoming.batches(FLUSH_MS, ::flush) }
        viewModelScope.launch {
            status.collect { if (it is ChatStatus.Reconnected) { delay(3_000); feed.settle() } }
        }
        // In the background, chat stays connected for as long as Settings › Chat says (BackgroundChat).
        viewModelScope.launch { backgroundChat.policy.connected.collect { sync() } }
        addCloseable { if (active) backgroundChat.policy.closed() }
        // A room's emotes arrived after its first messages: give those messages their emotes now.
        viewModelScope.launch {
            roomEmotes.loaded.drop(1).collect {
                delay(RERESOLVE_DELAY_MS)
                feed.reresolve { roomEmotes.resolve(it) }
            }
        }
    }

    /**
     * Chat runs while the panel is shown, and after the app leaves the screen for as long as Settings › Chat ›
     * "Keep chat connected in the background" says (BackgroundChat).
     */
    fun setActive(on: Boolean) {
        if (active == on) return
        active = on
        if (on) backgroundChat.policy.opened() else backgroundChat.policy.closed()
        sync()
    }

    private fun sync() {
        val logins = if (active && backgroundChat.policy.connected.value) setup.value.logins else emptyList()
        (connected.keys - logins.toSet()).forEach { login ->
            connected.remove(login)?.scope?.cancel()
        }
        logins.filter { it !in connected }.forEach { login ->
            val room = Room(login, CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job])))
            connected[login] = room
            room.scope.launch { open(room) }
        }
        val all = setup.value.logins
        _rooms.update { old -> all.mapIndexed { i, l -> (old.firstOrNull { it.login == l } ?: MultiChatRoom(l)).recolor(i) } }
    }

    private fun MultiChatRoom.recolor(index: Int) = copy(tag = tag?.copy(color = multiColor(index)))

    private suspend fun open(room: Room) {
        val user = catching {
            room.user ?: directory.user(room.login)
        }.orElse { _ ->
            null
        } ?: return
        room.user = user
        val index = setup.value.logins.indexOf(room.login)
        val tag = ChatChannelTag(user.id, user.login, user.displayName, user.profileImageUrl.ifBlank { null }, multiColor(index))
        _rooms.update { list -> list.map { if (it.login == room.login) it.copy(tag = tag) else it } }
        room.scope.launch {
            val sets = runCatching { directory.badges(user) }.getOrDefault(emptyList())
            _badges.update { it + (user.id to sets.flatMap { s -> s.versions.map { v -> "${s.setId}/${v.id}" to v.imageUrl2x } }.toMap()) }
        }
        // Load this room's emotes ahead of its first message (RoomEmotes would start it on that message anyway).
        room.scope.launch(Dispatchers.Default) { runCatching { roomEmotes.load(user.id) } }
        room.scope.launch(Dispatchers.Default) { loadHistory(user) }
        incoming.add(null to ChatLine.System("s:j" + counter++, "Joining ${user.displayName}'s chat…", false))
        room.scope.launch(Dispatchers.Default) {
            source.events(user.id, user.login).collect { e -> incoming.add(user.id to e.resolveEach { roomEmotes.resolve(it, user.id) }) }
        }
        // Live banners, by LiveBannersViewModel's rules: the user's own channel has its own, moderators their pin banner.
        room.scope.launch(Dispatchers.Default) { followBanners(user) }
        // Shoutouts come over Hermes, not chat (as in a single stream's chat: ChannelViewModel).
        room.scope.launch(Dispatchers.Default) {
            streamEvents.shoutouts(user.id).collect { incoming.add(user.id to app.ultraviolet.ui.channel.shoutoutNotice(it, user.id)) }
        }
    }

    private suspend fun followBanners(user: User) {
        val state = app.ultraviolet.ui.live.LiveBannerState(kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext))
        val own = session.account?.userId == user.id
        state.skipPollsAndPredictions = own
        state.skipPins = own || (session.account != null && runCatching { modRoles.canModerate(user.id) }.getOrDefault(false))
        try {
            kotlinx.coroutines.coroutineScope {
                launch { state.current.collect { list -> roomBanners.update { it + (user.id to list) } } }
                // Events first, so nothing that happens while the snapshot loads is missed.
                launch { liveEvents.banners(user.id).collect(state::apply) }
                liveEvents.snapshot(user.id)?.let(state::fill)
            }
        } finally {
            roomBanners.update { it - user.id }
        }
    }

    /** A room's messages from before it was opened, for [flush] to put among the others at the top. */
    private class History(val lines: List<ChatLine.Message>)

    private suspend fun loadHistory(user: User) {
        val past = catching { chatHistory.load(user.id, user.login, HISTORY_LIMIT) }.orElse { _ -> null } ?: return
        if (past.messages.isEmpty()) return
        // The room's 7TV/BTTV/FFZ emotes first (being loaded alongside), so old messages show them too.
        withTimeoutOrNull(EMOTE_WAIT_MS) { roomEmotes.loaded.first { roomEmotes.loadedIndex(user.id) != null } }
        val me = session.account?.login
        val lines = past.messages.map { (message, deleted) ->
            // Messages of this room are filtered by channel in the panel: make sure each says which one.
            val own = if (message.channelId.isBlank()) message.copy(channelId = user.id) else message
            val resolved = roomEmotes.resolve(own, user.id)
            ChatLine.Message(resolved, deleted, mentions(resolved, me), historical = true)
        }
        incoming.add(user.id to History(lines))
    }

    /**
     * All rooms' earlier messages together at the top, in time order, under one note: each room's arrive on their
     * own, so the block is put together again, from the lines as they are now (deletions since kept).
     */
    private fun insertHistory(history: History) {
        val shown = lines.mapNotNullTo(HashSet()) { (it as? ChatLine.Message)?.message?.id }
        val fresh = history.lines.filter { it.message.id !in shown }
        if (fresh.isEmpty()) return
        val earlier = lines.filterIsInstance<ChatLine.Message>().filter { it.historical }
        lines.removeAll { (it is ChatLine.Message && it.historical) || it.key == HISTORY_NOTE }
        val block = (earlier + fresh).sortedBy { it.message.timestampMillis ?: 0L }.takeLast(HISTORY_SHOWN)
        lines.addAll(0, block + ChatLine.System(HISTORY_NOTE, "Earlier messages", false))
        feed.reducer.noteShown(fresh.map { it.message.id })
    }

    private fun mentions(m: ChatMessage, me: String?): Boolean = me != null && m.login != me && (
        m.fragments.any { it is Fragment.Mention && it.login.equals(me, ignoreCase = true) } ||
            m.reply?.parentUserLogin.equals(me, ignoreCase = true)
        )

    private fun flush() {
        if (incoming.isEmpty()) return
        while (true) {
            val (roomId, event) = incoming.poll() ?: break
            when (event) {
                is History -> insertHistory(event)
                is ChatLine.System -> lines += event
                is ChatEvent -> feed.apply(event, roomId)
            }
        }
        if (lines.size > MAX_LINES + TRIM_STEP) lines.removeRange(0, lines.size - MAX_LINES)
    }

    fun dismiss(key: String) = feed.reducer.dismiss(key)

    private val _replyTo = MutableStateFlow<ChatMessage?>(null)
    /** The message being answered (long-press › Reply); it goes to that message's channel. */
    val replyTo: StateFlow<ChatMessage?> = _replyTo.asStateFlow()

    fun replyTo(message: ChatMessage?) {
        _replyTo.value = message
    }

    /** The multi-view channel (login) [message] was written in, or null when it isn't one of them any more. */
    fun loginOf(message: ChatMessage): String? = _rooms.value.firstOrNull { it.tag?.id == message.channelId }?.login

    /**
     * Sends [text] to [login]'s chat, as a reply when [replyTo] is a message of that channel; false (with a line in
     * chat) when it couldn't be sent.
     */
    suspend fun send(login: String, text: String): Boolean {
        val trimmed = text.trim()
        val me = session.account ?: return false
        val user = connected[login]?.user ?: return false
        if (trimmed.isEmpty()) return false
        val parent = _replyTo.value?.takeIf { it.channelId == user.id }?.id
        app.ultraviolet.chat.MeCommand.body(trimmed)?.let { body ->
            val problem = if (body.isEmpty()) "Usage: /me <message>" else meCommand.send(user.login, body, parent)
            if (problem != null) lines += ChatLine.System("s:" + counter++, "Not sent to ${user.displayName}: $problem", true)
            else if (parent != null) _replyTo.value = null
            return problem == null
        }
        return catching {
            val result = withContext(Dispatchers.IO) { repository.send(user.id, me.userId, trimmed, parent) }
            if (!result.isSent) lines += ChatLine.System("s:" + counter++, "Not sent to ${user.displayName}: ${result.dropText}", true)
            if (result.isSent && parent != null) _replyTo.value = null
            result.isSent
        }.orElse { e ->
            lines += ChatLine.System("s:" + counter++, "Not sent to ${user.displayName}: ${e.message}", true)
            false
        }
    }

    val canSend: Boolean get() = session.account != null

    // ---- User card (tap a name) ---------------------------------------------------------------------------------

    private val _card = MutableStateFlow<app.ultraviolet.ui.chat.ViewerCardUi?>(null)
    /** The viewer card open now, for the channel the tapped message was written in. */
    val card: StateFlow<app.ultraviolet.ui.chat.ViewerCardUi?> = _card.asStateFlow()
    private var blockedIds: Set<String>? = null

    /** As ChannelChatViewModel.openCard: who they are, since when they follow that channel, their messages there. */
    fun openCard(m: ChatMessage) {
        val me = session.account
        _card.value = app.ultraviolet.ui.chat.ViewerCardUi(m, isMe = me?.userId == m.userId, blocked = blockedIds?.let { m.userId in it })
        val channelId = m.originChannelId.ifEmpty { m.channelId }
        viewModelScope.launch {
            val user = runCatching { directory.user(m.login) }.getOrNull()
            updateCard(m) { it.copy(user = user) }
        }
        viewModelScope.launch {
            val result = runCatching { gql.followedAt(m.userId, channelId) }
            updateCard(m) { it.copy(followedAt = result.getOrNull(), followKnown = result.isSuccess, followLoading = false) }
        }
        viewModelScope.launch {
            val lastLive = runCatching { gql.lastLive(m.userId) }.getOrNull()
            updateCard(m) { it.copy(lastLive = lastLive) }
        }
        viewModelScope.launch {
            val history = chatLog.byUser(m.channelId, m.userId, CARD_HISTORY)
            val count = chatLog.countByUser(m.channelId, m.userId)
            updateCard(m) { it.copy(history = history, count = count) }
        }
        if (me != null && blockedIds == null) {
            viewModelScope.launch {
                blockedIds = runCatching { helix.getBlockedUsers(me.userId).map { it.userId }.toSet() }.getOrNull()
                updateCard(m) { it.copy(blocked = blockedIds?.let { ids -> m.userId in ids }) }
            }
        }
    }

    private fun updateCard(m: ChatMessage, change: (app.ultraviolet.ui.chat.ViewerCardUi) -> app.ultraviolet.ui.chat.ViewerCardUi) =
        _card.update { if (it?.message?.userId == m.userId) change(it) else it }

    fun closeCard() {
        _card.value = null
    }

    private val _toasts = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 4)
    /** Short notes for the screen to show (block / unblock results). */
    val toasts: kotlinx.coroutines.flow.SharedFlow<Int> = _toasts

    fun setBlocked(userId: String, block: Boolean) {
        if (session.account == null) return
        viewModelScope.launch {
            val ok = runCatching { if (block) helix.blockUser(userId) else helix.unblockUser(userId) }.isSuccess
            if (ok) {
                blockedIds = (blockedIds ?: emptySet()).let { if (block) it + userId else it - userId }
                _card.update { if (it?.message?.userId == userId) it.copy(blocked = block) else it }
            }
            _toasts.tryEmit(
                when {
                    !ok -> app.ultraviolet.R.string.card_block_failed
                    block -> app.ultraviolet.R.string.card_blocked
                    else -> app.ultraviolet.R.string.card_unblocked
                },
            )
        }
    }


    private companion object {
        const val FLUSH_MS = 150L
        const val RERESOLVE_DELAY_MS = 300L
        const val MAX_LINES = 1_000
        const val TRIM_STEP = 100
        /** Earlier messages asked for per room, and kept at most for all rooms together. */
        const val HISTORY_LIMIT = 100
        const val HISTORY_SHOWN = 300
        const val EMOTE_WAIT_MS = 3_000L
        const val HISTORY_NOTE = "h:multi"
        const val CARD_HISTORY = 50
    }
}
