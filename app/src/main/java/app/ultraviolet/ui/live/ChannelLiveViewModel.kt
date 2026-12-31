package app.ultraviolet.ui.live

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import app.ultraviolet.background.screenScope
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.live.LiveExtrasPrefs
import app.ultraviolet.live.LiveStreamEvents
import app.ultraviolet.live.RaidJoiner
import app.ultraviolet.playback.AdBlocker
import app.ultraviolet.session.SessionStore
import app.ultraviolet.twitch.live.PlaybackEvent
import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.ui.ChannelRoute
import app.ultraviolet.ui.chat.DismissedBanners
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A raid out of the channel being watched, as the banner shows it. */
data class RaidUi(
    val raid: Raid,
    /** When we heard that the raid went; null: not yet. */
    val goneAtMillis: Long? = null,
    /** When the last message about it came (phone clock). */
    val heardAtMillis: Long,
) {
    val gone: Boolean get() = goneAtMillis != null
    val key: String get() = "raid:" + raid.id
}

/** Opening the raided channel by itself (Settings › Live events › Follow raids). */
data class RaidFollow(val raidId: String, val login: String, val atMillis: Long)

/** What the stream did while the channel screen was open (Hermes), for the banners and the player. */
data class StreamLiveUi(
    val raid: RaidUi? = null,
    /** The live viewer count, null until the first count. */
    val viewers: Int? = null,
    /** The stream went offline at (phone clock), until it comes back. */
    val endedAtMillis: Long? = null,
    /** The stream came (back) up at, until it goes down again. */
    val upAtMillis: Long? = null,
)

/**
 * Pure rules for [ChannelLiveViewModel] (unit-tested): what raid and playback messages do to [StreamLiveUi], when a
 * raid banner goes away, and when to follow a raid.
 */
object StreamLive {
    /** A raid that went stays up this long (with "Go now"); a countdown without news this long is dropped. */
    const val GONE_KEEP_MS = 2 * 60_000L
    const val SILENT_DROP_MS = 60_000L
    /** Following a raid later than this after it went (the app was in the background) would surprise: skip it. */
    const val FOLLOW_WITHIN_MS = 60_000L

    fun onRaid(state: StreamLiveUi, e: RaidEvent, channelId: String, now: Long): StreamLiveUi {
        // Only raids *out of* this channel; incoming raids already show as a card in chat (IRC/EventSub notice).
        if (e.raid.sourceId.isNotEmpty() && e.raid.sourceId != channelId) return state
        val current = state.raid?.takeIf { it.raid.id == e.raid.id }
        val next = when (e) {
            // A late countdown message after the go (they overlap by a second) doesn't undo it.
            is RaidEvent.Update -> RaidUi(e.raid, current?.goneAtMillis, heardAtMillis = now)
            is RaidEvent.Go -> RaidUi(e.raid, current?.goneAtMillis ?: now, heardAtMillis = now)
            is RaidEvent.Cancelled -> return if (current != null) state.copy(raid = null) else state
        }
        return state.copy(raid = next)
    }

    fun onPlayback(state: StreamLiveUi, e: PlaybackEvent, now: Long): StreamLiveUi = when (e) {
        is PlaybackEvent.ViewCount -> state.copy(viewers = e.viewers)
        is PlaybackEvent.StreamDown -> state.copy(endedAtMillis = now, upAtMillis = null)
        is PlaybackEvent.StreamUp -> state.copy(upAtMillis = now, endedAtMillis = null, raid = null)
        is PlaybackEvent.Commercial -> state
    }

    /** The raid banner after time passed: gone a while ago, or a countdown nobody talks about any more, disappears. */
    fun expire(state: StreamLiveUi, now: Long): StreamLiveUi {
        val r = state.raid ?: return state
        val over = if (r.goneAtMillis != null) now - r.goneAtMillis > GONE_KEEP_MS else now - r.heardAtMillis > SILENT_DROP_MS
        return if (over) state.copy(raid = null) else state
    }

    /** Whether to open the raided channel now. Never on the user's own channel (they are the one raiding). */
    fun follow(r: RaidUi?, enabled: Boolean, ownChannel: Boolean, dismissed: Boolean, alreadyFollowed: String?, now: Long): RaidFollow? {
        if (r == null || !enabled || ownChannel || dismissed || alreadyFollowed == r.raid.id) return null
        val at = r.goneAtMillis ?: return null
        if (now - at > FOLLOW_WITHIN_MS) return null
        return RaidFollow(r.raid.id, r.raid.targetLogin, at)
    }

    /** Seconds until the raid goes by itself, for the banner's countdown (null when unknown). */
    fun secondsLeft(r: Raid, now: Long): Int? {
        val at = r.goesAtMillis ?: return null
        val max = r.forceAfterSeconds ?: return null
        return ((at - now + 999) / 1000).toInt().coerceIn(0, max)
    }
}

/**
 * The channel screen's live stream events (Hermes, see [LiveStreamEvents]): the raid banner and following raids, the
 * live viewer count, stream ended / back live, and an ad break the broadcaster starts (handed to [AdBlocker] so the
 * backup copy is ready before the ads reach the playlist). Reads the same [ChannelRoute].
 */
