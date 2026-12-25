package app.ultraviolet.twitch.chat

import app.ultraviolet.twitch.live.LiveConnection
import app.ultraviolet.twitch.live.Reconnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.time.Instant
import kotlin.random.Random

/**
 * Reading chat without an account (guest mode), over Twitch's chat WebSocket (IRC) as an anonymous "justinfan"
 * user, which Twitch allows for reading. Sending needs a login and goes through Helix instead.
 *
 * One connection serves every channel being read (the channel screen and each multi-view chat): channels are
 * JOINed and PARTed on it as their flows are collected and cancelled. It reconnects by itself with backoff
 * (and at once when [reconnectNow] says the network is back), re-joins every channel and tells each flow with
 * [ChatEvent.Reconnecting] / [ChatEvent.Connected].
 */
class AnonymousChat(
    private val http: OkHttpClient,
    private val url: String = "wss://irc-ws.chat.twitch.tv:443",
    private val random: Random = Random.Default,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** Silence longer than this (Twitch PINGs about every 5 minutes) makes the app PING; no answer means a dead socket. */
    private val idleMs: Long = 5 * 60_000L + 30_000L,
    private val pongWaitMs: Long = 15_000L,
    private val backoffMs: LongArray = longArrayOf(1_000, 2_000, 5_000, 10_000, 30_000),
) : LiveConnection {
    private val lock = Any()
    /** Channel login -> number of flows reading it. */
    private val rooms = HashMap<String, Int>()
    /** Channel login -> number of those flows that want whole messages ([events]); the rest want [extras]. */
    private val messageReaders = HashMap<String, Int>()
    /** Channels Twitch confirmed on the current connection; it says so once, also when several flows read a channel. */
    private val confirmed = HashSet<String>()
    private var connection: Job? = null
    @Volatile private var socket: WebSocket? = null
    /** (channel, event); a null channel goes to every flow. */
    private val events = MutableSharedFlow<Pair<String?, ChatEvent>>(extraBufferCapacity = 2048)
    private val reconnect = Reconnector(backoffMs)

    /** Live chat of [login]. Collect to stay connected (it reconnects by itself); cancel to leave. */
    fun events(login: String): Flow<ChatEvent> = read(login.lowercase(), messages = true)

    /**
     * What only IRC says about [login]'s chat, for chat that comes from elsewhere (EventSub lacks it): Twitch's
     * first-time / returning chatter flags, and for how long someone was timed out. While nobody reads the room's
     * messages, they aren't worked out at all.
     */
    fun extras(login: String): Flow<ChatEvent> = read(login.lowercase(), messages = false).mapNotNull { e ->
        when (e) {
            is ChatEvent.MessageFlags, is ChatEvent.UserCleared -> e
            is ChatEvent.Message -> e.message.takeIf { it.id.isNotEmpty() && (it.firstMessage || it.returningChatter) }
                ?.let { ChatEvent.MessageFlags(it.id, it.firstMessage, it.returningChatter) }
            else -> null
        }
    }

    private fun read(channel: String, messages: Boolean): Flow<ChatEvent> = channelFlow {
        // Goes into a chat command as it is: a name with a line break in it would be a command of its own.
        if (!IrcNames.isChannel(channel)) awaitCancellation()
        launch(start = CoroutineStart.UNDISPATCHED) {
            events.collect { (room, event) -> if (room == null || room == channel) send(event) }
        }
        // Joined for another flow already (a chat's flags are read here too): Twitch won't confirm it again.
        val there = join(channel, messages)
        try {
            if (there) send(ChatEvent.Connected)
            awaitCancellation()
        } finally {
            leave(channel, messages)
        }
    }

    /** Whether anyone reads [room]'s messages (and not only their flags). */
    private fun wantsMessages(room: String): Boolean = synchronized(lock) { (messageReaders[room] ?: 0) > 0 }

    /** The channels being read right now (for tests and diagnostics). */
    val joined: Set<String> get() = synchronized(lock) { rooms.keys.toSet() }

    /** The network came back: skip the rest of the backoff and reconnect now. */
    override fun reconnectNow() {
        reconnect.wakeNow()
    }

    /** The network went away: drop the socket at once (instead of waiting for the idle timeout). */
    override fun connectionLost() {
        socket?.cancel()
    }

    /** Whether [channel] is joined and confirmed already. */
    private fun join(channel: String, messages: Boolean): Boolean =
        synchronized(lock) {
            if (messages) messageReaders[channel] = (messageReaders[channel] ?: 0) + 1
            val refs = (rooms[channel] ?: 0) + 1
            rooms[channel] = refs
            if (refs == 1) socket?.send("JOIN #$channel")
            if (connection?.isActive != true) connection = scope.launch { connectionLoop() }
            channel in confirmed
        }

    private fun leave(channel: String, messages: Boolean) {
        synchronized(lock) {
            if (messages) messageReaders[channel]?.let { if (it > 1) messageReaders[channel] = it - 1 else messageReaders.remove(channel) }
            val refs = (rooms[channel] ?: return) - 1
            if (refs > 0) {
                rooms[channel] = refs
                return
            }
            rooms.remove(channel)
            confirmed.remove(channel)
            if (rooms.isEmpty()) {
                connection?.cancel()
                connection = null
                socket?.close(1000, null)
                socket = null
                confirmed.clear()
            } else {
                socket?.send("PART #$channel")
            }
        }
    }

    private suspend fun connectionLoop() {
        while (currentCoroutineContext().isActive) {
            val reason = session(reconnect::connected)
            if (!currentCoroutineContext().isActive) break
            events.emit(null to ChatEvent.Reconnecting(reason))
            reconnect.pause(reconnect.nextWaitMs())
        }
    }

    /** One connection, until it drops; returns why. [onWelcome] runs once Twitch accepted the login. */
    private suspend fun session(onWelcome: () -> Unit): String {
        val lines = Channel<String>(Channel.UNLIMITED)
        var closeReason = "Chat connection closed"
        val ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("CAP REQ :twitch.tv/tags twitch.tv/commands")
                webSocket.send("PASS SCHMOOPIIE")
                webSocket.send("NICK justinfan${random.nextInt(10_000, 99_999)}")
                val channels = synchronized(lock) {
                    socket = webSocket
                    rooms.keys.toList()
                }
                // Twitch takes several channels per JOIN; keep each line well under IRC's 512 bytes.
                channels.chunked(JOIN_BATCH).forEach { batch -> webSocket.send("JOIN " + batch.joinToString(",") { "#$it" }) }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                lines.trySend(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                closeReason = "Chat connection closed ($code)"
                webSocket.close(1000, null)
                lines.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                closeReason = t.message ?: "Chat connection failed"
                lines.close()
            }
        })
        try {
            var pinged = false
            while (true) {
                val text = withTimeoutOrNull(if (pinged) pongWaitMs else idleMs) { lines.receiveCatching() }
                if (text == null) {
                    if (pinged) return "No answer from Twitch's chat server"
                    ws.send("PING :ultraviolet")
                    pinged = true
                    continue
                }
                val chunk = text.getOrNull() ?: return closeReason
                pinged = false
                for (line in chunk.split("\r\n")) {
                    if (line.isBlank()) continue
                    // Most of a busy chat, when only its extras are read: not worth taking apart.
                    if (IrcChatMapper.unflaggedRoom(line)?.let { !wantsMessages(it) } == true) continue
                    val message = IrcMessage.parse(line) ?: continue
                    when (message.command) {
                        "PING" -> ws.send("PONG :${message.params.lastOrNull() ?: "tmi.twitch.tv"}")
                        "001" -> onWelcome()
                        // Twitch is about to restart this server: reconnect.
                        "RECONNECT" -> return "Twitch asked to reconnect"
                        else -> {
                            val room = message.channel
                            if (room != null && message.command == "ROOMSTATE") confirm(room, ws)
                            if (room != null && !wantsMessages(room)) {
                                // Only the extras are wanted here: skip working out the message.
                                when (message.command) {
                                    "PRIVMSG" -> IrcChatMapper.flags(message)
                                    "CLEARCHAT" -> IrcChatMapper.removal(message)
                                    else -> null
                                }?.let { events.emit(room to it) }
                            } else {
                                IrcChatMapper.toEvent(message)?.let { events.emit(room to it) }
                            }
                        }
                    }
                }
            }
        } finally {
            synchronized(lock) {
                if (socket === ws) {
                    socket = null
                    confirmed.clear()
                }
            }
            ws.cancel()
            lines.close()
        }
    }

    /** Twitch confirmed [room] on [ws] (not when it was left, or the connection given up, meanwhile). */
    private fun confirm(room: String, ws: WebSocket) = synchronized(lock) {
        if (socket === ws && room in rooms) confirmed += room
    }

    private companion object {
        const val JOIN_BATCH = 20
    }
}

