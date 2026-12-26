package app.ultraviolet.ui.channel

import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.R
import app.ultraviolet.language.AppTexts
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.SharedChatSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The chat connection as the little indicator over the chat shows it. */
sealed interface ChatStatus {
    data object Connecting : ChatStatus
    data object Connected : ChatStatus
    data class Reconnecting(val reason: String) : ChatStatus
    /** Back after a drop; [filled] messages from the gap were put in. Shown briefly, then [Connected]. */
    data class Reconnected(val filled: Int) : ChatStatus
}

/**
 * A chat's lines ([ChatReducer]) plus the state of its connection(s), for the channel screen and the multi-view.
 * Runs on the main thread like the reducer. [system] adds one of the app's own lines (text, important).
 */
class ChatFeed(private val lines: MutableList<ChatLine>, private val system: (String, Boolean) -> Unit) {
    val reducer = ChatReducer(lines)
    /** Which of the app's own lines there are (Settings › Chat); problems always show. */
    var joinNotes = false
    var connectionNotes = true
    var roomNotes = true

    /** Goes by [prefs] from now on; lines already there stay. */
    fun show(prefs: ChatDisplayPrefs) {
        reducer.stackRedemptions = prefs.stackRedemptions
        reducer.eventCards = prefs.eventCards
        reducer.hiddenGroups = prefs.hiddenEventGroups
        reducer.redemptionLines = prefs.redemptionLines
        joinNotes = prefs.joinNotes
        connectionNotes = prefs.connectionNotes
        roomNotes = prefs.roomNotes
    }

    private val rooms = HashMap<String?, ChatStatus>()
    /** The rooms' Shared Chat sessions, as far as they were told. */
    private val shared = HashMap<String?, SharedChatSession?>()
    private val _status = MutableStateFlow<ChatStatus>(ChatStatus.Connecting)
    /** The worst of all rooms: reconnecting if any is. */
    val status: StateFlow<ChatStatus> = _status.asStateFlow()

    /** Applies [event] of [roomId] (null with a single room); returns the messages to keep in the phone's log. */
    fun apply(event: ChatEvent, roomId: String? = null): List<ChatMessage> {
        when (event) {
            ChatEvent.Connected -> when (rooms[roomId]) {
                is ChatStatus.Reconnecting -> {
                    set(roomId, ChatStatus.Reconnected(0))
                    if (connectionNotes) system(AppTexts.get(R.string.line_reconnected), false)
                }
                ChatStatus.Connected, is ChatStatus.Reconnected -> Unit
                else -> {
                    set(roomId, ChatStatus.Connected)
                    if (joinNotes) system(AppTexts.get(R.string.line_connected), false)
                }
            }
            is ChatEvent.Reconnecting -> if (rooms[roomId] !is ChatStatus.Reconnecting) {
                set(roomId, ChatStatus.Reconnecting(event.reason))
                if (connectionNotes) system(AppTexts.get(R.string.line_disconnected, event.reason), true)
            }
            is ChatEvent.Problem -> system(event.text, true)
            // The chat's modes; without them it is about a message of the user's own.
            is ChatEvent.Info -> if (roomNotes || event.slowSeconds == null) system(event.text, false)
            ChatEvent.ChatCleared -> if (roomNotes) system(AppTexts.get(R.string.line_cleared), false)
            is ChatEvent.SharedChatChanged -> {
                SharedChatSession.changeText(shared[roomId], event.session)?.let { if (roomNotes) system(it, false) }
                shared[roomId] = event.session
            }
            else -> Unit
        }
        val added = reducer.apply(event, roomId)
        if (event is ChatEvent.Backfill) {
            val filled = added.size
            if (filled > 0 && connectionNotes) system(AppTexts.count(R.plurals.line_filled_in, filled, filled), false)
            if (rooms[roomId] is ChatStatus.Reconnected) set(roomId, ChatStatus.Reconnected(filled))
        }
        return added
    }

