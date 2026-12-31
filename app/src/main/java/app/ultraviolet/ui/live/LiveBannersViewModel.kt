package app.ultraviolet.ui.live

import app.ultraviolet.background.screenScope
import app.ultraviolet.events.EventPrefs
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.live.LiveChannelEvents
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.events.ApproachingTrain
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.LiveSnapshot
import app.ultraviolet.twitch.live.PinnedChat
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.chat.DismissedBanners
import app.ultraviolet.ui.common.epochMillis
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A live event over a viewer's chat. Keys match the own-channel banners ("poll:<id>", ...) so dismissals carry over. */
sealed interface LiveBanner {
    val key: String

    /** The switch in Settings › Live events that it goes by. */
    val kind: EventPrefs.Kind
        get() = when (this) {
            is PollBanner, is PredictionBanner -> EventPrefs.Kind.Polls
            is HypeTrainBanner, is ApproachingBanner -> EventPrefs.Kind.Trains
            is PinBanner -> EventPrefs.Kind.Pins
        }

    data class PollBanner(val poll: Poll) : LiveBanner {
        override val key get() = "poll:" + poll.id
    }

    data class PredictionBanner(val prediction: Prediction) : LiveBanner {
        override val key get() = "prediction:" + prediction.id
    }

    data class HypeTrainBanner(val train: HypeTrain) : LiveBanner {
        override val key get() = "hype:" + train.id
    }

    data class ApproachingBanner(val train: ApproachingTrain) : LiveBanner {
        override val key get() = "hypesoon:" + train.id
    }

    data class PinBanner(val pin: PinnedChat) : LiveBanner {
        override val key get() = "pin:" + pin.id
    }
}

/**
 * Polls, predictions, hype trains and the pinned message of the channel being watched, for every viewer (Hermes,
 * see [LiveChannelEvents]); what is already running when the channel opens comes from the website's GraphQL. Ended
 * polls and predictions stay up for a while with their result; dismissed banners stay away ([DismissedBanners]).
 * On the user's own channel polls/predictions come from EventSub (ChannelChatViewModel) and moderators get the
 * moderator pin banner (ui/mod), so those are left out here.
 */
@HiltViewModel
class LiveBannersViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    private val live: LiveChannelEvents,
    private val session: SessionStore,
    private val modRoles: ModRoles,
    private val dismissed: DismissedBanners,
    eventPrefs: EventPrefs,
) : ViewModel(screenScope()) {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val state = LiveBannerState(viewModelScope)

    val banners: StateFlow<List<LiveBanner>> = combine(state.current, dismissed.version, eventPrefs.shown) { list, _, kinds ->
        list.filter { it.key !in dismissed && it.kind in kinds }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Reward names and costs learned from redemptions (for messages sent with a reward). */
    val rewardLabels: StateFlow<Map<String, app.ultraviolet.live.RewardLabel>> = live.rewardLabels

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val user = directory.userOnceReachable(login) ?: return
        val own = session.account?.userId == user.id
        state.skipPollsAndPredictions = own
        state.skipPins = own || (session.account != null && runCatching { modRoles.canModerate(user.id) }.getOrDefault(false))
        state.follow(live, user.id)
    }

    fun dismiss(key: String) = dismissed.add(key)
}

/**
 * The banner logic without Android (unit-tested): applies [LiveEvent]s, keeps ended polls/predictions/trains up for
 * a while with their result, drops pins when they run out. Runs its timers on [scope].
 */
class LiveBannerState(private val scope: CoroutineScope) {
    var skipPollsAndPredictions = false
    var skipPins = false

    private var poll: Poll? = null
    private var prediction: Prediction? = null
    private var train: HypeTrain? = null
    /** The train that just ended: an answer from a moment before must not bring it back. */
    private var endedTrain: String? = null
    private var approaching: ApproachingTrain? = null
    private var pin: PinnedChat? = null
    private val timers = HashMap<String, Job>()
    /** When an event last said something about the poll, the prediction and the pin (see [fill]). */
    private val toldAt = HashMap<String, Long>()

    val current = MutableStateFlow<List<LiveBanner>>(emptyList())

    /**
     * Keeps this up to date with [channelId]'s live events and with what is running there already: read when the
     * channel opens and again after a gap. Nothing while live events are switched off.
     */
    suspend fun follow(live: LiveChannelEvents, channelId: String): Unit = coroutineScope {
        // Events first, so nothing that happens while the snapshot loads is missed.
        launch { live.banners(channelId).collect(::apply) }
        launch { live.trainDetails(channelId).collect(::apply) }
        live.enabled.collectLatest { on ->
            if (!on) return@collectLatest fill(LiveSnapshot(), asked = System.currentTimeMillis())
            suspend fun read() {
                val asked = System.currentTimeMillis()
                live.snapshot(channelId)?.let { fill(it, asked) }
            }
            read()
            live.backAfterGap(channelId).collect { read() }
        }
    }

