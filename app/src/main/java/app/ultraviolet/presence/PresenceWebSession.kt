package app.ultraviolet.presence

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.websession.WebSessionCookies
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * The companion's twitch.tv web session, on top of [WebSessionCookies] (the web-session branch's cookie handling:
 * the same `auth-token` cookie from WebLoginStore, wipe before and after, a marker file swept at app start).
 *
 * Android keeps one cookie store per process for all web views, and the login pages and channel pages wipe it when
 * they open and close. Where the phone's WebView supports profiles (androidx.webkit MULTI_PROFILE), the companion
 * gets one of its own ([PROFILE]): own cookies and storage, untouched by the other web views and invisible to them,
 * so both can be open at once. Without it, the companion uses the shared store, and [PresenceTracker] serializes
 * the two users: the companion steps aside while another twitch.tv page is the current screen.
 *
 * The token is only ever put into the cookie store (never read back from the page, kept elsewhere or sent by the
 * app); twitch.tv's own scripts may copy it into its local storage, which the wipe also removes. Main thread.
 */
@Singleton
class PresenceWebSession @Inject constructor(
    @ApplicationContext private val context: Context,
    private val webLogin: WebLoginStore,
) {
    /** Whether the companion gets a web profile of its own. Loads WebView on the first call. */
    val separateProfile: Boolean by lazy { WebSessionCookies.profilesSupported() }

    /** Right after constructing [webView], before anything else is done with it. */
    @SuppressLint("RequiresFeature") // separateProfile is WebViewFeature.isFeatureSupported(MULTI_PROFILE)
    fun attach(webView: WebView) {
        if (separateProfile) {
            runCatching { WebViewCompat.setProfile(webView, PROFILE) }
        } else {
            // Third-party cookies stay off for this view (the default, said explicitly).
            runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(webView, false) }
        }
    }

    /** Puts the web login into the companion's store. False without a web login or when the store refused it. */
    suspend fun signIn(): Boolean {
        val token = webLogin.token ?: return false
        used = true
        return suspendCancellableCoroutine { cont ->
            val ready = { ok: Boolean -> if (cont.isActive) cont.resume(ok) }
            if (separateProfile) {
                WebSessionCookies.restoreInProfile(context, PROFILE, token, ready)
            } else {
                WebSessionCookies.restore(context, token, ready)
            }
        }
    }

    /** Removes the companion's cookies and site storage (and the crash marker). Once its web view is destroyed. */
    fun wipe() {
        if (separateProfile) WebSessionCookies.wipeProfile(context, PROFILE) else WebSessionCookies.wipe(context)
    }

    /** Logging out: wipes the companion's store if this process ever used it. */
    fun wipeIfUsed() {
        if (used) wipe()
    }

    /** Set once the companion signed in during this process (later runs' leftovers are swept at app start). */
    var used = false
        private set

    companion object {
        const val PROFILE = "uv_twitch_presence"
    }
}
