package app.ultraviolet.playback

import app.ultraviolet.R
import app.ultraviolet.background.appOnScreen
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.language.AppTexts
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.AccessTokenInfo
import app.ultraviolet.twitch.playback.LatencyMode
import app.ultraviolet.twitch.playback.LiveRecovery
import app.ultraviolet.twitch.playback.RecoveryPlan
import app.ultraviolet.twitch.playback.RetryBackoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The connection state a player's [PlaybackResilience] reports to. */
interface ConnectionSink {
    val current: ConnectionStatus
    fun publish(status: ConnectionStatus)
}

/** The main player's: [NowPlaying.connection], which the channel screen and mini player show. */
fun NowPlaying.asConnectionSink(): ConnectionSink = object : ConnectionSink {
    override val current: ConnectionStatus get() = connection.value
    override fun publish(status: ConnectionStatus) = publishConnection(status)
}

/**
 * Keeps the one stream going through bad networks, expired tokens and ad breaks (owned by PlaybackService, runs on
 * the main thread):
 * - **Network lost:** the player plays on from its buffer while downloads are retried with a growing pause
 *   (ResilientLoadErrorPolicy); "No connection" / "Reconnecting…" is published for the player overlay. Back online,
 *   a player that did give up is restarted. Out of sight it is stopped after ten minutes of that.
 * - **Errors:** an expired or refused token (HTTP 403/410, or past the token's `expires`) gets a fresh stream URL
 *   ([freshUrl], the same rules as when the stream started); other errors are retried with a pause, a fresh URL
 *   from the second attempt; after [MAX_ATTEMPTS] the overlay offers "Try again" instead of a dead player.
 * - **Behind live** after an ad break, a switch between the main stream and the backup copy, or a long stall:
 *   LiveRecovery decides between the catch-up speed, a skip inside the buffer and a jump to live, so latency
 *   doesn't stay up for minutes. Skips and jumps land at the latency governor's target, never closer to live.
 * - **Reloads** of a stream that plays (a refresh, audio only on or off) go through [seamlessReload] when given: a
 *   second player takes over in step instead of the picture freezing for a rebuffer.
 */
