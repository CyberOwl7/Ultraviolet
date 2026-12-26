package app.ultraviolet.live

import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.emotes.LiveEmotes
import app.ultraviolet.session.SessionStore
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatEvent
import app.ultraviolet.twitch.events.HypeTrainGql
import app.ultraviolet.twitch.live.ChannelEventCards
import app.ultraviolet.twitch.live.HermesClient
import app.ultraviolet.twitch.live.HermesEvent
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveEventCards
import app.ultraviolet.twitch.live.LiveEventParser
import app.ultraviolet.twitch.live.LiveSnapshot
import app.ultraviolet.twitch.live.LiveStateGql
import app.ultraviolet.twitch.live.LiveTopics
import app.ultraviolet.twitch.live.TopicSignal
import app.ultraviolet.twitch.live.watch
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.stream.StreamEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What viewers see live in a channel besides chat, from Twitch's Hermes socket ([HermesClient]): polls,
 * predictions, hype trains, pinned messages and channel point redemptions, plus the viewer's own points events for
 * whoever wants them ([userPoints]). Everything here fails softly: a refused topic just shows nothing (and leaves a
 * line in Settings › Debug under "live").
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LiveChannelEvents @Inject constructor(
    private val hermes: HermesClient,
    private val state: LiveStateGql,
    private val prefs: LiveEventsPrefs,
    private val session: SessionStore,
    private val webLogin: WebLoginStore,
    private val directory: ChannelDirectory,
    private val liveEmotes: LiveEmotes,
    private val stream: LiveStreamEvents,
    private val trains: HypeTrainGql,
) {
    private val _rewardLabels = MutableStateFlow<Map<String, RewardLabel>>(emptyMap())
    /** Reward ID -> name and cost, learned from redemptions seen (so messages sent with a reward can be labelled). */
    val rewardLabels: StateFlow<Map<String, RewardLabel>> = _rewardLabels.asStateFlow()

    private fun cards(channelId: String, own: ChannelEventCards): Flow<ChatEvent> = flow {
        val cards = LiveEventCards(channelId)
        emitAll(
            merge(
                whileOn(channelId, LiveTopics.polls(channelId), LiveTopics.predictions(channelId), LiveTopics.hypeTrain(channelId), LiveTopics.hypeTrainV2(channelId), LiveTopics.pins(channelId)).mapNotNull(cards::of),
                stream.raids(channelId).mapNotNull(cards::of),
                stream.shoutouts(channelId).map(cards::of),
                stream.playback(channelId).mapNotNull(own::of),
                whileOn(channelId, LiveTopics.streamInfo(channelId), LiveTopics.goals(channelId)).mapNotNull(own::of),
                userPoints().filter { it.channel == channelId }.mapNotNull(own::of),
            ),
        )
    }

    /** Poll, prediction, hype train and pin events of [channelId] while collected (nothing when switched off). */
    fun banners(channelId: String): Flow<LiveEvent> =
        whileOn(channelId, LiveTopics.polls(channelId), LiveTopics.predictions(channelId), LiveTopics.hypeTrain(channelId), LiveTopics.hypeTrainV2(channelId), LiveTopics.pins(channelId))

    /**
     * What [banners]' messages don't have: what kind of hype train it is, who drives it, what there is to win, and one about
     * to start. Read when collected and after messages on trains, at most every [TRAIN_READ_MS].
     */
    fun trainDetails(channelId: String): Flow<LiveEvent> = prefs.enabled.flatMapLatest { on ->
        if (!on || channelId.isBlank()) return@flatMapLatest emptyFlow()
        val news = listOf(LiveTopics.hypeTrain(channelId), LiveTopics.hypeTrainV2(channelId)).map { hermes.topic(it) }.merge().filter { it is HermesEvent.Message }
        flow {
            merge(flowOf(null), news).conflate().collect {
                catching { trains.current(channelId) }.orElse { e ->
                    DebugLog.warn(TAG, "Hype train details not available: ${e.javaClass.simpleName}")
                    null
                }?.let { found ->
                    found.train?.let { emit(LiveEvent.HypeTrainChanged(it)) }
                    emit(LiveEvent.HypeTrainApproaching(channelId, found.approaching))
                }
                delay(TRAIN_READ_MS)
            }
        }
    }

    /** Whether live events are switched on (Settings). */
    val enabled: Flow<Boolean> = prefs.enabled

    /** Each time [channelId]'s [banners] come again after a gap (socket down): one may have ended meanwhile. */
    fun backAfterGap(channelId: String): Flow<Unit> = hermes.watch(LiveTopics.polls(channelId))
        .mapNotNull { (it as? TopicSignal.Live)?.on }
        .dropWhile { !it }
        .distinctUntilChanged()
        .drop(1)
        .mapNotNull { on -> if (on) Unit else null }

    /** The events of [topics], all of [channelId]; none while live events are switched off. */
    private fun whileOn(channelId: String, vararg topics: String): Flow<LiveEvent> = prefs.enabled.flatMapLatest { on ->
        if (on && channelId.isNotBlank()) topics.map { hermes.topic(it).parsed() }.merge() else emptyFlow()
    }

    /** What is running in [channelId] right now (website GraphQL), or null when Twitch didn't answer. */
    suspend fun snapshot(channelId: String): LiveSnapshot? = catching {
        state.snapshot(channelId)
    }.orElse { e ->
        DebugLog.warn(TAG, "Current poll/prediction/pin not available: ${e.javaClass.simpleName}")
        null
    }

    /**
     * Chat extras for [channelId]'s chat (channel screen and multi-view): channel point redemptions and power-ups as
     * [ChatEvent.ChannelActivity] lines for viewers, cards for polls, predictions, hype trains, pins, raids out and
     * shoutouts ([LiveEventCards]), rows for the stream itself, its ads, rewards and goals and the viewer's own points
     * ([cards]), and 7TV's live emote changes (also applied to RoomEmotes). Rewards with text are left out: they arrive
     * as chat messages already (with their reward ID). On the user's own channel EventSub brings redemptions, so Hermes'
     * ones aren't used.
     */
    fun chatEvents(channelId: String, cards: ChannelEventCards): Flow<ChatEvent> =
        merge(redemptions(channelId, cards), cards(channelId, cards), liveEmotes.follow(channelId))

    private fun redemptions(channelId: String, cards: ChannelEventCards): Flow<ChatEvent> = whileOn(channelId, LiveTopics.redemptions(channelId)).mapNotNull { e ->
        cards.of(e)?.let { return@mapNotNull it }
        if (e is LiveEvent.GoalContribution) return@mapNotNull LiveEventCards.redemptionOf(e)
        val r = e as? LiveEvent.Redeemed ?: return@mapNotNull null
        val reward = r.redemption.reward
        if (!r.powerUp || r.kind == StreamEvent.RedemptionAdded.CUSTOM_POWER_UP) remember(reward.id, RewardLabel(reward.title, reward.cost.takeIf { it > 0 }, r.bits))
        // A power-up always goes on to chat, which leaves out the ones its messages show (ChatReducer).
        if ((r.inputRequired && !r.powerUp) || session.account?.userId == channelId) null else LiveEventCards.redemptionOf(r)
    }

    /**
     * Live changes to [channelId]'s rewards while collected (the rewards sheet): redemptions by anyone (a reward rests
     * or sells out) and [LiveEvent.RewardUpdated] (the streamer paused it, it rested, came back in stock). Shares the
     * Hermes topic with [chatEvents]; nothing when live events are off.
     */
    fun rewardChanges(channelId: String): Flow<LiveEvent> = whileOn(channelId, LiveTopics.redemptions(channelId))
        .filter { it is LiveEvent.RewardUpdated || (it is LiveEvent.Redeemed && !it.powerUp) }

    /**
     * The viewer's own channel points events ([LiveEvent.PointsEarned], [LiveEvent.ClaimAvailable]) in every channel,
     * while collected. Needs the twitch.tv web login (Hermes refuses the topic anonymously: SUB007); without one,
     * or if Twitch refuses, the flow just stays quiet. For the channel points features (claiming on
     * `claim-available` instead of polling).
     */
    fun userPoints(): Flow<LiveEvent> = userPointsFeed().mapNotNull { (it as? PointsSignal.Event)?.event }

    /**
     * [userPoints] plus whether the topic is being delivered right now ([PointsSignal.Live]), so the channel points
     * row polls only while it isn't (no web login, live events off, socket down, topic refused).
     */
    fun userPointsFeed(): Flow<PointsSignal> = combine(webLogin.login, prefs.enabled, ::Pair).flatMapLatest { (login, on) ->
        if (login == null || !on) {
            flowOf(PointsSignal.Live(false))
        } else {
            flow<PointsSignal> {
                emit(PointsSignal.Live(false))
                // Asked until Twitch answers: this flow is collected for a whole viewing or lurk, and given up on after
                // one dropout it stayed quiet for all of it (no streak bonus, no balance).
                val userId = directory.userOnceReachable(login)?.id
                if (userId == null) {
                    DebugLog.warn(TAG, "Points events: couldn't look up the web login's user ID")
                    return@flow
                }
                val topic = LiveTopics.userPoints(userId)
                emitAll(
                    hermes.watch(topic, auth = true).mapNotNull { s ->
                        when (s) {
                            is TopicSignal.Live -> PointsSignal.Live(s.on)
                            is TopicSignal.Message -> parse(topic, s.type, s.payload)?.let { PointsSignal.Event(it) }
                        }
                    },
                )
            }
        }
    }

    private fun parse(topic: String, type: String, payload: kotlinx.serialization.json.JsonObject): LiveEvent? =
        LiveEventParser.parse(topic, type, payload).also {
            if (it == null && type !in IGNORED) DebugLog.log(TAG, "Unhandled ${HermesClient.topicKind(topic)} message: ${type.take(40)}")
        }

    private fun Flow<HermesEvent>.parsed(): Flow<LiveEvent> = mapNotNull { e -> if (e is HermesEvent.Message) parse(e.topic, e.type, e.payload) else null }

    private fun remember(rewardId: String, label: RewardLabel) {
        if (rewardId.isEmpty() || label.title.isEmpty()) return
        _rewardLabels.update { if (it[rewardId] == label) it else (it - rewardId + (rewardId to label)).entries.toList().takeLast(MAX_TITLES).associate { e -> e.toPair() } }
    }

    /** The channel one of the viewer's own events is about. */
    private val LiveEvent.channel: String?
        get() = when (this) {
            is LiveEvent.PointsEarned -> channelId
            is LiveEvent.PointsSpent -> channelId
            is LiveEvent.ClaimAvailable -> channelId
            else -> null
        }

    private companion object {
        const val TAG = "live"
        const val MAX_TITLES = 300
        const val TRAIN_READ_MS = 8_000L

        /** Message types known and not used (so they don't fill the debug log). */
        val IGNORED = setOf(
            "custom-reward-updated", "redemption-status-update", "hype-train-rewards", "reward-redeemed",
            "automatic-reward-redeemed",
        )
    }
}

/** What [LiveChannelEvents.userPointsFeed] emits. */
sealed interface PointsSignal {
    /** The viewer's points topic is (true) or isn't (false) being delivered right now. */
    data class Live(val on: Boolean) : PointsSignal
    data class Event(val event: LiveEvent) : PointsSignal
}

/** A reward as chat labels it: its name and, when known, its cost in points, or in [bits] for a custom power-up. */
data class RewardLabel(val title: String, val cost: Long? = null, val bits: Long? = null)
