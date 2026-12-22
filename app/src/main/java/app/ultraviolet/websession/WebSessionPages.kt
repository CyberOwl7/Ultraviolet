package app.ultraviolet.websession

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.follows.Follows
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Why Twitch's own page is opened with the user's twitch.tv session. */
enum class WebSessionPurpose {
    /** The app's follow was refused (integrity check): the user taps Twitch's Follow button. */
    Follow,
    /** The same for unfollowing. */
    Unfollow,
    /** The automatic bonus claim was refused: the user claims it in Twitch's chat. */
    Points,
    /** Subscribing to the channel on Twitch's own checkout (twitch.tv/subs/<channel>). */
    Subscribe,
    /** Gift subs in the channel: the same checkout page, its gift options. */
    GiftSubs,
    /** Buying Bits: Twitch's chat, whose Bits button has "Get Bits" (no API sells Bits). */
    BuyBits,
    /** Approving the Android TV login (TvLoginStore) on twitch.tv/activate; the route's login is the code. */
    Activate,
    ;

    /** Twitch's checkout runs in this page: payment providers' pages stay in it too. */
    val purchase: Boolean get() = this == Subscribe || this == GiftSubs || this == BuyBits

    /** The page is Twitch's popout chat (narrow, desktop agent with a phone viewport). */
    val chat: Boolean get() = this == Points || this == BuyBits

    companion object {
        fun of(name: String?): WebSessionPurpose? = entries.firstOrNull { it.name == name }
    }
}

/**
 * Puts the user's twitch.tv session (the `auth-token` cookie from WebLoginStore) into Android's WebView cookie store
 * for one page, and takes it out again. Android has one cookie store per app process, shared by every WebView (the
 * login pages and the channel page too), so: the store is wiped before the cookie goes in, wiped again when the page
 * closes, and a marker file says a session page is open, so a crash or a killed process can't leave the cookie
 * behind (UltravioletApp's start [sweepAfterCrash]es). The cookie is a session cookie (no expiry); Twitch's page may
 * rewrite it with one, which is why the wipe doesn't rely on that.
 *
 * Nothing is clicked or read in the page: the user does what they came for with Twitch's own buttons, and Twitch's
 * own scripts (including its integrity check) run as on twitch.tv. The one exception is opt-in: with Settings ›
 * Chat › "Claim on Twitch's page for me", the points page presses the bonus button ([app.ultraviolet.live.BonusClaimer]).
 */
object WebSessionCookies {
    private const val MARKER = "web_session_page_open"

    /** The cookie as Twitch's own login sets it (domain-wide, https only). Pure, for tests. */
    fun cookie(token: String): String = "auth-token=$token; Domain=.twitch.tv; Path=/; Secure; SameSite=Lax"

    /** Main thread. Wipes the store, notes the open page, sets the cookie; [ready] runs once it is in (or failed). */
    fun restore(context: Context, token: String, ready: (Boolean) -> Unit) {
        WebLoginCleanup.clearWebView()
        runCatching { marker(context).writeText("1") }
        val manager = runCatching { CookieManager.getInstance() }.getOrNull()
        if (manager == null) {
            ready(false)
            return
        }
        manager.setAcceptCookie(true)
        manager.setCookie("https://www.twitch.tv", cookie(token)) { ok ->
            manager.flush()
            ready(ok)
        }
    }

    /**
     * The login screen's web view stays signed in for one more step (LoginViewModel): noted, so a killed process
     * doesn't leave its cookies behind. [wipe] ends it.
     */
    fun keepSignedIn(context: Context) {
        runCatching { marker(context).writeText("1") }
    }

    /** Main thread. The page closed: everything the WebView holds goes. */
    fun wipe(context: Context) {
        WebLoginCleanup.clearWebView()
        runCatching { marker(context).delete() }
    }

