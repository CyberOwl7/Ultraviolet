package app.ultraviolet.ui.live

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.live.LiveChannelEvents
import app.ultraviolet.mod.ModRoles
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.live.HypeTrain
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.twitch.live.PinnedChat
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.chat.DismissedBanners
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A live event over a viewer's chat. Keys match the own-channel banners ("poll:<id>", ...) so dismissals carry over. */
sealed interface LiveBanner {
    val key: String

    data class PollBanner(val poll: Poll) : LiveBanner {
        override val key get() = "poll:" + poll.id
    }

    data class PredictionBanner(val prediction: Prediction) : LiveBanner {
        override val key get() = "prediction:" + prediction.id
    }

    data class HypeTrainBanner(val train: HypeTrain) : LiveBanner {
        override val key get() = "hype:" + train.id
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
) : ViewModel() {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val state = LiveBannerState(viewModelScope)

    val banners: StateFlow<List<LiveBanner>> = combine(state.current, dismissed.version) { list, _ ->
        list.filter { it.key !in dismissed }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Reward names and costs learned from redemptions (for messages sent with a reward). */
    val rewardLabels: StateFlow<Map<String, app.ultraviolet.live.RewardLabel>> = live.rewardLabels

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val user = runCatching { directory.user(login) }.getOrNull() ?: return
        val own = session.account?.userId == user.id
        state.skipPollsAndPredictions = own
        state.skipPins = own || (session.account != null && runCatching { modRoles.canModerate(user.id) }.getOrDefault(false))
        // Events first, so nothing that happens while the snapshot loads is missed; the snapshot only fills gaps.
        viewModelScope.launch { live.banners(user.id).collect(state::apply) }
        live.snapshot(user.id)?.let(state::fill)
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
    private var pin: PinnedChat? = null
    private val timers = HashMap<String, Job>()

    val current = MutableStateFlow<List<LiveBanner>>(emptyList())

    @Synchronized
    fun apply(event: LiveEvent) {
        when (event) {
            is LiveEvent.PollChanged -> if (!skipPollsAndPredictions) {
                poll = event.poll
                expireWhen("poll", !event.poll.isActive, RESULT_MS) { if (poll?.id == event.poll.id) poll = null }
            }
            is LiveEvent.PredictionChanged -> if (!skipPollsAndPredictions) {
                prediction = event.prediction
                expireWhen("prediction", event.prediction.status in FINAL, RESULT_MS) { if (prediction?.id == event.prediction.id) prediction = null }
            }
            is LiveEvent.HypeTrainChanged -> {
                val t = event.train
                val before = train
                // The end message carries no level: keep the last one known.
                train = if (t.ended && before != null && before.id == t.id) before.copy(endReason = t.endReason, expiresAtMillis = null) else t
                if (t.ended) {
                    expireWhen("hype", true, HYPE_END_MS) { if (train?.id == t.id) train = null }
                } else {
                    // No end message (missed): gone a little after it would have run out.
                    val left = t.expiresAtMillis?.let { it - System.currentTimeMillis() } ?: HYPE_FALLBACK_MS
                    expireWhen("hype", true, left.coerceIn(0, HYPE_FALLBACK_MS) + HYPE_GRACE_MS) { if (train?.id == t.id) train = null }
                }
            }
            is LiveEvent.Pinned -> if (!skipPins) setPin(event.pin)
            is LiveEvent.PinTimingChanged -> pin?.takeIf { it.id == event.pinId }?.let { setPin(it.copy(endsAtMillis = event.endsAtMillis)) }
            is LiveEvent.Unpinned -> if (pin?.id == event.pinId) {
                pin = null
                timers.remove("pin")?.cancel()
            }
            else -> Unit
        }
        publish()
    }

    /** What was already running when the channel opened; only where no event said otherwise yet. */
    @Synchronized
    fun fill(snapshot: app.ultraviolet.twitch.live.LiveSnapshot) {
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
            prediction?.let { LiveBanner.PredictionBanner(it) },
            poll?.let { LiveBanner.PollBanner(it) },
        )
    }

    companion object {
        /** How long a result stays up. */
        const val RESULT_MS = 90_000L
        const val HYPE_END_MS = 30_000L
        private const val HYPE_FALLBACK_MS = 5 * 60_000L
        private const val HYPE_GRACE_MS = 15_000L

        /** Predictions that are over (RESOLVE_PENDING / CANCEL_PENDING: still deciding, kept up). */
        val FINAL = setOf("RESOLVED", "CANCELED")
    }
}
