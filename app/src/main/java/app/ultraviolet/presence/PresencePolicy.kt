package app.ultraviolet.presence

import kotlin.math.roundToInt

/** Which channels the companion runs for. */
enum class PresenceChannels { All, Picked }

/** When it runs: whenever a stream plays in the app, or only while lurking. */
enum class PresenceWhen { Watching, Lurking }

/** On which networks. */
enum class PresenceNetwork { WifiOnly, Any }

/** Which of Twitch's sites it opens. */
enum class PresenceSite { Desktop, Mobile }

/** Settings › Twitch presence. Off by default. */
data class PresenceSettings(
    val enabled: Boolean = false,
    val channels: PresenceChannels = PresenceChannels.All,
    /** Lower-case logins, for [PresenceChannels.Picked]. */
    val picked: Set<String> = emptySet(),
    val whenToRun: PresenceWhen = PresenceWhen.Watching,
    val network: PresenceNetwork = PresenceNetwork.WifiOnly,
    /** Stop after this many minutes of running for a channel; 0 = no limit. */
    val limitMinutes: Int = DEFAULT_LIMIT,
    val site: PresenceSite = PresenceSite.Desktop,
) {
    fun appliesTo(login: String): Boolean = channels == PresenceChannels.All || login.lowercase() in picked

    val limitMs: Long get() = limitMinutes * 60_000L

    companion object {
        const val DEFAULT_LIMIT = 60
        /** The choices offered (0 = unlimited). */
        val LIMITS = listOf(15, 30, 60, 120, 0)
    }
}

/** Everything that decides whether the companion runs right now. */
data class PresenceInputs(
    val settings: PresenceSettings,
    /** The twitch.tv web login is set (WebLoginStore). */
    val webLogin: Boolean,
    /** The channel whose stream is in the app's player (NowPlaying), or null. */
    val channel: String?,
    /** The app's player is playing (not paused, buffering or stopped). */
    val playing: Boolean,
    val lurking: Boolean,
    val online: Boolean,
    val metered: Boolean,
    /** The app's window is there to show the companion's tile in (the main screens are composed). */
    val shown: Boolean,
    /** Another in-app twitch.tv web view (channel page, web login, re-login) is the current screen. */
    val otherWebPage: Boolean,
    /** No separate WebView profile on this phone: the companion shares Android's one cookie store. */
    val sharedCookieStore: Boolean,
)

/** Why the companion isn't running. */
enum class IdleReason {
    Off, NoWindow, NoWebLogin, NothingPlaying, NotThisChannel, NotLurking, StoppedByUser, TimeUp, Offline, MobileData,
    OtherWebPage, Paused,
}

sealed interface PresenceDecision {
    /** Run Twitch's page for [login]. A new [run] number means a new web view (start, resume, retry). */
    data class Run(val login: String, val run: Int) : PresenceDecision

    data class Idle(val reason: IdleReason, val login: String?) : PresenceDecision
}

/**
 * When the companion runs, as a pure state machine fed with [PresenceInputs] and the time (so it can be tested).
 * One session per channel: switching channels (or the stream ending) starts over, with the timer at zero. Within
 * a session the timer counts only the time the companion actually ran; a pause of the player shorter than
 * [pauseGraceMs] (buffering, an ad switch) doesn't stop it; "stop" from the user holds until the channel changes;
 * the time limit can be extended once it's reached ([keepGoing]). When the cookie store is shared, another twitch.tv
 * web view gets it to itself, plus [handoverMs] after it closed (it wipes the store on its way out).
 */