/** What may stand unquoted in a line sent to Twitch's chat server; anything else could end it and start another. */
internal object IrcNames {
    private val CHANNEL = Regex("[A-Za-z0-9_]{1,25}")
    private val MESSAGE_ID = Regex("[A-Za-z0-9_-]{1,64}")

    /** Whether [login] can be a channel's name. */
    fun isChannel(login: String): Boolean = CHANNEL.matches(login)

    /** Whether [id] can be a message's ID. Older chat comes from log services, which could put anything there. */
    fun isMessageId(id: String): Boolean = MESSAGE_ID.matches(id)
}

/** One IRC line: `@tags :prefix COMMAND param param :trailing`. */
data class IrcMessage(val tags: Map<String, String>, val prefix: String?, val command: String, val params: List<String>) {
    /** The nickname from the prefix (`nick!user@host`). */
    val nick: String? get() = prefix?.substringBefore('!')?.takeIf { it.isNotEmpty() && '.' !in it }

    /** The channel (login, without '#') a channel command is about, or null for server-wide lines. */
    val channel: String? get() = params.firstOrNull()?.takeIf { it.startsWith('#') }?.substring(1)?.lowercase()

    companion object {
        fun parse(line: String): IrcMessage? {
            var rest = line.trimEnd('\r', '\n')
            var tags = emptyMap<String, String>()
            if (rest.startsWith('@')) {
                val end = rest.indexOf(' ').takeIf { it > 0 } ?: return null
                tags = rest.substring(1, end).split(';').associate { pair ->
                    val eq = pair.indexOf('=')
                    if (eq < 0) pair to "" else pair.substring(0, eq) to unescape(pair.substring(eq + 1))
                }
                rest = rest.substring(end + 1).trimStart(' ')
            }
            var prefix: String? = null
            if (rest.startsWith(':')) {
                val end = rest.indexOf(' ').takeIf { it > 0 } ?: return null
                prefix = rest.substring(1, end)
                rest = rest.substring(end + 1).trimStart(' ')
            }
            val trailingAt = rest.indexOf(" :")
            val head = if (trailingAt >= 0) rest.substring(0, trailingAt) else rest
            val trailing = if (trailingAt >= 0) rest.substring(trailingAt + 2) else null
            val words = head.split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty()) return null
            return IrcMessage(tags, prefix, words.first(), words.drop(1) + listOfNotNull(trailing))
        }

