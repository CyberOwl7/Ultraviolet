package app.ultraviolet.streaks

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import app.ultraviolet.channels.ChannelDirectory
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.twitch.auth.DeviceCodeAuth
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.spade.MinuteWatched
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Experimental (Settings › Experimental, off by default): while the native player plays a stream, tells Twitch once
 * a minute that the twitch.tv account watches it, with the web player's "minute-watched" report ([MinuteWatched]),
 * to see whether watch streaks (and watch time) then count without Twitch presence. Needs the twitch.tv login: the
 * report names its account, and the stream itself is then fetched with a token issued to it. Only minutes in which
 * the picture actually moved are reported (paused, buffering or stalled minutes aren't). The main player, and the
 * background lurk's players and up to two multi-view tiles minute by minute ([reportLurkMinute], [reportTileMinute]).
 */
@Singleton
class WatchReporter @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: PlaybackSettings,
    private val webLogin: WebLoginStore,
    private val nowPlaying: NowPlaying,
    private val directory: ChannelDirectory,
    private val auth: DeviceCodeAuth,
    private val spade: MinuteWatched,
    @AppScope scope: CoroutineScope,
) {
    /** The web login's user ID, per account (Twitch's validate endpoint; asked once per account and run). */
    private var account: Pair<String, String>? = null

    init {
        scope.launch {
            combine(
                settings.prefs.map { it.reportMinutesWatched }.distinctUntilChanged(),
                webLogin.login,
                nowPlaying.channel.map { it?.login }.distinctUntilChanged(),
            ) { on, login, channel -> Triple(on, login, channel) }
                .distinctUntilChanged()
                .collectLatest { (on, login, channel) ->
                    if (on && login != null && channel != null) report(login, channel)
                }
        }
    }

    /** Runs until the channel, the account or the setting changes (collectLatest cancels it). */
    private suspend fun report(account: String, channel: String) {
        DebugLog.log("streaks", "Minute-watched reports on for $channel (as $account)")
        var stream: Stream? = null
        var streamReadAt = 0L
        var playedSeconds = 0
        var sent = 0
        var failed = 0
        while (true) {
            // Count the seconds the picture moved; report once a full minute of them is together.
            delay(1_000)
            if (nowPlaying.stats.value?.playing == true) playedSeconds++
            if (playedSeconds < MinuteWatched.EVERY_MS / 1000) continue
            playedSeconds = 0
            val userId = userId(account) ?: continue
            val now = System.currentTimeMillis()
            if (stream == null || now - streamReadAt > STREAM_REREAD_MS) {
                val user = runCatching { directory.user(channel) }.getOrNull()
                stream = user?.let { runCatching { directory.stream(it) }.getOrNull() }
                streamReadAt = now
            }
            val s = stream
            if (s == null) {
                DebugLog.log("streaks", "Minute watched not reported: $channel isn't live (or couldn't be read)")
                continue
            }
            val result = spade.send(MinuteWatched.Watch(userId, s.userId, s.userLogin.ifEmpty { channel }, s.id, s.gameId, s.gameName))
            when (result) {
                is MinuteWatched.Result.Sent -> {
                    sent++
                    // The first one and then every 10th, so the log shows it working without filling up.
                    if (sent == 1 || sent % 10 == 0) {
                        DebugLog.log("streaks", "Minute watched reported to Twitch for $channel ($sent so far, HTTP ${result.status})")
                    }
                }
                is MinuteWatched.Result.Refused -> DebugLog.warn("streaks", "Twitch refused the minute-watched report (HTTP ${result.status})")
                is MinuteWatched.Result.Failed -> {
                    failed++
                    // The first failure explains itself; then every 10th, so a blocked host doesn't fill the log.
                    if (failed == 1 || failed % 10 == 0) {
                        DebugLog.warn("streaks", "Minute-watched report failed ($failed so far): ${result.reason}")
                        result.host?.let { host -> dnsBlocked(host)?.let { DebugLog.warn("streaks", it) } }
                    }
                }
            }
        }
    }

    /**
     * One minute in which a background lurk's picture moved in [stream] (BackgroundLurk counts them): reported like
     * the main player's, when the setting is on and there is a twitch.tv login. Quiet on failure (the main player's
     * reports log those).
     */
    suspend fun reportLurkMinute(stream: Stream) = reportMinute(stream, "Auto-lurk")

    /** One minute in which a multi-view tile's picture moved in [stream] (MultiViewModel counts them), as above. */
    suspend fun reportTileMinute(stream: Stream) = reportMinute(stream, "Multi-view")

    /** Whether minutes are reported now (the setting is on and there is a twitch.tv login). */
    suspend fun reporting(): Boolean = settings.prefs.first().reportMinutesWatched && webLogin.login.value != null

    private suspend fun reportMinute(stream: Stream, source: String) {
        if (!settings.prefs.first().reportMinutesWatched) return
        val login = webLogin.login.value ?: return
        val userId = userId(login) ?: return
        val result = spade.send(MinuteWatched.Watch(userId, stream.userId, stream.userLogin, stream.id, stream.gameId, stream.gameName))
        if (result !is MinuteWatched.Result.Sent) DebugLog.warn("streaks", "$source: minute-watched report not taken (${result.javaClass.simpleName})")
    }

    /**
     * Ad and DNS blockers list spade.twitch.tv (Twitch's analytics host) and answer with 0.0.0.0 or a loopback
     * address, which makes the connection fail as above. Says so when that's what [host] looks up to; null otherwise.
     */
    private suspend fun dnsBlocked(host: String): String? = withContext(Dispatchers.IO) {
        val addresses = runCatching { InetAddress.getAllByName(host).toList() }.getOrNull() ?: return@withContext null
        if (addresses.isEmpty() || !addresses.all { it.isAnyLocalAddress || it.isLoopbackAddress }) return@withContext null
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val privateDns = if (Build.VERSION.SDK_INT >= 28) {
            cm?.activeNetwork?.let { cm.getLinkProperties(it) }?.takeIf { it.isPrivateDnsActive }?.let { it.privateDnsServerName ?: "automatic" }
        } else {
            null
        }
        "$host looks up to ${addresses.first().hostAddress}: a DNS or ad blocker" +
            (privateDns?.let { " (Private DNS: $it)" } ?: "") +
            " blocks it. Allow $host there for the reports to reach Twitch."
    }

    private suspend fun userId(login: String): String? {
        account?.takeIf { it.first == login }?.let { return it.second }
        val token = webLogin.token ?: return null
        val owner = runCatching { auth.validate(token) }.getOrNull()
        if (owner == null || !owner.login.equals(login, ignoreCase = true)) {
            DebugLog.warn("streaks", "Minute watched not reported: couldn't check the twitch.tv login")
            return null
        }
        account = login to owner.userId
        return owner.userId
    }

    private companion object {
        /** The stream's ID and category are read again this often (a restart gets a new ID). */
        const val STREAM_REREAD_MS = 5 * 60_000L
    }
}
