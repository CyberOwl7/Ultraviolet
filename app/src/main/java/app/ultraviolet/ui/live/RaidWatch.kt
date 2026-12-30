package app.ultraviolet.ui.live

import app.ultraviolet.twitch.live.Raid
import app.ultraviolet.twitch.live.RaidEvent
import app.ultraviolet.ui.chat.DismissedBanners
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The [raids] out of a channel that plays without its own screen (a multi-view tile, a background lurk, the player while
 * the app is out of sight), by the single stream's rules (StreamLive), until cancelled: [onShown] with the one to show
 * (null: none, or waved off), and while Settings › Live events › Follow raids is on ([follow]), [onGoAlong] before it goes,
 * so Twitch counts the viewer in (only while [present]: seen, or playing), and [onFollow] once per raid with the raided
 * channel when it went. The user's own channel is never left for its raid.
 */
internal suspend fun watchRaids(
    channelId: String,
    raids: Flow<RaidEvent>,
    follow: Flow<Boolean>,
    present: Flow<Boolean>,
    dismissed: DismissedBanners,
    ownChannel: () -> Boolean,
    onShown: (RaidUi?) -> Unit,
    onGoAlong: (Raid) -> Unit,
    onFollow: suspend (login: String) -> Unit,
    now: () -> Long = System::currentTimeMillis,
): Unit = coroutineScope {
    val state = MutableStateFlow(StreamLiveUi())
    launch { raids.collect { e -> state.update { StreamLive.onRaid(it, e, channelId, now()) } } }
    launch {
        // Banners that outlived their raid (no ticking without one).
        state.map { it.raid }.distinctUntilChanged().collectLatest { raid ->
            if (raid == null) return@collectLatest
            while (true) {
                delay(TICK_MS)
                state.update { StreamLive.expire(it, now()) }
            }
        }
    }
    val followed = HashSet<String>()
    combine(state, dismissed.version, follow, present) { s, _, following, seen ->
        Triple(s.raid?.takeIf { it.key !in dismissed && it.raid.targetLogin.isNotBlank() }, following, seen)
    }.collect { (raid, following, seen) ->
        onShown(raid)
        if (raid != null && !raid.gone && following && seen && !ownChannel()) onGoAlong(raid.raid)
        StreamLive.follow(raid, following, ownChannel(), dismissed = false, alreadyFollowed = null, now = now())
            ?.takeIf { followed.add(it.raidId) }?.let { onFollow(it.login) }
    }
}

private const val TICK_MS = 5_000L
