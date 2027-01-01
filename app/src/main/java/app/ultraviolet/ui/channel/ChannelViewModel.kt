package app.ultraviolet.ui.channel

import app.ultraviolet.background.screenScope
import app.ultraviolet.playback.notesToTell
import androidx.compose.runtime.mutableStateListOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.navigation.toRoute
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.chat.ChatDelays
import app.ultraviolet.chat.ChatHistory
import app.ultraviolet.chat.HeldChat
import app.ultraviolet.chat.SendGuard
import app.ultraviolet.chat.SharedChatPresence
import app.ultraviolet.chat.isSaid
import app.ultraviolet.chat.waitsForVideo
import app.ultraviolet.chat.ChatLog
import app.ultraviolet.chat.EarlierChat
import app.ultraviolet.chat.EarlierCursor
import app.ultraviolet.chat.PastChat
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.emotes.EmoteIndex
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.mod.CommandQuestions
import app.ultraviolet.ui.common.pictures
import kotlinx.coroutines.withTimeoutOrNull
import app.ultraviolet.channels.SavedChannels
import app.ultraviolet.mod.ChatCommandRouter
import app.ultraviolet.playback.LiveStats
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.playback.ChatDraft
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import app.ultraviolet.R
import app.ultraviolet.playback.PlayerCommand
import app.ultraviolet.playback.PlayingChannel
import app.ultraviolet.playback.StreamChoices
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.emotes.Cheers
import app.ultraviolet.emotes.ChatEmotes
import app.ultraviolet.language.AppTexts
import app.ultraviolet.playback.AdBlocker
import app.ultraviolet.playback.AdBreak
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.moderation.ChatCommands
import app.ultraviolet.twitch.playback.AdFreeReason
import app.ultraviolet.twitch.playback.LivePlayback
import app.ultraviolet.twitch.playback.PlaybackException
import app.ultraviolet.ui.ChannelRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface VideoState {
    data object Loading : VideoState
    data class Ready(val url: String) : VideoState
    data object Offline : VideoState
    data class Failed(val message: String) : VideoState
    /** Twitch asks for an integrity check only its own player can pass: offer its page for [login]. */
    data class NeedsTwitch(val login: String) : VideoState
}

sealed interface ChatLine {
    val key: String

    /** [historical]: from before the channel was opened (the phone's log or a chat logger), shown a little dimmer. */
    data class Message(
        val message: ChatMessage,
        val deleted: Boolean,
        val mentionsMe: Boolean,
        val historical: Boolean = false,
        /** The same channel point redemption repeated by the same viewer, shown once with ×[count] (see ChatReducer). */
        val count: Int = 1,
        /** The messages of the [count] stacked ones after [message], newest last. */
        val stacked: List<ChatMessage> = emptyList(),
    ) : ChatLine {
        // Kept: the list asks every line for its key with each batch of new ones. A message Twitch sent without an ID
        // gets one of its own: two lines with one key crash the list.
        override val key = if (message.id.isEmpty()) "m?" + java.lang.System.identityHashCode(message) else "m:" + message.id
    }

    data class System(
        override val key: String,
        val text: String,
        val important: Boolean = false,
        /** A button under the text (see [app.ultraviolet.playback.NoteAction]); null: text only. */
        val action: app.ultraviolet.playback.NoteAction? = null,
        /** When it happened, for an event shown as a plain line; null for the app's own notes. */
        val atMillis: Long? = null,
    ) : ChatLine
}

/** "Load earlier messages" at the top of a chat: ready, loading, the log service unreachable, or nothing older. */
enum class EarlierState { Idle, Loading, Failed, Done }

data class ChannelUiState(
    val login: String,
    val user: User? = null,
    val stream: Stream? = null,
    val video: VideoState = VideoState.Loading,
    val replyTo: ChatMessage? = null,
    val notFound: Boolean = false,
)