    @Synchronized
    fun apply(event: LiveEvent) {
        val now = System.currentTimeMillis()
        when (event) {
            is LiveEvent.PollChanged -> if (!skipPollsAndPredictions) {
                poll = event.poll
                toldAt["poll"] = now
                // No end message (missed): gone a little after its time ran out.
                val left = epochMillis(event.poll.startedAt)?.takeIf { event.poll.duration > 0 }?.let { it + event.poll.duration * 1000L - now }
                val active = event.poll.isActive
                expireWhen("poll", !active || left != null, if (active) (left ?: 0).coerceAtLeast(0) + POLL_GRACE_MS else RESULT_MS) {
                    if (poll?.id == event.poll.id) poll = null
                }
            }
            is LiveEvent.PredictionChanged -> if (!skipPollsAndPredictions) {
                prediction = event.prediction
                toldAt["prediction"] = now
                expireWhen("prediction", event.prediction.status in FINAL, RESULT_MS) { if (prediction?.id == event.prediction.id) prediction = null }
            }
            is LiveEvent.HypeTrainChanged -> {
                val t = event.train
                if (!t.ended && t.id == endedTrain) return
                train = merged(train, t)
                approaching = null
                timers.remove("approaching")?.cancel()
                if (t.ended) {
                    endedTrain = t.id
                    expireWhen("hype", true, HYPE_END_MS) { if (train?.id == t.id) train = null }
                } else {
                    // No end message (missed): gone a little after it would have run out.
                    val left = t.expiresAtMillis?.let { it - System.currentTimeMillis() } ?: HYPE_FALLBACK_MS
                    expireWhen("hype", true, left.coerceIn(0, HYPE_FALLBACK_MS) + HYPE_GRACE_MS) { if (train?.id == t.id) train = null }
                }
            }
            is LiveEvent.HypeTrainApproaching -> {
                approaching = event.train.takeIf { train == null }
                val left = event.train?.expiresAtMillis?.let { it - now } ?: HYPE_FALLBACK_MS
                expireWhen("approaching", approaching != null, left.coerceIn(0, HYPE_FALLBACK_MS)) { approaching = null }
            }
            is LiveEvent.Pinned -> if (!skipPins) {
                toldAt["pin"] = now
                setPin(event.pin)
            }
            is LiveEvent.PinTimingChanged -> pin?.takeIf { it.id == event.pinId }?.let { setPin(it.copy(endsAtMillis = event.endsAtMillis)) }
            is LiveEvent.Unpinned -> if (pin?.id == event.pinId) {
                pin = null
                timers.remove("pin")?.cancel()
            }
            else -> Unit
        }
        publish()
    }

    /**
     * What is running according to Twitch: put up where nothing is yet. With the time it was [asked], what isn't
     * running any more goes (its end was missed), unless an event told of it since.
     */
    @Synchronized
    fun fill(snapshot: LiveSnapshot, asked: Long = 0) {
        fun missed(name: String) = asked > 0 && (toldAt[name] ?: 0L) <= asked
        if (poll?.isActive == true && snapshot.poll?.takeIf { it.isActive }?.id != poll?.id && missed("poll")) {
            poll = null
            timers.remove("poll")?.cancel()
        }
        if (prediction?.let { it.status !in FINAL } == true && snapshot.prediction?.id != prediction?.id && missed("prediction")) prediction = null
        if (pin != null && snapshot.pin?.id != pin?.id && missed("pin")) {
            pin = null
            timers.remove("pin")?.cancel()
        }
        publish()
        if (poll == null) snapshot.poll?.takeIf { it.isActive }?.let { apply(LiveEvent.PollChanged("", it)) }
        if (prediction == null) snapshot.prediction?.takeIf { it.status !in FINAL }?.let { apply(LiveEvent.PredictionChanged("", it)) }
        if (train == null) snapshot.hypeTrain?.let { apply(LiveEvent.HypeTrainChanged(it)) }
        if (pin == null) snapshot.pin?.let { apply(LiveEvent.Pinned(it)) }
    }

    private fun setPin(p: PinnedChat) {
        pin = p
        val left = p.endsAtMillis?.let { it - System.currentTimeMillis() }
        expireWhen("pin", left != null, (left ?: 0).coerceAtLeast(0)) { if (pin?.id == p.id) pin = null }
    }

    /** (Re)arms the timer [name]: after [afterMs] [drop] runs; when [armed] is false the timer is just cancelled. */
    private fun expireWhen(name: String, armed: Boolean, afterMs: Long, drop: () -> Unit) {
        timers.remove(name)?.cancel()
        if (!armed) return
        timers[name] = scope.launch {
            delay(afterMs)
            synchronized(this@LiveBannerState) {
                drop()
                publish()
            }
        }
    }

    private fun publish() {
        current.value = listOfNotNull(
            pin?.let { LiveBanner.PinBanner(it) },
            train?.let { LiveBanner.HypeTrainBanner(it) },
            approaching?.let { LiveBanner.ApproachingBanner(it) },
            prediction?.let { LiveBanner.PredictionBanner(it) },
            poll?.let { LiveBanner.PollBanner(it) },
        )
    }

    companion object {
        /** How long a result stays up. */
        const val RESULT_MS = 90_000L
        const val HYPE_END_MS = 30_000L
        const val POLL_GRACE_MS = 30_000L
        private const val HYPE_FALLBACK_MS = 5 * 60_000L
        private const val HYPE_GRACE_MS = 15_000L

        /** The train [t] just heard of, with what was known of it [before]. */
        internal fun merged(before: HypeTrain?, t: HypeTrain): HypeTrain = when {
            before?.id != t.id -> t
            // The end message carries no level: keep the last one known.
            t.ended -> before.copy(endReason = t.endReason, expiresAtMillis = null)
            // An answer with the details, overtaken by a live message: only they are news.
            t.details != null && t.total < before.total -> before.copy(details = t.details)
            else -> t.copy(details = t.details ?: before.details)
        }

        /** Predictions that are over (RESOLVE_PENDING / CANCEL_PENDING: still deciding, kept up). */
        val FINAL = setOf("RESOLVED", "CANCELED")
    }
}
