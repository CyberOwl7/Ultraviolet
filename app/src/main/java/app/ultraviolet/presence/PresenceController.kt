package app.ultraviolet.presence

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.WebView
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.playback.NetworkMonitor
import app.ultraviolet.playback.NetworkState
import app.ultraviolet.playback.NowPlaying
import app.ultraviolet.session.WebLoginStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** What the companion is doing, for its tile, Settings and the debug report. */
data class PresenceState(
    val decision: PresenceDecision = PresenceDecision.Idle(IdleReason.Off, null),
    val page: PageStatus = PageStatus.Loading,
    /** Why the page failed ("HTTP 503", "error -2", "crashed"), when [page] is Failed. */
    val failure: String? = null,
    /** The page's renderer is gone: its web view is destroyed (retry makes a new one). */
    val crashed: Boolean = false,
    val runMs: Long = 0,
    /** 0 = no limit. */
    val limitMs: Long = 0,
    val site: PresenceSite = PresenceSite.Desktop,
    /** Null until the companion first ran in this process (checking loads WebView). */
    val separateProfile: Boolean? = null,
) {
    val running: Boolean get() = decision is PresenceDecision.Run
    val login: String? get() = when (val d = decision) {
        is PresenceDecision.Run -> d.login
        is PresenceDecision.Idle -> d.login
    }
}

