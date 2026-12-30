package app.ultraviolet.playback

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.multi.MultiStreams
import app.ultraviolet.settings.SettingsStore
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.playback.PlaybackException
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Plays a stream's sound without opening the app (a go-live notification's Listen): the app's own player
 * ([PlaybackService]) as a channel screen would start it, audio only. Its media notification has the controls, and
 * the mini player has the stream once the app is opened. Android lets it start in the background for the moments
 * after a tap on a notification.
 */
@Singleton
class BackgroundListen @Inject constructor(
    @ApplicationContext private val context: Context,
    private val streams: StreamPrefetch,
    private val directory: ChannelDirectory,
    private val settings: SettingsStore,
    private val adBlocker: AdBlocker,
    private val nowPlaying: NowPlaying,
    private val multi: MultiStreams,
) {
    enum class Result { Playing, Offline, Failed }

    suspend fun start(stream: Stream): Result {
        val login = stream.userLogin.lowercase()
        // Already open (perhaps paused in the mini player): only the picture goes.
        val open = withContext(Dispatchers.Main) { nowPlaying.channel.value?.login == login }
        val found = if (open) null else catching { streams.resolve(login) }.orElse { e ->
            DebugLog.warn(TAG, "Listen: no stream (${e.javaClass.simpleName})")
            return if (e is PlaybackException.Offline) Result.Offline else Result.Failed
        }
        val avatar = if (open) null else withTimeoutOrNull(AVATAR_WAIT_MS) { catching { directory.user(login)?.profileImageUrl }.orElse { null } }?.ifBlank { null }
        val block = settings.blockAds.first() && stream.userId !in settings.supportedChannels.first()
        val backup = settings.keepPlayingDuringAds.first()
        return withContext(Dispatchers.Main) {
            val player = withTimeoutOrNull(CONNECT_WAIT_MS) { connect() } ?: return@withContext Result.Failed
            try {
                if (found != null) {
                    // What played before ends first, as when a channel screen opens over it.
                    player.stop()
                    player.clearMediaItems()
                    nowPlaying.cleared()
                    multi.stopRequests.tryEmit(Unit)
                    adBlocker.reset()
                    adBlocker.setPolicy(login, block, backup)
                    adBlocker.setAdFree(login, found.adFree)
                    // Chosen before the stream loads, so no picture is downloaded.
                    nowPlaying.started(PlayingChannel(login, stream.userName, avatar))
                    nowPlaying.setAudioOnly(true)
                    player.setMediaItem(streamMediaItem(login, found.playback.masterPlaylistUrl, stream.userName, stream, avatar))
                    player.prepare()
                } else {
                    nowPlaying.setLurking(false)
                    nowPlaying.setAudioOnly(true)
                    if (player.playbackState == Player.STATE_IDLE) player.prepare()
                }
                player.play()
                started.tryEmit(login)
                // Let go of the player only once it plays: until then nothing else keeps the service.
                val plays = withTimeoutOrNull(PLAY_WAIT_MS) { while (!player.isPlaying) delay(100) } != null
                // Muted by hand before (a stream left in the mini player): the sound is all that was asked for. Only now,
                // when the service has the channel's own level.
                if (player.volume == 0f) nowPlaying.level.hear(player)
                DebugLog.log(TAG, if (plays) "Listen: playing" else "Listen: not playing yet")
                if (plays || player.playerError == null) Result.Playing else Result.Failed
            } finally {
                player.release()
            }
        }
    }

    /** Main thread. */
    private suspend fun connect(): MediaController? = suspendCancellableCoroutine { c: CancellableContinuation<MediaController?> ->
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync()
        c.invokeOnCancellation { MediaController.releaseFuture(future) }
        future.addListener({ if (c.isActive) c.resume(runCatching { future.get() }.getOrNull()) }, ContextCompat.getMainExecutor(context))
    }

    companion object {
        /**
         * The channel just started here (or raided and followed, [AwayRaids]), for a channel screen left open under it (AppNav): that one would show its own
         * channel around this one's sound. Nobody is told later: a screen opened after this decides for itself.
         */
        val started = MutableSharedFlow<String>(extraBufferCapacity = 1)

        private const val TAG = "playback"
        private const val AVATAR_WAIT_MS = 2_000L
        private const val CONNECT_WAIT_MS = 5_000L
        private const val PLAY_WAIT_MS = 8_000L
    }
}