        /** IRCv3 tag value escapes. */
        private fun unescape(value: String): String {
            if ('\\' !in value) return value
            val out = StringBuilder(value.length)
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == '\\' && i + 1 < value.length) {
                    when (value[i + 1]) {
                        's' -> out.append(' ')
                        ':' -> out.append(';')
                        'r' -> out.append('\r')
                        'n' -> out.append('\n')
                        '\\' -> out.append('\\')
                        else -> out.append(value[i + 1])
                    }
                    i += 2
                } else {
                    if (c != '\\') out.append(c)
                    i++
                }
            }
            return out.toString()
        }
    }
}

/** Twitch IRC messages as the same [ChatEvent]s EventSub chat produces. */
object IrcChatMapper {
    fun toEvent(m: IrcMessage): ChatEvent? = when (m.command) {
        "PRIVMSG" -> message(m)?.let { ChatEvent.Message(it) }
        "CLEARMSG" -> m.tags["target-msg-id"]?.let { ChatEvent.MessageDeleted(it) }
        "CLEARCHAT" -> removal(m)
            // A whole-chat clear in another channel of a Shared Chat session doesn't empty this one.
            ?: ChatEvent.ChatCleared.takeIf { sourceRoom(m) == null }
        "USERNOTICE" -> notice(m)
        // Twitch confirms the join with the channel's state.
        "ROOMSTATE" -> ChatEvent.Connected
        "NOTICE" -> m.params.lastOrNull()?.takeIf { it.isNotBlank() }?.let { ChatEvent.Problem(it) }
        else -> null
    }

