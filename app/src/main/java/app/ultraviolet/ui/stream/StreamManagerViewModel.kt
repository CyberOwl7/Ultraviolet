package app.ultraviolet.ui.stream

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ultraviolet.R
import app.ultraviolet.language.AppTexts
import app.ultraviolet.live.LiveStreamEvents
import app.ultraviolet.session.SessionStore
import app.ultraviolet.stream.StreamPresetStore
import app.ultraviolet.twitch.TwitchApiException
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.helix.AdSchedule
import app.ultraviolet.twitch.helix.Category
import app.ultraviolet.twitch.helix.ChannelSearchResult
import app.ultraviolet.twitch.helix.CustomReward
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.helix.PredictionEnd
import app.ultraviolet.twitch.helix.Redemption
import app.ultraviolet.twitch.helix.RewardDraft
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.helix.cancelRaid
import app.ultraviolet.twitch.helix.createClip
import app.ultraviolet.twitch.helix.createCustomReward
import app.ultraviolet.twitch.helix.createPoll
import app.ultraviolet.twitch.helix.createPrediction
import app.ultraviolet.twitch.helix.createStreamMarker
import app.ultraviolet.twitch.helix.deleteCustomReward
import app.ultraviolet.twitch.helix.endPoll
import app.ultraviolet.twitch.helix.endPrediction
import app.ultraviolet.twitch.helix.getAdSchedule
import app.ultraviolet.twitch.helix.getChannelInformation
import app.ultraviolet.twitch.helix.getClips
import app.ultraviolet.twitch.helix.getCustomRewards
import app.ultraviolet.twitch.helix.getPolls
import app.ultraviolet.twitch.helix.getPredictions
import app.ultraviolet.twitch.helix.getOpenRedemptions
import app.ultraviolet.twitch.helix.modifyChannelInformation
import app.ultraviolet.twitch.helix.searchCategories
import app.ultraviolet.twitch.helix.snoozeNextAd
import app.ultraviolet.twitch.helix.startCommercial
import app.ultraviolet.twitch.helix.startRaid
import app.ultraviolet.twitch.helix.updateCustomReward
import app.ultraviolet.twitch.helix.updateRedemptionStatus
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.twitch.stream.StreamEvents
import app.ultraviolet.twitch.stream.StreamPreset
import app.ultraviolet.twitch.stream.StreamPresets
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import app.ultraviolet.ui.common.epochMillis
import java.io.IOException

/** A snackbar line, optionally with a link to open (e.g. a new clip's editor). */
data class StreamMessage(val text: UiText, val actionLabel: UiText? = null, val url: String? = null)

data class OverviewState(
    val loading: Boolean = true,
    /** The live stream, or null while offline. */
    val stream: Stream? = null,
    val adSchedule: AdSchedule? = null,
    /** While an ad break runs: when it ends (epoch ms). */
    val adBreakEndsAt: Long? = null,
    val busy: Set<OverviewAction> = emptySet(),
)

enum class OverviewAction { Snooze, RunAd, Marker, Clip }

data class InfoState(
    val loaded: Boolean = false,
    /** Why it couldn't be loaded. */
    val problem: UiText? = null,
    val title: String = "",
    val category: Category? = null,
    val tags: List<String> = emptyList(),
    val language: String = "",
    val saving: Boolean = false,
)

data class PollsState(
    val loading: Boolean = true,
    /** The latest poll (running or ended). */
    val poll: Poll? = null,
    /** The latest prediction (running, locked or ended). */
    val prediction: Prediction? = null,
    val busy: Boolean = false,
    /** Why the poll or prediction under way couldn't be read. */
    val problem: UiText? = null,
)

data class RewardsState(
    val loading: Boolean = true,
    val rewards: List<CustomReward> = emptyList(),
    /** Rewards this app created: the only ones Twitch lets it change or fulfil/refund. */
    val manageable: Set<String> = emptySet(),
    /** Open redemptions, oldest first. */
    val queue: List<Redemption> = emptyList(),
    /** Why rewards can't be shown at all (e.g. not an Affiliate). */
    val unavailable: UiText? = null,
    /** Redemptions and rewards (their IDs, [NEW_REWARD] for one being created) with a request out. */
    val busy: Set<String> = emptySet(),
) {
    companion object {
        const val NEW_REWARD = "new"
    }
}

data class RaidTarget(val id: String, val login: String, val name: String)

