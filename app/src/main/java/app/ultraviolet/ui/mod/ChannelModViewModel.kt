package app.ultraviolet.ui.mod

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.chat.ChatHistory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.mod.RemovedMessage
import app.ultraviolet.mod.UserFlag
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModLogEntry
import app.ultraviolet.twitch.publicapi.ModUserLogs
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import app.ultraviolet.mod.ChannelModFeed
import app.ultraviolet.mod.ModActions
import app.ultraviolet.mod.ModFeeds
import app.ultraviolet.mod.ModHistory
import app.ultraviolet.mod.ModResult
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.mod.db.ModNote
import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.helix.ChatSettings
import app.ultraviolet.twitch.helix.ChatSettingsUpdate
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Suspicion
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.helix.getFollow
import app.ultraviolet.twitch.moderation.BotWave
import app.ultraviolet.twitch.moderation.BulkBan
import app.ultraviolet.twitch.moderation.Lockdown
import app.ultraviolet.twitch.moderation.ModError
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.Punishment
import app.ultraviolet.twitch.moderation.SpikeDetector
import app.ultraviolet.twitch.moderation.SpikeLevel
import app.ultraviolet.twitch.moderation.SpikeStats
import app.ultraviolet.twitch.moderation.after
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import app.ultraviolet.twitch.live.TopicSignal
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import app.ultraviolet.twitch.helix.PinnedChatMessage
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import app.ultraviolet.ui.chat.storedAsMessage
import app.ultraviolet.ui.common.epochMillis

/** A snackbar line, optionally with an Undo. */
data class ModSnack(val text: ModText, val undo: (() -> Unit)? = null) {
    /** Logging in again is what helps: offered in place of Undo. */
    val relogin: Boolean get() = text is ModText.Error && text.error is ModError.NeedsLogin
}

/** The snackbar lines of a screen with mod actions. */
class ModSnacks {
    private val lines = Channel<ModSnack>(Channel.BUFFERED)
    val flow: Flow<ModSnack> = lines.receiveAsFlow()

    suspend fun say(text: ModText, undo: (() -> Unit)? = null) = lines.send(ModSnack(text, undo))

    suspend fun failed(error: ModError, @StringRes prefix: Int) = say(ModText.Error(error, prefix))

    /** [ok] (with [undo]) when it worked, else [prefix] and why not. */
    suspend fun report(result: ModResult<*>, ok: ModText, @StringRes prefix: Int, undo: (() -> Unit)? = null) = when (result) {
        is ModResult.Ok -> say(ok, undo)
        is ModResult.Failed -> failed(result.error, prefix)
    }
}

/** The user card (tap a name in chat). */
data class UserCardState(
    val userId: String,
    val login: String,
    val displayName: String,
    /** The message the card was opened from, so it can be deleted from here. */
    val message: ChatMessage?,
    /** The target is the broadcaster or a moderator: Twitch would refuse actions against them. */
    val protected: Boolean,
    val user: User? = null,
    /** Twitch was asked for [user] (null then: it didn't answer). */
    val userRead: Boolean = false,
    val follow: FollowInfo = FollowInfo.Loading,
    /** Live now, or when they last went live (null: loading or unknown). */
    val lastLive: app.ultraviolet.twitch.publicapi.ViewerGql.LastLive? = null,
    /** Their ban or timeout right now (own channel only: Twitch tells only the broadcaster); null: none or unknown. */
    val ban: app.ultraviolet.twitch.helix.BannedUser? = null,
    /** Twitch's own record of them here (messages, what moderators did, comments), as far as it was read; null: not yet, or not to be had. */
    val logs: ModUserLogs? = null,
    val logsState: LogsState = LogsState.Loading,
)

/** Reading [UserCardState.logs]. [NoLogin]: it takes the login on twitch.tv, which is missing. */
enum class LogsState { Loading, Idle, Failed, NoLogin }

sealed interface FollowInfo {
    data object Loading : FollowInfo
    data object NotFollowing : FollowInfo
    data class Since(val followedAt: String) : FollowInfo
    data object Unknown : FollowInfo
}

/** The bot-wave dialog: who sent the same message, who is ticked, and the progress once banning started. */
data class BotWaveState(
    val text: String,
    val matches: List<BotWave.Match>,
    val selected: Set<String>,
    val progress: BulkBan.Progress? = null,
    val result: BulkBan.Result? = null,
)

/** A list of the moderation view, as far as it is read; [more]: there are older ones. */
data class ModList<T>(val items: List<T>, val more: Boolean)

/** The mod bar above the chat input. */
data class ModBarState(
    val settings: ChatSettings? = null,
    val shield: Boolean? = null,
    val autoModCount: Int = 0,
    val unbanCount: Int = 0,
    val spike: SpikeStats? = null,
    /** The chat modes before the lockdown, while one is on (so it can be lifted exactly). */
    val lockdownBefore: ChatSettings? = null,
    val busy: Boolean = false,
)

