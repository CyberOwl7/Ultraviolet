package app.ultraviolet.twitch.live

import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.chat.NoticeCategory
import app.ultraviolet.twitch.chat.NoticeInfo
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.twitch.text.CoreCount
import app.ultraviolet.twitch.text.CoreText
import java.time.Instant

/**
 * What makes notices for one channel's chat out of events that aren't chat notices on Twitch. The second line of a card
 * is its `detail` parameter. Keep one per open chat; the notices' IDs are the same when the same thing is told again, so
 * chat drops repeats.
 */
abstract class CardMaker(private val channelId: String, protected val now: () -> Long) {
    /** IDs of the cards already made (the last [REMEMBERED]). */
    private val told = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > REMEMBERED
    }

    protected fun isTold(id: String): Boolean = id in told

    /** A card not made before, else null. */
    protected fun card(
        category: NoticeCategory, id: String, text: String, detail: String = "",
        userId: String = "", login: String = "", name: String = "", params: Map<String, String> = emptyMap(),
    ): ChatEvent.Notice? = if (told.put(id, Unit) == null) {
        notice(category, id, text, userId, login, name, if (detail.isBlank()) params else params + ("detail" to detail))
    } else {
        null
    }

    protected fun notice(
        category: NoticeCategory, id: String, text: String, userId: String, login: String, name: String, params: Map<String, String>,
    ) = ChatEvent.Notice(
        id = id,
        kind = category.name.lowercase(),
        text = text,
        userMessage = null,
        info = NoticeInfo(
            category, channelId = channelId, userId = userId, login = login, displayName = name,
            timestamp = Instant.ofEpochMilli(now()).toString(), params = params,
        ),
    )

    private companion object {
        const val REMEMBERED = 1_000
    }
}

/**
 * Cards for one channel's chat, made from what only comes over Hermes: polls, predictions, hype trains, pins and raids
 * out (which also have banners), and shoutouts. One per thing worth a line: a poll's start and its result, not every
 * vote.
 */
class LiveEventCards(channelId: String, now: () -> Long = System::currentTimeMillis) : CardMaker(channelId, now) {
    private var train: HypeTrain? = null

    /** The card for [event], or null when it's nothing new. */
    @Synchronized
    fun of(event: LiveEvent): ChatEvent.Notice? = when (event) {
        is LiveEvent.PollChanged -> poll(event.poll)
        is LiveEvent.PredictionChanged -> prediction(event.prediction)
        is LiveEvent.HypeTrainChanged -> hypeTrain(event.train)
        is LiveEvent.HypeTrainNews -> hypeTrainNews(event)
        is LiveEvent.Pinned -> pinned(event.pin)
        is LiveEvent.Unpinned -> card(NoticeCategory.PIN, "unpin-${event.pinId}", CoreText.MESSAGE_UNPINNED())
        else -> null
    }

    /** A raid out of the channel: announced, gone or called off; the countdown is the banner's. */
    @Synchronized
    fun of(event: RaidEvent): ChatEvent.Notice? {
        val raid = event.raid
        val gone = "raid-${raid.id}"
        val off = "$gone-off"
        val (id, text) = when (event) {
            is RaidEvent.Update -> if (isTold(gone) || isTold(off)) return null else "$gone-start" to CoreText.RAID_ABOUT_TO_START(raid.targetName)
            is RaidEvent.Go -> gone to CoreCount.RAIDING(raid.viewers, raid.targetName)
            is RaidEvent.Cancelled -> off to CoreText.RAID_CALLED_OFF(raid.targetName)
        }
        return card(NoticeCategory.RAID_OUT, id, text, userId = raid.targetId, login = raid.targetLogin, name = raid.targetName)
    }

    private fun pinned(p: PinnedChat): ChatEvent.Notice? {
        val by = p.pinnedBy.ifBlank { null }
        val text = when {
            p.type == "PAID" -> CoreText.HYPE_CHAT_PINNED()
            by != null -> CoreText.MESSAGE_PINNED_BY(by)
            else -> CoreText.MESSAGE_PINNED()
        }
        return card(NoticeCategory.PIN, "pin-${p.id}", text, listOf(p.senderName, p.text).filter { it.isNotBlank() }.joinToString(": "))
    }

    /** Shoutouts come once each: never held back. */
    fun of(s: Shoutout): ChatEvent.Notice = notice(
        NoticeCategory.SHOUTOUT, "shoutout-${s.id}", CoreText.SHOUTOUT_TO(s.targetName),
        userId = s.targetId, login = s.targetLogin, name = s.targetName, params = mapOf("by" to s.byLogin),
    )

    private fun poll(p: Poll): ChatEvent.Notice? {
        val start = "poll-${p.id}-start"
        val end = "poll-${p.id}-end"
        return when (p.status) {
            "ACTIVE" -> if (isTold(end)) null else card(NoticeCategory.POLL, start, CoreText.POLL(p.title), p.choices.joinToString(" · ") { it.title })
            "COMPLETED", "TERMINATED" -> {
                val most = p.choices.maxOfOrNull { it.votes } ?: 0
                val detail = if (most == 0) CoreText.NO_VOTES() else {
                    val winners = p.choices.filter { it.votes == most }
                    val share = percent(most.toLong(), p.totalVotes.toLong())
                    (if (winners.size > 1) CoreCount.POLL_TIE else CoreCount.POLL_WINNER)(most, winners.joinToString(", ") { it.title }, share)
                }
                card(NoticeCategory.POLL, end, CoreText.POLL_ENDED(p.title), detail)
            }
            else -> null // archived (after its result) or removed by Twitch
        }
    }