data class RaidState(
    val followed: List<Stream>? = null,
    val query: String = "",
    val results: List<ChannelSearchResult> = emptyList(),
    /** A raid out of the channel that hasn't gone yet (Twitch counts down 90 s), started here or elsewhere. */
    val pending: RaidTarget? = null,
    val busy: Boolean = false,
)

/** One line of the activity feed. */
data class ActivityEntry(val id: Long, val event: StreamEvent)

/**
 * The Twitch side of the stream manager, for the logged-in user's own channel: live state and ads, stream info
 * and presets, polls and predictions, channel point redemptions, raids, and an activity feed. One EventSub
 * subscription set (shared socket, see [EventSubClient]) feeds all tabs while this screen is in the back stack;
 * viewer count and ad schedule, which EventSub doesn't push, are polled once a minute while the screen is visible.
 */
@OptIn(FlowPreview::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class StreamManagerViewModel @Inject constructor(
    private val helix: HelixClient,
    private val eventSub: EventSubClient,
    session: SessionStore,
    private val presetStore: StreamPresetStore,
    private val network: app.ultraviolet.channels.NetworkContacts,
    private val liveStream: LiveStreamEvents,
) : ViewModel() {
    private val me: String = session.account?.userId.orEmpty()
    val login: String = session.account?.login.orEmpty()

    private val _overview = MutableStateFlow(OverviewState())
    val overview: StateFlow<OverviewState> = _overview.asStateFlow()

    private val _info = MutableStateFlow(InfoState())
    val info: StateFlow<InfoState> = _info.asStateFlow()

    private val _polls = MutableStateFlow(PollsState())
    val polls: StateFlow<PollsState> = _polls.asStateFlow()

    private val _rewards = MutableStateFlow(RewardsState())
    val rewards: StateFlow<RewardsState> = _rewards.asStateFlow()

    private val _raid = MutableStateFlow(RaidState())
    val raid: StateFlow<RaidState> = _raid.asStateFlow()

    private val _activity = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val activity: StateFlow<List<ActivityEntry>> = _activity.asStateFlow()

    /** EventSub types Twitch refused (usually a permission the login lacks). */
    private val _missingEvents = MutableStateFlow<Set<String>>(emptySet())
    val missingEvents: StateFlow<Set<String>> = _missingEvents.asStateFlow()

    private val _messages = Channel<StreamMessage>(Channel.BUFFERED)
    val messages: Flow<StreamMessage> = _messages.receiveAsFlow()

    val presets: StateFlow<List<StreamPreset>> =
        presetStore.presets.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val categoryQuery = MutableStateFlow("")
    val categoryResults: StateFlow<List<Category>> = categoryQuery
        .debounce(300)
        .distinctUntilChanged()
        .mapLatest { q -> if (q.isBlank()) emptyList() else catching { helix.searchCategories(q.trim()) }.getOrDefault(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val raidQuery = MutableStateFlow("")
    private var nextActivityId = 0L
    private var polling: Job? = null
    private var raidTimeout: Job? = null
    private val ownRaid = OwnRaid(me)

    init {
        viewModelScope.launch {
            eventSub.subscribe(StreamEvents.specs(me)).collect { e ->
                when (e) {
                    is EventSubEvent.Notification -> StreamEvents.parse(e.message)?.let(::onEvent)
                    is EventSubEvent.Failed -> _missingEvents.update { it + e.spec.type }
                    EventSubEvent.Subscribed -> Unit
                }
            }
        }
        // A raid started before this screen was opened (again), with /raid or on twitch.tv can be cancelled here too.
        viewModelScope.launch {
            liveStream.raids(me).collect { e ->
                when (val change = ownRaid.next(e)) {
                    is OwnRaid.Pending -> raidPending(change.target, RAID_SILENT_MS)
                    OwnRaid.Over -> raidOver()
                    OwnRaid.Unchanged -> Unit
                }
            }
        }
        viewModelScope.launch {
            raidQuery.debounce(300).distinctUntilChanged().collect { q ->
                val found = if (q.isBlank()) emptyList() else catching { helix.searchChannels(q.trim(), liveOnly = true) }.getOrDefault(emptyList())
                _raid.update { it.copy(results = found.filter { r -> r.id != me }.distinctBy { r -> r.id }) }
            }
        }
        loadInfo()
        loadPolls()
        loadRewards()
        loadFollowedLive()
    }

    /** The screen is visible: poll what EventSub doesn't push (viewers, ad schedule) every minute. */
    fun onVisible() {
        if (polling?.isActive == true) return
        polling = viewModelScope.launch {
            while (isActive) {
                refreshOverview()
                delay(60_000)
            }
        }
    }

    fun onHidden() {
        polling?.cancel()
        polling = null
    }

    // ---- Overview ----------------------------------------------------------------------------------------------

    private suspend fun refreshOverview() {
        val first = _overview.value.loading
        val (stream, ads) = coroutineScope {
            val stream = async { runCatching { helix.getStreams(userIds = listOf(me)).firstOrNull() } }
            val ads = async { runCatching { helix.getAdSchedule(me) }.getOrNull() }
            stream.await() to ads.await()
        }
        _overview.update {
            it.copy(
                loading = false,
                stream = stream.getOrElse { _ -> it.stream },
                adSchedule = ads ?: it.adSchedule,
            )
        }
        // Say it once, not every minute while offline.
        if (first) stream.exceptionOrNull()?.let { say(it.toUiText()) }
    }

    private suspend fun refreshAds() {
        val ads = runCatching { helix.getAdSchedule(me) }.getOrNull() ?: return
        _overview.update { it.copy(adSchedule = ads) }
    }

    fun snoozeAd() = overviewAction(OverviewAction.Snooze) {
        val s = helix.snoozeNextAd(me)
        _overview.update { o ->
            o.copy(adSchedule = (o.adSchedule ?: AdSchedule()).copy(nextAdAt = s.nextAdAt, snoozeCount = s.snoozeCount, snoozeRefreshAt = s.snoozeRefreshAt))
        }
        say(uiText(R.string.stream_ad_snoozed))
    }

    fun runAd(lengthSeconds: Int) = overviewAction(OverviewAction.RunAd) {
        val result = helix.startCommercial(me, lengthSeconds)
        _overview.update { it.copy(adBreakEndsAt = System.currentTimeMillis() + result.length * 1000L) }
        say(uiText(R.string.stream_ad_started, result.length, result.retryAfter / 60))
        refreshAds()
    }

    fun addMarker(description: String) = overviewAction(OverviewAction.Marker) {
        val marker = helix.createStreamMarker(me, description)
        val p = marker.positionSeconds
        say(uiText(R.string.stream_marker_added, String.format(Locale.ROOT, "%d:%02d:%02d", p / 3600, p / 60 % 60, p % 60)))
    }

    fun createClip() = overviewAction(OverviewAction.Clip) {
        val clip = helix.createClip(me)
        _messages.send(StreamMessage(uiText(R.string.stream_clip_created), uiText(R.string.stream_clip_edit), clip.editUrl.ifEmpty { null }))
        // Clipping runs in the background on Twitch's side; it says to treat a clip still missing after 15 s as failed.
        viewModelScope.launch {
            delay(15_000)
            val found = runCatching { helix.getClips(listOf(clip.id)) }.getOrNull() ?: return@launch
            if (found.isEmpty()) say(uiText(R.string.stream_clip_failed))
        }
    }

    private fun overviewAction(action: OverviewAction, block: suspend () -> Unit) {
        if (action in _overview.value.busy) return
        _overview.update { it.copy(busy = it.busy + action) }
        act(
            error = { e ->
                val notLive = e is TwitchApiException && (e.status == 400 || e.status == 404) && _overview.value.stream == null
                if (notLive) uiText(R.string.stream_error_not_live) else e.toUiText()
            },
            done = { _overview.update { it.copy(busy = it.busy - action) } },
            block = block,
        )
    }

    // ---- Stream info & presets ---------------------------------------------------------------------------------

    fun loadInfo() = viewModelScope.launch {
        _info.update { it.copy(problem = null) }
        catching {
            val c = helix.getChannelInformation(me) ?: throw IOException(AppTexts.get(R.string.reason_no_answer))
            _info.value = InfoState(
                loaded = true,
                title = c.title,
                category = c.gameId.takeIf { it.isNotEmpty() }?.let { Category(it, c.gameName) },
                tags = c.tags,
                language = c.language,
            )
        }.orElse { e ->
            _info.update { it.copy(problem = e.toUiText()) }
        }
    }

    fun setTitle(title: String) = _info.update { it.copy(title = title.take(TITLE_MAX)) }
    fun setCategory(category: Category?) = _info.update { it.copy(category = category) }.also { categoryQuery.value = "" }
    fun searchCategory(query: String) { categoryQuery.value = query }
    fun setLanguage(language: String) = _info.update { it.copy(language = language.trim().lowercase().take(5)) }

    fun addTag(raw: String) = _info.update { it.copy(tags = StreamPresets.cleanTags(it.tags + raw.split(',', ' '))) }
    fun removeTag(tag: String) = _info.update { it.copy(tags = it.tags - tag) }

    fun saveInfo() {
        val i = _info.value
        if (i.title.isBlank()) return say(uiText(R.string.stream_info_title_empty))
        _info.update { it.copy(saving = true) }
        act(done = { _info.update { it.copy(saving = false) } }) {
            helix.modifyChannelInformation(
                me,
                title = i.title.trim(),
                gameId = i.category?.id ?: "",
                tags = StreamPresets.cleanTags(i.tags),
                language = i.language.takeIf { it.isNotBlank() },
            )
            say(uiText(R.string.stream_info_saved))
        }
    }

    fun applyPreset(p: StreamPreset) = _info.update {
        it.copy(
            title = p.title,
            category = p.gameId.takeIf { id -> id.isNotEmpty() }?.let { id -> Category(id, p.gameName) },
            tags = p.tags,
            language = p.language.ifBlank { it.language },
        )
    }.also { say(uiText(R.string.stream_preset_applied, p.name)) }

    fun savePreset(name: String) {
        val i = _info.value
        viewModelScope.launch {
            presetStore.save(StreamPreset(name.trim(), i.title, i.category?.id.orEmpty(), i.category?.name.orEmpty(), i.tags, i.language))
            say(uiText(R.string.stream_preset_saved, name.trim()))
        }
    }

    fun deletePreset(name: String) = viewModelScope.launch { presetStore.delete(name) }

    // ---- Polls & predictions -----------------------------------------------------------------------------------

    fun loadPolls() = viewModelScope.launch {
        _polls.update { it.copy(loading = true, problem = null) }
        val pollRead = async { catching { helix.getPolls(me, 1).firstOrNull() } }
        val prediction = catching { helix.getPredictions(me, 1).firstOrNull() }
        val poll = pollRead.await()
        // 403: neither an Affiliate nor a Partner, who has no polls to show. Trying again wouldn't change that.
        val problem = listOfNotNull(poll.exceptionOrNull(), prediction.exceptionOrNull()).firstOrNull { (it as? TwitchApiException)?.status != 403 }
        _polls.update {
            it.copy(loading = false, poll = it.poll ?: poll.getOrNull(), prediction = it.prediction ?: prediction.getOrNull(), problem = problem?.toUiText())
        }
    }

    fun createPoll(title: String, choices: List<String>, durationSeconds: Int, pointsPerVote: Int?) = pollAction {
        val poll = helix.createPoll(me, title.trim(), choices.map { it.trim() }.filter { it.isNotEmpty() }, durationSeconds, pointsPerVote)
        _polls.update { it.copy(poll = poll) }
    }

    fun endPoll() = pollAction {
        val id = _polls.value.poll?.id ?: return@pollAction
        // Asked outside update: it runs its block again when a vote's event changed the state meanwhile.
        val ended = helix.endPoll(me, id)
        _polls.update { it.copy(poll = ended) }
    }

    fun createPrediction(title: String, outcomes: List<String>, windowSeconds: Int) = pollAction {
        val p = helix.createPrediction(me, title.trim(), outcomes.map { it.trim() }.filter { it.isNotEmpty() }, windowSeconds)
        _polls.update { it.copy(prediction = p) }
    }

    fun endPrediction(end: PredictionEnd, winningOutcomeId: String? = null) = pollAction {
        val id = _polls.value.prediction?.id ?: return@pollAction
        val ended = helix.endPrediction(me, id, end, winningOutcomeId)
        _polls.update { it.copy(prediction = ended) }
    }

    private fun pollAction(block: suspend () -> Unit) {
        if (_polls.value.busy) return
        _polls.update { it.copy(busy = true) }
        act(done = { _polls.update { it.copy(busy = false) } }, block = block)
    }

    // ---- Channel points ----------------------------------------------------------------------------------------

    fun loadRewards() = viewModelScope.launch {
        _rewards.update { it.copy(loading = true) }
        val before = _rewards.value.queue.mapTo(HashSet()) { it.id }
        catching {
            // Independent calls: ask them together (coroutineScope keeps a failure inside this try).
            val (all, manageable) = coroutineScope {
                val all = async { helix.getCustomRewards(me) }
                val manageable = async { helix.getCustomRewards(me, onlyManageable = true).map { it.id }.toSet() }
                all.await() to manageable.await()
            }
            // Each reward's open redemptions; null where Twitch didn't answer.
            val open = coroutineScope {
                manageable.map { id -> async { id to catching { helix.getOpenRedemptions(me, id) }.getOrNull() } }.awaitAll().toMap()
            }
            val queue = open.values.filterNotNull().flatten()
            _rewards.update { r ->
                // Kept: redemptions of other apps' rewards that came in over EventSub (Twitch won't list those), of a
                // reward that couldn't be read, and those made during this load.
                val fromEvents = r.queue.filter { open[it.reward.id] == null || it.id !in before }
                r.copy(
                    loading = false,
                    rewards = all,
                    manageable = manageable,
                    queue = (queue + fromEvents).distinctBy { it.id }.sortedBy { it.redeemedAt },
                    unavailable = null,
                )
            }
        }.orElse { e ->
            val reason = if (e is TwitchApiException && e.status == 403) uiText(R.string.rewards_not_affiliate) else e.toUiText()
            _rewards.update { it.copy(loading = false, unavailable = reason) }
        }
    }

    /** Fulfils or refunds ([refund]) a redemption; only possible for rewards this app created. */
    fun resolveRedemption(r: Redemption, refund: Boolean) {
        if (r.reward.id !in _rewards.value.manageable) return say(uiText(R.string.rewards_not_manageable))
        rewardAct(r.id, ::rewardError) {
            helix.updateRedemptionStatus(me, r.reward.id, listOf(r.id), refund)
            _rewards.update { s -> s.copy(queue = s.queue.filterNot { it.id == r.id }) }
        }
    }

    /** One request at a time for [id]: a second tap while it is out would be refused by Twitch. */
    private fun rewardAct(id: String, error: (Exception) -> UiText = { it.toUiText() }, block: suspend () -> Unit) {
        if (id in _rewards.value.busy) return
        _rewards.update { it.copy(busy = it.busy + id) }
        act(error, done = { _rewards.update { it.copy(busy = it.busy - id) } }, block)
    }

    /** Hides a redemption this app can't resolve (another app's reward) from the queue. */
    fun dismissRedemption(r: Redemption) = _rewards.update { s -> s.copy(queue = s.queue.filterNot { it.id == r.id }) }

    /** Creates a reward ([rewardId] null) or updates one this app created. */
    fun saveReward(rewardId: String?, draft: RewardDraft) = rewardAct(rewardId ?: RewardsState.NEW_REWARD, ::rewardError) {
        if (rewardId == null) helix.createCustomReward(me, draft) else helix.updateCustomReward(me, rewardId, draft)
        say(uiText(R.string.rewards_saved, draft.title))
        loadRewards().join() // until the list shows it
    }

    fun setRewardPaused(reward: CustomReward, paused: Boolean) = saveReward(reward.id, reward.toDraft().copy(isPaused = paused))

    fun deleteReward(reward: CustomReward) = rewardAct(reward.id) {
        helix.deleteCustomReward(me, reward.id)
        loadRewards().join()
    }

    // ---- Raids -------------------------------------------------------------------------------------------------

    fun loadFollowedLive() = viewModelScope.launch {
        val live = runCatching { helix.getAllFollowedStreams(me) }.getOrNull()
        _raid.update { it.copy(followed = live?.filter { s -> s.userId != me }?.distinctBy { s -> s.id } ?: it.followed ?: emptyList()) }
    }

    fun searchRaid(query: String) {
        _raid.update { it.copy(query = query) }
        raidQuery.value = query
    }

    fun startRaid(target: RaidTarget) {
        if (_raid.value.busy) return
        _raid.update { it.copy(busy = true) }
        act(done = { _raid.update { it.copy(busy = false) } }) {
            helix.startRaid(me, target.id)
            // Twitch counts down 90 s; if no channel.raid event came by then, assume it was cancelled elsewhere.
            raidPending(target, RAID_KEEP_MS)
            say(uiText(R.string.raid_started, target.name))
        }
    }

    /** The raid to [target] counts down; forgotten after [keepMs] without news of it. */
    private fun raidPending(target: RaidTarget, keepMs: Long) {
        _raid.update { it.copy(pending = target) }
        raidTimeout?.cancel()
        raidTimeout = viewModelScope.launch {
            delay(keepMs)
            _raid.update { it.copy(pending = null) }
        }
    }

    /** No raid is under way any more: it went, or was called off. */
    private fun raidOver() {
        raidTimeout?.cancel()
        ownRaid.ended()
        _raid.update { it.copy(pending = null) }
    }

    fun cancelRaid() {
        if (_raid.value.busy) return
        _raid.update { it.copy(busy = true) }
        act(done = { _raid.update { it.copy(busy = false) } }) {
            catching { helix.cancelRaid(me) }.orElse { e ->
                // 404: nothing to cancel any more (it went, or was called off elsewhere). Twitch's words say so.
                if (e is TwitchApiException && e.status == 404) raidOver()
                throw e
            }
            raidOver()
            say(uiText(R.string.raid_cancelled))
        }
    }

    // ---- EventSub ----------------------------------------------------------------------------------------------

    private fun onEvent(event: StreamEvent) {
        when (event) {
            is StreamEvent.PollUpdate -> _polls.update { it.copy(poll = event.poll) }
            is StreamEvent.PredictionUpdate -> _polls.update { it.copy(prediction = event.prediction) }
            is StreamEvent.RedemptionAdded -> if (event.redemption.status == "UNFULFILLED") {
                _rewards.update { r -> r.copy(queue = (r.queue + event.redemption).distinctBy { it.id }) }
            }
            is StreamEvent.AdBreakBegan -> {
                val start = epochMillis(event.startedAt) ?: System.currentTimeMillis()
                _overview.update { it.copy(adBreakEndsAt = start + event.durationSeconds * 1000L) }
                viewModelScope.launch {
                    delay(5_000) // the next ad's time is only known once this one is under way
                    refreshAds()
                }
            }
            is StreamEvent.RaidSent -> {
                raidOver()
                viewModelScope.launch { runCatching { network.recordRaid(incoming = false, event.to.id, event.to.login, event.to.name) } }
            }
            is StreamEvent.RaidReceived ->
                viewModelScope.launch { runCatching { network.recordRaid(incoming = true, event.from.id, event.from.login, event.from.name) } }
            is StreamEvent.StreamOnline -> viewModelScope.launch {
                delay(3_000) // Get Streams lags a little behind stream.online
                refreshOverview()
            }
            is StreamEvent.StreamOffline -> _overview.update { it.copy(stream = null, adBreakEndsAt = null) }
            else -> Unit
        }
        if (event.showsInActivity()) {
            _activity.update { (listOf(ActivityEntry(nextActivityId++, event)) + it).take(ACTIVITY_MAX) }
        }
    }

    private fun StreamEvent.showsInActivity(): Boolean = when (this) {
        is StreamEvent.PollUpdate -> phase == StreamEvent.Phase.BEGIN || phase == StreamEvent.Phase.END
        is StreamEvent.PredictionUpdate -> phase != StreamEvent.Phase.PROGRESS
        else -> true
    }

    private fun say(text: UiText) {
        _messages.trySend(StreamMessage(text))
    }

    /**
     * Runs [block] in the view model's scope; an error is said in the words [error] picks for it, and [done] runs
     * at the end either way (to clear a busy flag).
     */
    private fun act(
        error: (Exception) -> UiText = { it.toUiText() },
        done: () -> Unit = {},
        block: suspend () -> Unit,
    ): Job = viewModelScope.launch {
        try {
            catching { block() }.orElse { say(error(it)) }
        } finally {
            done()
        }
    }

    /** A reward error: Twitch answers 403 for rewards another app (or the dashboard) created. */
    private fun rewardError(e: Exception): UiText =
        if (e is TwitchApiException && e.status == 403) uiText(R.string.rewards_not_manageable) else e.toUiText()

    private companion object {
        const val TITLE_MAX = 140
        const val ACTIVITY_MAX = 300
        const val RAID_KEEP_MS = 120_000L
        /** Twitch sends a raid's countdown about once a second: silent this long, it is over. */
        const val RAID_SILENT_MS = 60_000L
    }
}