/**
 * The channel screen's moderation side, kept apart from ChannelViewModel: whether the user moderates this
 * channel, the user card, message actions with undo, the bot-wave ban, the mod bar (chat modes, shield mode,
 * raid detector, lockdown), the lists of the moderation view (ModView) and the local history of chat. Also the whole of
 * a channel's page under Moderation, which has no chat of its own. Reads the channel's login from the same route and
 * listens to the same chat; EventSubClient ref-counts the subscriptions, so Twitch sees them once.
 *
 * What acts on people, messages or the channel is reached through the ask functions, which put a question into [asked]
 * first. The public ones without a question come from a dialog of their own (a reason or a length to choose).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChannelModViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val helix: HelixClient,
    private val chat: ChatRepository,
    private val session: SessionStore,
    private val roles: ModRoles,
    private val actions: ModActions,
    private val feeds: ModFeeds,
    private val history: ModHistory,
    private val bulkBan: BulkBan,
    private val liveStream: app.ultraviolet.live.LiveStreamEvents,
    private val directory: app.ultraviolet.channels.ChannelDirectory,
    private val gql: app.ultraviolet.twitch.publicapi.ViewerGql,
    private val dismissed: app.ultraviolet.ui.chat.DismissedBanners,
    private val chatHistory: ChatHistory,
) : ViewModel(screenScope()) {
    /** From [app.ultraviolet.ui.ChannelRoute] or [ModChannelRoute]: both name it so. */
    val login = savedState.get<String>("login").orEmpty().lowercase()
    /** The channel's ID on the moderation page, which shows no chat: what was said before isn't loaded by anyone else there. */
    private val pageChannel = savedState.get<String>("channelId")

    private val _name = MutableStateFlow(savedState.get<String>("name")?.ifBlank { null } ?: login)
    /** The channel's name, for its questions and the page's title. */
    val name: StateFlow<String> = _name.asStateFlow()

    private val _asked = MutableStateFlow<ModAsk?>(null)
    /** What waits for the user's yes ([ModAskDialog]). */
    val asked: StateFlow<ModAsk?> = _asked.asStateFlow()

    private val _channelId = MutableStateFlow<String?>(null)
    /** The channel's ID once it's known that the user is the broadcaster or a moderator here; all mod UI depends on it. */
    val channelId: StateFlow<String?> = _channelId.asStateFlow()

    private val _bar = MutableStateFlow(ModBarState())
    val bar: StateFlow<ModBarState> = _bar.asStateFlow()

    private val _card = MutableStateFlow<UserCardState?>(null)
    val card: StateFlow<UserCardState?> = _card.asStateFlow()

    /** The card user's messages from local history, newest first. */
    val cardMessages: StateFlow<List<StoredMessage>> = cardFlow { ch, u -> history.recentMessages(ch, u, CARD_MESSAGES) }
    val cardMessageCount: StateFlow<Int> = cardFlow(0) { ch, u -> history.messageCount(ch, u) }
    val cardNotes: StateFlow<List<ModNote>> = cardFlow { ch, u -> history.notes(ch, u) }
    /** What of the mod log is about the card user. */
    val cardLog: StateFlow<List<ModLogEntry>> = cardFlow { ch, u -> history.logOf(ch, u, CARD_LOG) }

    private val _pinned = MutableStateFlow<PinnedChatMessage?>(null)
    /** The message pinned in this chat (Helix; refreshed on Hermes pin events, polled when those are off: [followPins]). */
    val pinned: StateFlow<PinnedChatMessage?> = _pinned.asStateFlow()

    /**
     * Whether the moderator hid the current pin from their own view (Twitch still shows it to everyone). Kept per
     * message with the other dismissed banners, so a new pin shows again and the same one stays hidden on reopening.
     */
    val pinHidden: StateFlow<Boolean> = combine(_pinned, dismissed.version) { pin, _ ->
        pin != null && pinKey(pin) in dismissed
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _botWave = MutableStateFlow<BotWaveState?>(null)
    val botWave: StateFlow<BotWaveState?> = _botWave.asStateFlow()
    private var botWaveJob: Job? = null

    private val snacks = ModSnacks()
    val snackbar: Flow<ModSnack> = snacks.flow

    /** The channel's moderation feed (AutoMod queue for the in-chat sheet). */
    val feed: StateFlow<ChannelModFeed> = _channelId
        .flatMapLatest { id -> if (id == null) flowOf(ChannelModFeed()) else feeds.state(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChannelModFeed())

    /** The messages AutoMod holds here right now, by ID: their rows in chat have buttons. */
    val held: StateFlow<Set<String>> = feed
        .map { f -> f.autoMod.mapTo(HashSet()) { it.messageId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** What is said about suspicious users over their messages in chat, by user ID. */
    val flags: StateFlow<Map<String, UserFlag>> = feed
        .map { it.flags }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** The user's own timeouts and bans here that can still be undone, newest first. */
    val punished: StateFlow<List<Punishment>> = combine(_channelId, actions.punished) { ch, all ->
        val me = session.account?.userId
        all.filter { it.channelId == ch && it.moderatorId == me }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- The moderation view's lists (null: still being read) ------------------------------------------------------

    private val logLimit = MutableStateFlow(LIST_PAGE)
    /** The channel's mod log, newest first. */
    val log: StateFlow<ModList<ModLogEntry>?> = listFlow(logLimit) { ch, limit -> history.log(ch, limit).map { ModList(it, it.size >= limit) } }

    private val removedLimit = MutableStateFlow(LIST_PAGE)
    /** Messages that were removed from chat, the latest removal first. */
    val removed: StateFlow<ModList<RemovedMessage>?> = listFlow(removedLimit) { ch, limit ->
        combine(history.deletedMessages(ch, limit), history.log(ch, REMOVAL_LOG)) { messages, log ->
            ModList(RemovedMessage.join(messages, log), messages.size >= limit)
        }.flowOn(Dispatchers.Default)
    }

    private val chatLogLimit = MutableStateFlow(LIST_PAGE)
    private val chatSearch = MutableStateFlow("")
    /** The channel's chat as kept on this phone, newest first; with [chatSearch], what has it. */
    @OptIn(FlowPreview::class)
    val chatLog: StateFlow<ModList<StoredMessage>?> = listFlow(combine(chatLogLimit, chatSearch.debounce { if (it.isEmpty()) 0L else SEARCH_WAIT_MS }, ::Pair)) { ch, (limit, text) ->
        history.messages(ch, text, limit).map { ModList(it, it.size >= limit) }
    }

    fun searchChat(text: String) {
        chatSearch.value = text
        chatLogLimit.value = LIST_PAGE
    }

    fun moreLog() = logLimit.update { it + LIST_PAGE }
    fun moreRemoved() = removedLimit.update { it + LIST_PAGE }
    fun moreChatLog() = chatLogLimit.update { it + LIST_PAGE }

    private fun <P, T> listFlow(params: Flow<P>, source: (channelId: String, P) -> Flow<ModList<T>>): StateFlow<ModList<T>?> =
        combine(_channelId, params, ::Pair)
            .flatMapLatest { (ch, p) -> if (ch == null) flowOf(null) else source(ch, p) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _answeredRequests = MutableStateFlow<Map<String, ModResult<List<UnbanRequest>>>>(emptyMap())
    /** Unban requests that were answered, by their status (approved, denied); without a key: not read yet. */
    val answeredRequests: StateFlow<Map<String, ModResult<List<UnbanRequest>>>> = _answeredRequests.asStateFlow()

    fun loadAnsweredRequests(status: String) = act { ch ->
        _answeredRequests.update { it - status }
        val r = actions.unbanRequests(ch, status)
        _answeredRequests.update { it + (status to r) }
    }

    // ---- Chat traffic (bot wave, spike detector, history) --------------------------------------------------------
    private val lock = Any()
    private val recent = ArrayDeque<BotWave.Sample>()
    private val detector = SpikeDetector()
    private val pendingHistory = ArrayList<ChatMessage>()
    /** Deletions since the last [flushHistory]: noted after its messages, which they may be for. */
    private val pendingRemovals = ArrayList<() -> Unit>()
    private val checkedFirstTime = HashSet<String>()
    private val sessionStart = System.currentTimeMillis()
    private var historyUsable = false
    private var lastAgeLookup = 0L

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val me = session.account ?: return
        // The moderation page is opened for a channel from the list of those the user moderates.
        val id = pageChannel ?: run {
            val channel = directory.userOnceReachable(login) ?: return // shared with the rest of the channel screen
            if (!roles.canModerate(channel.id)) return
            _name.value = channel.displayName.ifBlank { channel.login }
            channel.id
        }
        _channelId.value = id
        historyUsable = history.coverageMillis(id) >= HISTORY_NEEDED_MS

        viewModelScope.launch { feeds.follow(id) }
        viewModelScope.launch {
            feeds.state(id).collect { f ->
                _bar.update { b -> b.copy(autoModCount = f.autoMod.size, unbanCount = f.unbanRequests.size, shield = f.shieldActive ?: b.shield) }
            }
        }
        viewModelScope.launch {
            feeds.events(id).collect { e ->
                if (e is ModEvent.Action) _bar.update { b -> b.copy(settings = b.settings?.after(e)) }
            }
        }
        viewModelScope.launch {
            (actions.chatSettings(id) as? ModResult.Ok)?.let { r -> _bar.update { it.copy(settings = r.value) } }
        }
        viewModelScope.launch {
            (actions.shieldMode(id) as? ModResult.Ok)?.let { r -> _bar.update { it.copy(shield = r.value.isActive) } }
        }
        viewModelScope.launch(Dispatchers.Default) {
            chat.events(id, me.userId).collect { onChat(it, me.userId) }
        }
        if (pageChannel != null) viewModelScope.launch(Dispatchers.Default) { catching { history.recordPast(chatHistory.load(id, login, PAST_MESSAGES).messages) } }
        else viewModelScope.launch { followPins(id) }
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                delay(HISTORY_FLUSH_MS)
                flushHistory(id)
            }
        }
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                delay(SPIKE_TICK_MS)
                val now = System.currentTimeMillis()
                val stats = synchronized(lock) { detector.stats(now) }
                _bar.update { it.copy(spike = stats) }
                if (stats.level != SpikeLevel.CALM && now - lastAgeLookup > AGE_LOOKUP_MS) {
                    lastAgeLookup = now
                    lookUpAccountAges(now)
                }
            }
        }
    }

    private fun onChat(event: ChatEvent, myId: String) {
        val now = System.currentTimeMillis()
        when (event) {
            is ChatEvent.Message -> {
                val m = event.message
                synchronized(lock) {
                    detector.onMessage(now, m.userId, m.text)
                    recent.addLast(
                        BotWave.Sample(m.id, m.userId, m.login, m.displayName, m.text, now, exemptFromWave(m) || m.userId == myId),
                    )
                    while (recent.isNotEmpty() && now - recent.first().atMillis > RECENT_MS) recent.removeFirst()
                    pendingHistory += m
                }
            }
            // By category: a raid on another channel of a Shared Chat session (a kind of its own) fills this chat too.
            is ChatEvent.Notice -> if (event.info.category == NoticeCategory.RAID) synchronized(lock) { detector.onRaid(now, event.text) }
            // What was missed while the connection was down: no traffic now, but part of the chat log.
            is ChatEvent.Backfill -> synchronized(lock) {
                val past = ChatHistory.merge(emptyList(), event.events)
                pendingRemovals.add { history.recordPast(past) }
            }
            is ChatEvent.MessageDeleted -> synchronized(lock) { pendingRemovals.add { history.markDeleted(event.messageId) } }
            is ChatEvent.UserCleared -> _channelId.value?.let { ch ->
                synchronized(lock) { pendingRemovals.add { history.markUserCleared(ch, event.userId) } }
            }
            ChatEvent.ChatCleared -> _channelId.value?.let { ch -> synchronized(lock) { pendingRemovals.add { history.markChatCleared(ch) } } }
            else -> Unit
        }
    }

    private suspend fun flushHistory(channelId: String) {
        val (batch, removals) = synchronized(lock) {
            (pendingHistory.toList() to pendingRemovals.toList()).also { pendingHistory.clear(); pendingRemovals.clear() }
        }
        history.record(batch)
        removals.forEach { it() }
        if (batch.isEmpty()) return
        if (!historyUsable) return
        val fresh = batch.map { it.userId }.distinct().filter { checkedFirstTime.add(it) }
        if (fresh.isEmpty()) return
        val known = runCatching { history.knownChatters(channelId, fresh, sessionStart) }.getOrNull() ?: return
        synchronized(lock) { fresh.forEach { detector.markFirstTime(it, it !in known) } }
    }

    /** During a spike: how old the accounts of the people chatting right now are (100 per Helix call). */
    private suspend fun lookUpAccountAges(now: Long) {
        val ids = synchronized(lock) {
            recent.filter { now - it.atMillis <= SPIKE_WINDOW_MS && detector.needsAccountAge(it.userId) }
                .map { it.userId }.distinct().take(100)
        }
        if (ids.isEmpty()) return
        val users = runCatching { helix.getUsers(ids = ids) }.getOrNull() ?: return
        synchronized(lock) {
            users.forEach { u ->
                epochMillis(u.createdAt)?.let { detector.setAccountCreated(u.id, it) }
            }
        }
    }

    // ---- Actions -------------------------------------------------------------------------------------------------

    private fun channel(): String? = _channelId.value

    /** Runs [block] with the channel in the view model's scope; nothing without a channel. */
    private fun act(block: suspend (ch: String) -> Unit) {
        val ch = channel() ?: return
        viewModelScope.launch { block(ch) }
    }

    private fun ask(question: ModQuestion, withReason: Boolean = false, run: (reason: String?) -> Unit) {
        _asked.value = ModAsk(question, withReason, run)
    }

    /** The question was answered, either way. */
    fun closeAsked() {
        _asked.value = null
    }

    /** Twitch can't restore a deleted message. */
    fun askDelete(m: ChatMessage) = ask(ModQuestions.delete(m)) { delete(m) }

    fun askTimeout(userId: String, name: String, seconds: Int) =
        ask(ModQuestions.timeout(name, seconds), withReason = true) { reason -> timeout(userId, name, seconds, reason) }

    fun askUnban(userId: String, name: String) = ask(ModQuestions.unban(name)) { unban(userId, name) }

    private fun delete(m: ChatMessage) {
        act { ch ->
            if (isMine(m)) {
                snacks.report(actions.deleteOwnMessage(ch, m.id), ModText.Res(R.string.mod_deleted_own), R.string.mod_delete_failed)
            } else {
                snacks.report(actions.deleteMessage(ch, m.id), ModText.Res(R.string.mod_deleted, listOf(m.displayName)), R.string.mod_delete_failed)
            }
        }
    }

    /** Times [userId] out at once; Undo lifts the timeout (an unban ends timeouts too). */
    fun timeout(userId: String, name: String, seconds: Int, reason: String? = null) {
        act { ch ->
            val result = actions.timeout(ch, userId, name, seconds, reason)
            readBan(ch, userId)
            snacks.report(
                result,
                ModText.Res(R.string.mod_timed_out, listOf(name, ModText.Duration(seconds))),
                R.string.mod_timeout_failed,
                undo = { unban(userId, name, R.string.mod_timeout_lifted) },
            )
        }
    }

    fun ban(userId: String, name: String, reason: String?) {
        act { ch ->
            val result = actions.ban(ch, userId, name, reason)
            readBan(ch, userId)
            snacks.report(
                result,
                ModText.Res(R.string.mod_banned, listOf(name)),
                R.string.mod_ban_failed,
                undo = { unban(userId, name) },
            )
        }
    }

    private fun unban(userId: String, name: String, done: Int = R.string.mod_unbanned) {
        act { ch ->
            val result = actions.unban(ch, userId)
            readBan(ch, userId)
            snacks.report(result, ModText.Res(done, listOf(name)), R.string.mod_unban_failed)
        }
    }

    /** Takes [p] back once confirmed; [onFailed] when Twitch refused (the snackbar says why). */
    fun askUndo(p: Punishment, onFailed: () -> Unit) = ask(ModQuestions.unban(p.name)) { undo(p, onFailed) }

    private fun undo(p: Punishment, onFailed: () -> Unit) {
        act { ch ->
            val result = actions.unban(ch, p.userId)
            readBan(ch, p.userId)
            if (result is ModResult.Failed) onFailed()
            snacks.report(result, ModText.Res(if (p.seconds != null) R.string.mod_timeout_lifted else R.string.mod_unbanned, listOf(p.name)), R.string.mod_unban_failed)
        }
    }

    fun warn(userId: String, name: String, reason: String) {
        act { ch -> snacks.report(actions.warn(ch, userId, reason), ModText.Res(R.string.mod_warned, listOf(name)), R.string.mod_warn_failed) }
    }

    /** Marks [userId] as suspicious, or takes the mark off ([suspicion] null). [SuspicionButton] asks first. */
    fun setSuspicion(userId: String, name: String, suspicion: Suspicion?) {
        act { ch -> snacks.report(feeds.setSuspicion(ch, userId, suspicion), suspicionText(name, suspicion), R.string.mod_suspicion_failed) }
    }

    // ---- Pinned messages ------------------------------------------------------------------------------------------

    /**
     * One Helix read on open, then a read after every pin change Twitch's realtime topic reports
     * (`pinned-chat-updates-v1`, see LiveStreamEvents). Polled every [PIN_POLL_MS] only while that topic isn't
     * delivering (Settings › Live events off, socket down); a timed pin is read again once its time is up.
     */
    private suspend fun followPins(channelId: String) {
        val live = MutableStateFlow(false)
        coroutineScope {
            launch {
                liveStream.pins(channelId).collect { s ->
                    when (s) {
                        is TopicSignal.Live -> {
                            // Live again after a gap: a change may have been missed meanwhile.
                            if (s.on && !live.value) refreshPinned()
                            live.value = s.on
                        }
                        is TopicSignal.Message -> {
                            delay(PIN_EVENT_SETTLE_MS) // let Helix catch up with the change
                            refreshPinned()
                        }
                    }
                }
            }
            refreshPinned()
            while (true) {
                delay(PIN_POLL_MS)
                val expired = epochMillis(_pinned.value?.endsAt)
                    ?.let { it <= System.currentTimeMillis() } == true
                if (!live.value || expired) refreshPinned()
            }
        }
    }

    private suspend fun refreshPinned() {
        val ch = channel() ?: return
        (actions.pinned(ch) as? ModResult.Ok)?.let { _pinned.value = it.value }
    }

    /** Pins [m] for [seconds] (null: until the stream ends); replaces what a moderator pinned before. */
    fun pin(m: ChatMessage, seconds: Int?) {
        act { ch ->
            snacks.report(actions.pin(ch, m.id, seconds), ModText.Res(R.string.mod_pinned, listOf(m.displayName)), R.string.mod_pin_failed)
            refreshPinned()
        }
    }

    fun askUnpin() {
        val current = _pinned.value ?: return
        ask(ModQuestions.unpin()) { unpin(current) }
    }

    private fun unpin(current: PinnedChatMessage) {
        act { ch ->
            val result = actions.unpin(ch, current.messageId)
            snacks.report(result, ModText.Res(R.string.mod_unpinned), R.string.mod_unpin_failed)
            if (result is ModResult.Ok) _pinned.value = null
            refreshPinned()
        }
    }

    /** Hides the pinned message from this moderator's view only; the snackbar offers to bring it back. */
    fun hidePin() {
        val key = pinKey(_pinned.value ?: return)
        dismissed.add(key)
        viewModelScope.launch {
            snacks.say(ModText.Res(R.string.mod_pin_hidden), undo = { dismissed.remove(key) })
        }
    }

    private fun pinKey(pin: PinnedChatMessage) = "modpin:" + pin.messageId

    /** Keeps the pinned message up for [seconds] more from now (null: until the stream ends). */
    fun extendPin(seconds: Int?) {
        val current = _pinned.value ?: return
        act { ch ->
            snacks.report(actions.updatePin(ch, current.messageId, seconds), ModText.Res(R.string.mod_pin_updated), R.string.mod_pin_failed)
            refreshPinned()
        }
    }

    // ---- User card -----------------------------------------------------------------------------------------------

    fun openUserCard(m: ChatMessage) = openUserCard(m.userId, m.login, m.displayName, m, isProtected(m))

    fun openUserCard(userId: String, login: String, displayName: String, message: ChatMessage? = null, protected: Boolean = false) {
        val ch = channel() ?: return
        _card.value = UserCardState(userId, login, displayName, message, protected || userId == ch)
        viewModelScope.launch {
            val user = runCatching { helix.getUsers(ids = listOf(userId)).firstOrNull() }.getOrNull()
            updateCard(userId) { it.copy(user = user, userRead = true) }
        }
        viewModelScope.launch {
            val follow = runCatching { helix.getFollow(ch, userId) }
                .fold({ f -> f?.let { FollowInfo.Since(it.followedAt) } ?: FollowInfo.NotFollowing }, { FollowInfo.Unknown })
            updateCard(userId) { it.copy(follow = follow) }
        }
        readBan(ch, userId)
        viewModelScope.launch {
            val lastLive = runCatching { gql.lastLive(userId) }.getOrNull()
            updateCard(userId) { it.copy(lastLive = lastLive) }
        }
        loadLogs(ch, userId, after = null)
    }

    /** The next page of [UserCardState.logs], or the first one again after a failure. */
    fun moreLogs() {
        val c = _card.value ?: return
        if (c.logsState == LogsState.Loading) return
        loadLogs(channel() ?: return, c.userId, c.logs?.next)
    }

    private fun loadLogs(ch: String, userId: String, after: String?) {
        updateCard(userId) { it.copy(logsState = LogsState.Loading) }
        viewModelScope.launch {
            val read = catching { gql.modUserLogs(ch, userId, after) }
            read.onFailure { DebugLog.warn("mod", "Twitch's user logs not read: ${it.javaClass.simpleName} ${DebugLog.reason(it.message.orEmpty())}") }
            val page = read.getOrNull()
            updateCard(userId) { c ->
                when {
                    read.isFailure -> c.copy(logsState = LogsState.Failed)
                    page == null -> c.copy(logsState = LogsState.NoLogin)
                    else -> c.copy(logs = c.logs.takeIf { after != null }?.plus(page) ?: page, logsState = LogsState.Idle)
                }
            }
        }
    }

    /** From the chat log: the message can still be deleted from the card, unless it is too old for Twitch. */
    fun openUserCard(m: StoredMessage) = openUserCard(
        m.userId, m.login, m.displayName,
        storedAsMessage(m, null).takeIf { !m.deleted && System.currentTimeMillis() - m.sentAt < DELETE_WITHIN_MS },
    )

    /** Puts [userId]'s ban or timeout as it is now on their card (Twitch tells only the broadcaster). */
    private fun readBan(ch: String, userId: String) {
        if (session.account?.userId != ch || _card.value?.userId != userId) return
        viewModelScope.launch { (actions.banOf(ch, userId) as? ModResult.Ok)?.let { r -> updateCard(userId) { it.copy(ban = r.value) } } }
    }

    /** Changes the open card, unless it is another user's by now. */
    private fun updateCard(userId: String, change: (UserCardState) -> UserCardState) =
        _card.update { if (it?.userId == userId) change(it) else it }

    fun closeUserCard() {
        _card.value = null
    }

    fun addNote(text: String) {
        val ch = channel() ?: return
        val c = _card.value ?: return
        if (text.isBlank()) return
        viewModelScope.launch { history.addNote(ch, c.userId, c.login, text) }
    }

    fun deleteNote(id: Long) {
        viewModelScope.launch { history.deleteNote(id) }
    }

    private fun <T> cardFlow(initial: T, source: (channelId: String, userId: String) -> Flow<T>): StateFlow<T> =
        _card.map { it?.userId }
            .flatMapLatest { userId ->
                val ch = _channelId.value
                if (userId == null || ch == null) flowOf(initial) else source(ch, userId)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    private fun <T> cardFlow(source: (String, String) -> Flow<List<T>>): StateFlow<List<T>> = cardFlow(emptyList(), source)

    // ---- Bot wave ------------------------------------------------------------------------------------------------

    /** Everyone who sent [m]'s message in the last minute (and since), all ticked. */
    fun openBotWave(m: ChatMessage) {
        val samples = synchronized(lock) { recent.toList() }
        val target = samples.firstOrNull { it.messageId == m.id }
            ?: BotWave.Sample(m.id, m.userId, m.login, m.displayName, m.text, System.currentTimeMillis(), exemptFromWave(m))
        val matches = BotWave.find(samples, target, BOT_WAVE_WINDOW_MS)
        _botWave.value = BotWaveState(m.text, matches, matches.map { it.userId }.toSet())
    }

    fun toggleBotWave(userId: String) = _botWave.update { s ->
        if (s == null || s.progress != null) s else s.copy(selected = if (userId in s.selected) s.selected - userId else s.selected + userId)
    }

    /** Bans the ticked users one by one (BulkBan keeps within Twitch's rate limits). */
    fun runBotWave(reason: String?) {
        val ch = channel() ?: return
        val me = session.account ?: return
        val s = _botWave.value ?: return
        if (s.progress != null || s.selected.isEmpty()) return
        val ids = s.matches.map { it.userId }.filter { it in s.selected }
        _botWave.value = s.copy(progress = BulkBan.Progress(0, ids.size, 0, false))
        botWaveJob = viewModelScope.launch {
            val names = s.matches.associate { it.userId to it.displayName }
            val result = bulkBan.run(ch, me.userId, ids, reason?.takeIf { it.isNotBlank() }) { p ->
                _botWave.update { it?.copy(progress = p) }
            }
            result.banned.forEach {
                actions.punished(ch, me.userId, it, names[it].orEmpty(), null)
                history.markUserCleared(ch, it)
            }
            _botWave.update { it?.copy(result = result) }
        }
    }

    /** Closes the dialog; stops banning if it's still going (those already banned stay banned). */
    fun closeBotWave() {
        botWaveJob?.cancel()
        botWaveJob = null
        _botWave.value = null
    }

    // ---- Mod bar -------------------------------------------------------------------------------------------------

    fun askMode(mode: ToggleMode, on: Boolean) = ask(ModQuestions.mode(mode, on, _name.value)) {
        setChatModes(
            when (mode) {
                ToggleMode.Subscribers -> ChatSettingsUpdate(subscriberMode = on)
                ToggleMode.Emotes -> ChatSettingsUpdate(emoteMode = on)
                ToggleMode.Unique -> ChatSettingsUpdate(uniqueChatMode = on)
            },
        )
    }

    /** From the dialog where the length is chosen; null: off. */
    fun setSlow(seconds: Int?) =
        setChatModes(if (seconds == null) ChatSettingsUpdate(slowMode = false) else ChatSettingsUpdate(slowMode = true, slowModeSeconds = seconds))

    /** From the dialog where the length is chosen; null: off, 0: any follower. */
    fun setFollowers(minutes: Int?) =
        setChatModes(if (minutes == null) ChatSettingsUpdate(followerMode = false) else ChatSettingsUpdate(followerMode = true, followerModeMinutes = minutes))

    fun askClearChat() = ask(ModQuestions.clear(_name.value)) {
        act { ch -> snacks.report(actions.clearChat(ch), ModText.Res(R.string.mod_chat_cleared), R.string.mod_clear_failed) }
    }

    private fun setChatModes(update: ChatSettingsUpdate) {
        act { ch ->
            _bar.update { it.copy(busy = true) }
            when (val r = actions.updateChatSettings(ch, update)) {
                is ModResult.Ok -> _bar.update { it.copy(settings = r.value, busy = false) }
                is ModResult.Failed -> {
                    _bar.update { it.copy(busy = false) }
                    snacks.failed(r.error, R.string.mod_modes_failed)
                }
            }
        }
    }

    fun askShield(on: Boolean) = ask(ModQuestions.shield(on, _name.value)) { setShield(on) }

    private fun setShield(on: Boolean) {
        act { ch ->
            when (val r = actions.setShieldMode(ch, on)) {
                is ModResult.Ok -> {
                    _bar.update { it.copy(shield = r.value.isActive) }
                    snacks.say(ModText.Res(if (r.value.isActive) R.string.mod_shield_on else R.string.mod_shield_off))
                }
                is ModResult.Failed -> snacks.failed(r.error, R.string.mod_shield_failed)
            }
        }
    }

    private var lockdownJob: Job? = null

    /** Followers-only (10 min) plus emote-only together; [askLiftLockdown] restores exactly what was there. */
    fun askLockdown() = ask(ModQuestions.lockdown(true, _name.value)) { lockdown() }

    fun askLiftLockdown() = ask(ModQuestions.lockdown(false, _name.value)) { liftLockdown() }

    private fun lockdown() {
        val ch = channel() ?: return
        // A second tap mustn't take the locked modes for the ones to go back to.
        if (lockdownJob?.isActive == true || _bar.value.lockdownBefore != null) return
        lockdownJob = viewModelScope.launch {
            // Not loaded yet: read them first, or lifting the lockdown would switch off modes that were on.
            val before = _bar.value.settings ?: when (val r = actions.chatSettings(ch)) {
                is ModResult.Ok -> r.value
                is ModResult.Failed -> return@launch snacks.failed(r.error, R.string.mod_modes_failed)
            }
            when (val r = actions.updateChatSettings(ch, Lockdown.apply())) {
                is ModResult.Ok -> {
                    _bar.update { it.copy(settings = r.value, lockdownBefore = before) }
                    snacks.say(ModText.Res(R.string.mod_lockdown_on), undo = ::liftLockdown)
                }
                is ModResult.Failed -> snacks.failed(r.error, R.string.mod_modes_failed)
            }
        }
    }

    private fun liftLockdown() {
        val before = _bar.value.lockdownBefore ?: return
        act { ch ->
            when (val r = actions.updateChatSettings(ch, Lockdown.restore(before))) {
                is ModResult.Ok -> {
                    _bar.update { it.copy(settings = r.value, lockdownBefore = null) }
                    snacks.say(ModText.Res(R.string.mod_lockdown_off))
                }
                is ModResult.Failed -> snacks.failed(r.error, R.string.mod_modes_failed)
            }
        }
    }

    // ---- AutoMod and unban requests --------------------------------------------------------------------------------

    /** Those being answered: a second tap before Twitch's answer would only bring an error. */
    private val resolving = HashSet<String>()

    fun resolveAutoMod(item: ModEvent.AutoModHeld, allow: Boolean) {
        if (!resolving.add(item.messageId)) return
        viewModelScope.launch {
            val r = feeds.resolveAutoMod(item, allow)
            resolving -= item.messageId
            if (r is ModResult.Failed) snacks.failed(r.error, R.string.mod_automod_failed)
        }
    }

    /** [resolveAutoMod] from the held message's row in chat; nothing when it left the queue meanwhile. */
    fun resolveAutoMod(messageId: String, allow: Boolean) {
        val ch = channel() ?: return
        feeds.state(ch).value.autoMod.firstOrNull { it.messageId == messageId }?.let { resolveAutoMod(it, allow) }
    }

    fun reloadUnbanRequests() {
        channel()?.let(feeds::reloadUnbanRequests)
        _answeredRequests.value.keys.forEach(::loadAnsweredRequests)
    }

    fun resolveUnbanRequest(request: UnbanRequest, approve: Boolean, note: String) {
        if (!resolving.add(request.id)) return
        act { ch ->
            val r = feeds.resolveUnbanRequest(ch, request, approve, note)
            resolving -= request.id
            if (r is ModResult.Ok) _answeredRequests.value = emptyMap() // one more in there: read again when looked at
            snacks.report(
                r,
                ModText.Res(if (approve) R.string.mod_unban_request_approved else R.string.mod_unban_request_denied, listOf(request.userName.ifBlank { request.userLogin })),
                R.string.mod_unban_request_failed,
            )
        }
    }

    /** Broadcaster and mods can't be acted on (Twitch refuses); swipes and menu entries are hidden for them. */
    fun canActOn(m: ChatMessage): Boolean = _channelId.value != null && !isProtected(m) && !isMine(m)

    /** The user's own message: Twitch lets moderators and the broadcaster delete theirs, and nothing else about it applies. */
    fun isMine(m: ChatMessage): Boolean = m.userId == session.account?.userId

    companion object {
        const val PIN_POLL_MS = 20_000L
        const val PIN_EVENT_SETTLE_MS = 700L
        private val PROTECTED_BADGES = setOf("broadcaster", "moderator", "lead_moderator", "staff", "admin", "global_mod")

        fun isProtected(m: ChatMessage): Boolean = m.badges.any { it.setId in PROTECTED_BADGES }

        /** Never suggested for a bot-wave ban: those who can't be banned, and VIPs (trusted by the channel). */
        private fun exemptFromWave(m: ChatMessage): Boolean = isProtected(m) || m.badges.any { it.setId == "vip" }

        private const val CARD_MESSAGES = 50
        private const val CARD_LOG = 50
        /** Twitch deletes no message older than this. */
        private const val DELETE_WITHIN_MS = 6 * 3600 * 1000L
        private const val LIST_PAGE = 200
        /** How much of the mod log is looked through for who removed a message. */
        private const val REMOVAL_LOG = 1_000
        /** What of the chat before the moderation page was opened is read into the chat log. */
        private const val PAST_MESSAGES = 800
        private const val SEARCH_WAIT_MS = 300L
        private const val RECENT_MS = 3 * 60_000L
        private const val BOT_WAVE_WINDOW_MS = 60_000L
        private const val SPIKE_WINDOW_MS = 10_000L
        private const val SPIKE_TICK_MS = 1_000L
        private const val AGE_LOOKUP_MS = 5_000L
        private const val HISTORY_FLUSH_MS = 2_000L
        /** Local history must reach back a day before "never chatted here" says anything. */
        private const val HISTORY_NEEDED_MS = 24 * 3600 * 1000L
    }
}