    /** A user was timed out (the `ban-duration` tag) or, without one, banned; null when the whole chat was cleared. */
    fun removal(m: IrcMessage): ChatEvent.UserCleared? {
        val id = m.tags["target-user-id"]?.takeIf { it.isNotEmpty() } ?: return null
        val seconds = m.tags["ban-duration"]?.toIntOrNull()
        return ChatEvent.UserCleared(id, name = m.params.getOrNull(1).orEmpty(), seconds = seconds, banned = seconds == null, atMillis = m.tags["tmi-sent-ts"]?.toLongOrNull())
    }

    /**
     * The room [line] is written in when it is a PRIVMSG without the first-time / returning chatter flags ([flags] has
     * nothing to say about it), read straight off the line; else null.
     */
    fun unflaggedRoom(line: String): String? {
        var at = 0
        if (line.startsWith('@')) {
            at = line.indexOf(' ') + 1
            if (at == 0) return null
            for (flag in FLAGS) if (line.indexOf(flag).let { it in 0 until at }) return null
        }
        if (line.startsWith(":", at)) at = line.indexOf(' ', at) + 1
        if (at == 0 || !line.startsWith(ROOM_MESSAGE, at)) return null
        val room = at + ROOM_MESSAGE.length
        return line.substring(room, line.indexOf(' ', room).takeIf { it > room } ?: return null).lowercase()
    }

    private val FLAGS = listOf("first-msg=1", "returning-chatter=1")
    private const val ROOM_MESSAGE = "PRIVMSG #"

    /** Only a PRIVMSG's first-time / returning chatter flags; null when it has neither (or no ID). */
    fun flags(m: IrcMessage): ChatEvent.MessageFlags? {
        val id = m.tags["id"]?.takeIf { it.isNotEmpty() } ?: return null
        val first = m.tags["first-msg"] == "1"
        val returning = m.tags["returning-chatter"] == "1"
        return if (first || returning) ChatEvent.MessageFlags(id, first, returning) else null
    }

    fun message(m: IrcMessage): ChatMessage? {
        var text = m.params.getOrNull(1) ?: return null
        val login = m.tags["login"] ?: m.nick ?: return null
        var action = false
        if (text.startsWith(ChatParser.ACTION_START) && text.endsWith("\u0001")) {
            text = text.removePrefix(ChatParser.ACTION_START).removeSuffix("\u0001")
            action = true
        }
        val source = sourceRoom(m)
        val reply = m.tags["reply-parent-msg-id"]?.let {
            ChatMessage.Reply(it, m.tags["reply-parent-user-login"] ?: "", m.tags["reply-parent-msg-body"] ?: "")
        }
        return ChatMessage(
            id = m.tags["id"] ?: "",
            channelId = m.tags["room-id"] ?: "",
            userId = m.tags["user-id"] ?: "",
            login = login,
            displayName = m.tags["display-name"]?.takeIf { it.isNotBlank() } ?: login,
            color = m.tags["color"] ?: "",
            badges = badges(m.tags["badges"].orEmpty()),
            fragments = fragments(text, m.tags["emotes"].orEmpty(), m.tags["gifs"].orEmpty()),
            text = text,
            messageType = when (m.tags["msg-id"]) {
                "highlighted-message" -> "channel_points_highlighted"
                "skip-subs-mode-message" -> "channel_points_sub_only"
                "gigantified-emote-message" -> "power_ups_gigantified_emote"
                "animated-message" -> "power_ups_message_effect"
                "user-intro" -> "user_intro"
                else -> "text"
            },
            bits = m.tags["bits"]?.toIntOrNull() ?: 0,
            reply = reply,
            sourceChannelId = source,
            timestamp = timestamp(m),
            sourceMessageId = m.tags["source-id"]?.takeIf { it.isNotEmpty() && source != null },
            sourceBadges = m.tags["source-badges"]?.takeIf { source != null }?.let(::badges),
            sourceOnly = m.tags["source-only"] == "1",
            rewardId = m.tags["custom-reward-id"]?.takeIf { it.isNotEmpty() },
            firstMessage = m.tags["first-msg"] == "1",
            returningChatter = m.tags["returning-chatter"] == "1",
            action = action,
        )
    }