    /** The app closed the connection itself (too long out of sight): coming back counts as after a drop. */
    fun letGo(roomId: String? = null) {
        set(roomId, ChatStatus.Reconnecting(AppTexts.get(R.string.line_in_background)))
        if (connectionNotes) system(AppTexts.get(R.string.line_disconnected_background), false)
    }

    /** [past] chat (message, deleted) as lines: filtered, highlighted and with its emotes ([resolve]), as live chat is. */
    fun pastLines(past: List<Pair<ChatMessage, Boolean>>, resolve: (ChatMessage) -> ChatMessage): List<ChatLine.Message> {
        val filters = reducer.filters
        return past.filterNot { (message, _) -> filters.hides(message) }.map { (message, deleted) ->
            val resolved = resolve(message)
            ChatLine.Message(resolved, deleted, reducer.mentions(resolved), historical = true)
        }
    }

    /** The lines of [past] that aren't shown yet, for the caller to put in; notes them as shown. */
    fun fresh(past: List<ChatLine.Message>): List<ChatLine.Message> {
        val shown = HashSet<String>()
        for (line in lines) when (line) {
            is ChatLine.Message -> {
                shown += line.message.id
                line.stacked.forEach { shown += it.id }
            }
            is ChatEventLine -> line.userMessage?.let { shown += it.id }
            else -> Unit
        }
        return past.filter { it.message.id !in shown }.also { new -> reducer.noteShown(new.map { it.message.id }) }
    }

    /**
     * [past] messages and the [notices] (subs, raids, ...) from the same time as one block in time order, without what
     * is shown already. With event cards a notice's message is in its card only.
     */
    fun freshWithNotices(past: List<ChatLine.Message>, notices: List<ChatEvent.Notice>): List<ChatLine> {
        val messages = fresh(past)
        val cards = reducer.pastNotices(notices, past.filter { it.deleted }.mapTo(HashSet()) { it.message.id })
        if (cards.isEmpty()) return messages
        val inCards = cards.mapNotNullTo(HashSet()) { line -> (line as? ChatEventLine)?.userMessage?.id }
        // Stable: a notice's sentence stays before the message sent with it.
        return (cards + messages.filter { it.message.id !in inCards }).sortedBy { it.sentAtMillis ?: 0L }
    }

    /**
     * Runs every message line through [resolve] again (a room's 7TV/BTTV/FFZ emotes finished loading after its first
     * messages arrived); only lines that change are replaced.
     */
    fun reresolve(resolve: (ChatMessage) -> ChatMessage) {
        for (i in lines.indices) {
            when (val line = lines[i]) {
                is ChatLine.Message -> {
                    val m = resolve(line.message)
                    if (m !== line.message) lines[i] = line.copy(message = m)
                }
                is ChatEventLine -> {
                    val m = line.userMessage ?: continue
                    val r = resolve(m)
                    if (r !== m) lines[i] = line.copy(userMessage = r)
                }
                else -> Unit
            }
        }
    }

    /** The "Reconnected" note has been shown long enough. */
    fun settle() {
        rooms.entries.filter { it.value is ChatStatus.Reconnected }.forEach { it.setValue(ChatStatus.Connected) }
        publish()
    }

    private fun set(roomId: String?, status: ChatStatus) {
        rooms[roomId] = status
        publish()
    }

    private fun publish() {
        val all = rooms.values
        _status.value = all.firstOrNull { it is ChatStatus.Reconnecting }
            ?: all.firstOrNull { it is ChatStatus.Reconnected }
            ?: if (all.isEmpty()) ChatStatus.Connecting else ChatStatus.Connected
    }
}

/** Text to put into the chat box (a mention): ChatInput takes them in order. */
class ChatInserts {
    private val _texts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val texts: SharedFlow<String> = _texts

    fun insert(text: String) {
        _texts.tryEmit(text)
    }
}

/** [this] with [resolve] applied to it, or to each event of a [ChatEvent.Backfill]. */
fun ChatEvent.resolveEach(resolve: (ChatEvent) -> ChatEvent): ChatEvent =
    if (this is ChatEvent.Backfill) ChatEvent.Backfill(events.map(resolve)) else resolve(this)