/**
 * The one "Twitch presence" companion of the app (off by default): decides when Twitch's own channel page runs next
 * to the app's player ([PresenceTracker]), signs its web view in ([PresenceWebSession]), watches how it loads
 * ([PageHealth]) and ends it. The web view is shown by [PresenceLayer] (it must be on screen: Android throttles web
 * views nobody can see) but owned here, so it ends when it should even while the app's UI is in the background.
 * Everything runs on the main thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PresenceController @Inject constructor(
    prefs: PresencePrefs,
    webLogin: WebLoginStore,
    nowPlaying: NowPlaying,
    private val network: NetworkMonitor,
    private val session: PresenceWebSession,
    @AppScope scope: CoroutineScope,
) {
    private data class Host(val shown: Boolean = false, val playing: Boolean = false, val otherWebPage: Boolean = false)

    private data class Base(
        val settings: PresenceSettings,
        val webLogin: Boolean,
        val channel: String?,
        val lurking: Boolean,
        val host: Host,
    ) {
        /** Worth watching the network and the clock for: something could run. */
        val active: Boolean get() = settings.enabled && host.shown && webLogin && channel != null
    }

    private val host = MutableStateFlow(Host())
    private val tracker = PresenceTracker()
    private val _state = MutableStateFlow(PresenceState())
    val state: StateFlow<PresenceState> = _state.asStateFlow()

    private val _panelOpen = MutableStateFlow(false)
    /** The page shown at full size over the app (PresenceLayer); hidden behind the app otherwise. */
    val panelOpen: StateFlow<Boolean> = _panelOpen.asStateFlow()

    fun setPanelOpen(open: Boolean) {
        _panelOpen.value = open
    }

    private val main = Handler(Looper.getMainLooper())
    private var last: Pair<Base, NetworkState>? = null
    private var checkedProfile = false

    // The current page (main thread, except the @Volatile ones, which WebView's threads read or write).
    /** Read by [PresencePage.Events.videoSeen] on WebView's request thread. */
    @Volatile private var pageRun = -1
    private var view: WebView? = null
    private var viewRun = -1
    @Volatile private var pageStartedAt = 0L
    @Volatile private var lastVideoAt: Long? = null
    @Volatile private var failure: String? = null
    @Volatile private var crashed = false

    init {
        scope.launch(Dispatchers.Main.immediate) {
            combine(prefs.settings, webLogin.login, nowPlaying.channel, nowPlaying.choices, host) { s, web, channel, choices, h ->
                Base(s, web != null, channel?.login, choices.lurking, h)
            }.flatMapLatest { base ->
                // The network callback and the clock only while the companion could run.
                if (!base.active) flowOf(base to NetworkState(online = true, metered = false))
                else combine(network.state, ticker()) { net, _ -> base to net }
            }.collect { (base, net) -> evaluate(base, net) }
        }
    }

    // ---- From the layer -------------------------------------------------------------------------------------------

    /** The layer is (not) composed: without it, nothing can show the page. */
    fun setShown(shown: Boolean) = host.update { it.copy(shown = shown) }

    /** The app's player plays (from a Player.Listener, so it's current in the background too). */
    fun setPlaying(playing: Boolean) = host.update { it.copy(playing = playing) }

    /** Another in-app twitch.tv web view (channel page, signed-in page, web login, re-login) is the current screen. */
    fun setOtherWebPage(open: Boolean) = host.update { it.copy(otherWebPage = open) }

    /** A web view for [run], for the layer to show: Twitch's page, signed in, then loaded (in [scope]). */
    fun newView(context: Context, run: PresenceDecision.Run, scope: CoroutineScope): WebView {
        val site = last?.first?.settings?.site ?: PresenceSite.Desktop
        val created = PresencePage.create(context, site, session, pageEvents(run.run))
        load(created, run, site, scope)
        return created
    }

    private fun load(view: WebView, run: PresenceDecision.Run, site: PresenceSite, scope: CoroutineScope) {
        if (run.run != pageRun) {
            destroy(view)
            return
        }
        this.view?.takeIf { it !== view }?.let(::destroy)
        this.view = view
        viewRun = run.run
        scope.launch {
            if (!session.signIn()) {
                pageEvents(run.run).failed("no web login")
                return@launch
            }
            if (this@PresenceController.view === view) view.loadUrl(PresencePage.url(run.login, site))
        }
    }

    /** The layer let go of [view] (it left the screen): ends it unless that already happened. */
    fun release(view: WebView) {
        if (this.view === view) end("left the screen") else destroy(view)
    }

    // ---- User actions ---------------------------------------------------------------------------------------------

    /** The stop button: until the channel changes (or [restart]). */
    fun stop() {
        tracker.stopByUser()
        DebugLog.log(TAG, "Stopped by the user")
        reevaluate()
    }

    /** Start again after a stop or the time limit (another full period). */
    fun restart() {
        last?.let { tracker.restart(it.first.settings) }
        DebugLog.log(TAG, "Restarted by the user")
        reevaluate()
    }

    /** A new web view for the same channel (after an error). */
    fun retry() {
        tracker.retry()
        DebugLog.log(TAG, "Retry")
        publish()
    }

    /** Logging out (main thread). The web login is gone, so the next evaluation ends the page; this wipes at once. */
    fun signOut() {
        end("logged out")
        session.wipeIfUsed()
    }

    // ---- The page -------------------------------------------------------------------------------------------------

    /** Callbacks of the web view of [run]; ignored once another run started. */
    fun pageEvents(run: Int): PresencePage.Events = object : PresencePage.Events {
        override fun pageStarted() = Unit

        override fun videoSeen() {
            if (run == pageRun) lastVideoAt = SystemClock.elapsedRealtime()
        }

        override fun failed(what: String) {
            if (run != pageRun) return
            failure = what
            DebugLog.warn(TAG, "Page failed: $what")
            main.post { publish() }
        }

        override fun crashed() {
            if (run != pageRun) return
            failure = "crashed"
            crashed = true
            DebugLog.warn(TAG, "Page renderer gone")
            // The web view can't be used any more: destroy it now (the layer drops it when it sees `crashed`).
            main.post {
                if (viewRun == run) end("renderer gone")
                publish()
            }
        }
    }

    /**
     * Destroys the current web view and wipes the session, except when it made way for another twitch.tv web view
     * in the shared cookie store: that one wiped the store when it opened, may have put its own login there since,
     * and wipes it again when it closes (and the crash marker stays until then).
     */
    private fun end(why: String) {
        val current = view ?: return
        view = null
        viewRun = -1
        destroy(current)
        val handedOver = (tracker.decision as? PresenceDecision.Idle)?.reason == IdleReason.OtherWebPage
        if (handedOver) {
            DebugLog.log(TAG, "Page closed ($why); the shared cookie store goes to the other twitch.tv page")
        } else {
            session.wipe()
            DebugLog.log(TAG, "Page closed ($why), web session wiped")
        }
    }

    private fun destroy(v: WebView) {
        runCatching {
            v.stopLoading()
            v.destroy()
        }
    }

    // ---- Deciding -------------------------------------------------------------------------------------------------

    private fun reevaluate() {
        last?.let { (base, net) -> evaluate(base, net) }
    }

    private fun evaluate(base: Base, net: NetworkState) {
        last = base to net
        val before = tracker.decision
        val decision = tracker.update(
            PresenceInputs(
                settings = base.settings,
                webLogin = base.webLogin,
                channel = base.channel,
                playing = base.host.playing,
                lurking = base.lurking,
                online = net.online,
                metered = net.metered,
                shown = base.host.shown,
                otherWebPage = base.host.otherWebPage,
                // Only asked when it matters (it loads WebView).
                sharedCookieStore = base.host.otherWebPage && !session.separateProfile,
            ),
            SystemClock.elapsedRealtime(),
        )
        if (decision != before) log(decision)
        publish()
    }

    private fun publish() {
        val decision = tracker.decision
        val now = SystemClock.elapsedRealtime()
        if (decision is PresenceDecision.Run && decision.run != pageRun) {
            pageRun = decision.run
            pageStartedAt = now
            lastVideoAt = null
            failure = null
            crashed = false
            if (!checkedProfile) checkedProfile = true
        }
        if (decision !is PresenceDecision.Run || decision.run != viewRun) end(if (decision is PresenceDecision.Idle) "${decision.reason}" else "new run")
        val settings = last?.first?.settings ?: PresenceSettings()
        val page = if (decision is PresenceDecision.Run) PageHealth.status(pageStartedAt, lastVideoAt, failure != null, now) else PageStatus.Loading
        val previous = _state.value
        if (decision is PresenceDecision.Run && previous.running && page != previous.page) DebugLog.log(TAG, "Page: $page")
        _state.value = PresenceState(
            decision = decision,
            page = page,
            failure = failure.takeIf { page == PageStatus.Failed },
            crashed = crashed,
            runMs = tracker.runMs,
            limitMs = tracker.limitMs(settings),
            site = settings.site,
            separateProfile = if (checkedProfile) session.separateProfile else null,
        )
    }

    private fun log(decision: PresenceDecision) = when (decision) {
        is PresenceDecision.Run -> DebugLog.log(
            TAG,
            "Running (run ${decision.run}, ${last?.first?.settings?.site?.name?.lowercase()} site, " +
                "own web profile ${session.separateProfile})",
        )
        is PresenceDecision.Idle -> DebugLog.log(TAG, "Idle: ${decision.reason}")
    }

    /** For the debug report (no names). */
    fun reportLines(): List<String> {
        val s = _state.value
        val settings = last?.first?.settings ?: return listOf("Not evaluated yet")
        return listOf(
            "Enabled ${settings.enabled}, channels ${settings.channels} (${settings.picked.size} picked), when ${settings.whenToRun}, " +
                "network ${settings.network}, limit ${settings.limitMinutes} min, site ${settings.site}",
            "Now: " + when (val d = s.decision) {
                is PresenceDecision.Run -> "running ${s.runMs / 60_000} min, page ${s.page}" + (s.failure?.let { " ($it)" } ?: "")
                is PresenceDecision.Idle -> "idle (${d.reason})"
            },
            "Own web profile: ${s.separateProfile ?: "not checked yet"}",
        )
    }

    private fun ticker() = flow {
        while (true) {
            emit(Unit)
            delay(TICK_MS)
        }
    }

    private companion object {
        const val TAG = "presence"
        const val TICK_MS = 5_000L
    }
}