@HiltViewModel
class ChannelViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val chat: ChatRepository,
    private val session: SessionStore,
    private val settings: SettingsStore,
    private val adBlocker: AdBlocker,
    private val webLogin: WebLoginStore,
    private val commands: ChatCommandRouter,
    private val meCommand: app.ultraviolet.chat.MeCommand,
    private val directory: ChannelDirectory,
    private val savedChannels: SavedChannels,
    private val nowPlaying: NowPlaying,
    private val playbackSettings: PlaybackSettings,
    private val chatHistory: ChatHistory,
    private val chatLog: ChatLog,
    private val emotePrefetcher: app.ultraviolet.emotes.EmotePrefetcher,
    private val multiStreams: app.ultraviolet.multi.MultiStreams,
    private val chatSource: app.ultraviolet.chat.ChatSource,
    private val streamPrefetch: app.ultraviolet.playback.StreamPrefetch,
    private val backgroundChat: app.ultraviolet.chat.BackgroundChat,
    private val chatDisplay: app.ultraviolet.chat.ChatDisplaySettings,
    chatFilters: app.ultraviolet.chat.ChatFilterSettings,
    private val network: app.ultraviolet.channels.NetworkContacts,
    /** 7TV/BTTV/FFZ emotes for chat, the picker and autocomplete. */
    val emotes: ChatEmotes,
    private val avatars: app.ultraviolet.channels.ChannelAvatars,
    private val channelPlayback: app.ultraviolet.channels.ChannelPlayback,
    private val connection: app.ultraviolet.playback.NetworkMonitor,
    private val chatDelays: ChatDelays,
    private val modRoles: app.ultraviolet.mod.ModRoles,
    private val modHistory: app.ultraviolet.mod.ModHistory,
    private val slowModes: app.ultraviolet.chat.SlowModes,
    private val sentMessages: app.ultraviolet.chat.SentMessages,
    private val sendGuard: app.ultraviolet.chat.SendGuard,
    /** Which parts between the video and the chat are folded away. */
    val folds: app.ultraviolet.settings.PanelFolds,
) : ViewModel(screenScope()) {
    /** Settings › Chat: the keyboard stays open after sending (off: the chat box lets go of it). */
    val keepKeyboardAfterSend: StateFlow<Boolean> =
        chatDisplay.prefs.map { it.keepKeyboardAfterSend }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Avatars of chatters suggested in the chat box, by user ID (looked up in batches as they're suggested). */
    val chatterAvatars: StateFlow<Map<String, String>> = avatars.urls

    fun wantAvatar(chatter: Chatter) = avatars.want(chatter.userId, chatter.login)

    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    /** The chat box's unsent text, kept while this channel's stream goes on (PiP, mini player): see NowPlaying.chatDraft. */
    var chatDraft: TextFieldValue
        get() = nowPlaying.chatDraft?.takeIf { it.channel == login }?.let { TextFieldValue(it.text, TextRange(it.start, it.end)) } ?: TextFieldValue()
        set(value) {
            nowPlaying.chatDraft = ChatDraft(login, value.text, value.selection.start, value.selection.end)
        }
    private val _state = MutableStateFlow(ChannelUiState(login))
    val state: StateFlow<ChannelUiState> = _state.asStateFlow()

    /** Chat lines, oldest first. Only changed on the main thread, in batches (busy chats send dozens per second). */
    val lines = mutableStateListOf<ChatLine>()
    /** Everyone seen chatting here (beyond the trimmed [lines]), for @ suggestions; the channel itself from the start. */
    private val chatters = ChatterList(keep = login).apply { seen(login, login, 0L) }
    /** ChatEvents from Twitch and ChatLine.System lines of our own, waiting for the next [flush]. */
    private val incoming = BatchQueue<Any>()
    /** Chat that waits for the video, which is further behind live than usual (see ChatDelays). Main thread only. */
    private val held = HeldChat<ChatEvent>()
    private var heldJob: Job? = null
    /** The user moderates here: chat never waits for them. */
    private val moderates = MutableStateFlow(false)
    /** How long (ms) chat waits for the video right now; 0: it doesn't. */
    val chatWait: StateFlow<Long> = combine(chatDelays.waitFor(login), moderates) { wait, mod -> if (mod) 0L else wait }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    private val _badges = MutableStateFlow<Map<String, String>>(emptyMap())
    /** "setId/versionId" -> image URL. */
    val badges: StateFlow<Map<String, String>> = _badges.asStateFlow()

    /** The channel's slow mode, for the countdown on the send button. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val slowMode: StateFlow<app.ultraviolet.chat.SlowMode> = _state.map { it.user?.id }.distinctUntilChanged()
        .flatMapLatest { id -> if (id == null) flowOf(app.ultraviolet.chat.SlowMode()) else slowModes.room(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, app.ultraviolet.chat.SlowMode())
    /** What the user sent lately, newest first. */
    val sent: StateFlow<List<String>> = sentMessages.texts

    private var chatJob: Job? = null
    /** The channel whose chat is joined, for reconnecting after the app was in the background too long. */
    private var chatChannelId: String? = null
    private var chatLetGo = false
    private var counter = 0L
    /** Applies chat events to [lines] and tracks the connection (see ChatFeed). Main thread only. */
    private val feed = ChatFeed(lines) { text, important -> lines += ChatLine.System("s:" + counter++, text, important) }
    /** Connected / reconnecting / reconnected, for the indicator over the chat. */
    val chatStatus: StateFlow<ChatStatus> = feed.status
    private val _sharedSources = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** The other channel (ID) of each Shared Chat message as it arrives; not of those in the history. */
    val sharedSources: SharedFlow<String> = _sharedSources
    /** Mentions for the chat box. */
    val inserts = ChatInserts()

    /** The current ad break of this stream, if any (see AdBlocker). */
    val adBreak: StateFlow<AdBreak?> = adBlocker.adBreak
    val blockAds: StateFlow<Boolean> = settings.blockAds.stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val _supportMode = MutableStateFlow(false)
    /** Ads play for this channel even when ad blocking is on. */
    val supportMode: StateFlow<Boolean> = _supportMode.asStateFlow()
    /** Latency, catch-up, stats boxes, mini player and lurk settings. */
    val playbackPrefs: StateFlow<PlaybackPrefs> = playbackSettings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPrefs())
    private val focus = playbackSettings.prefs.map { it.focus }.distinctUntilChanged()
    /** The quality picked on this channel before, on the kind of network in use (ChannelChoices.quality); null: none. */
    val savedQuality: StateFlow<Int?> = combine(channelPlayback.saved, connection.onlineStates()) { memory, net -> memory.quality(login, net.metered) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** Lurk mode / audio only for this stream. */
    val choices: StateFlow<StreamChoices> = nowPlaying.choices
    /** How the stream is doing (latency, buffer, speed, quality), once a second. */
    val stats: StateFlow<LiveStats?> = nowPlaying.stats
    /** Whether this channel is in the user's saved channels (on the phone). */
    val saved: StateFlow<Boolean> = savedChannels.channels.map { list -> list.any { it.login == login } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** What Settings › Chat says, cut down while focus is on. */
    private val chatPrefs = combine(chatDisplay.prefs, focus) { p, on -> if (on) p.focused() else p }
    private val policyApplied = CompletableDeferred<Unit>()
    private var videoJob: Job? = null
    private var loadJob: Job? = null
    private val shown = MutableStateFlow(false)
    /** Screens showing this: two for a moment when the channel is opened again before its last screen is gone. */
    private var screens = 0
    private var wantBlock = false
    private var wantBackup = true

    // Everything init touches is declared above it: load() can run to the end inside init (a launch on
    // Dispatchers.Main.immediate that doesn't suspend when the channel is cached), before later fields exist.
    /** The live viewer count from Hermes (ui/live/ChannelLiveViewModel) and when it came: newer than Helix's. */
    @Volatile private var liveViewers: Pair<Int, Long>? = null
    @Volatile private var keepLog = false

    private val _earlier = MutableStateFlow(EarlierState.Idle)
    /** The "Load earlier messages" row at the top of chat. */
    val earlier: StateFlow<EarlierState> = _earlier.asStateFlow()
    private var earlierCursor = EarlierCursor()
    /** Lines added by "Load earlier messages": the chat keeps that many more, so they aren't trimmed right away. */
    private var extraLines = 0

    init {
        // Chat stays connected in the background for as long as Settings › Chat says (BackgroundChat).
        backgroundChat.policy.opened()
        addCloseable { backgroundChat.policy.closed() }
        viewModelScope.launch {
            backgroundChat.policy.connected.collect { allowed ->
                val id = chatChannelId ?: return@collect
                if (!allowed && !chatLetGo) {
                    chatLetGo = true
                    chatJob?.cancel()
                    chatJob = null
                    incoming.add(LetGo)
                } else if (allowed && chatLetGo) {
                    chatLetGo = false
                    collectChat(id, resumed = true)
                }
            }
        }
        // The stream is looked for at once, alongside the channel (it only needs the name): a stream card pressed
        // a moment ago has usually found it already (StreamPrefetch).
        resolveVideo()
        // Decide on ad blocking before the first playlist loads, so pre-roll ads are caught too. Until the channel
        // is known, its supported-channel entry is found by name, so the stream doesn't wait for that lookup.
        viewModelScope.launch {
            combine(
                settings.blockAds, settings.supportedChannels, settings.keepPlayingDuringAds,
                _state.map { it.user?.id }.distinctUntilChanged(),
            ) { block, supported, backup, channelId ->
                val support = if (channelId != null) channelId in supported else supported.values.any { it.equals(login, ignoreCase = true) }
                _supportMode.value = support
                (block && !support) to backup
            }.collect { (block, backup) ->
                wantBlock = block
                wantBackup = backup
                if (shown.value) adBlocker.setPolicy(login, block, backup)
                policyApplied.complete(Unit)
            }
        }
        loadJob = viewModelScope.launch { load() }
        // Closed in the media notification with the channel on screen: the player is empty then, and neither its play
        // button nor Reload could fill it again. Try again does.
        viewModelScope.launch {
            var mine = false
            nowPlaying.channel.collect { playing ->
                if (mine && playing == null && shown.value) {
                    _state.update { if (it.video is VideoState.Ready) it.copy(video = VideoState.Failed(AppTexts.get(R.string.player_closed))) else it }
                }
                mine = playing?.login == login
            }
        }
        viewModelScope.launch {
            chatPrefs.collect(feed::show)
        }
        viewModelScope.launch { chatFilters.rules.collect { feed.reducer.filters = it } }
        viewModelScope.launch {
            chatStatus.collect { if (it is ChatStatus.Reconnected) { delay(RECONNECTED_NOTE_MS); feed.settle() } }
        }
        // A Shared Chat channel's emotes arrived after its first messages: resolve those again (see RoomEmotes).
        viewModelScope.launch {
            emotes.rooms.loaded.collect {
                delay(RERESOLVE_DELAY_MS)
                feed.reresolve { emotes.rooms.resolve(it, fallbackRoom = _state.value.user?.id) }
            }
        }
        viewModelScope.launch { incoming.batches(FLUSH_MS, ::flush) }
        addCloseable { flush(waitMs = 0) } // what still waits belongs in the phone's log
    }

    private suspend fun load() {
        val user = catching {
            directory.user(login) // retries a few times itself
        }.orElse { e ->
            system(AppTexts.get(R.string.line_not_loaded, login, e.message.orEmpty()), important = true)
            // The stream may well play (it was looked for separately): then only chat is missing.
            _state.update { if (it.video is VideoState.Ready) it else it.copy(video = VideoState.Failed(e.message ?: AppTexts.get(R.string.reason_error))) }
            // The stream may play all along, without a Try again anywhere: chat comes once Twitch can be asked.
            directory.userOnceReachable(login).also { if (it != null && _state.value.video is VideoState.Failed) resolveVideo() }
        }
        if (user == null) {
            _state.update { it.copy(notFound = true, video = VideoState.Failed(AppTexts.get(R.string.no_channel_called, login))) }
            return
        }
        _state.update { it.copy(user = user) }
        // The streamer is in the @ suggestions from the start, but without a user ID until they chat: give it now, so
        // their suggestion has an avatar like everyone else's.
        chatters.seen(user.login, user.displayName, 0L, user.id)
        emotes.start(viewModelScope, user.id) { system(it, important = true) }
        startChat(user.id)
        viewModelScope.launch { loadBadges(user) }
        viewModelScope.launch { loadCheers(user) }
        viewModelScope.launch { refreshStreamInfo(user) }
    }

    /** The retry button: reload the channel too if that failed, and the stream. */
    fun retry() {
        // Not while a lookup is still under way (it asks a few times): two of them would each join chat, start the
        // emotes and keep their own stream info loop going.
        if (_state.value.user == null && !_state.value.notFound && loadJob?.isActive != true) loadJob = viewModelScope.launch { load() }
        if (!_state.value.notFound) resolveVideo()
    }

    fun resolveVideo() {
        videoJob?.cancel()
        videoJob = viewModelScope.launch {
            _state.update { it.copy(video = VideoState.Loading) }
            val video = try {
                val url = resolveStream().masterPlaylistUrl
                policyApplied.await()
                VideoState.Ready(url)
            } catch (e: CancellationException) {
                throw e
            } catch (_: PlaybackException.Offline) {
                VideoState.Offline
            } catch (_: PlaybackException.IntegrityRequired) {
                DebugLog.warn("playback", "Twitch asks for an integrity check to play this channel: offering twitch.tv")
                VideoState.NeedsTwitch(login)
            } catch (e: Exception) {
                VideoState.Failed(playbackFailure(e))
            }
            // "No channel called X" from the lookup says more than the stream's own failure.
            _state.update { if (it.notFound) it else it.copy(video = video) }
        }
    }

    /** Whether the stream found last plays without ads (null: it doesn't), once one was found ([adFreeKnown]). */
    private var adFree: AdFreeReason? = null
    private var adFreeKnown = false
    /** What was said about how the stream found last plays; null: none was found yet. */
    private var streamNotes: Set<String>? = null

    /** Ad-free with the twitch.tv login if Twitch says so, else through the user's proxy, else from Twitch (StreamSource). */
    private suspend fun resolveStream(): LivePlayback {
        webLogin.awaitLoaded()
        val resolved = streamPrefetch.resolve(login)
        notesToTell(resolved.notes, streamNotes, chatPrefs.first().joinNotes, focus.first()).forEach { system(it.text, it.important, it.action) }
        streamNotes = resolved.notes.mapTo(HashSet()) { it.text }
        adFree = resolved.adFree
        adFreeKnown = true
        adBlocker.setAdFree(login, resolved.adFree)
        return resolved.playback
    }

    private suspend fun refreshStreamInfo(user: User) {
        // Title, category and viewers are only read by the screen: no asking every minute for a channel that is
        // under another screen in the back stack, or while the app is in the background.
        val watched = combine(shown, ProcessLifecycleOwner.get().lifecycle.currentStateFlow) { onScreen, life ->
            onScreen && life.isAtLeast(Lifecycle.State.STARTED)
        }
        while (true) {
            watched.first { it }
            runCatching { directory.stream(user) }
                .onSuccess { s -> _state.update { it.copy(stream = s?.withLiveViewers()) } }
            delay(60_000)
        }
    }

    private fun Stream.withLiveViewers(): Stream =
        liveViewers?.takeIf { System.currentTimeMillis() - it.second < LIVE_VIEWERS_FRESH_MS }?.let { copy(viewerCount = it.first) } ?: this

    fun onLiveViewers(count: Int) {
        liveViewers = count to System.currentTimeMillis()
        _state.update { s -> s.copy(stream = s.stream?.copy(viewerCount = count)) }
    }

    /** Twitch said the stream ended and the player has played out what it had (ui/live): show it as offline. */
    fun onStreamEnded() = _state.update { it.copy(video = VideoState.Offline) }

    private suspend fun loadBadges(user: User) {
        val sets = runCatching { directory.badges(user) }.getOrDefault(emptyList()) // channel's own override global ones
        _badges.value = sets.pictures()
        emotePrefetcher.prefetch(channelEmotes = emptyList(), badgeUrls = _badges.value.values)
    }

    /** The channel's cheers for chat to draw as images (Cheers); without them cheers stay text. */
    private suspend fun loadCheers(user: User) {
        runCatching { directory.cheermotes(user) }
            .onSuccess { Cheers.put(user.id, it) }
            .onFailure { DebugLog.warn("chat", "Cheers not available: ${it.javaClass.simpleName}") }
    }

    /** Messages from before the channel opened, for [flush] to put above the live ones. */
    private class History(
        val lines: List<ChatLine.Message>,
        val sources: Set<PastChat.Source>,
        val failed: Boolean,
        val notices: List<ChatEvent.Notice>,
    )

    /** Chat was closed in the background, for [flush] to note after the messages that came before. */
    private object LetGo

    /** A page of older chat, for [flush] to put at the very top. */
    private class Earlier(val lines: List<ChatLine.Message>, val notices: List<ChatEvent.Notice>, val page: EarlierChat)

    /** Loads the next page of chat from before the oldest message shown (the phone's log, then a log service). */
    fun loadEarlier() {
        val channelId = chatChannelId ?: return
        if (_earlier.value == EarlierState.Loading || _earlier.value == EarlierState.Done) return
        _earlier.value = EarlierState.Loading
        val before = lines.mapNotNull { (it as? ChatLine.Message)?.message?.timestampMillis }.minOrNull() ?: System.currentTimeMillis()
        val cursor = earlierCursor
        viewModelScope.launch(Dispatchers.Default) {
            val page = chatHistory.earlier(channelId, login, before, cursor)
            if (cursor === earlierCursor) incoming.add(Earlier(pastLines(page.messages), page.notices.map(::resolved), page))
        }
    }

    private fun pastLines(past: List<Pair<ChatMessage, Boolean>>): List<ChatLine.Message> =
        feed.pastLines(past) { (emotes.resolve(ChatEvent.Message(it)) as? ChatEvent.Message)?.message ?: it }

    private fun resolved(n: ChatEvent.Notice): ChatEvent.Notice = emotes.resolve(n) as? ChatEvent.Notice ?: n

    /** What of [past] and [notices] isn't shown yet (ChatFeed.freshWithNotices); notes all their chatters as seen. */
    private fun fresh(past: List<ChatLine.Message>, notices: List<ChatEvent.Notice>): List<ChatLine> {
        past.forEach { chatters.seen(it.message) }
        return feed.freshWithNotices(past, notices)
    }

    private fun insertEarlier(earlier: Earlier) {
        val fresh = fresh(earlier.lines, earlier.notices)
        lines.addAll(0, fresh)
        extraLines = (extraLines + fresh.size).coerceAtMost(MAX_EXTRA_LINES)
        _earlier.value = when {
            earlier.page.failed -> EarlierState.Failed
            earlier.page.done -> EarlierState.Done
            else -> EarlierState.Idle
        }
    }

    private fun loadHistory(channelId: String) {
        viewModelScope.launch(Dispatchers.Default) {
            keepLog = chatHistory.keepsLocal()
            val past = chatHistory.load(channelId, login)
            // A moderator's chat log goes back to before the channel was opened, with what was deleted.
            if (catching { modRoles.canModerate(channelId) }.orElse { false }) modHistory.recordPast(past.messages)
            if (past.messages.isEmpty() && !past.failed) return@launch
            // Give the channel's 7TV/BTTV/FFZ emotes a moment to load, so old messages show them too.
            withTimeoutOrNull(EMOTE_WAIT_MS) { emotes.index.first { it !== EmoteIndex.Empty } }
            incoming.add(
                History(
                    pastLines(past.messages), past.sources, past.failed,
                    past.notices.map(::resolved),
                ),
            )
        }
    }

    private suspend fun startChat(channelId: String) {
        chatJob?.cancel()
        earlierCursor = EarlierCursor()
        extraLines = 0
        _earlier.value = EarlierState.Idle
        feed.reducer.me = session.account?.login // before the history, whose mentions are marked with it
        loadHistory(channelId)
        if (chatPrefs.first().joinNotes) system(AppTexts.get(R.string.line_joining))
        chatChannelId = channelId
        viewModelScope.launch { moderates.value = catching { modRoles.canModerate(channelId) }.orElse { false } }
        // Out of sight for longer than the setting already: joined when the app is back (see init).
        chatLetGo = !backgroundChat.policy.connected.value
        if (!chatLetGo) collectChat(channelId)
    }

    private fun collectChat(channelId: String, resumed: Boolean = false) {
        chatJob?.cancel()
        // Logged in: EventSub as the user. Guest: Twitch's chat server as an anonymous reader. See ChatSource.
        val events = chatSource.events(channelId, login, resumed)
        chatJob = viewModelScope.launch(Dispatchers.Default) {
            events.collect {
                SharedChatPresence.sourceOf(it)?.let(_sharedSources::tryEmit)
                incoming.add(it.resolveEach(emotes::resolve))
                if (it == ChatEvent.Connected) launch { slowModes.observe(channelId, it) } else slowModes.observe(channelId, it)
            }
        }
    }

    /** "Show now" on the note that chat waits. */
    fun showChatNow() = chatDelays.showNow(login)

    private fun flush() = flush(chatWait.value)

    private fun flush(waitMs: Long) {
        if (incoming.isEmpty() && held.isEmpty) return
        val now = android.os.SystemClock.elapsedRealtime()
        val me = session.account?.userId
        val toLog = ArrayList<ChatMessage>()
        var logged = 0
        // In the order they came: a message is in the log before the deletion that is for it.
        fun log() {
            if (keepLog) chatLog.record(toLog.subList(logged, toLog.size).toList())
            logged = toLog.size
        }
        fun show(event: ChatEvent) {
            toLog += feed.apply(event)
            if (event is ChatEvent.Notice) noteRaid(event)
            if (keepLog && (event is ChatEvent.MessageDeleted || event is ChatEvent.UserCleared || event == ChatEvent.ChatCleared)) {
                log()
                logRemoval(event)
            }
            // What was removed while the connection was down (a cleared chat has no time there, so it can't be placed).
            if (keepLog && event is ChatEvent.Backfill) {
                log()
                event.events.forEach { if (it is ChatEvent.MessageDeleted || it is ChatEvent.UserCleared) logRemoval(it) }
            }
        }
        while (true) show(held.due(now, waitMs) ?: break)
        while (true) {
            when (val event = incoming.poll() ?: break) {
                is History -> insertHistory(event)
                is Earlier -> insertEarlier(event)
                is ChatLine.System -> lines += event
                LetGo -> feed.letGo()
                is ChatEvent -> if (!event.waitsForVideo(me) || !held.hold(event, now, waitMs)) show(event)
            }
        }
        if (!held.isEmpty && heldJob?.isActive != true) {
            heldJob = viewModelScope.launch {
                while (!held.isEmpty) {
                    delay(HELD_MS)
                    flush()
                }
            }
        }
        val keep = MAX_LINES + extraLines
        if (lines.size > keep + TRIM_STEP) lines.removeRange(0, lines.size - keep)
        toLog.forEach { chatters.seen(it) }
        log()
    }

    /** What moderators removed is kept as deleted in the phone's log too, so it doesn't come back as normal chat. */
    private fun logRemoval(event: ChatEvent) {
        val channelId = chatChannelId ?: return
        when (event) {
            is ChatEvent.MessageDeleted -> chatLog.markDeleted(event.messageId)
            is ChatEvent.UserCleared -> chatLog.markUserCleared(channelId, event.userId, event.atMillis)
            ChatEvent.ChatCleared -> chatLog.markChatCleared(channelId)
            else -> Unit
        }
    }

    /** Puts [history] above the live chat (minus anything already shown), with a divider line under it. */
    private fun insertHistory(history: History) {
        val fresh = fresh(history.lines, history.notices)
        val note = when {
            fresh.isEmpty() && history.failed -> AppTexts.get(R.string.line_earlier_failed)
            fresh.isEmpty() -> return
            history.sources == setOf(PastChat.Source.Phone) -> AppTexts.get(R.string.line_earlier_phone)
            else -> AppTexts.get(R.string.line_earlier)
        }
        lines.addAll(0, fresh + ChatLine.System("h:" + counter++, note))
    }

    /** Removes a card (sub, raid, ...) from chat for good. */
    fun dismissLine(key: String) = feed.reducer.dismiss(key)

    private fun system(text: String, important: Boolean = false, action: app.ultraviolet.playback.NoteAction? = null) {
        incoming.add(ChatLine.System("s:" + counter++, text, important, action))
    }

    fun setSupportMode(on: Boolean) {
        val user = _state.value.user ?: return
        viewModelScope.launch { settings.setSupported(user.id, user.login, on) }
    }

    /**
     * The screen is visible: its ad policy now applies to the (shared) player. Another channel screen further
     * down the back stack keeps its view model but must not change the policy until it is shown again.
     */
    fun onShown() {
        screens++
        shown.value = true
        // Coming back from the mini player to the same stream: it's still the same stream, keep its ad state.
        val sameStream = nowPlaying.channel.value?.login == login
        if (!sameStream) adBlocker.reset()
        adBlocker.setPolicy(login, wantBlock, wantBackup)
        // Back from another channel: the stream isn't looked for again, which would have told whether it is ad-free.
        if (!sameStream && adFreeKnown) adBlocker.setAdFree(login, adFree)
    }

    fun onHidden() {
        screens--
        shown.value = screens > 0
    }

    /** The channel screen started (or took back) this channel's stream. */
    fun playbackStarted() {
        val user = _state.value.user
        nowPlaying.started(PlayingChannel(login, user?.displayName ?: login, user?.profileImageUrl?.ifBlank { null }))
    }

    /** The raid to [login] is followed by itself: its stream starts lurking (or audio only) if this one plays so. */
    fun carryChoicesTo(login: String) = nowPlaying.carryChoices(from = this.login, to = login)

    fun toggleSaved() {
        val user = _state.value.user ?: return
        viewModelScope.launch { if (saved.value) savedChannels.remove(user.id) else savedChannels.save(user) }
    }

    fun setLurking(on: Boolean) = nowPlaying.setLurking(on)
    fun setAudioOnly(on: Boolean) = nowPlaying.setAudioOnly(on)
    fun setLowLatency(on: Boolean) = viewModelScope.launch { playbackSettings.setLowLatency(on) }
    fun setFocus(on: Boolean) = viewModelScope.launch { playbackSettings.setFocus(on) }
    fun setShowStats(on: Boolean) = viewModelScope.launch { playbackSettings.setShowStats(on) }
    fun setChatInLandscape(on: Boolean) = viewModelScope.launch { playbackSettings.setChatInLandscape(on) }
    fun saveVolume(volume: Float) = viewModelScope.launch { channelPlayback.chooseVolume(login, volume, playbackSettings) }

    /** A quality picked in the player's menu (null: Auto), kept for this channel on this kind of network. */
    fun saveQuality(quality: Int?) = viewModelScope.launch {
        if (channelPlayback.memory.value.on) channelPlayback.setQuality(login, connection.current().metered, quality)
    }
    fun refreshPlayback() = nowPlaying.send(PlayerCommand.Restart)

    /** Puts this channel into the multi-view, then [open]s it (or says it's full). */
    fun addToMultiView(open: () -> Unit) = viewModelScope.launch {
        if (multiStreams.add(login)) open() else system(AppTexts.get(R.string.multi_full), important = true)
    }
    fun jumpToLive() = nowPlaying.send(PlayerCommand.JumpToLive)

    /** The stream in [player] is over (left without the mini player, replaced by this channel's, or ended). */
    fun endPlayback(player: Player) {
        player.stop()
        player.clearMediaItems()
        nowPlaying.cleared()
    }

    fun replyTo(message: ChatMessage?) = _state.update { it.copy(replyTo = message) }

    /** Someone raided the user's own channel (not a Shared Chat partner's): remembered for Browse › Networking. */
    private fun noteRaid(notice: ChatEvent.Notice) {
        val me = session.account?.userId ?: return
        val info = notice.info
        if (notice.kind != "raid" || info.channelId != me || info.originChannelId != me || info.userId.isBlank() || info.userId == me) return
        viewModelScope.launch { runCatching { network.recordRaid(incoming = true, info.userId, info.login, info.displayName) } }
    }

    /** The user followed or unfollowed this channel in the app: follower emotes come or go. */
    fun onFollowChanged() = emotes.refreshTwitch()

    /** Chatters for [query] in the chat box, not the user themselves (main thread). */
    fun mentionSuggestions(query: MentionQuery): List<Chatter> {
        val me = session.account?.login?.lowercase()
        return suggestMentions(query.prefix, chatters.all.filter { it.login != me }, loose = query.asked)
    }

    /** Asked before a moderator command typed into the chat box does anything, and before a message goes out twice. */
    val commandQuestions = CommandQuestions()

    /** Sends [text]; returns false (and explains in chat) when it can't be sent, so the input keeps the text. */
    suspend fun send(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val me = session.account ?: return false
        val channel = _state.value.user ?: return false
        if (!isSaid(trimmed)) return deliver(trimmed, me.userId, channel, null)
        return sendGuard.send(channel.id, trimmed, _state.value.replyTo?.id, commandQuestions::ask) { deliver(trimmed, me.userId, channel, it) }
    }

    private suspend fun deliver(trimmed: String, myId: String, channel: User, attempt: SendGuard.Attempt?): Boolean {
        app.ultraviolet.chat.MeCommand.body(trimmed)?.let { body -> return sendMe(channel.login, body, myId) }
        if (ChatCommands.isCommand(trimmed)) {
            // Moderator commands (/ban, /timeout, /slow, ...) are API calls, not chat messages: see mod/ChatCommandRouter.
            val reply = commands.run(channel.id, channel.displayName, trimmed, commandQuestions::ask) ?: return false
            reply.cause?.let { attempt?.failed(it) }
            system(reply.text, important = !reply.ok, action = reply.action)
            if (reply.ok) sentMessages.add(trimmed)
            return reply.ok
        }
        val parent = _state.value.replyTo
        return catching {
            val result = withContext(Dispatchers.IO) { chat.send(channel.id, myId, trimmed, parent?.id) }
            if (result.isSent) {
                slowModes.sent(channel.id)
                sentMessages.add(trimmed)
                sentReply(parent, myId)
            } else {
                slowModes.refused(channel.id, "${result.dropReason?.code} ${result.dropText}")
                system(AppTexts.get(R.string.line_not_sent, result.dropText), important = true)
            }
            result.isSent
        }.orElse { e ->
            attempt?.failed(e)
            system(AppTexts.get(R.string.line_not_sent, e.message.orEmpty()), important = true)
            false
        }
    }

    /** /me [body]: sent over chat IRC, as a reply when one is open (see MeCommand). */
    private suspend fun sendMe(channelLogin: String, body: String, myId: String): Boolean {
        if (body.isEmpty()) {
            system(AppTexts.get(R.string.line_me_usage), important = true)
            return false
        }
        val parent = _state.value.replyTo
        val problem = meCommand.send(channelLogin, body, parent?.id)
        val channelId = _state.value.user?.id
        if (problem != null) {
            if (channelId != null) slowModes.refused(channelId, problem)
            system(AppTexts.get(R.string.line_not_sent, problem), important = true)
            return false
        }
        if (channelId != null) slowModes.sent(channelId)
        sentMessages.add("/me $body")
        sentReply(parent, myId)
        return true
    }

    /** A message went out, as an answer to [parent] if there is one: noted for Browse › Networking, and no longer replying. */
    private suspend fun sentReply(parent: ChatMessage?, myId: String) {
        parent?.takeIf { it.userId != myId }?.let { runCatching { network.recordReply(it.userId, it.login, it.displayName) } }
        replyTo(null)
    }

    private companion object {
        const val FLUSH_MS = 120L
        /** How often chat that waits for the video is looked at. */
        const val HELD_MS = 250L
        const val EMOTE_WAIT_MS = 2_500L
        /** Lines the chat keeps (a channel opens with up to 800 earlier ones), plus what was loaded on request. */
        const val MAX_LINES = 2_000
        const val MAX_EXTRA_LINES = 8_000
        const val TRIM_STEP = 100
        const val RECONNECTED_NOTE_MS = 3_000L
        const val RERESOLVE_DELAY_MS = 300L
        const val LIVE_VIEWERS_FRESH_MS = 2 * 60_000L
    }
}

/** Why a stream doesn't play, in the user's language as far as the app has the words. */
private fun playbackFailure(e: Exception): String = when (e) {
    is PlaybackException.NotFound -> AppTexts.get(R.string.no_channel_called, e.login)
    is PlaybackException.Forbidden -> AppTexts.get(R.string.reason_refused_playback, e.reason)
    is PlaybackException.ProxyFailed -> AppTexts.get(R.string.reason_proxy, e.reason)
    else -> e.message ?: AppTexts.get(R.string.reason_cant_play)
}