    private fun badges(tag: String): List<ChatMessage.Badge> =
        tag.split(',').filter { '/' in it }.map { ChatMessage.Badge(it.substringBefore('/'), it.substringAfter('/')) }

    private fun timestamp(m: IrcMessage): String =
        m.tags["tmi-sent-ts"]?.toLongOrNull()?.let { Instant.ofEpochMilli(it).toString() } ?: Instant.now().toString()

    /** Shared Chat: the channel a message or notice was sent in, when that isn't the room it arrived in. */
    private fun sourceRoom(m: IrcMessage): String? =
        m.tags["source-room-id"]?.takeIf { it.isNotEmpty() && it != m.tags["room-id"] }

    /**
     * A USERNOTICE. In a Shared Chat session notices from the other channels come as `sharedchatnotice` with the real
     * `msg-id` in `source-msg-id`.
     */
    private fun notice(m: IrcMessage): ChatEvent.Notice {
        val msgId = m.tags["msg-id"] ?: ""
        val kind = if (msgId == "sharedchatnotice") m.tags["source-msg-id"]?.takeIf { it.isNotEmpty() } ?: msgId else msgId
        val login = m.tags["login"] ?: ""
        val name = m.tags["display-name"]?.takeIf { it.isNotBlank() } ?: login
        val params = noticeParams(m.tags)
        // Milestones other than the watch streak (Twitch names them in the category): just Twitch's sentence.
        val otherMilestone = kind == "viewermilestone" && params["category"].let { it != null && it != "watch-streak" }
        return ChatEvent.Notice(
            id = m.tags["id"] ?: "",
            kind = kind,
            text = m.tags["system-msg"]?.takeIf { it.isNotBlank() } ?: NoticeKinds.fallbackText(kind, name, params),
            userMessage = if (m.params.size >= 2 && m.params[1].isNotBlank()) message(m) else null,
            info = NoticeInfo(
                category = if (otherMilestone) NoticeCategory.OTHER else NoticeKinds.categoryOf(kind),
                channelId = m.tags["room-id"] ?: "",
                sourceChannelId = sourceRoom(m),
                userId = m.tags["user-id"] ?: "",
                login = login,
                displayName = name,
                color = m.tags["color"] ?: "",
                timestamp = timestamp(m),
                params = params,
            ),
        )
    }

    /** `msg-param-*` tags under the names [NoticeInfo.params] documents. */
    fun noticeParams(tags: Map<String, String>): Map<String, String> {
        val raw = tags.filterKeys { it.startsWith(PARAM) }.mapKeys { it.key.removePrefix(PARAM) }
        val out = LinkedHashMap<String, String>(raw)
        fun alias(to: String, vararg from: String) {
            from.firstNotNullOfOrNull { raw[it]?.takeIf { v -> v.isNotEmpty() } }?.let { out[to] = it }
        }
        alias("months", "cumulative-months", "months")
        alias("streak_months", "streak-months")
        alias("tier", "sub-plan")
        alias("recipient", "recipient-display-name", "recipient-user-name")
        alias("gifter", "sender-name", "sender-login")
        alias("total", "mass-gift-count")
        alias("cumulative_total", "sender-count")
        alias("viewers", "viewerCount")
        alias("raider", "displayName", "login")
        alias("avatar", "profileImageURL")
        alias("bits_tier", "threshold")
        alias("milestone", "value")
        alias("reward", "copoReward")
        alias("charity", "charity-name")
        raw["donation-amount"]?.toLongOrNull()?.let { value ->
            out["amount"] = ChatParser.formatAmount(value, raw["exponent"]?.toIntOrNull() ?: 0, raw["donation-currency"].orEmpty())
        }
        return out.filterValues { it.isNotEmpty() }
    }

