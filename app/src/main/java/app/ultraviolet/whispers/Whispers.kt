package app.ultraviolet.whispers

import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ultraviolet.MainActivity
import app.ultraviolet.R
import app.ultraviolet.chat.SendGuard
import app.ultraviolet.ui.mod.ModQuestion
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.chat.notifyMessages
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionState
import app.ultraviolet.session.SessionStore
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.gql.GqlWhispers
import app.ultraviolet.twitch.gql.HistoryPage
import app.ultraviolet.twitch.gql.HistoryThread
import app.ultraviolet.twitch.gql.HistoryWhisper
import app.ultraviolet.twitch.gql.WhisperHistoryResult
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.WhisperEvents
import app.ultraviolet.twitch.helix.sendWhisper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The user's whispers: received ones from EventSub (`user.whisper.message`, while the app is open or something plays,
 * i.e. while its process runs anyway) and sent ones through Helix. The official API has no whisper history, so the
 * history twitch.tv shows in its inbox is read from Twitch's website API ([GqlWhispers], needs the twitch.tv web
 * login) when the whispers window opens, and merged in. The conversations are kept on the phone too ([FILE], per
 * account), the newest [MAX_CONVERSATIONS] with their last [MAX_MESSAGES] lines (older pages loaded on request stay
 * in memory only). A whisper for a conversation that isn't open on screen posts a notification.
 */
