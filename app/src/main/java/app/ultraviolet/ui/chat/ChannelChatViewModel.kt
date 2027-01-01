package app.ultraviolet.ui.chat

import android.content.Intent
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.toRoute
import app.ultraviolet.R
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.channels.ChannelFavoriteRewards
import app.ultraviolet.channels.FavoriteRewards
import app.ultraviolet.chat.BadgeKinds
import app.ultraviolet.chat.ChatDisplayPrefs
import app.ultraviolet.chat.ChatDisplaySettings
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import app.ultraviolet.twitch.live.LiveEvent
import app.ultraviolet.ui.common.epochMillis
import app.ultraviolet.live.BonusClaimer
import app.ultraviolet.live.RewardLabel
import app.ultraviolet.ui.channel.PowerUpPrice
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.SessionStore
import app.ultraviolet.streaks.KnownStreak
import app.ultraviolet.streaks.StreakStatus
import app.ultraviolet.streaks.StreakWorker
import app.ultraviolet.streaks.WatchStreaks
import app.ultraviolet.chat.SharedChatPresence
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.chat.ChatMessage
import app.ultraviolet.twitch.chat.ChatRepository
import app.ultraviolet.twitch.chat.SharedChatEvents
import app.ultraviolet.twitch.chat.SharedChatSession
import app.ultraviolet.twitch.chat.getSharedChatSession
import app.ultraviolet.twitch.eventsub.EventSubClient
import app.ultraviolet.twitch.eventsub.EventSubEvent
import app.ultraviolet.twitch.eventsub.SubscriptionSpec
import app.ultraviolet.twitch.helix.BadgeSet
import app.ultraviolet.twitch.helix.HelixClient
import app.ultraviolet.twitch.helix.Poll
import app.ultraviolet.twitch.helix.Prediction
import app.ultraviolet.twitch.helix.User
import app.ultraviolet.twitch.helix.getPolls
import app.ultraviolet.twitch.helix.getPredictions
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.publicapi.ShareResult
import app.ultraviolet.twitch.publicapi.WatchStreakInfo
import app.ultraviolet.twitch.emotes.Emote
import app.ultraviolet.twitch.publicapi.BitsResult
import app.ultraviolet.twitch.publicapi.BitsSpend
import app.ultraviolet.twitch.publicapi.ChannelPoints
import app.ultraviolet.twitch.publicapi.ClaimResult
import app.ultraviolet.twitch.publicapi.EmoteVariant
import app.ultraviolet.twitch.publicapi.RedeemResult
import app.ultraviolet.twitch.publicapi.TwitchPublic
import app.ultraviolet.twitch.publicapi.ViewerGql
import app.ultraviolet.twitch.stream.StreamEvent
import app.ultraviolet.twitch.stream.StreamEvents
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.channel.ChatChannelTag
import app.ultraviolet.ui.common.pictures
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import app.ultraviolet.live.LiveChannelEvents
import app.ultraviolet.live.PointsLive
import app.ultraviolet.live.PointsSignal

/** The Shared Chat banner: the channels in the session ([confirmed] by Twitch, or only seen in live messages as a guest). */
data class SharedChatUi(val key: String, val channels: List<ChatChannelTag>, val confirmed: Boolean)

/** Channel points and watch streak under the chat. */
data class PointsUi(
    val balance: Long? = null,
    val streak: KnownStreak? = null,
    /**
     * This stream's watch streak status, worked out as on the Following page (StreakStatus): kept only once Twitch
     * confirmed it for this stream, else not confirmed, at risk, missed or saving. Null: nothing known to show.
     */
    val status: StreakStatus? = null,
    /** The channel is on the watch streak list (reminders, lurk for the streak, missed streams saved). */
    val streakReminder: Boolean = false,
    /** The channel is on the auto-lurk list (lurked in the background by turns). */
    val lurkListed: Boolean = false,
    /** Why claiming or reading points doesn't work (a string resource), or null. */
    val problem: Int? = null,
    /** A bonus chest is waiting in this channel (until claimed, here or on Twitch's page). */
    val bonusReady: Boolean = false,
    /** The streamer has watch streaks turned off (Twitch's channel points settings say no streak bonus). */
    val streaksOff: Boolean = false,
    /** The channel has rewards the viewer can redeem here (twitch.tv login): the balance opens them. */
    val canRedeem: Boolean = false,
    /** When this channel started playing here (main player), for the streak chip's ring; null: not playing. */
    val playingSinceMillis: Long? = null,
)

/** The channel's rewards sheet (see RewardsSheet). */
data class RewardsUi(
    val balance: Long?,
    /** Enabled rewards, cheapest first (paused, sold out and resting ones included, marked as such). */
    val rewards: List<ChannelPoints.Reward>,
    val state: RedeemState,
    /** Power-ups (Twitch's own and custom ones, for points or Bits): apart from the rewards; Bits ones on Twitch's page. */
    val powerUps: List<ChannelPoints.PowerUp> = emptyList(),
    /** The viewer's Bits, when Twitch says (twitch.tv login). */
    val bits: Long? = null,
    /** Whether the channel is live now; null while unknown. Offline, rewards with a cooldown or limit wait for live. */
    val live: Boolean? = null,
    /** Rewards Twitch refused with STREAM_NOT_LIVE here (they wait for the stream whatever their settings say). */
    val refusedOffline: Set<String> = emptySet(),
    /** The viewer's redemptions and Twitch's refusals in this stream (own limit per stream, rests). */
    val seen: StreamRedeems = StreamRedeems(),
    /** Points up to which the sheet's "no confirmation" switch redeems with one tap (Settings, kept). */
    val quickRedeemMax: Int = ChatDisplaySettings.DEFAULT_QUICK_REDEEM_MAX,
    /** The "no confirmation" switch (kept until turned off). */
    val quickRedeem: Boolean = false,
    /** The user's favorite rewards in this channel, and whether only those are listed (kept per channel). */
    val favorites: ChannelFavoriteRewards = ChannelFavoriteRewards(),
    /** The rewards aren't known yet (first read under way). */
    val loading: Boolean,
)

sealed interface RedeemState {
    data object Idle : RedeemState
    /** [rewardId]: a reward's id, or a power-up's type. */
    data class Sending(val rewardId: String, val title: String) : RedeemState
    data class Done(val title: String, val result: RedeemResult) : RedeemState
}

