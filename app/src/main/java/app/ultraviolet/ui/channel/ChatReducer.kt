package app.ultraviolet.ui.channel

import app.ultraviolet.chat.ChatLog
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.Fragment
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.chat.NoticeStacks
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.ui.common.epochMillis
import kotlin.math.abs

/**
 * A sub, gift, raid, announcement, watch streak, ... shown as a card that can be dismissed, or, for what comes often
 * (NoticeCategory.isQuiet: follows, moderation, ...), a row. Community gifts take the single gifts that follow them in
 * ([recipients]); follows and timeouts in a row share one, with everyone's name there.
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
 * A channel point redemption or power-up without a chat message of its own (EventSub on the user's channel, Hermes
 * on others). Repeats of the same one by the same viewer stack into [count]. [kind], [bits] and [emote]: as in
 * [StreamEvent.RedemptionAdded].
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
    val kind: String? = null,
    val bits: Long? = null,
    val emote: String? = null,
) : ChatLine

/** The channel a chat line belongs to (the room it arrived in), or null for the app's own lines. */
val ChatLine.roomId: String?
    get() = when (this) {
        is ChatLine.Message -> message.channelId
        is ChatEventLine -> info.channelId
        is ChatRedemptionLine -> channelId
        else -> null
    }

/** When what a line shows was sent or happened, or null for the app's own notes. */
val ChatLine.sentAtMillis: Long?
    get() = when (this) {
        is ChatLine.Message -> message.timestampMillis
        is ChatEventLine -> epochMillis(info.timestamp)
        is ChatRedemptionLine -> atMillis
        is ChatLine.System -> atMillis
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
 * - Follows and timeouts that come in a row share one ([NoticeStacks]).
 * - Dismissed cards stay dismissed when the same notice comes again (history, backfill).
 */
class ChatReducer(private val lines: MutableList<ChatLine>) {
    /** The user's login, for highlighting mentions. */
    var me: String? = null
    var stackRedemptions: Boolean = true
    var eventCards: Boolean = true
    /** What Settings › Chat leaves out of the chat (subs, polls, follows, moderation, ...). */
    var hiddenGroups: Set<NoticeCategory.Group> = emptySet()
    /** Redemptions without a message get a line. */
    var redemptionLines: Boolean = true
    /** The user's highlights and filters (Settings › Chat): highlighted like a mention, or left out. */
    var filters: app.ultraviolet.chat.ChatFilterRules = app.ultraviolet.chat.ChatFilterRules.NONE
    private var counter = 0L
    private val dismissed = HashSet<String>()
    /** IDs of messages and notices shown recently (bounded), to drop duplicates. */
    private val seen = object : LinkedHashMap<String, Unit>(1024, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > SEEN_LIMIT
    }
    private class ToldSub(val key: String, val atMillis: Long, val unshared: Boolean)
    /** Channel and user -> the last sub told of them (bounded), see [oneSub]. */
    private val subs = object : LinkedHashMap<String, ToldSub>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ToldSub>?) = size > FLAG_LIMIT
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
            NoticeStacks.of(event, roomId.orEmpty(), System.currentTimeMillis())?.let(::addNotice)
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
        ChatEvent.Connected, is ChatEvent.Problem, is ChatEvent.Info, is ChatEvent.Reconnecting, is ChatEvent.SharedChatChanged -> emptyList()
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
        if (m.rewardId != null) dropPowerUpLine(m)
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
        if (!redemptionLines) return
        val r = e.redemption
        if (e.kind in ChannelPoints.MESSAGE_POWER_UP_TYPES) return // the message sent with it says so
        if (seen.put("r:" + r.id, Unit) != null) return
        val at = epochMillis(r.redeemedAt.ifEmpty { e.at }) ?: System.currentTimeMillis()
        if (e.kind == CUSTOM_POWER_UP && r.userInput.isNotBlank() && hasMessage(r, at)) return
        if (stackRedemptions) {
            for (i in lines.lastIndex downTo maxOf(0, lines.size - STACK_LOOKBACK)) {
                val line = lines[i] as? ChatRedemptionLine ?: continue
                if (at - line.atMillis > STACK_WINDOW_MS) break
                if (line.userId == r.userId && line.rewardId == r.reward.id && line.input.trim() == r.userInput.trim() &&
                    line.channelId == roomId && line.kind == e.kind && line.emote == e.emote
                ) {
                    lines.removeAt(i)
                    // Gifts to a goal differ in points: one line with their sum.
                    lines += if (e.kind == StreamEvent.RedemptionAdded.GOAL) line.copy(cost = line.cost + r.reward.cost, atMillis = at)
                    else line.copy(count = line.count + 1, atMillis = at)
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
            kind = e.kind,
            bits = e.bits,
            emote = e.emote,
        )
    }

    // A channel's own power-up that asks for text: Twitch doesn't say whether chat gets that text as a message with the
    // reward's ID, as for points rewards. If it does, the message is shown and not the line as well, whichever is first.

    private fun hasMessage(r: Redemption, at: Long): Boolean = recentLines().any { i ->
        val line = lines[i] as? ChatLine.Message ?: return@any false
        (listOf(line.message) + line.stacked).any { m ->
            m.rewardId == r.reward.id && m.userId == r.userId && m.text.trim() == r.userInput.trim() && abs(ChatLog.sentAt(m) - at) < SAME_POWER_UP_MS
        }
    }

    private fun dropPowerUpLine(m: ChatMessage) {
        val at = ChatLog.sentAt(m)
        val i = recentLines().firstOrNull { i ->
            val line = lines[i] as? ChatRedemptionLine ?: return@firstOrNull false
            line.kind == CUSTOM_POWER_UP && line.rewardId == m.rewardId && line.userId == m.userId &&
                line.input.trim() == m.text.trim() && abs(line.atMillis - at) < SAME_POWER_UP_MS
        } ?: return
        val line = lines[i] as ChatRedemptionLine
        if (line.count > 1) lines[i] = line.copy(count = line.count - 1) else lines.removeAt(i)
    }

    private fun recentLines() = lines.lastIndex downTo maxOf(0, lines.size - STACK_LOOKBACK)

    // ---- Notices -----------------------------------------------------------------------------------------------

    /** Adds [n] at [at] in the list (its end by default); returns the message that came with it, if it's new. */
    private fun addNotice(n: ChatEvent.Notice, at: Int = lines.size): List<ChatMessage> {
        if (isHidden(n)) return messageOf(n, at)
        val key = "n:" + n.id.ifEmpty { "x" + counter++ }
        if (key in dismissed) return emptyList()
        if (n.id.isNotEmpty() && seen.put(key, Unit) != null) return emptyList()
        @Suppress("NAME_SHADOWING")
        val at = if (n.info.category in SUBS) at - (oneSub(n, key, at) ?: return emptyList()) else at
        if (!eventCards) {
            val detail = n.info.params["detail"]?.let { " ($it)" }.orEmpty()
            lines.add(at, ChatLine.System(key, n.text + detail, important = !n.info.category.isQuiet, atMillis = epochMillis(n.info.timestamp)))
            // Not a second time when the message is shown already (history lists a notice's message as a plain
            // message; a gap fill after a reconnect can bring the same notice): two lines with one key crash the list.
            val m = n.userMessage
            if (m != null && (m.id.isEmpty() || seen.put(m.id, Unit) == null)) lines.add(at + 1, ChatLine.Message(m, false, mentions(m)))
            return listOfNotNull(m)
        }
        if (n.info.category == NoticeCategory.GIFT && joinCommunityGift(n, at)) return emptyList()
        val stack = n.info.params[NoticeInfo.STACK]
        if (stack != null && joinStack(n, stack, at)) return emptyList()
        lines.add(at, ChatEventLine(key, n.text, n.info, n.userMessage, if (stack != null) listOf(n.info.displayName) else emptyList()))
        return listOfNotNull(n.userMessage)
    }

    /** Announcements are messages: always there. */
    private fun isHidden(n: ChatEvent.Notice) = n.info.category.group in hiddenGroups && n.info.category != NoticeCategory.ANNOUNCEMENT

    /** Of a sub, raid, ... that is left out, what the viewer wrote with it stays, as a message like any other. */
    private fun messageOf(n: ChatEvent.Notice, at: Int): List<ChatMessage> {
        val m = n.userMessage?.takeIf { n.info.category.group == NoticeCategory.Group.CHAT } ?: return emptyList()
        if (m.id.isNotEmpty() && seen.put(m.id, Unit) != null) return emptyList()
        if (!filters.hides(m)) lines.add(at, ChatLine.Message(m, deleted = false, mentionsMe = mentions(m)))
        return listOf(m)
    }

    /**
     * A sub on the user's own channel comes twice: at once from EventSub ([NoticeInfo.UNSHARED]), and as chat's own notice
     * when it is shared there, which has the viewer's words. The second one is the one to keep, whichever is first: null
     * when [n] is left out, else how many lines above [index], where it goes, made way for it ([key] is its line's).
     */
    private fun oneSub(n: ChatEvent.Notice, key: String, index: Int): Int? {
        val who = n.info.channelId + "/" + n.info.userId
        val at = epochMillis(n.info.timestamp) ?: return 0
        val unshared = NoticeInfo.UNSHARED in n.info.params
        val before = subs[who]?.takeIf { abs(at - it.atMillis) < SAME_SUB_MS }
        if (unshared && before != null) return null
        if (n.info.userId.isNotEmpty()) subs[who] = ToldSub(key, at, unshared)
        if (before?.unshared != true) return 0
        val i = lines.indexOfFirst { it.key == before.key }
        if (i < 0) return 0
        lines.removeAt(i)
        return if (i < index) 1 else 0
    }

    /** One more follow, or timeout, right after others: named in their row. */
    private fun joinStack(n: ChatEvent.Notice, stack: String, end: Int): Boolean {
        val at = epochMillis(n.info.timestamp) ?: return false
        for (i in end - 1 downTo maxOf(0, end - ROW_LOOKBACK)) {
            val line = lines[i] as? ChatEventLine ?: continue
            if (line.info.params[NoticeInfo.STACK] != stack || line.info.channelId != n.info.channelId) continue
            if (at - (epochMillis(line.info.timestamp) ?: return false) > STACK_WINDOW_MS) return false
            if (n.info.displayName in line.recipients) return true
            val names = line.recipients + n.info.displayName
            lines[i] = line.copy(text = NoticeStacks.text(stack, names), recipients = names)
            return true
        }
        return false
    }

    /**
     * The lines of [notices] from before chat was opened (oldest first) that aren't shown yet, for the caller to put
     * among the earlier messages by their time ([sentAtMillis]); notes them as shown. [deleted]: messages removed
     * since. With cards the message of a notice is in its card, so the caller leaves it out of the earlier messages.
     */
    fun pastNotices(notices: List<ChatEvent.Notice>, deleted: Set<String> = emptySet()): List<ChatLine> {
        val own = ArrayList<ChatLine>()
        val past = ChatReducer(own).also { it.eventCards = eventCards }
        for (n in notices) {
            val key = "n:" + n.id
            if (isHidden(n)) continue // what was written with it is among the earlier messages
            if (n.id.isEmpty() || epochMillis(n.info.timestamp) == null || key in dismissed || seen.put(key, Unit) != null) continue
            past.addNotice(if (eventCards) n else n.copy(userMessage = null))
        }
        return own.map { line ->
            if (line is ChatEventLine && line.userMessage?.id in deleted) line.copy(deleted = true) else line
        }
    }

    /** A single gift right after its community gift from the same gifter: listed in that card instead. */
    private fun joinCommunityGift(n: ChatEvent.Notice, end: Int): Boolean {
        val recipient = n.info.params["recipient"] ?: return false
        for (i in end - 1 downTo maxOf(0, end - GIFT_LOOKBACK)) {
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
                    val at = epochMillis(event.info.timestamp)?.let(::insertionIndex) ?: lines.size
                    if (!isShown("n:" + event.id)) added += addNotice(event, at)
                    continue
                }
                is ChatEvent.MessageDeleted -> {
                    apply(event, roomId)
                    continue
                }
                is ChatEvent.UserCleared -> {
                    // Not those sent after it: a timeout from the history may have ended since. (No line about it.)
                    markDeleted(roomId) { it.userId == event.userId && event.hits(it.timestampMillis) }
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

    /** After the last message or event sent no later than [at] (looking back at most [BACKFILL_LOOKBACK] lines). */
    private fun insertionIndex(at: Long): Int {
        var i = lines.size
        var steps = 0
        while (i > 0 && steps < BACKFILL_LOOKBACK) {
            if ((lines[i - 1].sentAtMillis ?: Long.MAX_VALUE) <= at) return i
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
        private const val CUSTOM_POWER_UP = StreamEvent.RedemptionAdded.CUSTOM_POWER_UP
        /** A power-up's line and its chat message, when both come, are at most this far apart. */
        private const val SAME_POWER_UP_MS = 30_000L
        private const val GIFT_LOOKBACK = 30
        /** How far back (lines) a follow or a timeout looks for a row to join. */
        private const val ROW_LOOKBACK = 5
        private val SUBS = setOf(NoticeCategory.SUB, NoticeCategory.RESUB, NoticeCategory.UPGRADE)
        /** A sub's two notices are at most this far apart: sharing it in chat takes the viewer a moment. */
        private const val SAME_SUB_MS = 15 * 60_000L
        private const val BACKFILL_LOOKBACK = 400
        private const val SEEN_LIMIT = 4_000
        /** How far back (lines) chatter flags look for their message; how many wait for one that has not come yet. */
        private const val FLAG_LOOKBACK = 300
        private const val FLAG_LIMIT = 200
    }
}