@OptIn(UnstableApi::class)
class PlaybackResilience(
    /** The player playing now (it changes with a seamless switch between copies of the stream). */
    private val currentPlayer: () -> Player,
    private val scope: CoroutineScope,
    private val network: NetworkMonitor,
    /** Where "No connection" / "Reconnecting…" / "Try again" go: the main player's NowPlaying, or a multi-view tile. */
    private val status: ConnectionSink,
    private val adBlocker: AdBlocker,
    private val speedControl: LiveSpeedControl,
    /** The current latency mode and catch-up speed. */
    private val mode: () -> Pair<LatencyMode, Float>,
    /** A new master playlist URL for the channel [login] (null if it can't be had right now). */
    private val freshUrl: suspend (login: String) -> String?,
    /** Adds the live target to an item before it's set (PlaybackService.withLiveConfiguration). */
    private val withLiveConfiguration: (MediaItem) -> MediaItem,
    /** About to load the stream anew: a switch between copies under way no longer applies. */
    private val beforeReload: () -> Unit = {},
    /** Jumps to the live edge minus the latency target (PlaybackService.seekToTarget). */
    private val jumpToTarget: () -> Unit = { currentPlayer().seekToDefaultPosition() },
    /**
     * Loads [item] in a second player that takes over in step (PlaybackService.reloadSeamlessly); runs the
     * fallback (the plain reload) when it can't. Null: always the plain reload.
     */
    private val seamlessReload: ((item: MediaItem, fallback: () -> Unit) -> Unit)? = null,
) {
    private val player: Player get() = currentPlayer()
    private val backoff = RetryBackoff(firstMs = 2_000, maxMs = 15_000)
    private var attempts = 0
    private var bufferingSince: Long? = null
    /** When playback last became ready; the retry count starts over only once it has played for [STABLE_MS]. */
    private var readySince: Long? = null
    /** The restart after the last error, waiting or under way. One at a time: a newer error or load takes its place. */
    private var retry: Job? = null

    fun start() {
        scope.launch { followNetwork() }
        scope.launch { stopWhenOfflineForLong() }
        scope.launch {
            adBlocker.breakEnded.collect {
                // Let the playlists of the stream after the break arrive (or the switch back settle) first.
                delay(AFTER_BREAK_CHECK_MS)
                recoverLatencyOncePlaying()
            }
        }
    }

    /** Called (from any thread) by the load error policy for every failed download caused by the network. */
    fun onNetworkRetry(attempt: Int) {
        // The first failure of a run only; the retries after it would flood the log.
        if (attempt == 1) DebugLog.warn(TAG, "Download failed for lack of a network; retrying with backoff")
        scope.launch {
            if (player.mediaItemCount == 0) return@launch
            status.publish(if (network.current().online) ConnectionStatus.Reconnecting(attempt) else ConnectionStatus.Offline)
        }
    }

    /** A download worked: whatever was wrong with the connection is over. */
    fun onLoadCompleted() {
        if (status.current !is ConnectionStatus.Failed && status.current != ConnectionStatus.Ok) {
            status.publish(ConnectionStatus.Ok)
        }
    }

    fun onPlaybackStateChanged(state: Int) {
        val now = SystemClock.elapsedRealtime()
        when (state) {
            Player.STATE_BUFFERING -> if (bufferingSince == null && player.playWhenReady) bufferingSince = now
            Player.STATE_READY -> {
                // Not attempts = 0 here: an error that recurs a few seconds after each restart would otherwise
                // retry forever at "attempt 1" instead of reaching Try again.
                if (readySince == null) readySince = now
                if (status.current != ConnectionStatus.Ok) status.publish(ConnectionStatus.Ok)
                val stalledFor = bufferingSince?.let { now - it }
                bufferingSince = null
                // A long wait (network gone, a slow switch) usually leaves playback far behind live.
                if (stalledFor != null && stalledFor > LONG_STALL_MS) {
                    DebugLog.log(TAG, "Playing again after a ${stalledFor / 1000} s stall")
                    scope.launch { recoverLatencyOncePlaying() }
                }
            }
            else -> { bufferingSince = null; if (state == Player.STATE_IDLE) readySince = null }
        }
    }

    /**
     * The player stopped with [error]. Returns false when it should be left alone (no stream). Every path ends in
     * playback again or in [ConnectionStatus.Failed] with a way to try again.
     */
    fun onPlayerError(error: PlaybackException): Boolean {
        if (player.mediaItemCount == 0) return false
        retry?.cancel()
        val code = httpCode(error)
        val tokenRefused = code == 403 || code == 410 || currentTokenExpired()
        val now = SystemClock.elapsedRealtime()
        if (readySince?.let { now - it >= STABLE_MS } == true) attempts = 0
        readySince = null
        attempts++
        DebugLog.error(TAG, "Player error ${error.errorCodeName} (HTTP ${code ?: "-"}, ${error.cause?.javaClass?.simpleName}, attempt $attempts)")
        // A failure inside the player (not the network): where it came from, for the report (retrace with the R8 mapping).
        if (code == null) error.cause?.let { c ->
            // The class only: an exception's message can carry a URL (with the stream's token).
            DebugLog.error(TAG, "Cause: ${c.javaClass.name} at ${c.stackTrace.take(6).joinToString(" < ")}")
        }
        when {
            error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW -> retry = scope.launch {
                // Fell out of the playlist (a long pause, ads waited out): the stream itself is fine. Once more
                // with a new session if that didn't hold.
                restart(fresh = false, sameSession = attempts == 1)
            }
            !network.current().online -> {
                DebugLog.log(TAG, "Offline: waiting for the network before restarting")
                // Nothing to do until the network is back (followNetwork restarts it then).
                status.publish(ConnectionStatus.Offline)
            }
            tokenRefused && attempts <= MAX_ATTEMPTS -> {
                // At once the first time; if a fresh URL didn't help (or couldn't be had), with a pause.
                DebugLog.log(TAG, "Stream token refused or expired: fetching a fresh stream URL")
                status.publish(ConnectionStatus.Reconnecting(attempts))
                retry = scope.launch {
                    if (attempts > 1) {
                        delay(backoff.delayMs(attempts - 1))
                        if (player.playerError == null) return@launch // see below
                    }
                    restart(fresh = true)
                }
            }
            adBlocker.adBreak.value != null || attempts <= MAX_ATTEMPTS -> {
                status.publish(ConnectionStatus.Reconnecting(attempts))
                retry = scope.launch {
                    delay(backoff.delayMs(attempts))
                    // Loaded again (Try again, the network back, another channel) or stopped during the wait: this
                    // error is dealt with, and a restart now would interrupt or start what plays or was stopped since.
                    if (player.playerError == null) return@launch
                    restart(fresh = attempts >= 2)
                }
            }
            else -> {
                DebugLog.warn(TAG, "Giving up after $attempts attempts: offering Try again")
                status.publish(ConnectionStatus.Failed(error.localizedMessage ?: error.errorCodeName))
            }
        }
        return true
    }

    /** The stream is loaded anew from outside (a multi-view tile's Try again): past failures no longer count. */
    fun forgetFailures() {
        retry?.cancel()
        attempts = 0
        readySince = null
    }

    /** "Try again" / refresh: a fresh URL, at live. */
    fun retryNow() {
        retry?.cancel()
        attempts = 0
        status.publish(ConnectionStatus.Reconnecting(1))
        retry = scope.launch { restart(fresh = true, play = true) }
    }

    /**
     * Loads the stream again from its master playlist, at the latency target. With [fresh] (or when the URL's token
     * has run out) the URL is fetched anew first; if that fails, the old one is tried anyway. [seamless]: while it
     * plays, a second player takes over in step (see [seamlessReload]); otherwise, or when that can't be done, the
     * player loads it again itself (a short rebuffer). A paused stream stays paused, unless the user asked for it to
     * [play].
     *
     * [sameSession]: nothing is wrong with the stream itself, so it goes on in the session it has at Twitch
     * (AdBlocker.keepSession): a new one starts with ads of its own, and an expired token doesn't matter to it.
     */
    suspend fun reload(fresh: Boolean, seamless: Boolean = true, play: Boolean = false, sameSession: Boolean = !fresh) {
        val item = player.currentMediaItem ?: return
        val kept = sameSession && item.streamUrl?.let(adBlocker::keepSession) == true
        val updated = if (!kept && (fresh || tokenExpired(item))) withFreshUrl(item) else item
        // The fetch took a moment: the stream may have been closed or another channel opened meanwhile.
        if (player.currentMediaItem?.mediaId != item.mediaId) return
        beforeReload()
        val swap = seamlessReload
        if (seamless && swap != null) {
            swap(updated) {
                // The second player may have taken the playlist already.
                if (kept) updated.streamUrl?.let(adBlocker::keepSession)
                loadAgain(updated, play)
            }
        } else {
            loadAgain(updated, play)
        }
    }

    /** The item is set anew, also when it is the same: it starts at the current latency target, not the one it had. */
    private fun loadAgain(item: MediaItem, play: Boolean) {
        player.setMediaItem(withLiveConfiguration(item))
        player.prepare()
        if (play) player.play()
    }

    /** After an error: [reload] without the seamless path (the player is stuck). */
    suspend fun restart(fresh: Boolean, play: Boolean = false, sameSession: Boolean = false) = reload(fresh, seamless = false, play, sameSession)

    /**
     * [recoverLatency] once the stream plays again (a switch or reload may still be loading), and the speed control
     * has measured the new position for a moment; gives up after a while (the next break / stall checks again).
     */
    private suspend fun recoverLatencyOncePlaying() {
        var waited = 0L
        while (!(player.playbackState == Player.STATE_READY && player.isPlaying)) {
            if (waited >= PLAYING_WAIT_MS || player.mediaItemCount == 0) return
            delay(POLL_MS)
            waited += POLL_MS
        }
        delay(SETTLE_MS)
        recoverLatency()
    }

    /** Gets back to the target if a break / stall left playback far behind it (see LiveRecovery). */
    fun recoverLatency() {
        if (player.mediaItemCount == 0 || !player.playWhenReady || !player.isCurrentMediaItemLive) return
        if (player.playbackState != Player.STATE_READY) return
        // Waiting on purpose, or behind live on purpose.
        if (adBlocker.adBreak.value?.let { it.mode == AdBreakMode.Paused || it.recording } == true) return
        val (latencyMode, maxSpeed) = mode()
        val behind = speedControl.last?.behindTargetMs ?: return
        val plan = LiveRecovery.plan(latencyMode, behind, player.totalBufferedDuration, maxSpeed, speedControl.keepBufferedMs())
        when (plan) {
            RecoveryPlan.None -> Unit
            is RecoveryPlan.SkipInBuffer -> {
                DebugLog.log(TAG, "Behind the target by $behind ms: skipping ${plan.ms} ms inside the buffer")
                player.seekTo(player.currentPosition + plan.ms)
            }
            RecoveryPlan.JumpToLive -> {
                DebugLog.log(TAG, "Behind the target by $behind ms: jumping to the target")
                jumpToTarget()
            }
        }
    }

    private suspend fun followNetwork() {
        var wasOnline = network.current().online
        network.state.collect { state ->
            // The network coming back must not start it: nobody may be watching.
            if (player.stoppedOnPurpose) {
                wasOnline = state.online
                return@collect
            }
            if (!state.online) {
                if (player.mediaItemCount > 0 && player.playWhenReady) {
                    if (wasOnline) DebugLog.warn(TAG, "Network lost: playing from the buffer")
                    status.publish(ConnectionStatus.Offline)
                }
            } else if (!wasOnline && player.mediaItemCount > 0 && status.current != ConnectionStatus.DataSaver) {
                DebugLog.log(TAG, "Network back (${if (state.metered) "metered" else "unmetered"})")
                // Back online. A player still retrying picks up by itself within seconds; one that gave up (or
                // never started) is restarted, with a fresh URL if its token ran out meanwhile.
                if (player.playerError != null || player.playbackState == Player.STATE_IDLE) {
                    retry?.cancel()
                    attempts = 0
                    status.publish(ConnectionStatus.Reconnecting(1))
                    restart(fresh = false)
                } else if (status.current == ConnectionStatus.Offline) {
                    status.publish(ConnectionStatus.Reconnecting(1))
                }
            }
            wasOnline = state.online
        }
    }

    /**
     * Without a network the player tries again every few seconds, which keeps the phone and its Wi-Fi awake. Out of
     * sight that ends after [OFFLINE_STOP_MS] with nothing to play; "Try again" starts it.
     */
    private suspend fun stopWhenOfflineForLong() {
        network.state.map { it.online }.distinctUntilChanged().collectLatest { online ->
            if (online) return@collectLatest
            var waited = 0L
            while (true) {
                delay(OFFLINE_CHECK_MS)
                val waits = player.playWhenReady && player.mediaItemCount > 0 && !player.isPlaying && !player.stoppedOnPurpose
                waited = if (waits && !appOnScreen()) waited + OFFLINE_CHECK_MS else 0
                if (waited < OFFLINE_STOP_MS) continue
                DebugLog.warn(TAG, "Offline for ${OFFLINE_STOP_MS / 60_000} minutes in the background: stopped")
                beforeReload()
                player.stop()
                status.publish(ConnectionStatus.Failed(AppTexts.get(R.string.playback_offline_stopped)))
            }
        }
    }

    private suspend fun withFreshUrl(item: MediaItem): MediaItem {
        val login = item.mediaId.takeIf { it.isNotBlank() } ?: return item
        val url = catching {
            freshUrl(login)
        }.orElse { e ->
            DebugLog.warn(TAG, "Couldn't get a fresh stream URL (${e.javaClass.simpleName}); trying the old one")
            null
        } ?: return item
        // Another stream by now (see reload): its ad blocking state is not this one's to reset.
        if (player.currentMediaItem?.mediaId != item.mediaId) return item
        DebugLog.log(TAG, "Fresh stream URL fetched")
        adBlocker.streamReloaded()
        return item.withUrl(url)
    }

    private fun currentTokenExpired(): Boolean = player.currentMediaItem?.let(::tokenExpired) == true

    private fun tokenExpired(item: MediaItem): Boolean {
        val url = item.streamUrl ?: return false
        return AccessTokenInfo.fromUsherUrl(url).isExpired(System.currentTimeMillis(), TOKEN_MARGIN_MS)
    }

    private fun httpCode(error: PlaybackException): Int? = generateSequence(error.cause) { it.cause }.take(8)
        .firstNotNullOfOrNull { (it as? HttpDataSource.InvalidResponseCodeException)?.responseCode }

    private companion object {
        const val TAG = "playback"
        const val MAX_ATTEMPTS = 5
        const val LONG_STALL_MS = 3_000L
        /** Playing this long without an error counts as recovered: the retry count starts over. */
        const val STABLE_MS = 30_000L
        const val SETTLE_MS = 1_000L
        const val POLL_MS = 250L
        const val PLAYING_WAIT_MS = 10_000L
        const val AFTER_BREAK_CHECK_MS = 1_500L
        const val OFFLINE_CHECK_MS = 30_000L
        const val OFFLINE_STOP_MS = 10 * 60_000L
        /** Fetch a new token a minute before the old one runs out. */
        const val TOKEN_MARGIN_MS = 60_000L
    }
}
