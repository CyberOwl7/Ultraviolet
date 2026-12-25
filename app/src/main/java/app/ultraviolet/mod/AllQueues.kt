package app.ultraviolet.mod

import app.ultraviolet.twitch.helix.UnbanRequest
import app.ultraviolet.twitch.moderation.ModEvent
import app.ultraviolet.ui.common.epochMillis

/** What kinds of things wait for a moderator. */
enum class QueueKind { AutoMod, UnbanRequests, Suspicious }

/** One thing that waits for a moderator in one of their channels ([channelId]). */
sealed interface QueueItem {
    val channelId: String
    /** When it came (epoch ms; 0: unknown). */
    val at: Long
    val kind: QueueKind
    val key: String

    data class Held(val item: ModEvent.AutoModHeld) : QueueItem {
        override val channelId get() = item.channelId
        override val at = epochMillis(item.heldAt) ?: 0L
        override val kind get() = QueueKind.AutoMod
        override val key get() = "a:" + item.messageId
    }

    data class Unban(override val channelId: String, val request: UnbanRequest) : QueueItem {
        override val at = epochMillis(request.createdAt) ?: 0L
        override val kind get() = QueueKind.UnbanRequests
        override val key get() = "u:$channelId:" + request.id
    }

    /** A suspicious user's newest message, of [count] while the app listened. */
    data class Suspect(val message: ModEvent.SuspiciousMessage, val count: Int) : QueueItem {
        override val channelId get() = message.channelId
        override val at = epochMillis(message.timestamp) ?: 0L
        override val kind get() = QueueKind.Suspicious
        override val key get() = "s:$channelId:" + message.user.id
    }
}

/** The queues of all channels a moderator looks after, as one list. */
object AllQueues {
    /**
     * Channels followed at once: each takes 5 of the 300 events Twitch allows one connection, which open chats need too
     * (about 25 each).
     */
    const val MAX_CHANNELS = 35

    /**
     * What waits in [feeds] (channel ID to feed), newest first. Suspicious users come once per channel, and not while their
     * newest message is one of [seen] (message IDs the user has put away).
     */
    fun merge(feeds: Map<String, ChannelModFeed>, seen: Set<String> = emptySet()): List<QueueItem> = feeds.flatMap { (channelId, feed) ->
        val suspects = feed.suspicious.groupBy { it.user.id }.values // newest first, as in the feed
            .filter { it.first().messageId !in seen }
            .map { QueueItem.Suspect(it.first(), it.size) }
        feed.autoMod.map(QueueItem::Held) + feed.unbanRequests.map { QueueItem.Unban(channelId, it) } + suspects
    }.distinctBy { it.key }.sortedByDescending { it.at }
}