/** The Bits & subs sheet (see BitsSheet): the viewer's Bits when Twitch says, and the last cheer. */
data class BitsSheetUi(val bits: Long?, val cheer: CheerState)

sealed interface CheerState {
    data object Idle : CheerState
    data class Sending(val bits: Int) : CheerState
    data class Done(val bits: Int, val result: BitsResult) : CheerState
}

/** The channel's sub emotes for the emote power-ups (loaded when one of their pickers opens). */
sealed interface PowerUpEmotes {
    data object Idle : PowerUpEmotes
    data object Loading : PowerUpEmotes
    data class Ready(val emotes: List<EmoteVariant>) : PowerUpEmotes
    data object Failed : PowerUpEmotes
}

/** An ongoing poll or prediction on the user's own channel, over the chat. */
sealed interface ChatBanner {
    val key: String

    data class PollBanner(val poll: Poll) : ChatBanner {
        override val key get() = "poll:" + poll.id
    }

    data class PredictionBanner(val prediction: Prediction) : ChatBanner {
        override val key get() = "prediction:" + prediction.id
    }
}

/** A user card for any viewer (moderators get theirs from ui/mod with these actions added). */
data class ViewerCardUi(
    val message: ChatMessage,
    val user: User? = null,
    /**
     * ISO time; null = no date from Twitch (it shows follows to the channel's mods only, so for a viewer that's no
     * answer, not "not following"); [followKnown] false while loading or when the request failed.
     */
    val followedAt: String? = null,
    val followKnown: Boolean = false,
    val followLoading: Boolean = true,
    /** Live now, or when they last went live (null: loading or unknown). */
    val lastLive: ViewerGql.LastLive? = null,
    /** Their messages kept on the phone for this channel, newest first, with whether each was deleted. */
    val history: List<Pair<ChatMessage, Boolean>> = emptyList(),
    val count: Int = 0,
    /** Null when unknown (guest, or the block list didn't load). */
    val blocked: Boolean? = null,
    val isMe: Boolean = false,
)

/** A badge tapped in chat. */
data class BadgeInfoUi(val setId: String, val version: String, val title: String, val description: String, val imageUrl: String?)

