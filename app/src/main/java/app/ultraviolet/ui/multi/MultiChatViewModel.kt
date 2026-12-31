package app.ultraviolet.ui.multi

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.chat.ChatSource
import app.ultraviolet.chat.HeldChat
import app.ultraviolet.chat.SendGuard
import app.ultraviolet.chat.isSaid
import app.ultraviolet.chat.waitsForVideo
import app.ultraviolet.emotes.ChatEmotes
import app.ultraviolet.language.AppTexts
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.multi.MultiViewSetup
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.channel.ChatChannelTag
import app.ultraviolet.ui.channel.ChatFeed
import app.ultraviolet.ui.channel.ChatInserts
import app.ultraviolet.ui.channel.ChatLine
import app.ultraviolet.ui.channel.ChatStatus
import app.ultraviolet.ui.channel.resolveEach
import app.ultraviolet.ui.common.pictures
import app.ultraviolet.ui.theme.TwitchPurple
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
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
val MULTI_COLORS = listOf(TwitchPurple, Color(0xFF00C8AF), Color(0xFFFFB31A), Color(0xFFFF4A80))

fun multiColor(index: Int): Color = MULTI_COLORS[index.coerceAtLeast(0) % MULTI_COLORS.size]

/** One channel of the multi-view's chat. */
data class MultiChatRoom(val login: String, val tag: ChatChannelTag? = null) {
    val name: String get() = tag?.name ?: login
}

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
    /** 7TV/BTTV/FFZ emotes per room, shared app-wide: each message gets those of the channel it was written in. */
    private val roomEmotes: RoomEmotes,
    /** Only for the emote info sheet (tap an emote); not started, so "usable here" stays unknown. */
    val emotes: ChatEmotes,
    /** A started ChatEmotes per room for the chat box (picker and suggestions), as a single stream's chat has. */
    private val roomInputEmotes: javax.inject.Provider<ChatEmotes>,
    private val display: ChatDisplaySettings,
    chatFilters: app.ultraviolet.chat.ChatFilterSettings,
    private val backgroundChat: app.ultraviolet.chat.BackgroundChat,
    private val meCommand: app.ultraviolet.chat.MeCommand,
    private val commands: app.ultraviolet.mod.ChatCommandRouter,
    /** Earlier messages per room, as the single stream's chat has them (Settings › Chat decides the sources). */
    private val chatHistory: app.ultraviolet.chat.ChatHistory,
    /** The user card (tap a name), as over a single stream's chat. */
    private val cards: app.ultraviolet.ui.chat.ViewerCards,
    // Polls, predictions, hype trains and pins per room, as over a single stream's chat (LiveBannersViewModel).
    private val liveEvents: app.ultraviolet.live.LiveChannelEvents,
    private val dismissed: app.ultraviolet.ui.chat.DismissedBanners,
    private val chatDelays: app.ultraviolet.chat.ChatDelays,
    private val modRoles: app.ultraviolet.mod.ModRoles,
    private val slowModes: app.ultraviolet.chat.SlowModes,
    private val sentMessages: app.ultraviolet.chat.SentMessages,
    private val sendGuard: app.ultraviolet.chat.SendGuard,
    eventPrefs: app.ultraviolet.events.EventPrefs,
    playbackSettings: app.ultraviolet.settings.PlaybackSettings,
    private val eventRooms: app.ultraviolet.ui.events.EventsRooms,
    /** How the event bars were left folded, as over a single stream's chat. */
    val folds: app.ultraviolet.settings.PanelFolds,
) : ViewModel(screenScope()) {
    /** All channels' lines, oldest first; changed on the main thread only. */
    val lines = mutableStateListOf<ChatLine>()
    private val incoming = BatchQueue<Pair<String?, Any>>()
    private var counter = 0L
    private val feed = ChatFeed(lines, ::note)
    val status: StateFlow<ChatStatus> = feed.status
    val inserts = ChatInserts()

    private val focusOn = playbackSettings.prefs.map { it.focus }.distinctUntilChanged()
    /** Focus (the multi-view's ⋮, the player's menu): no event bars or live banners. */
    val focus: StateFlow<Boolean> = focusOn.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** What Settings › Chat says, cut down while focus is on. */
    private val shownPrefs = combine(display.prefs, focusOn) { p, on -> if (on) p.focused() else p }
    val prefs: StateFlow<ChatDisplayPrefs> = shownPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatDisplayPrefs())

    /** The chat's text pinched to another size (Settings › Chat has it too). */
    fun setTextScale(scale: Float) {
        viewModelScope.launch { display.setTextScale(scale) }
    }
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
        combine(roomBanners, dismissed.version, eventPrefs.shown) { all, _, kinds ->
            all.mapValues { (_, list) -> list.filter { it.key !in dismissed && it.kind in kinds } }.filterValues { it.isNotEmpty() }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun dismissBanner(key: String) = dismissed.add(key)

    private val _events = MutableStateFlow<Map<String, app.ultraviolet.ui.events.EventsRoom>>(emptyMap())
    /** Login -> what Twitch, the streamer or a sponsor runs there, for the strip over the chat. */
    val events: StateFlow<Map<String, app.ultraviolet.ui.events.EventsRoom>> = _events.asStateFlow()

    private val _inputEmotes = MutableStateFlow<Map<String, ChatEmotes>>(emptyMap())
    /**
     * Login -> what the chat box can use when sending there (the user's Twitch emotes for that channel and its
     * 7TV/BTTV/FFZ ones), for the emote picker and suggestions. Only logged in, once the channel is looked up.
     */
    val inputEmotes: StateFlow<Map<String, ChatEmotes>> = _inputEmotes.asStateFlow()

    /** One channel's connection; [scope] ends when it leaves the multi-view or chat is closed. */
    private class Room(val login: String, val scope: CoroutineScope, var user: User? = null) {
        /** Chat that waits for the room's tile, which is further behind live than usual (see ChatDelays). */
        val held = HeldChat<ChatEvent>()
    }
    private var heldJob: Job? = null

    private val _chatWaits = MutableStateFlow<Map<String, Long>>(emptyMap())
    /** Channel ID -> how long (ms) its chat waits for the video right now, of those that do. */
    val chatWaits: StateFlow<Map<String, Long>> = _chatWaits.asStateFlow()

    /** "Show now" on the note that chat waits. */
    fun showChatNow() = connected.keys.forEach(chatDelays::showNow)
    private val connected = LinkedHashMap<String, Room>()
    private var active = false

    init {
        viewModelScope.launch { setup.collect { sync() } }
        viewModelScope.launch {
            shownPrefs.collect { p ->
                feed.show(p)
            }
        }
        viewModelScope.launch { chatFilters.rules.collect { feed.reducer.filters = it } }
        emotes.followGifSettings(viewModelScope) // a guest's rooms start no ChatEmotes that would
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
            _inputEmotes.update { it - login }
            _events.update { it - login }
        }
        logins.filter { it !in connected }.forEach { login ->
            val room = Room(login, CoroutineScope(viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job])))
            connected[login] = room
            _events.update { it + (login to eventRooms.room(login, room.scope)) }
            room.scope.launch { open(room) }
        }
        val all = setup.value.logins
        _rooms.update { old -> all.mapIndexed { i, l -> (old.firstOrNull { it.login == l } ?: MultiChatRoom(l)).recolor(i) } }
    }

    private fun MultiChatRoom.recolor(index: Int) = copy(tag = tag?.copy(color = multiColor(index)))

    private suspend fun open(room: Room) {
        val user = directory.userOnceReachable(room.login) ?: return
        room.user = user
        val index = setup.value.logins.indexOf(room.login)
        val tag = ChatChannelTag(user.id, user.login, user.displayName, user.profileImageUrl.ifBlank { null }, multiColor(index))
        _rooms.update { list -> list.map { if (it.login == room.login) it.copy(tag = tag) else it } }
        room.scope.launch {
            val sets = runCatching { directory.badges(user) }.getOrDefault(emptyList())
            _badges.update { it + (user.id to sets.pictures()) }
        }
        // Load this room's emotes ahead of its first message (RoomEmotes would start it on that message anyway), and
        // again after a while as long as a provider couldn't be reached.
        room.scope.launch(Dispatchers.Default) {
            while (catching { roomEmotes.load(user.id).failed.isNotEmpty() }.orElse { _ -> true }) delay(ChatEmotes.RETRY_MS)
        }
        // The chat box's emotes for this channel (picker, suggestions); they stop with the room's scope.
        if (session.account != null) {
            val input = roomInputEmotes.get()
            input.start(room.scope, user.id) { problem -> incoming.add(null to ChatLine.System("s:e" + counter++, problem, false)) }
            _inputEmotes.update { it + (room.login to input) }
        }
        room.scope.launch(Dispatchers.Default) { loadHistory(user) }
        // Never where the user moderates, as in a single stream's chat.
        room.scope.launch {
            if (catching { modRoles.canModerate(user.id) }.orElse { false }) return@launch
            try {
                chatDelays.waitFor(room.login).collect { ms -> _chatWaits.update { if (ms > 0) it + (user.id to ms) else it - user.id } }
            } finally {
                _chatWaits.update { it - user.id }
            }
        }
        if (feed.joinNotes) incoming.add(null to ChatLine.System("s:j" + counter++, AppTexts.get(R.string.line_joining_channel, user.displayName), false))
        room.scope.launch(Dispatchers.Default) {
            source.events(user.id, user.login).collect { e ->
                incoming.add(user.id to e.resolveEach { one -> roomEmotes.resolve(one, user.id).also { _inputEmotes.value[room.login]?.seen(it) } })
                if (e == ChatEvent.Connected) launch { slowModes.observe(user.id, e) } else slowModes.observe(user.id, e)
            }
        }
        // Live banners (polls, predictions, hype trains, pins), as LiveBannersViewModel reads them.
        room.scope.launch(Dispatchers.Default) { followBanners(user) }
    }

    private suspend fun followBanners(user: User) {
        val state = app.ultraviolet.ui.live.LiveBannerState(kotlinx.coroutines.CoroutineScope(kotlin.coroutines.coroutineContext))
        // Nothing is skipped here: the own channel's poll / prediction banners and a moderator's pin banner (which a
        // single stream's screen shows instead) aren't in the multi-view.
        try {
            kotlinx.coroutines.coroutineScope {
                launch { state.current.collect { list -> roomBanners.update { it + (user.id to list) } } }
                state.follow(liveEvents, user.id)
            }
        } finally {
            roomBanners.update { it - user.id }
        }
    }

    /** A room's messages, subs, raids, ... from before it was opened, for [flush] to put among the others at the top. */
    private class History(val lines: List<ChatLine.Message>, val notices: List<ChatEvent.Notice>)

    private suspend fun loadHistory(user: User) {
        val past = catching { chatHistory.load(user.id, user.login, HISTORY_LIMIT) }.getOrNull() ?: return
        if (past.messages.isEmpty()) return
        // The room's 7TV/BTTV/FFZ emotes first (being loaded alongside), so old messages show them too.
        withTimeoutOrNull(EMOTE_WAIT_MS) { roomEmotes.loaded.first { roomEmotes.loadedIndex(user.id) != null } }
        val lines = feed.pastLines(past.messages) { m ->
            // Messages of this room are filtered by channel in the panel: make sure each says which one.
            roomEmotes.resolve(if (m.channelId.isBlank()) m.copy(channelId = user.id) else m, user.id)
                .also { _inputEmotes.value[user.login]?.seen(ChatEvent.Message(it)) }
        }
        val notices = past.notices.map { n ->
            val own = if (n.info.channelId.isBlank()) n.copy(info = n.info.copy(channelId = user.id)) else n
            roomEmotes.resolve(own, user.id) as? ChatEvent.Notice ?: own
        }
        incoming.add(user.id to History(lines, notices))
    }

    private fun insertHistory(history: History) = MultiHistory.insert(lines, feed.freshWithNotices(history.lines, history.notices), HISTORY_SHOWN)

    /** A line of the app's own at the end of the chat; on the main thread only. */
    private fun note(text: String, important: Boolean) {
        lines += ChatLine.System("s:" + counter++, text, important)
    }

    private fun flush() {
        if (incoming.isEmpty() && connected.values.all { it.held.isEmpty }) return
        val now = android.os.SystemClock.elapsedRealtime()
        val me = session.account?.userId
        val waits = _chatWaits.value
        val byId = connected.values.mapNotNull { room -> room.user?.let { it.id to room } }.toMap()
        for ((id, room) in byId) while (true) feed.apply(room.held.due(now, waits[id] ?: 0L) ?: break, id)
        while (true) {
            val (roomId, event) = incoming.poll() ?: break
            when (event) {
                is History -> insertHistory(event)
                is ChatLine.System -> lines += event
                is ChatEvent -> {
                    val held = byId[roomId]?.held
                    if (held == null || !event.waitsForVideo(me) || !held.hold(event, now, waits[roomId] ?: 0L)) feed.apply(event, roomId)
                }
            }
        }
        if (heldJob?.isActive != true && connected.values.any { !it.held.isEmpty }) {
            heldJob = viewModelScope.launch {
                while (connected.values.any { !it.held.isEmpty }) {
                    delay(HELD_MS)
                    flush()
                }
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

    /** Asked before a moderator command typed into the chat box does anything, and before a message goes out twice. */
    val commandQuestions = app.ultraviolet.ui.mod.CommandQuestions()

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
        if (!isSaid(trimmed)) return deliver(trimmed, me.userId, user, parent, null)
        return sendGuard.send(user.id, trimmed, parent, commandQuestions::ask) { deliver(trimmed, me.userId, user, parent, it) }
    }

    private suspend fun deliver(trimmed: String, myId: String, user: User, parent: String?, attempt: SendGuard.Attempt?): Boolean {
        app.ultraviolet.chat.MeCommand.body(trimmed)?.let { body ->
            val problem = if (body.isEmpty()) AppTexts.get(R.string.line_me_usage) else meCommand.send(user.login, body, parent)
            if (problem != null) {
                slowModes.refused(user.id, problem)
                note(AppTexts.get(R.string.line_not_sent_to, user.displayName, problem), important = true)
            } else {
                slowModes.sent(user.id)
                sentMessages.add(trimmed)
                if (parent != null) _replyTo.value = null
            }
            return problem == null
        }
        if (app.ultraviolet.twitch.moderation.ChatCommands.isCommand(trimmed)) {
            // Moderator commands are API calls, not chat messages, as in a single stream's chat (ChannelViewModel.send).
            val reply = commands.run(user.id, user.displayName, trimmed, commandQuestions::ask) ?: return false
            reply.cause?.let { attempt?.failed(it) }
            note("${user.displayName}: ${reply.text}", important = !reply.ok)
            if (reply.ok) sentMessages.add(trimmed)
            return reply.ok
        }
        return catching {
            val result = withContext(Dispatchers.IO) { repository.send(user.id, myId, trimmed, parent) }
            if (result.isSent) {
                slowModes.sent(user.id)
                sentMessages.add(trimmed)
                if (parent != null) _replyTo.value = null
            } else {
                slowModes.refused(user.id, "${result.dropReason?.code} ${result.dropText}")
                note(AppTexts.get(R.string.line_not_sent_to, user.displayName, result.dropText), important = true)
            }
            result.isSent
        }.orElse { e ->
            attempt?.failed(e)
            note(AppTexts.get(R.string.line_not_sent_to, user.displayName, e.message.orEmpty()), important = true)
            false
        }
    }

    /** The slow mode of [channelId]'s chat, for the countdown on the send button. */
    fun slowMode(channelId: String) = slowModes.room(channelId)

    /** What the user sent lately, newest first. */
    val sent: StateFlow<List<String>> = sentMessages.texts

    val canSend: Boolean get() = session.account != null

    // ---- User card (tap a name) ---------------------------------------------------------------------------------

    /** The viewer card open now, for the channel the tapped message was written in. */
    val card: StateFlow<app.ultraviolet.ui.chat.ViewerCardUi?> = cards.card

    /** As ChannelChatViewModel.openCard: who they are, since when they follow that channel, their messages there. */
    fun openCard(m: ChatMessage) = cards.open(viewModelScope, m, m.channelId, CARD_HISTORY)

    fun closeCard() = cards.close()

    private val _toasts = kotlinx.coroutines.flow.MutableSharedFlow<Int>(extraBufferCapacity = 4)
    /** Short notes for the screen to show (block / unblock results). */
    val toasts: kotlinx.coroutines.flow.SharedFlow<Int> = _toasts

    fun setBlocked(userId: String, block: Boolean) = cards.setBlocked(viewModelScope, userId, block) { _toasts.tryEmit(it) }

    private companion object {
        const val FLUSH_MS = 150L
        /** How often chat that waits for its tile is looked at. */
        const val HELD_MS = 250L
        const val RERESOLVE_DELAY_MS = 300L
        const val MAX_LINES = 1_000
        const val TRIM_STEP = 100
        /** Earlier messages asked for per room, and kept at most for all rooms together. */
        const val HISTORY_LIMIT = 100
        const val HISTORY_SHOWN = 300
        const val EMOTE_WAIT_MS = 3_000L
        const val CARD_HISTORY = 50
    }
}