class PresenceTracker(
    private val pauseGraceMs: Long = PAUSE_GRACE_MS,
    private val handoverMs: Long = HANDOVER_MS,
) {
    private var login: String? = null
    private var ranMs = 0L
    private var lastUpdate: Long? = null
    private var stoppedByUser = false
    private var extraMs = 0L
    private var pausedSince: Long? = null
    private var otherPageOpen = false
    private var otherPageClosedAt: Long? = null
    private var runs = 0

    var decision: PresenceDecision = PresenceDecision.Idle(IdleReason.Off, null)
        private set

    /** How long the companion has run for the current channel. */
    val runMs: Long get() = ranMs

    /** The current limit for this channel (the setting plus any extensions); 0 = none. */
    fun limitMs(settings: PresenceSettings): Long = if (settings.limitMinutes <= 0) 0L else settings.limitMs + extraMs

    fun update(inputs: PresenceInputs, now: Long): PresenceDecision {
        val wasRunning = decision is PresenceDecision.Run
        if (wasRunning) lastUpdate?.let { ranMs += (now - it).coerceAtLeast(0L) }
        lastUpdate = now

        val channel = inputs.channel?.lowercase()
        if (channel != login) {
            login = channel
            ranMs = 0L
            extraMs = 0L
            stoppedByUser = false
            pausedSince = null
        }
        pausedSince = if (inputs.playing) null else pausedSince ?: now
        if (inputs.otherWebPage) {
            otherPageOpen = true
            otherPageClosedAt = null
        } else if (otherPageOpen) {
            otherPageOpen = false
            otherPageClosedAt = now
        }
        val otherPage = inputs.otherWebPage || otherPageClosedAt?.let { now - it < handoverMs } == true
        val settings = inputs.settings
        val limit = limitMs(settings)
        val sameChannelRunning = wasRunning && (decision as PresenceDecision.Run).login == channel
        val pauseOver = pausedSince?.let { !sameChannelRunning || now - it >= pauseGraceMs } == true

        val reason = when {
            !settings.enabled -> IdleReason.Off
            !inputs.shown -> IdleReason.NoWindow
            !inputs.webLogin -> IdleReason.NoWebLogin
            channel == null -> IdleReason.NothingPlaying
            !settings.appliesTo(channel) -> IdleReason.NotThisChannel
            settings.whenToRun == PresenceWhen.Lurking && !inputs.lurking -> IdleReason.NotLurking
            stoppedByUser -> IdleReason.StoppedByUser
            limit > 0 && ranMs >= limit -> IdleReason.TimeUp
            !inputs.online -> IdleReason.Offline
            inputs.metered && settings.network == PresenceNetwork.WifiOnly -> IdleReason.MobileData
            inputs.sharedCookieStore && otherPage -> IdleReason.OtherWebPage
            pauseOver -> IdleReason.Paused
            else -> null
        }
        decision = when {
            reason != null -> PresenceDecision.Idle(reason, channel)
            sameChannelRunning -> decision
            else -> PresenceDecision.Run(channel!!, ++runs)
        }
        return decision
    }

    /** The user's stop button: holds until the channel changes (or [restart]). Takes effect at the next [update]. */
    fun stopByUser() {
        stoppedByUser = true
    }

    /** Start again after a stop by the user or the time limit: another full period. */
    fun restart(settings: PresenceSettings) {
        stoppedByUser = false
        // The limit becomes "what ran so far plus one more period".
        if (settings.limitMinutes > 0 && ranMs >= limitMs(settings)) extraMs = ranMs
    }

    /** A fresh web view for the same channel (the retry button after an error). */
    fun retry(): PresenceDecision {
        val current = decision
        if (current is PresenceDecision.Run) decision = current.copy(run = ++runs)
        return decision
    }

    companion object {
        const val PAUSE_GRACE_MS = 30_000L
        const val HANDOVER_MS = 1_500L
    }
}

/** What Twitch's page is doing, judged only from the web view's own loading (no page scripting). */
enum class PageStatus { Loading, Playing, NoVideo, Failed }

/**
 * The page's health from when it started loading, when the web view last fetched video (seen by the host name of
 * a request only), and whether the main page failed to load.
 */
object PageHealth {
    /** No video this long after the page started: something on the page waits for a tap (or it's offline). */
    const val NO_VIDEO_AFTER_MS = 45_000L
    /** Twitch's player fetches a segment every ~2 s while it plays; this long without one means it stopped. */
    const val STALE_AFTER_MS = 30_000L

    fun status(startedAt: Long, lastVideoAt: Long?, failed: Boolean, now: Long): PageStatus = when {
        failed -> PageStatus.Failed
        lastVideoAt != null && now - lastVideoAt < STALE_AFTER_MS -> PageStatus.Playing
        lastVideoAt == null && now - startedAt < NO_VIDEO_AFTER_MS -> PageStatus.Loading
        else -> PageStatus.NoVideo
    }

    /** Hosts Twitch's player streams video from (playlists and segments). */
    fun isVideoHost(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "ttvnw.net" || h.endsWith(".ttvnw.net") || h == "usher.twitch.tv" || h.endsWith(".hls.ttvnw.net")
    }
}

/**
 * The extra data, estimated: Twitch's lowest quality (160p) is about 0.2-0.3 Mbit/s with audio, and the page adds
 * its own traffic (chat, images, API calls). The page's real traffic isn't measured (Android has no per-web-view
 * counter), so the app says "about".
 */
object PresenceBudget {
    const val LOW_KBPS = 200
    const val HIGH_KBPS = 500
    const val TYPICAL_KBPS = 350

    fun megabytes(runMs: Long, kbps: Int = TYPICAL_KBPS): Int = (runMs / 1000.0 * kbps / 8.0 / 1000.0).roundToInt()

    /** Megabytes per hour at the low and high end. */
    fun perHour(): IntRange = megabytes(3_600_000L, LOW_KBPS)..megabytes(3_600_000L, HIGH_KBPS)

    /** Most a channel's session can use with the time limit [minutes] (0 = no limit: null). */
    fun forLimit(minutes: Int): IntRange? =
        if (minutes <= 0) null else megabytes(minutes * 60_000L, LOW_KBPS)..megabytes(minutes * 60_000L, HIGH_KBPS)
}