/**
 * The channel screen's chat extras, apart from ChannelViewModel: Shared Chat (session, the other channels and their
 * badges), the user card for everyone (with blocking), badge info, channel points (balance, auto-claim with the
 * twitch.tv login), watch streak, and polls/predictions on the user's own channel. Reads the same [ChannelRoute].
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChannelChatViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    private val session: SessionStore,
    private val helix: HelixClient,
    private val public: TwitchPublic,
    private val eventSub: EventSubClient,
    private val gql: ViewerGql,
    private val display: ChatDisplaySettings,
    private val streaks: WatchStreaks,
    private val nowPlaying: NowPlaying,
    private val dismissed: DismissedBanners,
    private val cosmetics: app.ultraviolet.emotes.ChatCosmetics,
    private val live: LiveChannelEvents,
    /** The user card for everyone (with blocking). */
    private val cards: ViewerCards,
    private val bonusClaimer: BonusClaimer,
    private val autoLurk: app.ultraviolet.streaks.AutoLurk,
    private val redeemStore: StreamRedeemStore,
    private val favoriteRewards: FavoriteRewards,
    eventPrefs: app.ultraviolet.events.EventPrefs,
) : ViewModel(screenScope()) {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val startLurking = savedState.get<Intent>(NavController.KEY_DEEP_LINK_INTENT)
        ?.data?.getQueryParameter(StreakWorker.LURK_PARAM) == "1"

    val prefs: StateFlow<ChatDisplayPrefs> = display.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, ChatDisplayPrefs())
    private val _channel = MutableStateFlow<User?>(null)
    /** Null until the channel is looked up. */
    val channelId: String? get() = _channel.value?.id

    private val _channels = MutableStateFlow<Map<String, ChatChannelTag>>(emptyMap())
    /** Channel ID -> name and avatar of every channel chat may name (this one, Shared Chat partners). */
    val channels: StateFlow<Map<String, ChatChannelTag>> = _channels.asStateFlow()

    private val badgeSets = MutableStateFlow<Map<String, List<BadgeSet>>>(emptyMap())
    /** Channel ID -> badge images of other channels (Shared Chat sources). */
    val channelBadges: StateFlow<Map<String, Map<String, String>>> = badgeSets
        .map { all -> all.mapValues { (_, sets) -> sets.pictures() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _points = MutableStateFlow<ChannelPoints?>(null)
    val rewardLabels: StateFlow<Map<String, RewardLabel>> = _points.map { p ->
        p?.rewards?.mapValues { RewardLabel(it.value.title, it.value.cost.takeIf { c -> c > 0 }) }.orEmpty() +
            p?.powerUps.orEmpty().mapNotNull { up -> up.customId?.let { id -> up.title?.let { t -> id to RewardLabel(t, bits = up.bits) } } }
    }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    /** Power-up type -> its price, for the labels over power-up messages in chat. */
    val powerUpPrices: StateFlow<Map<String, PowerUpPrice>> = _points.map { p ->
        p?.powerUps.orEmpty().associate { it.type to PowerUpPrice(points = it.cost.takeIf { c -> c > 0 }, bits = it.bits) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    private val pointsProblem = MutableStateFlow<Int?>(null)
    /** Twitch refused an automatic claim for integrity: only the press on its page is left (other problems don't undo this). */
    private var claimNeedsPage = false
    /** The viewer's realtime points topic is delivering: no polling then (see followPointsEvents). */
    private val pointsLive = MutableStateFlow(false)

    /** Twitch's streak count at the last read here (null: not read yet). */
    @Volatile private var lastStreakCount: Int? = null

    private val _shareableStreak = MutableStateFlow<WatchStreakInfo?>(null)
    /** The watch streak milestone Twitch offers to share in chat now (from the streak reads), else null. */
    val shareableStreak: StateFlow<WatchStreakInfo?> = _shareableStreak.asStateFlow()

    /**
     * Shares the offered streak milestone in chat with [message] (optional). The offer stays until [streakShared]:
     * the dialog finishes first (it may still send the message as a chat line), as clearing it here closed the
     * dialog and cancelled that.
     */
    suspend fun shareStreak(message: String): ShareResult {
        val user = _channel.value ?: return ShareResult.Failed(AppTexts.get(R.string.reason_no_channel))
        val streak = _shareableStreak.value ?: return ShareResult.Failed(AppTexts.get(R.string.reason_nothing_to_share))
        val milestone = streak.milestoneId ?: return ShareResult.Failed(AppTexts.get(R.string.reason_nothing_to_share))
        val result = catching { gql.shareStreak(user.id, milestone, message) }.getOrElse { ShareResult.Failed(it.javaClass.simpleName) }
        DebugLog.log("points", "Watch streak share (${streak.count}): $result")
        return result
    }

    /** The share went through: the offer goes (Twitch marks it shared), and the streak is read again shortly. */
    fun streakShared() {
        _shareableStreak.value = null
        _channel.value?.let { user ->
            viewModelScope.launch {
                delay(5_000)
                refreshStreak(user.id)
            }
        }
    }

    /** Whether the channel is live now (streak status, rewards); null while unknown. Declared before its users. */
    private val channelLive = MutableStateFlow<Boolean?>(null)

    /** Once a minute, so time-based streak states (a missed stream's deadline) move on while the screen is open. */
    private val minuteTick = flow {
        while (true) {
            emit(System.currentTimeMillis() / 60_000)
            delay(60_000)
        }
    }

    /**
     * The streak status for this channel (StreakStatus, as on Following). Only once it is known whether the channel
     * is live: worked out as "offline" too early, a live stream could read as missed.
     */
    private val streakStatus = _channel.flatMapLatest { u ->
        if (u == null) {
            flowOf(null)
        } else {
            combine(channelLive, streaks.isMarked(u.id), minuteTick) { live, marked, _ -> live to marked }
                .flatMapLatest { (live, marked) -> if (live == null) flowOf(null) else streaks.statusFlow(u.id, live, marked) }
        }
    }.distinctUntilChanged()

    /** When this channel started playing in the main player (see [PointsUi.playingSinceMillis]). */
    private val playingSince = MutableStateFlow<Long?>(null)

    val points: StateFlow<PointsUi> = combine(
        _points,
        _channel.flatMapLatest { u -> if (u == null) flowOf(null) else streaks.streak(u.id) },
        _channel.flatMapLatest { u -> if (u == null) flowOf(false to false) else combine(streaks.isMarked(u.id), streaks.isLurkListed(u.id)) { a, b -> a to b } },
        pointsProblem,
        streakStatus,
    ) { p, streak, (marked, lurkListed), problem, status ->
        // Where the streamer turned streaks off there is nothing to keep: no status then.
        val shownStatus = status.takeIf { p?.watchStreaks != false }
        PointsUi(p?.balance, streak, shownStatus, marked, lurkListed = lurkListed, problem = problem, bonusReady = p?.claimId != null, streaksOff = p?.watchStreaks == false, canRedeem = p?.rewards?.values?.any { it.enabled } == true || p?.powerUps?.any { it.enabled && !it.bitsPriced } == true)
    }.combine(playingSince) { ui, since -> ui.copy(playingSinceMillis = since) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PointsUi())

    // ---- Redeeming the channel's rewards (twitch.tv login; ui/chat/RewardsSheet.kt) ---------------------------
    private val rewardsOpen = MutableStateFlow(false)
    private val redeemState = MutableStateFlow<RedeemState>(RedeemState.Idle)
    private val bits = MutableStateFlow<Long?>(null)
    private val refusedOffline = MutableStateFlow<Set<String>>(emptySet())
    /** What this stream taught about the rewards (see RewardAvailability.kt); kept per channel while the app runs. */
    private val streamRedeems = MutableStateFlow(StreamRedeems())
    private val sheetExtras = combine(channelLive, bits, refusedOffline, prefs, streamRedeems) { live, b, refused, pr, sn ->
        SheetExtras(live, b, refused, pr.quickRedeemMax, pr.quickRedeem, sn)
    }
    /** The rewards sheet while it is open, else null. */
    val rewards: StateFlow<RewardsUi?> = combine(rewardsOpen, _points, redeemState, sheetExtras, favoriteRewards.all) { open, p, r, x, favorites ->
        if (!open) return@combine null
        RewardsUi(
            balance = p?.balance,
            rewards = p?.rewards?.values?.filter { it.enabled }?.sortedWith(compareBy({ it.cost }, { it.title })).orEmpty(),
            state = r,
            powerUps = p?.powerUps?.filter { it.enabled }?.sortedWith(compareBy({ it.bitsPriced }, { it.cost }, { it.bits ?: Long.MAX_VALUE })).orEmpty(),
            bits = x.bits,
            live = x.live,
            refusedOffline = x.refusedOffline,
            seen = x.seen,
            quickRedeemMax = x.quickRedeemMax,
            quickRedeem = x.quickRedeem,
            favorites = favorites[rewardsChannelId()] ?: ChannelFavoriteRewards(),
            loading = p == null,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private data class SheetExtras(
        val live: Boolean?,
        val bits: Long?,
        val refusedOffline: Set<String>,
        val quickRedeemMax: Int,
        val quickRedeem: Boolean,
        val seen: StreamRedeems,
    )

    private fun rewardsChannelId(): String = _points.value?.channelId?.ifEmpty { null } ?: _channel.value?.id.orEmpty()

    /** The channel whose saved [StreamRedeems] are in [streamRedeems] (read once, before the first change). */
    private var seenChannel: String? = null

    /**
     * Reads what was saved for [id] before anything is counted or shown: the viewer's own redemption told by the
     * points events (before the sheet was ever opened) must add to what was saved, not overwrite it.
     */
    private fun loadSeen(id: String) {
        if (id.isEmpty() || seenChannel == id) return
        seenChannel = id
        streamRedeems.value = redeemStore.get(id)
    }

    private fun updateSeen(change: (StreamRedeems) -> StreamRedeems) {
        val id = rewardsChannelId()
        loadSeen(id)
        val next = change(streamRedeems.value)
        streamRedeems.value = next
        redeemStore.put(id, next)
    }

    /** Re-reads the rewards every [REWARDS_REFRESH_MS] while the sheet is open: others' redemptions start rests too. */
    private var rewardsRefresh: Job? = null

    fun openRewards() {
        if (redeemState.value !is RedeemState.Sending) redeemState.value = RedeemState.Idle
        rewardsOpen.value = true
        loadSeen(rewardsChannelId())
        rewardsRefresh?.cancel()
        rewardsRefresh = viewModelScope.launch {
            // Others' redemptions and the streamer's changes as they happen (Hermes), between the reads below.
            rewardsChannelId().takeIf { it.isNotEmpty() }?.let { id ->
                launch {
                    live.rewardChanges(id).collect { e ->
                        when (e) {
                            is LiveEvent.RewardUpdated -> _points.update { applyRewardState(it, e.state, null) }
                            is LiveEvent.Redeemed -> applyRedemption(e)
                            else -> Unit
                        }
                    }
                }
            }
            while (rewardsOpen.value) {
                refreshRewards() // the latest costs, cooldowns and stock
                delay(REWARDS_REFRESH_MS)
            }
        }
        // Live or not decides which rewards Twitch takes now (offline: only those without cooldown or limits).
        _channel.value?.let { user ->
            viewModelScope.launch {
                catching { directory.stream(user) }.onSuccess { stream ->
                    channelLive.value = stream != null
                    // Limits count per stream: a new stream starts the viewer's count over, and an ended one's
                    // limits are gone.
                    val streamId = stream?.id?.takeIf { it.isNotEmpty() }
                    when {
                        stream == null -> updateSeen { StreamRedeems() }
                        streamId != null -> updateSeen { it.inStream(streamId) }
                    }
                }
            }
            viewModelScope.launch { refreshStreak(user.id) }
        }
        refreshBits()
    }

    fun setQuickRedeemMax(points: Int) = viewModelScope.launch { display.setQuickRedeemMax(points) }
    fun setQuickRedeem(on: Boolean) = viewModelScope.launch { display.setQuickRedeem(on) }
    fun setFavoriteReward(rewardId: String, favorite: Boolean) {
        val id = rewardsChannelId()
        viewModelScope.launch { favoriteRewards.setFavorite(id, rewardId, favorite) }
    }
    fun setFavoriteRewardsOnly(only: Boolean) {
        val id = rewardsChannelId()
        viewModelScope.launch { favoriteRewards.setOnly(id, only) }
    }
    /** The chat's text pinched to another size (Settings › Chat has it too). */
    fun setTextScale(scale: Float) {
        viewModelScope.launch { display.setTextScale(scale) }
    }

    /** Rewards and Bits & subs as floating buttons over the chat (true) or only in the points bar (false). */
    fun setFloatingChatButtons(on: Boolean) = viewModelScope.launch { display.setFloatingChatButtons(on) }

    /** The reward state a redemption's message carries, applied; it rests from the redemption's time (now if unreadable). */
    private fun applyRedemption(e: LiveEvent.Redeemed) {
        val state = e.rewardState ?: return
        val at = epochMillis(e.redemption.redeemedAt) ?: System.currentTimeMillis()
        _points.update { applyRewardState(it, state, at) }
    }

    fun closeRewards() {
        rewardsOpen.value = false
        rewardsRefresh?.cancel()
        rewardsRefresh = null
    }

    /** [refreshPoints], then guesses from refusals give way to what Twitch's fresh list says. */
    private suspend fun refreshRewards() {
        val fresh = refreshPoints()
        updateSeen { it.settled(System.currentTimeMillis(), _points.value?.rewards.orEmpty().takeIf { fresh }) }
    }

    /** [id] (named [title]) is being sent from here on: the channel's ID, or null when another one still is (one at a time). */
    private fun startRedeem(id: String, title: String): String? {
        val channelId = rewardsChannelId()
        if (channelId.isEmpty() || redeemState.value is RedeemState.Sending) return null
        redeemState.value = RedeemState.Sending(id, title)
        return channelId
    }

    /** [cost] points were just spent: off the balance at once, before Twitch's new one is read. */
    private fun spent(cost: Long) = _points.update { p -> p?.copy(balance = p.balance?.minus(cost)?.coerceAtLeast(0)) }

    /** Redeems [reward] (with [text] if it asks for one); the outcome shows in the sheet. */
    fun redeem(reward: ChannelPoints.Reward, text: String?) {
        val channelId = startRedeem(reward.id, reward.title) ?: return
        viewModelScope.launch {
            val result = gql.redeem(channelId, reward, text)
            redeemState.value = RedeemState.Done(reward.title, result)
            when (result) {
                RedeemResult.Redeemed -> {
                    DebugLog.log("points", "Reward redeemed")
                    spent(reward.cost)
                    // Counted toward the viewer's limit, and resting at once (the list catches up below).
                    updateSeen { it.redeemed(reward, System.currentTimeMillis()) }
                    // The balance, the reward's cooldown and stock as Twitch now has them.
                    delay(REFRESH_AFTER_REDEEM_MS)
                    refreshPoints()
                }
                RedeemResult.IntegrityRequired -> DebugLog.warn("points", "Redeem refused: Twitch asks for an integrity check")
                is RedeemResult.Refused -> {
                    DebugLog.warn("points", "Redeem refused: ${result.code}")
                    if (result.code.equals("STREAM_NOT_LIVE", ignoreCase = true)) {
                        _channel.value?.let { readLive(it) } // Twitch may be a step behind a stream that just started
                        refusedOffline.update { it + reward.id }
                    }
                    // Kept, so the list shows it as such from now on (own limit, rest, sold out, paused).
                    updateSeen { it.refused(reward, result.code, System.currentTimeMillis()) }
                    refreshPoints() // the reward may have changed, rested or sold out meanwhile
                }
                is RedeemResult.Failed -> DebugLog.warn("points", "Redeem failed")
                is RedeemResult.Unlocked -> Unit // only power-ups unlock emotes
            }
        }
    }

    private val _powerUpEmotes = MutableStateFlow<PowerUpEmotes>(PowerUpEmotes.Idle)
    val powerUpEmotes: StateFlow<PowerUpEmotes> = _powerUpEmotes

    /** Loads the sub emotes the emote power-ups offer, once (again after a failure or an unlock). */
    fun loadPowerUpEmotes() {
        val now = _powerUpEmotes.value
        if (now is PowerUpEmotes.Ready || now == PowerUpEmotes.Loading) return
        _points.value?.emoteVariants?.let {
            _powerUpEmotes.value = PowerUpEmotes.Ready(it)
            return
        }
        _powerUpEmotes.value = PowerUpEmotes.Loading
        viewModelScope.launch {
            catching { gql.emoteVariants(login) }
                .onSuccess { _powerUpEmotes.value = it?.let { list -> PowerUpEmotes.Ready(list) } ?: PowerUpEmotes.Failed }
                .onFailure {
                    DebugLog.warn("points", "Power-up emotes not available: ${it.javaClass.simpleName}")
                    _powerUpEmotes.value = PowerUpEmotes.Failed
                }
        }
    }

    /**
     * Uses Twitch's own points power-up [powerUp] (named [title] in the sheet): with the [text] of a highlighted or
     * sub-only-mode message, or the emote [emoteId] (named [emoteToken]) to unlock. The outcome shows in the sheet.
     */
    fun redeemPowerUp(powerUp: ChannelPoints.PowerUp, title: String, text: String?, emoteId: String?, emoteToken: String?) {
        val channelId = startRedeem(powerUp.type, title) ?: return
        viewModelScope.launch {
            val result = catching { gql.redeemPowerUp(channelId, powerUp, text, emoteId) }.getOrElse { RedeemResult.Failed(it.javaClass.simpleName) }.let { r ->
                if (r is RedeemResult.Unlocked && r.token == null && r.emoteId == emoteId) r.copy(token = emoteToken) else r
            }
            redeemState.value = RedeemState.Done(title, result)
            when (result) {
                RedeemResult.Redeemed, is RedeemResult.Unlocked -> {
                    DebugLog.log("points", "Power-up ${powerUp.type} used")
                    spent(powerUp.cost)
                    if (result is RedeemResult.Unlocked) _powerUpEmotes.value = PowerUpEmotes.Idle // that one is owned now
                    delay(REFRESH_AFTER_REDEEM_MS)
                    refreshPoints()
                }
                RedeemResult.IntegrityRequired -> DebugLog.warn("points", "Power-up refused: Twitch asks for an integrity check")
                is RedeemResult.Refused -> {
                    DebugLog.warn("points", "Power-up ${powerUp.type} refused: ${result.code}")
                    refreshPoints()
                }
                is RedeemResult.Failed -> DebugLog.warn("points", "Power-up ${powerUp.type} failed: ${DebugLog.reason(result.reason)}")
            }
        }
    }

    // ---- Bits & subs (twitch.tv login; ui/chat/BitsSheet.kt) -------------------------------------------------
    private val bitsOpen = MutableStateFlow(false)
    private val cheerState = MutableStateFlow<CheerState>(CheerState.Idle)
    /** The Bits & subs sheet while it is open, else null. */
    val bitsSheet: StateFlow<BitsSheetUi?> = combine(bitsOpen, bits, cheerState) { open, b, c ->
        if (open) BitsSheetUi(b, c) else null
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun openBits() {
        if (cheerState.value !is CheerState.Sending) cheerState.value = CheerState.Idle
        bitsOpen.value = true
        refreshBits()
    }

    fun closeBits() {
        bitsOpen.value = false
    }

    /** The viewer's Bits again (the sheets open; back from Twitch's checkout). */
    fun refreshBits() {
        if (gql.hasLogin) viewModelScope.launch {
            catching { gql.bitsBalance() }.onSuccess { bits.value = it }.onFailure { DebugLog.warn("bits", "Bits balance not available: ${it.javaClass.simpleName}") }
        }
    }

    /** Cheers [amount] Bits in this channel with [message]; the outcome shows in the sheet. One at a time. */
    fun cheer(amount: Int, message: String) {
        val channelId = rewardsChannelId()
        if (channelId.isEmpty() || amount < BitsSpend.MIN_CHEER || cheerState.value is CheerState.Sending) return
        cheerState.value = CheerState.Sending(amount)
        viewModelScope.launch {
            val result = gql.sendCheer(channelId, amount, message)
            cheerState.value = CheerState.Done(amount, result)
            when (result) {
                is BitsResult.Sent -> {
                    DebugLog.log("bits", "Cheered $amount Bits")
                    bits.value = result.balance ?: bits.value?.minus(amount)?.coerceAtLeast(0)
                }
                BitsResult.IntegrityRequired -> DebugLog.warn("bits", "Cheer refused: Twitch asks for an integrity check")
                is BitsResult.Refused -> DebugLog.warn("bits", "Cheer refused: ${result.code}")
                is BitsResult.Failed -> DebugLog.warn("bits", "Cheer failed: ${DebugLog.reason(result.reason)}")
            }
        }
    }

    /**
     * Gigantify an emote (Bits power-up [powerUp], named [title]): the user's own Twitch emote [emote] at the end of
     * [message]. Its price must be known (Twitch checks it). The outcome shows in the rewards sheet.
     */
    fun gigantify(powerUp: ChannelPoints.PowerUp, title: String, emote: Emote, message: String) {
        val price = powerUp.bits ?: return
        val channelId = startRedeem(powerUp.type, title) ?: return
        viewModelScope.launch {
            val result = gql.gigantifyEmote(channelId, price, emote.id, emote.name, message)
            redeemState.value = RedeemState.Done(
                title,
                when (result) {
                    is BitsResult.Sent -> RedeemResult.Redeemed
                    BitsResult.IntegrityRequired -> RedeemResult.IntegrityRequired
                    is BitsResult.Refused -> RedeemResult.Refused(result.code)
                    is BitsResult.Failed -> RedeemResult.Failed(result.reason)
                },
            )
            if (result is BitsResult.Sent) {
                DebugLog.log("bits", "Gigantified an emote for $price Bits")
                bits.value = bits.value?.minus(price)?.coerceAtLeast(0)
                refreshBits()
            } else {
                DebugLog.warn("bits", "Gigantify didn't go through: ${result.javaClass.simpleName}")
            }
        }
    }

    private val presence = SharedChatPresence(
        viewModelScope,
        ask = if (session.account == null) null else ({ _channel.value?.let { helix.getSharedChatSession(it.id) } }),
    )

    val shared: StateFlow<SharedChatUi?> = combine(presence.state, _channels, dismissed.version) { (s, seen), tags, _ ->
        val me = _channel.value?.id
        val (key, ids, confirmed) = when {
            s != null -> Triple("shared:" + s.sessionId, s.participantIds, true)
            seen.isNotEmpty() -> Triple("shared:seen:" + seen.sorted().joinToString(","), listOfNotNull(me) + seen.toList(), false)
            else -> return@combine null
        }
        if (key in dismissed) return@combine null
        SharedChatUi(key, ids.map { id -> tags[id] ?: ChatChannelTag(id, "", "…") }, confirmed)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val polls = MutableStateFlow<Map<String, ChatBanner>>(emptyMap())
    val banners: StateFlow<List<ChatBanner>> = combine(polls, dismissed.version, eventPrefs.shown) { all, _, kinds ->
        if (app.ultraviolet.events.EventPrefs.Kind.Polls !in kinds) emptyList() else all.values.filter { it.key !in dismissed && it.isOngoing() }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val card: StateFlow<ViewerCardUi?> = cards.card
    private val _badge = MutableStateFlow<BadgeInfoUi?>(null)
    val badge: StateFlow<BadgeInfoUi?> = _badge.asStateFlow()

    private val _toasts = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    /** Short confirmations (blocked, copied, ...) as string resources. */
    val toasts: SharedFlow<Int> = _toasts

    private val requested = ConcurrentHashMap.newKeySet<String>()

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val user = directory.userOnceReachable(login) ?: return
        _channel.value = user
        _channels.update { it + (user.id to user.tag()) }
        viewModelScope.launch { loadBadges(user) }
        viewModelScope.launch { followSharedChat(user) }
        viewModelScope.launch { followPlayback(user) }
        viewModelScope.launch { followPointsEvents(user) }
        if (session.account?.userId == user.id) viewModelScope.launch { followOwnChannel(user.id) }
        if (startLurking) {
            nowPlaying.channel.first { it?.login == login }
            nowPlaying.setLurking(true)
        }
    }

    private fun User.tag() = ChatChannelTag(id, login, displayName, profileImageUrl.ifBlank { null })

    // ---- Badges -----------------------------------------------------------------------------------------------

    private suspend fun loadBadges(user: User) {
        val sets = runCatching { directory.badges(user) }.getOrDefault(emptyList())
        badgeSets.update { it + (user.id to sets) }
    }

    /** A badge was tapped: its name and description, from the channel it belongs to (or the global set). */
    fun showBadge(badge: String, channelId: String) {
        val setId = badge.substringBefore('/')
        val version = badge.substringAfter('/')
        if (setId == BadgeKinds.SEVEN_TV_SET) {
            cosmetics.badge(version)?.let { _badge.value = BadgeInfoUi(setId, version, it.tooltip.ifBlank { it.name }, "7TV", it.url(4)) }
            return
        }
        val sets = badgeSets.value[channelId] ?: badgeSets.value[_channel.value?.id].orEmpty()
        val v = sets.lastOrNull { it.setId == setId }?.versions?.firstOrNull { it.id == version }
        _badge.value = BadgeInfoUi(setId, version, v?.title?.ifBlank { null } ?: setId, v?.description.orEmpty(), v?.imageUrl4x?.ifBlank { v.imageUrl2x })
    }

    fun closeBadge() {
        _badge.value = null
    }

    fun hideBadgeSet(setId: String) = viewModelScope.launch {
        display.setBadgeSetHidden(setId, true)
        _badge.value = null
    }

    // ---- Shared Chat ------------------------------------------------------------------------------------------

    private suspend fun followSharedChat(user: User) {
        viewModelScope.launch {
            presence.state.collect { (shared, sources) ->
                shared?.let(::nameChannels)
                sources.forEach(::channelSeen)
            }
        }
        if (session.account == null) return // guests: only what messages say (see sharedMessageFrom)
        presence.check()
        eventSub.subscribe(SharedChatEvents.specs(user.id)).collect { e ->
            when (e) {
                is EventSubEvent.Notification ->
                    runCatching { SharedChatEvents.parse(e.message.subscriptionType, e.message.event) }.onSuccess(presence::told)
                // Also after a reconnect: what changed in between was never told.
                EventSubEvent.Subscribed -> presence.check()
                is EventSubEvent.Failed -> Unit
            }
        }
    }

    /** A message from [channelId], another channel of a Shared Chat, has just arrived. */
    fun sharedMessageFrom(channelId: String) = presence.arrivedFrom(channelId)

    private fun nameChannels(s: SharedChatSession) {
        // EventSub gives names; Helix only IDs.
        _channels.update { tags ->
            tags + s.participants.filter { it.login.isNotEmpty() && it.id !in tags }.associate { it.id to ChatChannelTag(it.id, it.login, it.name) }
        }
        s.participantIds.forEach(::channelSeen)
    }

    /** A message in the chat, also an old one, names [channelId] (Shared Chat): look the channel up once, with its badges. */
    fun channelSeen(channelId: String) {
        if (channelId == _channel.value?.id || channelId.isBlank()) return
        if (!requested.add(channelId)) return
        viewModelScope.launch {
            val user = runCatching {
                if (session.account != null) helix.getUsers(ids = listOf(channelId)).firstOrNull()
                else public.channels(ids = listOf(channelId)).firstOrNull()?.user
            }.getOrNull()
            if (user == null) {
                requested.remove(channelId)
                return@launch
            }
            _channels.update { it + (user.id to user.tag()) }
            loadBadges(user)
        }
    }

    fun dismiss(key: String) = dismissed.add(key)

    // ---- Channel points, auto-claim and watch streaks ---------------------------------------------------------

    /**
     * While this channel plays: its streak, and the points every few minutes (claiming the bonus if allowed) unless
     * Twitch's realtime points topic is delivering (with the twitch.tv login; then balance and "bonus ready" come as
     * they happen, see [followPointsEvents]).
     */
    private suspend fun followPlayback(user: User) {
        viewModelScope.launch { readLive(user) }
        viewModelScope.launch { refreshPoints() } // reward names and the balance once, if there's a web login
        // Playing already: the streak is read below, as whenever the playback starts here.
        if (nowPlaying.channel.value?.login != login) refreshStreak(user.id)
        nowPlaying.channel.map { it?.login == login }.distinctUntilChanged().collectLatest { playing ->
            playingSince.value = if (playing) playingSince.value ?: System.currentTimeMillis() else null
            if (!playing) return@collectLatest
            coroutineScope {
                // Stops with the playback (collectLatest cancels this block and its children).
                launch {
                    // Twitch paid the watch streak bonus (StreakEarned): the streak just grew, so read the count again
                    // now instead of at the next 5-minute read (it stayed at the old number until then), and again a
                    // little later in case Twitch's count updates after the bonus.
                    streaks.streak(user.id).map { it?.keptAtMillis }.distinctUntilChanged().drop(1).collectLatest {
                        for (wait in STREAK_REREAD_MS) {
                            delay(wait)
                            refreshStreak(user.id)
                        }
                    }
                }
                launch {
                    // The streak shown is only ever Twitch's count: read on joining (playback starting here), then
                    // re-checked at STREAK_EARLY_AT_MS (3 times in the first 10 minutes: Twitch counts the stream
                    // a few minutes in), then every 5 minutes. Channels with streaks off skip the early re-checks.
                    refreshStreak(user.id)
                    var waited = 0L
                    for (at in STREAK_EARLY_AT_MS) {
                        delay(at - waited)
                        waited = at
                        if (_points.value?.watchStreaks != false) refreshStreak(user.id)
                    }
                    while (true) {
                        delay(POINTS_EVERY_MS)
                        refreshStreak(user.id)
                        readLive(user) // a stream ending (or a new one starting) moves the streak status on
                    }
                }
                while (true) {
                    delay(POINTS_EVERY_MS)
                    if (!pointsLive.value) refreshPoints()
                }
            }
        }
    }

    /** The viewer's points events (Hermes, `community-points-user-v1`): balance and the bonus as they happen. */
    private suspend fun followPointsEvents(user: User) {
        var wasLive = false
        live.userPointsFeed().collect { s ->
            when (s) {
                is PointsSignal.Live -> {
                    pointsLive.value = s.on
                    // Back after a gap (reconnect): read once what may have been missed meanwhile.
                    if (s.on && !wasLive && _points.value != null) refreshPoints()
                    if (s.on != wasLive) DebugLog.log("points", if (s.on) "Points events live: polling paused" else "Points events not live: polling")
                    wasLive = s.on
                }
                is PointsSignal.Event -> {
                    val e = s.event
                    // The viewer's own redemption here, in this app or anywhere else: counted toward their limit.
                    if (e is LiveEvent.Redeemed && !e.powerUp && e.channelId == rewardsChannelId()) {
                        updateSeen { it.told(e.redemption.reward.id, e.redemption.id) }
                        applyRedemption(e)
                    }
                    val before = _points.value?.claimId
                    _points.update { PointsLive.apply(it, s.event, user.id) }
                    val claim = _points.value?.claimId
                    if (claim != null && claim != before) {
                        DebugLog.log("points", "Bonus ready (points events)")
                        claimIfAllowed(user.id, claim)
                    }
                }
            }
        }
    }

    /**
     * Whether the channel is live, for the streak status (and the rewards); a live stream is noted as the streak
     * session, as the Following page and the streak check do, so its start bounds what counts as "kept".
     */
    private suspend fun readLive(user: User) {
        catching { directory.stream(user) }.onSuccess { stream ->
            channelLive.value = stream != null
            if (stream != null && stream.id.isNotEmpty()) {
                runCatching { streaks.sawLive(user.id, stream.id, epochMillis(stream.startedAt) ?: 0L) }
            }
        }
    }

    /** The current watch streak as Twitch has it (website GQL, twitch.tv login): shown under the chat. */
    private suspend fun refreshStreak(channelId: String) {
        if (!gql.hasLogin) return
        val s = catching { gql.watchStreak(channelId) }
            .onFailure { DebugLog.warn("points", "Watch streak not available: ${it.javaClass.simpleName}") }
            .getOrNull() ?: return
        if (s.count != lastStreakCount) DebugLog.log("streaks", "Watch streak here (Twitch): ${lastStreakCount?.let { "$it → " }.orEmpty()}${s.count}")
        lastStreakCount = s.count
        catching { gql.streakCount(channelId, s) }.getOrNull()?.let { streaks.recordCount(channelId, it) }
        _shareableStreak.value = s.takeIf { it.shareable }
    }

    /** A rest known from a redemption stays until it ends when Twitch's list doesn't say (RewardAvailability). */
    private fun showPoints(p: ChannelPoints) {
        _points.value = keepKnownRests(_points.value, p, System.currentTimeMillis())
    }

    /** The points as they are after a claim; what was known stays when Twitch doesn't answer. */
    private suspend fun rereadPoints() {
        catching { gql.channelPoints(login) }.getOrNull()?.let(::showPoints)
    }

    /** Points went another way than a reward (a prediction, a vote, a community goal): the balance as Twitch now has it. */
    fun pointsSpent() {
        viewModelScope.launch {
            delay(REFRESH_AFTER_REDEEM_MS)
            refreshPoints()
        }
    }

    /** Reads the points and rewards again; true when Twitch answered. */
    private suspend fun refreshPoints(): Boolean {
        if (!gql.hasLogin) return false
        val p = catching {
            gql.channelPoints(login)
        }.orElse { e ->
            DebugLog.warn("points", "Channel points not available: ${e.javaClass.simpleName}")
            if (!claimNeedsPage) pointsProblem.value = R.string.points_unavailable
            return false
        } ?: return false
        // Read again: the note about a failed read has had its day (it stayed until the screen was opened anew).
        if (pointsProblem.value == R.string.points_unavailable) pointsProblem.value = null
        showPoints(p)
        p.claimId?.let { claimIfAllowed(p.channelId.ifEmpty { _channel.value?.id.orEmpty() }, it) }
        return true
    }

    /**
     * The automatic claim (Settings › Chat › auto-claim). Once Twitch refused it for integrity, only the press on
     * Twitch's own page ([pressOnPage], the accessibility option) is left.
     */
    private suspend fun claimIfAllowed(channelId: String, claim: String) {
        if (!gql.hasLogin || !prefs.value.autoClaim) return
        if (claimNeedsPage) {
            pressOnPage(claim)
            return
        }
        // The same bonus comes twice (its points event, and a read of the points that lists it): claimed once. The
        // second claim was refused by Twitch and left "claim failed" under the chat.
        if (claim == claiming) return
        claiming = claim
        try {
            when (gql.claim(channelId, claim)) {
                ClaimResult.Claimed -> {
                    DebugLog.log("points", "Bonus claimed")
                    if (pointsProblem.value == R.string.points_claim_failed) pointsProblem.value = null
                    _points.update { if (it?.claimId == claim) it.copy(claimId = null) else it }
                    // The balance a moment later includes the bonus (with live points events it comes by itself).
                    if (pointsLive.value) return
                    delay(2_000)
                    rereadPoints()
                }
                ClaimResult.IntegrityRequired -> {
                    DebugLog.warn("points", "Claim refused: Twitch asks for an integrity check; auto-claim paused")
                    claimNeedsPage = true
                    pointsProblem.value = R.string.points_integrity
                    pressOnPage(claim)
                }
                is ClaimResult.Failed -> {
                    DebugLog.warn("points", "Claim failed")
                    if (!claimNeedsPage) pointsProblem.value = R.string.points_claim_failed
                }
            }
        } finally {
            if (claiming == claim) claiming = null
        }
    }

    /** The bonus whose automatic claim is on its way to Twitch (main thread, like everything here). */
    private var claiming: String? = null

    private var pressJob: Job? = null
    private var lastPressMs = 0L
    /** Tapped while the automatic press ran: what to do if it fails (open Twitch's page). */
    private var askedFallback: (() -> Unit)? = null

    /**
     * Settings › Chat › "Claim on Twitch's page for me": the bonus button pressed on Twitch's page in the background
     * ([BonusClaimer]), at most once a minute, in its own job (the points events keep flowing meanwhile).
     */
    private fun pressOnPage(claim: String, asked: Boolean = false, onFailed: () -> Unit = {}) {
        if (asked && pressJob?.isActive == true) {
            // Already pressing (the automatic claim): say so, and open the page if that press fails.
            _toasts.tryEmit(R.string.points_claiming)
            askedFallback = onFailed
            return
        }
        if ((!asked && !prefs.value.claimOnPage) || pressJob?.isActive == true) return
        val now = SystemClock.elapsedRealtime()
        if (lastPressMs != 0L && now - lastPressMs < PRESS_INTERVAL_MS) return
        lastPressMs = now
        pressJob = viewModelScope.launch {
            if (asked) _toasts.tryEmit(R.string.points_claiming)
            val ok = bonusClaimer.claim(login)
            val fallback = if (asked) onFailed else askedFallback
            askedFallback = null
            if (!ok) {
                fallback?.invoke()
                return@launch
            }
            delay(4_000)
            if (_points.value?.claimId == claim) rereadPoints()
            // Tapped since the press, which did nothing after all.
            if (_points.value?.claimId != claim) DebugLog.log("points", "Bonus claimed on Twitch's page") else askedFallback?.invoke()
            askedFallback = null
        }
    }

    /**
     * The bonus chip or "Claim" tapped: Twitch's button pressed on its page in the background, without opening it
     * ([BonusClaimer]). [openPage] (Twitch's page on screen) only where that can't work or didn't.
     */
    fun claimNow(openPage: () -> Unit) {
        val claim = _points.value?.claimId
        if (claim == null || !gql.hasLogin || !bonusClaimer.supported()) { openPage(); return }
        lastPressMs = 0L // asked for: not held back by the automatic press's pause
        pressOnPage(claim, asked = true, onFailed = { _toasts.tryEmit(R.string.points_claim_page); openPage() })
    }

    /** False when nothing was changed. */
    fun setStreakReminder(on: Boolean): Boolean {
        val user = _channel.value ?: return false
        // Nothing to keep here: say so instead of reminding for a streak that can't grow.
        if (on && _points.value?.watchStreaks == false) {
            _toasts.tryEmit(R.string.streak_off_no_reminder)
            return false
        }
        viewModelScope.launch {
            streaks.setMarked(user.id, user.login, on)
            _toasts.tryEmit(if (on) R.string.streak_reminder_on else R.string.streak_reminder_off)
        }
        return true
    }

    fun setLurkListed(on: Boolean) {
        val user = _channel.value ?: return
        viewModelScope.launch {
            streaks.setLurkListed(user.id, user.login, on)
            _toasts.tryEmit(autoLurk.listedMessage(on))
        }
    }

    // ---- Own channel: polls and predictions --------------------------------------------------------------------

    private suspend fun followOwnChannel(channelId: String) {
        runCatching { helix.getPolls(channelId, 1) }.getOrNull()?.firstOrNull()?.let { put(ChatBanner.PollBanner(it)) }
        runCatching { helix.getPredictions(channelId, 1) }.getOrNull()?.firstOrNull()?.let { put(ChatBanner.PredictionBanner(it)) }
        // The same subscriptions as ChatRepository's for the own channel (EventSubClient shares them).
        val specs: List<SubscriptionSpec> = StreamEvents.specs(channelId).filter { it.type in ChatRepository.OWN_CHANNEL_TYPES }
        eventSub.subscribe(specs).collect { e ->
            if (e !is EventSubEvent.Notification) return@collect
            when (val event = StreamEvents.parse(e.message)) {
                is StreamEvent.PollUpdate -> put(ChatBanner.PollBanner(event.poll))
                is StreamEvent.PredictionUpdate -> put(ChatBanner.PredictionBanner(event.prediction))
                else -> Unit
            }
        }
    }

    private fun put(banner: ChatBanner) = polls.update { it + (banner.key to banner) }

    private fun ChatBanner.isOngoing(): Boolean = when (this) {
        is ChatBanner.PollBanner -> poll.isActive
        is ChatBanner.PredictionBanner -> prediction.isOpen
    }

    // ---- User card --------------------------------------------------------------------------------------------

    fun openCard(m: ChatMessage) = cards.open(viewModelScope, m, _channel.value?.id.orEmpty(), CARD_HISTORY)

    fun closeCard() = cards.close()

    fun setBlocked(userId: String, block: Boolean) = cards.setBlocked(viewModelScope, userId, block) { _toasts.tryEmit(it) }

    val loggedIn: Boolean get() = session.account != null

    /** Whether [userId] is blocked, if the block list was loaded (it is with the first user card). */
    fun blockedState(userId: String): Boolean? = cards.blockedState(userId)

    fun isMe(userId: String): Boolean = session.account?.userId == userId

    private companion object {
        const val POINTS_EVERY_MS = 5 * 60_000L
        /** Waits between re-reads of the watch streak after its bonus: right away, then twice more. */
        val STREAK_REREAD_MS = listOf(0L, 20_000L, 90_000L)
        /** Re-checks of the watch streak after playback starts here (since the start): 3 in the first 10 minutes. */
        val STREAK_EARLY_AT_MS = listOf(3 * 60_000L, 6 * 60_000L, 10 * 60_000L)
        const val REFRESH_AFTER_REDEEM_MS = 1_500L
        /** How often the open rewards sheet re-reads Twitch's list. */
        const val REWARDS_REFRESH_MS = 20_000L
        const val CARD_HISTORY = 100
    }
}

private const val PRESS_INTERVAL_MS = 60_000L
