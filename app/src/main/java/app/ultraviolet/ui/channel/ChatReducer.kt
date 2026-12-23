package app.ultraviolet.ui.channel

import app.ultraviolet.chat.ChatLog
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.ui.common.epochMillis

/**
 * A sub, gift, raid, announcement, watch streak, ... shown as a card that can be dismissed. Community gifts take the
 * single gifts that follow them in ([recipients]).
 */
data class ChatEventLine(
    override val key: String,
    val text: String,
    val info: NoticeInfo,
    /** What the viewer wrote with it (resub message, announcement text), or null. */
    val userMessage: ChatMessage?,
    val recipients: List<String> = emptyList(),
    val deleted: Boolean = false,
) : ChatLine {
    val channelId: String get() = info.channelId
}

/**
 * A channel point redemption on the user's own channel (EventSub, broadcaster only; viewers see redemptions only
 * as messages with a reward ID). Repeats of the same reward by the same viewer stack into [count].
 */
data class ChatRedemptionLine(
    override val key: String,
    val channelId: String,
    val userId: String,
    val userName: String,
    val rewardId: String,
    val rewardTitle: String,
    val cost: Long,
    val input: String,
    val count: Int = 1,
    val atMillis: Long,
) : ChatLine

/** The channel a chat line belongs to (the room it arrived in), or null for the app's own lines. */
val ChatLine.roomId: String?
    get() = when (this) {
        is ChatLine.Message -> message.channelId
        is ChatEventLine -> info.channelId
        is ChatRedemptionLine -> channelId
        else -> null
    }

/**
 * Applies chat events to a list of chat lines, oldest first. Plain logic (no Android, no threads): the caller runs
 * it on the main thread in batches. One reducer can serve several channels (multi-view): deletions and timeouts only
 * touch lines of the room they came from.
 *
 * - Repeated channel point redemptions (same viewer, reward and text within [STACK_WINDOW_MS]) become one line ×N.
 * - Notices become [ChatEventLine]s (or a plain system line with [eventCards] off); a community gift collects the
 *   single gifts that follow it.
 * - Messages already shown (by ID) are never added twice, so reconnects and backfills can overlap freely.
 * - Dismissed cards stay dismissed when the same notice comes again (history, backfill).
 */
