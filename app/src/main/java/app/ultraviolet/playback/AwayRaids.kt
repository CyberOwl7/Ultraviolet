package app.ultraviolet.playback

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.Player
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.live.LiveExtrasPrefs
import app.ultraviolet.live.LiveStreamEvents
import app.ultraviolet.live.RaidJoiner
import app.ultraviolet.session.SessionStore
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.ui.chat.DismissedBanners
import app.ultraviolet.ui.live.watchRaids
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Goes along with a raid out of the channel the app's player plays while the app is out of sight (a lurk or the sound
 * with the screen off), where no screen could: the raided channel's stream takes the player over with the same choices
 * (muted, lowest quality, audio only), and the raider's screen, if open, makes way for it (AppNav). On screen and in
 * picture-in-picture the screens do it (ChannelLiveEffects).
 */
@Singleton
class AwayRaids @Inject constructor(
    private val events: LiveStreamEvents,
    private val prefs: LiveExtrasPrefs,
    private val joiner: RaidJoiner,
    private val dismissed: DismissedBanners,
    private val session: SessionStore,
    private val directory: ChannelDirectory,
    private val streams: StreamPrefetch,
    private val settings: SettingsStore,
    private val adBlocker: AdBlocker,
    private val nowPlaying: NowPlaying,
) {
    /** Main thread, for as long as the service has its [player]. */
    suspend fun follow(player: () -> Player): Unit = coroutineScope {
        val away = ProcessLifecycleOwner.get().lifecycle.currentStateFlow.map { !it.isAtLeast(Lifecycle.State.STARTED) }
        combine(nowPlaying.channel.map { it?.login }, away) { login, out -> login.takeIf { out } }.distinctUntilChanged().collectLatest { from ->
            if (from == null) return@collectLatest
            val id = directory.userOnceReachable(from)?.id ?: return@collectLatest
            watchRaids(
                id, events.raids(id), prefs.followRaids,
                // Paused or stopped on leaving the app: nobody is there to go along.
                present = nowPlaying.stats.map { it?.playing == true }.distinctUntilChanged(),
                dismissed,
                ownChannel = { session.account?.userId == id },
                onShown = {},
                onGoAlong = joiner::goAlong,
                // Not in here: the other channel playing ends this watch.
                onFollow = { to -> this@coroutineScope.launch { goTo(from, to.lowercase(), player) } },
            )
        }
    }

    private suspend fun goTo(from: String, to: String, player: () -> Player) {
        if (!stillOn(from, player())) return
        val found = catching { streams.resolve(to) }.orElse { e ->
            DebugLog.warn(TAG, "Raid not followed in the background: no stream (${e.javaClass.simpleName})")
            return
        }
        val user = catching { directory.user(to) }.orElse { null }
        val stream = user?.let { u -> catching { directory.stream(u) }.orElse { null } }
        val block = settings.blockAds.first() && user?.id !in settings.supportedChannels.first()
        val backup = settings.keepPlayingDuringAds.first()
        val p = player()
        // Meanwhile paused, closed, another channel, or back in the app, whose screens follow the raid.
        if (!stillOn(from, p) || appOnScreen()) return
        val name = user?.displayName ?: to
        val avatar = user?.profileImageUrl?.ifBlank { null }
        adBlocker.reset()
        adBlocker.setPolicy(to, block, backup)
        adBlocker.setAdFree(to, found.adFree)
        nowPlaying.carryChoices(from, to)
        nowPlaying.started(PlayingChannel(to, name, avatar))
        // Not stopped in between: the service would leave the foreground, and Android may not let it back from here.
        p.setMediaItem(streamMediaItem(to, found.playback.masterPlaylistUrl, name, stream, avatar))
        p.prepare()
        p.play()
        BackgroundListen.started.tryEmit(to)
        DebugLog.log(TAG, "Raid followed in the background")
    }

    private fun stillOn(login: String, player: Player): Boolean =
        nowPlaying.channel.value?.login == login && player.currentMediaItem?.mediaId == login &&
            player.playWhenReady && player.playbackState != Player.STATE_IDLE

    private companion object {
        const val TAG = "live"
    }
}