@HiltViewModel
class ChannelLiveViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val directory: ChannelDirectory,
    private val events: LiveStreamEvents,
    private val prefs: LiveExtrasPrefs,
    private val session: SessionStore,
    private val adBlocker: AdBlocker,
    private val dismissed: DismissedBanners,
    private val raidJoiner: RaidJoiner,
) : ViewModel(screenScope()) {
    private val login = savedState.toRoute<ChannelRoute>().login.lowercase()
    private val _state = MutableStateFlow(StreamLiveUi())
    private var channelId: String? = null
    private var followedRaid: String? = null

    private val _endedDismissed = MutableStateFlow(false)
    private val _upDismissed = MutableStateFlow(false)

    /** The raid banner, unless dismissed. */
    val raid: StateFlow<RaidUi?> = combine(_state, dismissed.version) { s, _ -> s.raid?.takeIf { it.key !in dismissed } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val viewers: StateFlow<Int?> = _state.map { it.viewers }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** When the stream went offline (while the screen was open), until it comes back. */
    val endedAt: StateFlow<Long?> = _state.map { it.endedAtMillis }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** "Stream ended" banner (the stream ended and the screen shows it offline), unless dismissed. */
    val endedBanner: StateFlow<Boolean> = combine(_state, _endedDismissed) { s, d -> s.endedAtMillis != null && !d }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    /** The stream came up while the screen was open, unless dismissed (the screen offers it when it isn't playing). */
    val upBanner: StateFlow<Boolean> = combine(_state, _upDismissed) { s, d -> s.upAtMillis != null && !d }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _follow = MutableStateFlow<RaidFollow?>(null)
    /** A raid to follow now (Settings › Live events › Follow raids); the screen opens it and calls [followed]. */
    val follow: StateFlow<RaidFollow?> = _follow.asStateFlow()
    private val followRaids = prefs.followRaids.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val id = directory.userOnceReachable(login)?.id ?: return
        channelId = id
        viewModelScope.launch {
            events.raids(id).collect { e ->
                val wasGone = _state.value.raid?.let { it.gone && it.raid.id == e.raid.id } == true
                _state.update { StreamLive.onRaid(it, e, id, now()) }
                // Twitch sends the go a few times; log it once.
                if (e is RaidEvent.Go && !wasGone) DebugLog.log(TAG, "Raid went (${e.raid.viewers} viewers)")
                checkFollow()
            }
        }
        viewModelScope.launch {
            events.playback(id).collect { e ->
                _state.update { StreamLive.onPlayback(it, e, now()) }
                when (e) {
                    is PlaybackEvent.StreamDown -> { _endedDismissed.value = false; DebugLog.log(TAG, "Stream went offline (Hermes)") }
                    is PlaybackEvent.StreamUp -> { _upDismissed.value = false; DebugLog.log(TAG, "Stream came up (Hermes)") }
                    is PlaybackEvent.Commercial -> {
                        DebugLog.log(TAG, "Ad break announced: ${e.lengthSeconds} s${if (e.scheduled) " (scheduled)" else ""}")
                        adBlocker.breakAnnounced(login, e.lengthSeconds)
                    }
                    is PlaybackEvent.ViewCount -> Unit
                }
            }
        }
        viewModelScope.launch { followRaids.collect { checkFollow() } }
        // Banners that outlived their raid (no ticking without one).
        viewModelScope.launch {
            _state.map { it.raid }.distinctUntilChanged().collectLatest { raid ->
                if (raid == null) return@collectLatest
                while (true) {
                    delay(TICK_MS)
                    _state.update { StreamLive.expire(it, now()) }
                }
            }
        }
    }

    private fun checkFollow() {
        val r = _state.value.raid
        val f = StreamLive.follow(
            r, followRaids.value, ownChannel = session.account?.userId == channelId,
            dismissed = r != null && r.key in dismissed, alreadyFollowed = followedRaid, now = now(),
        ) ?: return
        followedRaid = f.raidId
        _follow.value = f
    }

    /** The screen opened the raided channel (or decided not to). */
    fun followed() {
        _follow.value = null
    }

    /** "Go now": Twitch counts the user in (while the raid is still to go), and the banner is done with. */
    fun goAlong() {
        val r = raid.value ?: return
        if (!r.gone) raidJoiner.goAlong(r.raid)
        dismissed.add(r.key)
    }

    /**
     * Follow raids is on and the screen is there to follow this one when it goes: Twitch counts the user in now, as it
     * only does before the raid went.
     */
    fun countInAhead() {
        val r = raid.value ?: return
        if (!r.gone && followRaids.value) raidJoiner.goAlong(r.raid)
    }

    fun dismissRaid() {
        val r = raid.value ?: return
        if (!r.gone) raidJoiner.stayBehind(r.raid)
        dismissed.add(r.key)
    }

    fun dismissEnded() {
        _endedDismissed.value = true
    }

    fun dismissUp() {
        _upDismissed.value = true
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val TAG = "live"
        const val TICK_MS = 5_000L
    }
}
