package app.ultraviolet.mod

import app.ultraviolet.mod.db.StoredMessage
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.twitch.moderation.ModLogEntry

/**
 * A message that was taken out of chat, with the [removal] that did it (from the mod log: a deletion, a ban or timeout of its
 * writer, the whole chat cleared). Null when that wasn't heard: the app wasn't listening, or its writer deleted it.
 */
data class RemovedMessage(val message: StoredMessage, val removal: ModLogEntry?) {
    /** When it went, as far as known. */
    val atMillis: Long get() = removal?.atMillis ?: message.sentAt

    companion object {
        /** A ban or timeout takes away what its user wrote lately, not what they wrote days ago. */
        private const val REACH_MS = 6 * 3600 * 1000L

        /** Clocks differ a little, and a mod log entry can say a moment earlier than the message it is about. */
        private const val SLACK_MS = 2_000L

        /**
         * The [deleted] messages with who removed them according to [log], the latest removal first. Deletions in [log] whose
         * message never reached this phone are in there too: Twitch tells moderators the deleted text.
         */
        fun join(deleted: List<StoredMessage>, log: List<ModLogEntry>): List<RemovedMessage> {
            val byMessage = HashMap<String, ModLogEntry>()
            val byUser = HashMap<String, MutableList<ModLogEntry>>()
            val clears = ArrayList<ModLogEntry>()
            for (entry in log) {
                val action = entry.event as? ModEvent.Action ?: continue
                when (action.action.removePrefix("shared_chat_")) {
                    "delete" -> action.messageId?.let { byMessage[it] = entry }
                    "ban", "timeout" -> entry.targetId?.let { byUser.getOrPut(it, ::ArrayList) += entry }
                    "clear" -> clears += entry
                }
            }
            fun first(entries: List<ModLogEntry>, sentAt: Long) =
                entries.filter { it.atMillis >= sentAt - SLACK_MS && it.atMillis - sentAt <= REACH_MS }.minByOrNull { it.atMillis }

            val known = deleted.map { m ->
                val removal = byMessage[m.id] ?: listOfNotNull(first(byUser[m.userId].orEmpty(), m.sentAt), first(clears, m.sentAt)).minByOrNull { it.atMillis }
                RemovedMessage(m, removal)
            }
            val here = deleted.mapTo(HashSet()) { it.id }
            val unseen = byMessage.filterKeys { it !in here }.mapNotNull { (id, entry) ->
                val action = entry.event as ModEvent.Action
                val user = action.target ?: return@mapNotNull null
                RemovedMessage(
                    StoredMessage(id, action.channelId, user.id, user.login, user.display, action.messageText.orEmpty(), entry.atMillis, deleted = true),
                    entry,
                )
            }
            return (known + unseen).sortedWith(compareByDescending<RemovedMessage> { it.atMillis }.thenByDescending { it.message.sentAt })
        }
    }
}