    private fun prediction(p: Prediction): ChatEvent.Notice? {
        fun id(step: String) = "prediction-${p.id}-$step"
        val total = p.outcomes.sumOf { it.channelPoints }
        val over = isTold(id("end"))
        return when (p.status) {
            "ACTIVE" -> if (over || isTold(id("locked"))) null
            else card(NoticeCategory.PREDICTION, id("start"), CoreText.PREDICTION(p.title), p.outcomes.joinToString(" · ") { it.title })
            "LOCKED" -> if (over) null else card(
                NoticeCategory.PREDICTION, id("locked"), CoreText.PREDICTION_CLOSED(p.title),
                p.outcomes.joinToString(" · ") { o -> if (total > 0) CoreText.OUTCOME_SHARE(o.title, percent(o.channelPoints, total)) else o.title },
            )
            "RESOLVED" -> {
                val winner = p.outcomes.firstOrNull { it.id == p.winningOutcomeId }
                card(
                    NoticeCategory.PREDICTION, id("end"), CoreText.PREDICTION_RESULT(p.title),
                    winner?.let { w -> if (w.users > 0) CoreCount.PREDICTION_PAID(w.users, w.title, CoreCount.POINTS(total)) else w.title }.orEmpty(),
                )
            }
            "CANCELED" -> card(NoticeCategory.PREDICTION, id("end"), CoreText.PREDICTION_CANCELED(p.title))
            else -> null // being resolved or canceled: the next message says how it went
        }
    }

    private fun hypeTrain(t: HypeTrain): ChatEvent.Notice? {
        val end = "hype-${t.id}-end"
        if (!t.ended) {
            if (isTold(end)) return null
            val start = "hype-${t.id}-start"
            val seen = train?.takeIf { it.id == t.id && isTold(start) }
            train = t
            if (seen == null) return card(NoticeCategory.HYPE_TRAIN, start, if (t.level > 1) CoreText.HYPE_TRAIN_AT_LEVEL(t.level) else CoreText.HYPE_TRAIN_STARTED())
            return if (t.level > seen.level) card(NoticeCategory.HYPE_TRAIN, "hype-${t.id}-${t.level}", CoreText.HYPE_TRAIN_REACHED_LEVEL(t.level)) else null
        }
        // The end carries no level: the last one heard of, if this train was seen running.
        val level = train?.takeIf { it.id == t.id }?.level
        train = null
        return card(NoticeCategory.HYPE_TRAIN, end, if (level != null) CoreText.HYPE_TRAIN_ENDED_AT_LEVEL(level) else CoreText.HYPE_TRAIN_ENDED())
    }

    private fun percent(part: Long, whole: Long): Long = if (whole <= 0) 0 else Math.round(part * 100.0 / whole)

    private fun hypeTrainNews(e: LiveEvent.HypeTrainNews): ChatEvent.Notice? {
        // These have no ID of their own to rely on: one of each per train, and per a while where none runs.
        val which = train?.id ?: (now() / NEWS_AGAIN_MS).toString()
        return when (e.kind) {
            LiveEvent.HypeTrainNews.Kind.APPROACHING ->
                card(NoticeCategory.HYPE_TRAIN, "hype-soon-${e.id.ifEmpty { which }}", CoreText.HYPE_TRAIN_SOON())
            LiveEvent.HypeTrainNews.Kind.CONDUCTOR -> {
                val what = when (e.source) {
                    "SUBS" -> CoreText.HYPE_TRAIN_LEADER_SUBS
                    "BITS" -> CoreText.HYPE_TRAIN_LEADER_BITS
                    else -> CoreText.HYPE_TRAIN_LEADER
                }
                card(NoticeCategory.HYPE_TRAIN, "hype-lead-$which-${e.source}-${e.userName}", what(e.userName))
            }
            LiveEvent.HypeTrainNews.Kind.READY_AGAIN -> card(NoticeCategory.HYPE_TRAIN, "hype-ready-$which", CoreText.HYPE_TRAIN_READY())
        }
    }

    companion object {
        private const val NEWS_AGAIN_MS = 15 * 60_000L

        /** What a viewer's gift of points to a community goal is in chat: a redemption line of its own kind. */
        fun redemptionOf(e: LiveEvent.GoalContribution): ChatEvent =
            ChatEvent.ChannelActivity(StreamEvent.RedemptionAdded(e.redemption, e.redemption.redeemedAt, kind = StreamEvent.RedemptionAdded.GOAL))

        fun redemptionOf(e: LiveEvent.Redeemed): ChatEvent = ChatEvent.ChannelActivity(
            StreamEvent.RedemptionAdded(e.redemption, e.redemption.redeemedAt, kind = e.kind, bits = e.bits, emote = e.emote),
        )
    }
}