class ChatReducer(private val lines: MutableList<ChatLine>) {
    /** The user's login, for highlighting mentions. */
    var me: String? = null
    var stackRedemptions: Boolean = true
    var eventCards: Boolean = true
    /** The user's highlights and filters (Settings › Chat): highlighted like a mention, or left out. */
    var filters: app.ultraviolet.chat.ChatFilterRules = app.ultraviolet.chat.ChatFilterRules.NONE
    private var counter = 0L
    private val dismissed = HashSet<String>()
    /** IDs of messages and notices shown recently (bounded), to drop duplicates. */
    private val seen = object : LinkedHashMap<String, Unit>(1024, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > SEEN_LIMIT
    }
    /** Chatter flags that came before their message (bounded). */
    private val pendingFlags = object : LinkedHashMap<String, ChatEvent.MessageFlags>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ChatEvent.MessageFlags>?) = size > FLAG_LIMIT
    }

    /**
     * Applies [event] (from the room [roomId], or null when there's only one); returns the messages it added, for
     * the phone's chat log.
     */
    fun apply(event: ChatEvent, roomId: String? = null): List<ChatMessage> = when (event) {
        is ChatEvent.Message -> listOfNotNull(addMessage(event.message))
        is ChatEvent.MessageDeleted -> {
            markDeleted { it.id == event.messageId || it.sourceMessageId == event.messageId }
            emptyList()
        }
        is ChatEvent.MessageFlags -> {
            flag(event)
            emptyList()
        }
        is ChatEvent.UserCleared -> {
            markDeleted(roomId) { it.userId == event.userId }
            emptyList()
        }
        ChatEvent.ChatCleared -> {
            markDeleted(roomId) { true }
            emptyList()
        }
        is ChatEvent.Notice -> addNotice(event)
        is ChatEvent.Backfill -> backfill(event.events, roomId)
        is ChatEvent.ChannelActivity -> {
            (event.event as? StreamEvent.RedemptionAdded)?.let { addRedemption(it, roomId.orEmpty()) }
            emptyList()
        }
        // Connection state, Shared Chat sessions and problems are the caller's business.
        ChatEvent.Connected, is ChatEvent.Problem, is ChatEvent.Reconnecting, is ChatEvent.SharedChatChanged -> emptyList()
    }

    /** Removes the card [key] for good (it won't come back from history or a backfill). */
    fun dismiss(key: String) {
        dismissed += key
        val index = lines.indexOfFirst { it.key == key }
        if (index >= 0) lines.removeAt(index)
    }

    /** Remembers lines put in by someone else (history), so they aren't added twice. */
    fun noteShown(ids: Collection<String>) {
        ids.forEach { seen[it] = Unit }
    }

    fun isShown(id: String): Boolean = id in seen

    // ---- Messages ----------------------------------------------------------------------------------------------

    private fun addMessage(message: ChatMessage): ChatMessage? {
        if (message.id.isNotEmpty() && seen.put(message.id, Unit) != null) return null
        val m = pendingFlags.remove(message.id)?.let { message.withFlags(it) } ?: message
        if (stackRedemptions && m.rewardId != null && stack(m)) return m
        if (filters.hides(m)) return m // left out of chat, still kept in the phone's log
        lines += ChatLine.Message(m, deleted = false, mentionsMe = mentions(m))
        return m
    }

    /** Puts Twitch's chatter flags on the message they belong to, or keeps them until it arrives. */
    private fun flag(flags: ChatEvent.MessageFlags) {
        for (i in lines.lastIndex downTo maxOf(0, lines.size - FLAG_LOOKBACK)) {
            val line = lines[i] as? ChatLine.Message ?: continue
            if (line.message.id == flags.messageId) {
                lines[i] = line.copy(message = line.message.withFlags(flags))
                return
            }
        }
        if (flags.messageId !in seen) pendingFlags[flags.messageId] = flags
    }

    private fun ChatMessage.withFlags(f: ChatEvent.MessageFlags) =
        copy(firstMessage = firstMessage || f.firstMessage, returningChatter = returningChatter || f.returningChatter)

    /** Folds [m] into a recent identical redemption of the same viewer; false when there is none. */
    private fun stack(m: ChatMessage): Boolean {
        val at = ChatLog.sentAt(m)
        for (i in lines.lastIndex downTo maxOf(0, lines.size - STACK_LOOKBACK)) {
            val line = lines[i] as? ChatLine.Message ?: continue
            val other = line.message
            if (at - ChatLog.sentAt(other) > STACK_WINDOW_MS) return false
            if (!line.deleted && other.userId == m.userId && other.rewardId == m.rewardId &&
                other.channelId == m.channelId && other.text.trim() == m.text.trim()
            ) {
                lines.removeAt(i)
                // The newest copy goes to the bottom, so the stack is seen growing.
                lines += line.copy(count = line.count + 1, stacked = line.stacked + m)
                return true
            }
        }
        return false
    }

    private fun addRedemption(e: StreamEvent.RedemptionAdded, roomId: String) {
        val r = e.redemption
        if (seen.put("r:" + r.id, Unit) != null) return
        val at = epochMillis(r.redeemedAt.ifEmpty { e.at }) ?: System.currentTimeMillis()
        if (stackRedemptions) {
            for (i in lines.lastIndex downTo maxOf(0, lines.size - STACK_LOOKBACK)) {
                val line = lines[i] as? ChatRedemptionLine ?: continue
                if (at - line.atMillis > STACK_WINDOW_MS) break
                if (line.userId == r.userId && line.rewardId == r.reward.id && line.input.trim() == r.userInput.trim()) {
                    lines.removeAt(i)
                    lines += line.copy(count = line.count + 1, atMillis = at)
                    return
                }
            }
        }
        lines += ChatRedemptionLine(
            key = "r:" + r.id,
            channelId = roomId,
            userId = r.userId,
            userName = r.userName.ifBlank { r.userLogin },
            rewardId = r.reward.id,
            rewardTitle = r.reward.title,
            cost = r.reward.cost,
            input = r.userInput,
            atMillis = at,
        )
    }

    // ---- Notices -----------------------------------------------------------------------------------------------

    private fun addNotice(n: ChatEvent.Notice): List<ChatMessage> {
        val key = "n:" + n.id.ifEmpty { "x" + counter++ }
        if (key in dismissed) return emptyList()
        if (n.id.isNotEmpty() && seen.put(key, Unit) != null) return emptyList()
        if (!eventCards) {
            lines += ChatLine.System(key, n.text, important = true)
            // Not a second time when the message is shown already (history lists a notice's message as a plain
            // message; a gap fill after a reconnect can bring the same notice): two lines with one key crash the list.
            val m = n.userMessage
            if (m != null && (m.id.isEmpty() || seen.put(m.id, Unit) == null)) lines += ChatLine.Message(m, false, mentions(m))
            return listOfNotNull(m)
        }
        if (n.info.category == NoticeCategory.GIFT && joinCommunityGift(n)) return emptyList()
        lines += ChatEventLine(key, n.text, n.info, n.userMessage)
        return listOfNotNull(n.userMessage)
    }

    /** A single gift right after its community gift from the same gifter: listed in that card instead. */
    private fun joinCommunityGift(n: ChatEvent.Notice): Boolean {
        val recipient = n.info.params["recipient"] ?: return false
        for (i in lines.lastIndex downTo maxOf(0, lines.size - GIFT_LOOKBACK)) {
            val line = lines[i] as? ChatEventLine ?: continue
            if (line.info.category != NoticeCategory.COMMUNITY_GIFT) continue
            if (line.info.userId != n.info.userId || line.info.channelId != n.info.channelId) return false
            val total = line.info.params["total"]?.toIntOrNull() ?: Int.MAX_VALUE
            if (line.recipients.size >= total) return false
            lines[i] = line.copy(recipients = line.recipients + recipient)
            return true
        }
        return false
    }

    // ---- Deletions ---------------------------------------------------------------------------------------------

    private inline fun markDeleted(roomId: String? = null, match: (ChatMessage) -> Boolean) {
        for (i in lines.indices) {
            when (val line = lines[i]) {
                is ChatLine.Message -> if (!line.deleted && (roomId == null || line.message.channelId == roomId)) {
                    if (line.stacked.isEmpty()) {
                        if (match(line.message)) lines[i] = line.copy(deleted = true)
                    } else {
                        // One of a stack goes: the others stay up. The last one stays, struck through.
                        val left = (listOf(line.message) + line.stacked).filterNot(match)
                        lines[i] = if (left.isEmpty()) line.copy(deleted = true)
                        else line.copy(message = left.first(), stacked = left.drop(1), count = left.size)
                    }
                }
                is ChatEventLine -> {
                    val m = line.userMessage ?: continue
                    if (!line.deleted && (roomId == null || line.channelId == roomId) && match(m)) lines[i] = line.copy(deleted = true)
                }
                else -> Unit
            }
        }
    }

    // ---- Backfill after a reconnect ----------------------------------------------------------------------------

    /**
     * Puts messages that arrived while the connection was down where they belong in time (among the last lines),
     * skipping those already shown; then applies the deletions that came with them.
     */
    private fun backfill(events: List<ChatEvent>, roomId: String?): List<ChatMessage> {
        val added = ArrayList<ChatMessage>()
        for (event in events) {
            val m = when (event) {
                is ChatEvent.Message -> event.message
                is ChatEvent.Notice -> {
                    // A missed sub or raid: a card at the end is good enough.
                    if (!isShown("n:" + event.id)) added += addNotice(event)
                    continue
                }
                is ChatEvent.MessageDeleted, is ChatEvent.UserCleared -> {
                    apply(event, roomId)
                    continue
                }
                else -> continue
            }
            if (m.id.isEmpty() || seen.containsKey(m.id) || (m.sourceMessageId != null && seen.containsKey(m.sourceMessageId!!))) continue
            seen[m.id] = Unit
            added += m
            if (filters.hides(m)) continue
            lines.add(insertionIndex(ChatLog.sentAt(m)), ChatLine.Message(m, false, mentions(m)))
        }
        return added
    }

    /** After the last message sent no later than [at] (looking back at most [BACKFILL_LOOKBACK] lines). */
    private fun insertionIndex(at: Long): Int {
        var i = lines.size
        var steps = 0
        while (i > 0 && steps < BACKFILL_LOOKBACK) {
            val line = lines[i - 1]
            if (line is ChatLine.Message && ChatLog.sentAt(line.message) <= at) return i
            i--
            steps++
        }
        return i
    }

    /** [m] mentions the user, or matches one of their highlights. */
    fun mentions(m: ChatMessage): Boolean {
        if (filters.highlights(m)) return true
        val me = me ?: return false
        return m.login != me && (
            m.fragments.any { it is Fragment.Mention && it.login.equals(me, ignoreCase = true) } ||
                m.reply?.parentUserLogin.equals(me, ignoreCase = true)
            )
    }

    companion object {
        const val STACK_WINDOW_MS = 90_000L
        private const val STACK_LOOKBACK = 60
        private const val GIFT_LOOKBACK = 30
        private const val BACKFILL_LOOKBACK = 400
        private const val SEEN_LIMIT = 4_000
        /** How far back (lines) chatter flags look for their message; how many wait for one that has not come yet. */
        private const val FLAG_LOOKBACK = 300
        private const val FLAG_LIMIT = 200
    }
}