    private const val PARAM = "msg-param-"

    /**
     * Splits [text] into text, Twitch emote, GIF and @mention fragments. The `emotes` tag gives each emote's ranges in
     * Unicode code points (not UTF-16 chars), e.g. `25:0-4,12-16/1902:6-10`; the `gifs` tag each GIF's, its ID and its
     * address: `0-33|joSNxeswxuc74Juo8X|https://media4.giphy.com/…`, several with commas between.
     */
    fun fragments(text: String, emotesTag: String, gifsTag: String = ""): List<Fragment> {
        // Most messages: no Twitch emotes to cut out.
        if (emotesTag.isEmpty() && gifsTag.isEmpty()) return mentions(text).ifEmpty { listOf(Fragment.Text(text)) }
        val gifs = if (gifsTag.isEmpty()) emptyList() else gifsTag.split(NEXT_GIF).mapNotNull { entry ->
            val (range, id, url) = entry.split('|', limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
            piece(range) { ChatParser.gif(it, id, url) ?: Fragment.Text(it) }
        }
        val emotes = emotesTag.split('/').filter { ':' in it }.flatMap { entry ->
            val id = entry.substringBefore(':')
            // IRC doesn't say whether an emote is animated; Twitch's "default" image format is the animated one
            // when there is one and the static one otherwise, so asking for that is right either way.
            entry.substringAfter(':').split(',').mapNotNull { r -> piece(r) { Fragment.Emote(it, id, animated = true) } }
        }
        val pieces = (gifs + emotes).sortedBy { it.start } // the GIF first where both start: its title isn't an emote
        val codePoints = text.codePoints().toArray()
        fun slice(from: Int, to: Int) = String(codePoints, from, to - from)
        val out = mutableListOf<Fragment>()
        var pos = 0
        for ((start, end, fragment) in pieces) {
            if (start < pos || end >= codePoints.size) continue
            if (start > pos) out += mentions(slice(pos, start))
            out += fragment(slice(start, end + 1))
            pos = end + 1
        }
        if (pos < codePoints.size) out += mentions(slice(pos, codePoints.size))
        return out.ifEmpty { listOf(Fragment.Text(text)) }
    }

    /** Part of a message that isn't text, by its first and last code point; [fragment] makes it from its words. */
    private data class Piece(val start: Int, val end: Int, val fragment: (String) -> Fragment)

    /** [range] (`0-33`) as a [Piece], or null when it isn't one. */
    private fun piece(range: String, fragment: (String) -> Fragment): Piece? {
        val start = range.substringBefore('-').toIntOrNull() ?: return null
        val end = range.substringAfter('-').toIntOrNull() ?: return null
        return if (end < start) null else Piece(start, end, fragment)
    }

    /** The comma before another GIF: an address may have commas of its own. */
    private val NEXT_GIF = Regex(""",(?=\d+-\d+\|)""")

    private val MENTION = Regex("""@([A-Za-z0-9_]{1,25})""")

    private fun mentions(text: String): List<Fragment> {
        if (text.isNotEmpty() && '@' !in text) return listOf(Fragment.Text(text))
        val out = mutableListOf<Fragment>()
        var pos = 0
        for (match in MENTION.findAll(text)) {
            if (match.range.first > pos) out += Fragment.Text(text.substring(pos, match.range.first))
            out += Fragment.Mention(match.value, userId = "", login = match.groupValues[1].lowercase())
            pos = match.range.last + 1
        }
        if (pos < text.length) out += Fragment.Text(text.substring(pos))
        return out
    }
}