@Singleton
class Whispers @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val history: GqlWhispers,
    private val eventSub: EventSubClient,
    private val nowPlaying: NowPlaying,
    private val sendGuard: SendGuard,
    @AppScope private val scope: CoroutineScope,
) {
    @Serializable
    data class Line(
        val fromMe: Boolean,
        val text: String,
        val atMs: Long,
        /** Twitch's ID for a whisper read from its history; null for one seen live or sent from here. */
        val id: String? = null,
    )

    /** How reading Twitch's whisper history went. */
    sealed interface HistoryStatus {
        data object Idle : HistoryStatus
        data object Loading : HistoryStatus
        data object Loaded : HistoryStatus
        /** No twitch.tv web login: the history can't be read. */
        data object NeedsWebLogin : HistoryStatus
        /** The web login is for another account than the app's login. */
        data object OtherAccount : HistoryStatus
        data class Failed(val reason: String) : HistoryStatus
    }

    /** A conversation's older history: where the next older page starts, and whether one is being read. */
    data class Older(
        val cursor: String? = null,
        val loading: Boolean = false,
        val error: String? = null,
        /** An older page has been read: a later read of the newest page leaves [cursor] alone. */
        val pagedBack: Boolean = false,
    )

    @Serializable
    data class Conversation(
        val userId: String,
        val login: String,
        val displayName: String,
        val lines: List<Line> = emptyList(),
        val unread: Int = 0,
    ) {
        val lastAtMs: Long get() = lines.lastOrNull()?.atMs ?: 0L
    }

    @Serializable
    private data class Stored(
        val ownerId: String,
        val conversations: List<Conversation>,
        /** User ID → when that conversation was deleted here (epoch ms): Twitch's history up to then stays away. */
        val deleted: Map<String, Long> = emptyMap(),
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val file = SafeFile(File(context.filesDir, FILE))
    private var ownerId: String? = null
    /** See [Stored.deleted]. Changed on the main thread only. */
    @Volatile private var deleted: Map<String, Long> = emptyMap()
    /** The conversations on the phone have been read (MainActivity can pass a tapped notification before that). */
    private var loaded = false
    /** A notification's conversation tapped before [loaded]: opened once the conversations are read. */
    private var pendingOpen: String? = null

    private val _conversations = MutableStateFlow<List<Conversation>>(emptyList())
    /** Newest first. */
    val conversations: StateFlow<List<Conversation>> = _conversations.asStateFlow()
    val unread: kotlinx.coroutines.flow.Flow<Int> = conversations.map { c -> c.sumOf { it.unread } }.distinctUntilChanged()

    /** The conversation open on screen (its user ID): its whispers are read as they come. */
    @Volatile var openConversation: String? = null

    private val _ui = MutableStateFlow<String?>(null)
    /** The whispers window: null closed, "" the list, else a conversation's user ID. */
    val ui: StateFlow<String?> = _ui.asStateFlow()

    private val _historyStatus = MutableStateFlow<HistoryStatus>(HistoryStatus.Idle)
    /** Reading the conversation list from Twitch's history, for the whispers window. */
    val historyStatus: StateFlow<HistoryStatus> = _historyStatus.asStateFlow()

    private val _older = MutableStateFlow<Map<String, Older>>(emptyMap())
    /** Per conversation (user ID) read from Twitch's history: its older page, if there is one. */
    val older: StateFlow<Map<String, Older>> = _older.asStateFlow()

    /** When the conversation list was last read from Twitch, and the conversations read in full since then. */
    @Volatile private var historyAtMs = 0L
    // Added on the main thread, removed again from the app scope's threads when a read fails.
    private val conversationsRead: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun openList() {
        _ui.value = ""
        refreshHistory()
    }
    fun close() { _ui.value = null }

    /** Opens the conversation with this user (a new one if there is none yet). */
    fun openWith(userId: String, login: String, displayName: String) {
        _conversations.update { list ->
            if (list.any { it.userId == userId }) list else listOf(Conversation(userId, login, displayName)) + list
        }
        _ui.value = userId
        readConversation(userId)
    }

    /** Reads the conversation list (with each one's newest whispers) from Twitch, at most once a minute. */
    fun refreshHistory(force: Boolean = false) {
        val me = session.account?.userId ?: return
        val now = System.currentTimeMillis()
        if (_historyStatus.value == HistoryStatus.Loading || (!force && now - historyAtMs < HISTORY_EVERY_MS)) return
        historyAtMs = now
        _historyStatus.value = HistoryStatus.Loading
        scope.launch {
            val result = history.threads(count = HISTORY_THREADS, perThread = HISTORY_PER_THREAD)
            withContext(Dispatchers.Main) {
                // The account changed meanwhile: the answer belongs to the one before (load() reset the rest).
                if (ownerId != me) return@withContext
                _historyStatus.value = status(me, result) {
                    mergeThreads(it)
                    HistoryStatus.Loaded
                }
                if (_historyStatus.value !is HistoryStatus.Loaded) historyAtMs = 0L
            }
        }
    }

    /** Reads the newest page of one conversation from Twitch, once per app run. */
    private fun readConversation(userId: String) {
        val me = session.account?.userId ?: return
        if (!conversationsRead.add(userId)) return
        scope.launch {
            val result = history.messages(me, userId, cursor = null, count = HISTORY_PAGE)
            if (result is WhisperHistoryResult.Ok && result.viewerId == me) {
                withContext(Dispatchers.Main) { if (ownerId == me) mergePage(userId, result.value, olderPage = false) }
            } else {
                conversationsRead.remove(userId)
            }
        }
    }

    /** Reads the next older page of the conversation with [userId] (see [older]). */
    fun loadOlder(userId: String) {
        val me = session.account?.userId ?: return
        val state = _older.value[userId] ?: return
        val cursor = state.cursor ?: return
        if (state.loading) return
        _older.update { it + (userId to state.copy(loading = true, error = null)) }
        scope.launch {
            val result = history.messages(me, userId, cursor = cursor, count = HISTORY_PAGE)
            withContext(Dispatchers.Main) {
                if (ownerId != me) return@withContext // another account by now
                when (val s = status(me, result) { HistoryStatus.Loaded }) {
                    HistoryStatus.Loaded -> mergePage(userId, (result as WhisperHistoryResult.Ok).value, olderPage = true)
                    else -> _older.update { it + (userId to state.copy(loading = false, error = describe(s))) }
                }
            }
        }
    }

    private inline fun <T> status(me: String, result: WhisperHistoryResult<T>, ok: (T) -> HistoryStatus): HistoryStatus = when (result) {
        is WhisperHistoryResult.Ok -> if (result.viewerId == me) ok(result.value) else HistoryStatus.OtherAccount
        WhisperHistoryResult.NoWebLogin, WhisperHistoryResult.WebLoginRejected -> HistoryStatus.NeedsWebLogin
        WhisperHistoryResult.NeedsIntegrity -> HistoryStatus.Failed(context.getString(R.string.whispers_history_integrity))
        is WhisperHistoryResult.Failed -> {
            DebugLog.warn("whispers", "Whisper history not read (${DebugLog.reason(result.reason)})")
            HistoryStatus.Failed(result.reason)
        }
    }

    private fun describe(s: HistoryStatus): String = when (s) {
        HistoryStatus.NeedsWebLogin -> context.getString(R.string.whispers_history_web_login)
        is HistoryStatus.OtherAccount -> context.getString(R.string.whispers_history_other_account)
        is HistoryStatus.Failed -> s.reason
        else -> ""
    }

    private fun mergeThreads(read: List<HistoryThread>) {
        // A conversation deleted here only comes back with what was written since.
        val threads = read.mapNotNull { t -> deleted[t.otherId]?.let { sinceDeleted(t, it) } ?: t.takeIf { t.otherId !in deleted } }
        _conversations.update { list ->
            val byId = list.associateBy { it.userId }.toMutableMap()
            for (t in threads) {
                val old = byId[t.otherId]
                byId[t.otherId] = (old ?: Conversation(t.otherId, t.otherLogin, t.otherName)).let {
                    it.copy(
                        login = t.otherLogin.ifBlank { it.login },
                        displayName = t.otherName.ifBlank { it.displayName },
                        lines = mergeLines(it.lines, t.whispers.map { w -> w.toLine(t.otherId) }),
                    )
                }
            }
            byId.values.sortedByDescending { if (it.lines.isEmpty()) Long.MAX_VALUE else it.lastAtMs }.take(MAX_CONVERSATIONS)
        }
        // Only the first read of a conversation sets where its older page starts.
        _older.update { known -> known + threads.filter { it.otherId !in known }.associate { it.otherId to Older(it.olderCursor) } }
        save()
    }

    private fun mergePage(userId: String, page: HistoryPage, olderPage: Boolean) {
        if (_conversations.value.none { it.userId == userId }) return
        val at = deleted[userId] ?: 0L
        val whispers = page.whispers.filter { it.sentAtMs > at }
        // Reached what was deleted here: nothing older to show.
        val cursor = page.olderCursor.takeIf { whispers.size == page.whispers.size }
        _conversations.update { list ->
            list.map { if (it.userId == userId) it.copy(lines = mergeLines(it.lines, whispers.map { w -> w.toLine(userId) })) else it }
        }
        // The newest page leaves the cursor alone once older pages have been read (paging goes on from there).
        _older.update { known ->
            if (!olderPage && known[userId]?.pagedBack == true) known
            else known + (userId to Older(cursor, pagedBack = olderPage))
        }
        save()
    }

    private fun HistoryWhisper.toLine(otherId: String) = Line(fromMe = fromId != otherId, text = text, atMs = sentAtMs, id = id)

    /** From UltravioletApp.onCreate. */
    fun start() {
        scope.launch(Dispatchers.Main) {
            combine(
                session.state,
                ProcessLifecycleOwner.get().lifecycle.currentStateFlow,
                nowPlaying.channel,
            ) { state, life, playing ->
                val me = (state as? SessionState.LoggedIn)?.account?.userId
                me?.takeIf { life.isAtLeast(Lifecycle.State.STARTED) || playing != null }
            }.distinctUntilChanged().collectLatest { me ->
                val account = (session.state.value as? SessionState.LoggedIn)?.account?.userId
                if (account != ownerId) load(account)
                me ?: return@collectLatest
                eventSub.subscribe(listOf(WhisperEvents.spec(me))).collect { e ->
                    when (e) {
                        is EventSubEvent.Notification -> WhisperEvents.parse(e.message.event)?.let { received(it) }
                        is EventSubEvent.Failed -> DebugLog.warn("whispers", "Couldn't listen for whispers")
                        else -> Unit
                    }
                }
            }
        }
    }

    /** How sending a whisper went. */
    sealed interface SendResult {
        data object Sent : SendResult
        /** The user didn't want to send the same whisper again. */
        data object Kept : SendResult
        data class Failed(val reason: String) : SendResult
    }

    /** Sends [text] to [userId]; [ask] comes first when it is the same whisper again (SendGuard). */
    suspend fun send(userId: String, text: String, ask: suspend (ModQuestion) -> Boolean): SendResult {
        val me = session.account?.userId ?: return SendResult.Failed(context.getString(R.string.whispers_not_logged_in))
        var problem: String? = null
        val sent = sendGuard.send("whisper:$userId", text, null, ask) { attempt ->
            problem = deliver(me, userId, text, attempt)
            problem == null
        }
        return problem?.let { SendResult.Failed(it) } ?: if (sent) SendResult.Sent else SendResult.Kept
    }

    /** Null when sent, else Twitch's reason. */
    private suspend fun deliver(me: String, userId: String, text: String, attempt: SendGuard.Attempt): String? {
        val result = catching { helix.sendWhisper(me, userId, text) }
        result.exceptionOrNull()?.let { e ->
            attempt.failed(e)
            DebugLog.warn("whispers", "Whisper not sent (${e.javaClass.simpleName})")
            return e.message?.substringAfter(": ", "")?.ifBlank { null } ?: context.getString(R.string.whispers_send_failed)
        }
        add(userId, null, null, Line(fromMe = true, text = text, atMs = System.currentTimeMillis()), unread = false)
        return null
    }

    fun markRead(userId: String) {
        if (_conversations.value.none { it.userId == userId && it.unread > 0 }) return
        _conversations.update { list -> list.map { if (it.userId == userId) it.copy(unread = 0) else it } }
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_TAG, userId.hashCode())
        save()
    }

    fun delete(userId: String) {
        // Up to its newest whisper at least: Twitch's clock may be ahead of the phone's.
        val newest = _conversations.value.firstOrNull { it.userId == userId }?.lastAtMs ?: 0L
        deleted = deleted + (userId to maxOf(System.currentTimeMillis(), newest))
        _older.update { it - userId }
        _conversations.update { list -> list.filterNot { it.userId == userId } }
        save()
    }

    private fun received(w: app.ultraviolet.twitch.helix.Whisper) {
        val reading = openConversation == w.fromId && appOnScreen()
        add(w.fromId, w.fromLogin, w.fromName, Line(fromMe = false, text = w.text, atMs = System.currentTimeMillis()), unread = !reading)
        if (!reading) notify(w.fromId)
    }

    private fun add(userId: String, login: String?, name: String?, line: Line, unread: Boolean) {
        _conversations.update { list ->
            val old = list.firstOrNull { it.userId == userId }
            val c = (old ?: Conversation(userId, login.orEmpty(), name ?: login.orEmpty())).let {
                it.copy(
                    login = login?.ifBlank { null } ?: it.login,
                    displayName = name?.ifBlank { null } ?: it.displayName,
                    lines = it.lines + line,
                    unread = if (unread) it.unread + 1 else it.unread,
                )
            }
            (listOf(c) + list.filterNot { it.userId == userId }).take(MAX_CONVERSATIONS)
        }
        save()
    }

    private fun notify(userId: String) {
        if (!app.ultraviolet.notify.canPostNotifications(context)) return
        val c = _conversations.value.firstOrNull { it.userId == userId } ?: return
        notifyMessages(
            context, CHANNEL_ID, R.string.whispers_channel, NOTIFICATION_TAG, userId.hashCode(),
            title = context.getString(R.string.whispers_from, c.displayName),
            lines = c.lines.takeLast(c.unread.coerceIn(1, 5)).filterNot { it.fromMe }.map { it.text },
            count = c.unread,
            open = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN).putExtra(EXTRA_USER_ID, userId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    /** A notification was tapped: MainActivity passes its intent here. */
    fun handle(intent: Intent?) {
        if (intent?.action != ACTION_OPEN) return
        val id = intent.getStringExtra(EXTRA_USER_ID) ?: return
        // A cold start from the notification: the conversations aren't read yet; open this one once they are.
        if (!loaded) pendingOpen = id
        open(id)
    }

    private fun open(userId: String) {
        val c = _conversations.value.firstOrNull { it.userId == userId }
        if (c != null) openWith(c.userId, c.login, c.displayName) else openList()
    }

    /**
     * Logging out: this account's conversations go from the phone, with their notifications (Twitch keeps its own
     * history of them). Which ones were deleted here stays known, so a later login doesn't bring those back.
     */
    suspend fun clearAccountData() = withContext(Dispatchers.Main) {
        val shade = NotificationManagerCompat.from(context)
        _conversations.value.forEach { shade.cancel(NOTIFICATION_TAG, it.userId.hashCode()) }
        _ui.value = null
        _conversations.value = emptyList()
        val owner = ownerId
        val gone = deleted
        ownerId = null
        withContext(writes) { // after the saves still waiting
            runCatching {
                // Nobody's while its login had ended by itself: the file still has that account's conversations then.
                val left = if (owner != null) Stored(owner, emptyList(), gone) else stored()?.copy(conversations = emptyList())
                if (left == null) file.delete() else file.write(json.encodeToString(Stored.serializer(), left), keepPrevious = false)
            }.onFailure { file.delete() }
        }
        Unit
    }

    private fun stored(): Stored? = file.readOrSetAside { json.decodeFromString(Stored.serializer(), it) }

    private suspend fun load(account: String?) {
        // Nobody's until read: a save in between would write the last account's conversations as this one's.
        ownerId = null
        val stored = withContext(writes) { stored() }
        val mine = stored?.takeIf { account != null && it.ownerId == account }
        _conversations.value = mine?.conversations.orEmpty()
        deleted = mine?.deleted.orEmpty()
        ownerId = account
        _older.value = emptyMap()
        conversationsRead.clear()
        historyAtMs = 0L
        _historyStatus.value = HistoryStatus.Idle
        if (account == null) return
        loaded = true
        pendingOpen?.let { id ->
            pendingOpen = null
            // Still on the list that opened meanwhile: go on to the conversation tapped.
            if (_ui.value == "") open(id)
        }
    }

    private fun save() {
        val owner = ownerId ?: return
        val snapshot = Stored(owner, _conversations.value.map { it.copy(lines = it.lines.takeLast(MAX_MESSAGES)) }, deleted)
        // One write at a time, in order.
        scope.launch(writes) {
            runCatching { file.write(json.encodeToString(Stored.serializer(), snapshot)) }
                .onFailure { DebugLog.warn("whispers", "Whispers not saved (${it.javaClass.simpleName})") }
        }
    }

    private val writes = Dispatchers.IO.limitedParallelism(1)

    companion object {
        private const val FILE = "whispers.json"
        private const val CHANNEL_ID = "whispers"
        private const val NOTIFICATION_TAG = "whisper"
        const val ACTION_OPEN = "app.ultraviolet.OPEN_WHISPER"
        const val EXTRA_USER_ID = "user_id"
        private const val MAX_CONVERSATIONS = 100
        private const val MAX_MESSAGES = 500
        private const val HISTORY_THREADS = 50
        private const val HISTORY_PER_THREAD = 20
        private const val HISTORY_PAGE = 100
        private const val HISTORY_EVERY_MS = 60_000L

        /**
         * [local] with the whispers [fromTwitch] read from Twitch's history, in time order. A line already there by
         * Twitch's ID is kept once; a line seen live or sent from here (no ID) is dropped when Twitch has the same
         * text from the same side within [SAME_WHISPER_MS] (the clocks differ a little).
         */
        internal fun mergeLines(local: List<Line>, fromTwitch: List<Line>): List<Line> {
            if (fromTwitch.isEmpty()) return local
            val ids = fromTwitch.mapNotNull { it.id }.toSet()
            val kept = local.filter { l ->
                if (l.id != null) l.id !in ids
                else fromTwitch.none { t -> t.fromMe == l.fromMe && t.text == l.text && kotlin.math.abs(t.atMs - l.atMs) <= SAME_WHISPER_MS }
            }
            return (kept + fromTwitch).sortedBy { it.atMs }
        }

        /** [thread] with only what was written after it was deleted here at [atMs]; null: nothing was. */
        internal fun sinceDeleted(thread: HistoryThread, atMs: Long): HistoryThread? {
            val (new, old) = thread.whispers.partition { it.sentAtMs > atMs }
            return when {
                new.isEmpty() -> null
                old.isEmpty() -> thread
                else -> thread.copy(whispers = new, olderCursor = null)
            }
        }

        private const val SAME_WHISPER_MS = 5 * 60_000L
    }
}
