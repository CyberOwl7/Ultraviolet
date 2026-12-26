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
import app.ultraviolet.twitch.catching
import app.ultraviolet.twitch.orElse
import app.ultraviolet.twitch.helix.Stream
import app.ultraviolet.twitch.spade.MinuteWatched
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Experimental (Settings › Experimental, off by default): while a stream plays, tells Twitch once a minute that the
 * twitch.tv account watches it, with the web player's "minute-watched" report ([MinuteWatched]), to see whether watch
 * streaks (and watch time) then count without Twitch presence. Needs the twitch.tv login: the report names its
 * account, and the stream itself is then fetched with a token issued to it. Only minutes in which the picture
 * actually moved are reported (paused, buffering or stalled minutes aren't).
 *
 * Every player that can earn minutes registers here with [track] (the main player itself, each multi-view tile,
 * each background lurk) and closes its [Watch] when it stops. One loop counts the seconds and credits at most
 * [CREDITED] channels at once (Twitch credits two): the lowest [Watch.rank] first ([RANK_PLAYER] before tiles before
 * lurks). [watching] tells whether anything plays anywhere (drops progress then).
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
    @AppScope private val scope: CoroutineScope,
) {
    /**
     * One player that can earn watched minutes: [login]'s stream ([stream] when the player knows it, else it is
     * looked up), [rank] (lower is credited first) and whether its picture moves now ([playing], read on the main
     * thread). [close] it when the player stops.
     */
    inner class Watch internal constructor(
        val login: String,
        internal val rank: () -> Int,
        internal val stream: Stream?,
        internal val playing: () -> Boolean,
    ) : AutoCloseable {
        /** Seconds played towards the next report. */
        @Volatile internal var seconds = 0

        override fun close() {
            watches.update { it - this }
        }
    }

    private val watches = MutableStateFlow<List<Watch>>(emptyList())

    /** Something plays: the main player (or mini player), a multi-view tile or a background lurk. */
    val watching: StateFlow<Boolean> = watches.map { it.isNotEmpty() }.distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, false)

    /** The web login's user ID, per account (Twitch's validate endpoint; asked once per account and run). */
    @Volatile private var account: Pair<String, String>? = null
    /** Channel login → (read at, its stream or null), re-read every [STREAM_REREAD_MS] (a restart gets a new ID). */
    private val streams = ConcurrentHashMap<String, Pair<Long, Stream?>>()
    private val sent = AtomicInteger()
    private val failed = AtomicInteger()

    init {
        // The main player (and mini player) is one of the watches, while it has a channel.
        scope.launch {
            nowPlaying.channel.map { it?.login }.distinctUntilChanged().collectLatest { login ->
                if (login == null) return@collectLatest
                val watch = track(login, { RANK_PLAYER }) { nowPlaying.stats.value?.playing == true }
                try {
                    awaitCancellation()
                } finally {
                    watch.close()
                }
            }
        }
        scope.launch {
            combine(settings.prefs.map { it.reportMinutesWatched }.distinctUntilChanged(), webLogin.login) { on, login -> login.takeIf { on } }
                .distinctUntilChanged()
                .collectLatest { login -> if (login != null) count(login) }
        }
    }

    /** The players registered now (main player, multi-view tiles, background lurks), playing or not. */
    internal fun active(): List<Watch> = watches.value

    /** Main thread: the players whose picture moves now. */
    internal fun playing(): List<Watch> = watches.value.filter { runCatching { it.playing() }.getOrDefault(false) }

    /** Main thread: the players whose channels Twitch credits now: playing, the lowest rank first, at most [CREDITED]. */
    internal fun credited(): List<Watch> = playing()
        .sortedBy { it.rank() }
        .distinctBy { it.login.lowercase() }
        .take(CREDITED)

    /** Registers a player that can earn watched minutes (see [Watch]); close the result when it stops. */
    fun track(login: String, rank: () -> Int, stream: Stream? = null, playing: () -> Boolean): Watch =
        Watch(login, rank, stream, playing).also { w -> watches.update { it + w } }

    /** Runs until the account or the setting changes (collectLatest cancels it). */
    private suspend fun count(account: String): Unit = coroutineScope {
        DebugLog.log("streaks", "Minute-watched reports on")
        val perMinute = (MinuteWatched.EVERY_MS / 1000).toInt()
        while (true) {
            // Nothing plays anywhere (no player, tile or lurk registered): waits for one instead of waking every second.
            watches.first { it.isNotEmpty() }
            // Count the seconds the picture moved; report once a full minute of them is together.
            delay(1_000)
            val credited = withContext(Dispatchers.Main.immediate) { credited() }
            // Paused or stopped: a look now and then, at once again when the main player plays.
            if (credited.isEmpty()) withTimeoutOrNull(IDLE_LOOK_MS) { nowPlaying.stats.first { it?.playing == true } }
            for (w in credited) {
                if (++w.seconds < perMinute) continue
                w.seconds = 0
                // A minute that couldn't be reported (a dropout) isn't lost: it is due again soon.
                launch { if (!report(account, w)) w.seconds = maxOf(w.seconds, perMinute - RETRY_AFTER_S) }
            }
            streams.keys.retainAll(watches.value.mapTo(HashSet()) { it.login })
        }
    }

    /** False when the report couldn't be made or sent now (no answer from Twitch); it is worth another try. */
    private suspend fun report(account: String, w: Watch): Boolean {
        val userId = userId(account) ?: return false
        val s = w.stream ?: catching { stream(w.login) }.orElse { e ->
            DebugLog.log("streaks", "Minute watched not reported: the channel couldn't be read (${e.javaClass.simpleName})")
            return false
        }
        if (s == null) {
            DebugLog.log("streaks", "Minute watched not reported: the channel isn't live")
            return true
        }
        when (val result = spade.send(MinuteWatched.Watch(userId, s.userId, s.userLogin.ifEmpty { w.login }, s.id, s.gameId, s.gameName))) {
            is MinuteWatched.Result.Sent -> {
                val n = sent.incrementAndGet()
                // The first one and then every 10th, so the log shows it working without filling up.
                if (n == 1 || n % 10 == 0) DebugLog.log("streaks", "Minute watched reported to Twitch ($n so far, HTTP ${result.status})")
            }
            is MinuteWatched.Result.Refused -> DebugLog.warn("streaks", "Twitch refused the minute-watched report (HTTP ${result.status})")
            is MinuteWatched.Result.Failed -> {
                val n = failed.incrementAndGet()
                // The first failure explains itself; then every 10th, so a blocked host doesn't fill the log.
                if (n == 1 || n % 10 == 0) {
                    DebugLog.warn("streaks", "Minute-watched report failed ($n so far): ${DebugLog.reason(result.reason)}")
                    result.host?.let { host -> dnsBlocked(host)?.let { DebugLog.warn("streaks", it) } }
                }
                return false
            }
        }
        return true
    }

    /** [login]'s stream, null when it isn't live; throws when Twitch can't be asked (not kept: asked again next time). */
    private suspend fun stream(login: String): Stream? {
        val now = System.currentTimeMillis()
        streams[login]?.takeIf { now - it.first < STREAM_REREAD_MS }?.let { return it.second }
        val stream = directory.user(login)?.let { directory.stream(it) }
        streams[login] = now to stream
        return stream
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
            cm?.activeNetwork?.let { cm.getLinkProperties(it) }?.takeIf { it.isPrivateDnsActive }?.let { if (it.privateDnsServerName != null) "a server of its own" else "automatic" }
        } else {
            null
        }
        "$host looks up to ${addresses.first().hostAddress}: a DNS or ad blocker" +
            (privateDns?.let { " (Private DNS: $it)" } ?: "") +
            " blocks it. Allow $host there for the reports to reach Twitch."
    }

    /** The web login [login]'s user ID, checked with Twitch once per account and run; null when that failed. */
    internal suspend fun userId(login: String): String? {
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

    companion object {
        private const val IDLE_LOOK_MS = 5_000L

        /** Channels credited at once (Twitch credits two). */
        const val CREDITED = 2
        /** The main player (or mini player): what the user watches. */
        const val RANK_PLAYER = 0
        /** Multi-view tiles: the heard ones, then in layout order (add the tile's index). */
        const val RANK_TILE_HEARD = 10
        const val RANK_TILE = 20
        /** Background lurks, after what the user watches. */
        const val RANK_LURK = 1_000

        /** A minute whose report couldn't be sent is reported again after this many more seconds played. */
        private const val RETRY_AFTER_S = 30

        /** The stream's ID and category are read again this often (a restart gets a new ID). */
        private const val STREAM_REREAD_MS = 5 * 60_000L
    }
}
