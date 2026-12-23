package app.ultraviolet.playback

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.settings.PlaybackPrefs
import app.ultraviolet.settings.PlaybackSettings
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.twitch.gql.IntegrityToken
import app.ultraviolet.twitch.playback.IntegrityGrab
import app.ultraviolet.ui.common.noLocalAccess
import app.ultraviolet.web.HiddenWebView
import app.ultraviolet.websession.WebSessionCookies
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * The automatic integrity grab (as Xtra does), for the stream token (either token style) and the follow, claim and
 * redeem mutations, while the setting (PlaybackPrefs.autoIntegrity) is on: when Twitch refuses a request for its
 * integrity check, the channel's twitch.tv page (the front page for the mutations) is loaded out of sight in a WebView with a profile of its own
 * ([PROFILE]: own cookies and storage, so the login and channel pages are neither seen nor wiped), and the
 * `Client-Integrity` token Twitch's own scripts attach to their gql.twitch.tv requests is copied from the request
 * headers. Nothing is injected into or changed in the page. A signed-in grab puts the twitch.tv login into that
 * profile for the grab only; the profile is wiped after every grab (and swept at app start after a crash, like
 * [WebSessionCookies]' other profiles).
 *
 * Tokens are kept in memory only, until they expire (a signed-in one only while the same account is the web login).
 * Phones whose WebView has no profiles (androidx.webkit MULTI_PROFILE) get no grab: the shared cookie store would
 * clash with the app's other twitch.tv pages. A grab that brought nothing isn't tried again for [RETRY_AFTER_MS].
 */
@Singleton
class IntegrityGrabber @Inject constructor(
    @ApplicationContext private val context: Context,
    private val webLogin: WebLoginStore,
    settings: PlaybackSettings,
    @AppScope scope: CoroutineScope,
) : IntegrityGrab {
    private val prefs = settings.prefs.stateIn(scope, SharingStarted.Eagerly, PlaybackPrefs())
    override val enabled: Boolean get() = prefs.value.autoIntegrity

    private class Grabbed(val token: IntegrityToken, val account: String?, val at: Long = System.currentTimeMillis())

    @Volatile private var anonymous: Grabbed? = null
    @Volatile private var signedIn: Grabbed? = null
    private val failedAt = LongArray(2) // [anonymous, signed in]
    private val mutex = Mutex()

    override fun cached(signedIn: Boolean): IntegrityToken? {
        val g = (if (signedIn) this.signedIn else anonymous) ?: return null
        if (!g.token.usable() || (signedIn && g.account != webLogin.login.value)) return null
        DebugLog.log("integrity", "Sending the grabbed integrity token (${kind(signedIn)})")
        return g.token
    }

    override suspend fun grab(channel: String?, signedIn: Boolean): IntegrityToken? {
        val askedAt = System.currentTimeMillis()
        return mutex.withLock {
            // Someone refused at the same time was first and brought a token while this one waited: that one does.
            val brought = if (signedIn) this.signedIn else anonymous
            if (brought != null && brought.at >= askedAt) cached(signedIn)?.let { return it }
            load(channel, signedIn)
        }
    }

    /** Holding [mutex]. */
    private suspend fun load(channel: String?, signedIn: Boolean): IntegrityToken? {
        val slot = if (signedIn) 1 else 0
        val now = System.currentTimeMillis()
        if (now - failedAt[slot] < RETRY_AFTER_MS) return null
        val authToken = if (signedIn) webLogin.token ?: return null else null
        val account = webLogin.login.value
        DebugLog.log("integrity", "Twitch wants an integrity check: grabbing a token from ${if (channel != null) "the channel's" else "its front"} page (${kind(signedIn)})")
        val token = withContext(Dispatchers.Main) { withTimeoutOrNull(TIMEOUT_MS) { loadPage(channel, authToken) } }
        val took = System.currentTimeMillis() - now
        if (token == null) {
            failedAt[slot] = System.currentTimeMillis()
            DebugLog.warn("integrity", "No integrity token came from Twitch's page in $took ms; not tried again for a while")
            return null
        }
        val grabbed = Grabbed(token, account)
        if (signedIn) this.signedIn = grabbed else anonymous = grabbed
        DebugLog.log(
            "integrity",
            "Grabbed an integrity token in $took ms (device ID ${if (token.deviceId != null) "yes" else "no"}, " +
                "expires ${token.expiresAt?.let { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(it)) } ?: "unknown"})",
        )
        return token
    }

    /** Main thread. Loads the channel's page (the front page without one) until one of its gql.twitch.tv requests carries a token. */
    @SuppressLint("RequiresFeature", "SetJavaScriptEnabled") // profilesSupported() is checked first; Twitch's page needs JS
    private suspend fun loadPage(channel: String?, authToken: String?): IntegrityToken? {
        if (!WebSessionCookies.profilesSupported()) {
            DebugLog.warn("integrity", "This device's WebView has no profiles: no automatic integrity grab")
            return null
        }
        try {
            val ready = if (authToken == null) {
                WebSessionCookies.wipeProfile(context, PROFILE)
                true
            } else {
                suspendCancellableCoroutine { cont ->
                    WebSessionCookies.restoreInProfile(context, PROFILE, authToken) { ok -> if (cont.isActive) cont.resume(ok) }
                }
            }
            if (!ready) {
                DebugLog.warn("integrity", "Couldn't put the twitch.tv login into the grab's page")
                return null
            }
            val view = WebView(context)
            var attachedTo: android.view.ViewGroup? = null
            try {
                WebViewCompat.setProfile(view, PROFILE)
                view.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    noLocalAccess()
                    blockNetworkImage = true
                    mediaPlaybackRequiresUserGesture = true
                }
                view.layout(0, 0, WIDTH_PX, HEIGHT_PX) // never on screen; give the page a size to lay out in
                // Attached (invisible, off to the side) to the window on screen when there is one, as the bonus
                // clicker's page: Chromium throttles the timers of a page that was never attached, and Twitch's
                // integrity script may then not finish within the timeout. Without a window it runs unattached.
                attachedTo = HiddenWebView.attach(view, WIDTH_PX, HEIGHT_PX)
                DebugLog.log("integrity", if (attachedTo != null) "Grab page attached out of sight" else "Grab page not attached (no window on screen)")
                val userAgent = view.settings.userAgentString
                return suspendCancellableCoroutine<IntegrityToken?> { cont ->
                    val done = AtomicBoolean(false)
                    view.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                            HiddenWebView.leavesTwitch(request)

                        override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (request.url.host == "gql.twitch.tv" && !done.get()) {
                                val token = IntegrityToken.fromRequestHeaders(request.requestHeaders, userAgent)
                                if (token != null && done.compareAndSet(false, true)) cont.resume(token)
                            }
                            return null // the page's request goes out unchanged
                        }

                        // A crashed renderer would otherwise take the app down: close the page, no token.
                        override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            if (done.compareAndSet(false, true)) cont.resume(null)
                            return app.ultraviolet.ui.common.WebViewCrash.handle(v, "integrity")
                        }
                    }
                    view.loadUrl(twitchChannelUrl(channel?.lowercase().orEmpty()))
                }
            } finally {
                runCatching { view.stopLoading() } // may already be destroyed (renderer gone)
                attachedTo?.let { root -> runCatching { root.removeView(view) } }
                runCatching { view.destroy() }
            }
        } finally {
            WebSessionCookies.wipeProfile(context, PROFILE)
        }
    }

    private fun kind(signedIn: Boolean) = if (signedIn) "signed in" else "anonymous"

    companion object {
        const val PROFILE = "uv_twitch_integrity"
        private const val TIMEOUT_MS = 12_000L
        private const val WIDTH_PX = 1280
        private const val HEIGHT_PX = 720
        private const val RETRY_AFTER_MS = 2 * 60_000L
    }
}