    /** At app start (main thread): a session page was open when the process ended, so its cookie may still be stored. */
    @SuppressLint("RequiresFeature") // ProfileStore only after profilesSupported()
    fun sweepAfterCrash(context: Context) {
        if (marker(context).exists()) { // the usual case is no marker: WebView isn't even loaded
            DebugLog.warn("websession", "A signed-in Twitch page was open when the app ended; cookies wiped")
            wipe(context)
        }
        context.noBackupFilesDir.listFiles { f -> f.name.startsWith(PROFILE_MARKER) }?.forEach { file ->
            val profile = file.name.removePrefix(PROFILE_MARKER)
            DebugLog.warn("websession", "A signed-in page with its own web profile was open when the app ended; profile removed")
            // Not used by this process yet, so the whole profile (cookies, storage, cache) can go.
            val deleted = profilesSupported() && runCatching { ProfileStore.getInstance().deleteProfile(profile) }.isSuccess
            if (deleted) runCatching { file.delete() } else wipeProfile(context, profile)
        }
    }

    // ---- A WebView profile of its own --------------------------------------------------------------------------
    // For a signed-in page that runs alongside the app's other web views (the Twitch presence companion): with
    // androidx.webkit's MULTI_PROFILE, the profile has its own cookies and storage, so it neither sees nor is wiped
    // by the shared store above. Same cookie, same marker idea (one marker file per profile).

    /** Whether this phone's WebView supports profiles. Loads WebView (main thread). */
    fun profilesSupported(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    /** Main thread, [profilesSupported] only. Wipes [profile], notes it, sets the cookie there; then [ready]. */
    @SuppressLint("RequiresFeature") // callers check profilesSupported()
    fun restoreInProfile(context: Context, profile: String, token: String, ready: (Boolean) -> Unit) {
        wipeProfileStores(profile)
        runCatching { profileMarker(context, profile).writeText("1") }
        val manager = runCatching { ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager }.getOrNull()
        if (manager == null) {
            ready(false)
            return
        }
        manager.setAcceptCookie(true)
        manager.setCookie("https://www.twitch.tv", cookie(token)) { ok ->
            manager.flush()
            ready(ok)
        }
    }

    /** Main thread. Everything [profile]'s web views held (cookies, site storage) goes. */
    fun wipeProfile(context: Context, profile: String) {
        wipeProfileStores(profile)
        runCatching { profileMarker(context, profile).delete() }
    }

    @SuppressLint("RequiresFeature") // checked on the first line
    private fun wipeProfileStores(profile: String) {
        if (!profilesSupported()) return
        runCatching {
            val p = ProfileStore.getInstance().getOrCreateProfile(profile)
            p.cookieManager.removeAllCookies(null)
            p.cookieManager.flush()
            p.webStorage.deleteAllData()
        }
    }

    private fun marker(context: Context) = File(context.noBackupFilesDir, MARKER)

    private fun profileMarker(context: Context, profile: String) = File(context.noBackupFilesDir, PROFILE_MARKER + profile)

    private const val PROFILE_MARKER = "web_session_profile_"
}

/**
 * What happens after a signed-in Twitch page closed: for a follow or unfollow, Helix is asked again
 * ([Follows.recheck]), which updates the Follow buttons and lets the channel screen reload follower emotes.
 */
@Singleton
class WebSessionPages @Inject constructor(
    private val follows: Follows,
    @AppScope private val scope: CoroutineScope,
) {
    fun pageClosed(purpose: WebSessionPurpose, channelId: String) {
        scope.launch {
            when (purpose) {
                WebSessionPurpose.Follow -> follows.recheck(channelId, before = false)
                WebSessionPurpose.Unfollow -> follows.recheck(channelId, before = true)
                WebSessionPurpose.Points, WebSessionPurpose.Subscribe, WebSessionPurpose.GiftSubs, WebSessionPurpose.BuyBits, WebSessionPurpose.Activate -> Unit
            }
        }
    }
}
