package app.ultraviolet.live

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.ui.channelpage.ChannelPageLinks
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.websession.WebSessionCookies
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Presses the channel points bonus button on Twitch's own page (an accessibility option, Settings › Chat).
 *
 * [BonusClickScript] is the whole of what is done on the page: it waits for the bonus button of the community points
 * summary and clicks it, as the user would. Twitch's own scripts, its integrity check included, run as they do in a
 * browser, which is why this works where the app's direct claim (GraphQL) is refused.
 */
object BonusClickScript {
    /** Logged to the page's console after a click; the app listens for it. */
    const val CLICKED = "UV_BONUS_CLICKED"

    /**
     * Idempotent. Looks for the bonus button whenever the page changes (at most every 0.4 s) and every 2 s, and
     * clicks it at most every 5 s. The class name is language-independent; the label is the English fallback.
     */
    val SOURCE = """
        (function () {
          if (window.__uvBonus) return; window.__uvBonus = true;
          var last = 0, pending = false;
          function find() {
            var el = document.querySelector('.claimable-bonus__icon') ||
              document.querySelector('[data-test-selector="community-points-summary"] button[aria-label="Claim Bonus"]') ||
              document.querySelector('button[aria-label="Claim Bonus"]');
            return el ? (el.closest('button') || el) : null;
          }
          function check() {
            pending = false;
            var b = find(), now = Date.now();
            if (b && now - last > 5000) { last = now; b.click(); console.log('$CLICKED'); }
          }
          function soon() { if (!pending) { pending = true; setTimeout(check, 400); } }
          new MutationObserver(soon).observe(document.documentElement, { childList: true, subtree: true });
          setInterval(check, 2000);
          check();
        })();
    """.trimIndent()
}

/**
 * The background press: a web view of its own (own WebView profile, [PROFILE], so the other twitch.tv pages are not
 * touched), not shown, signed in with the twitch.tv login for the moment it takes. It loads the channel's popout
 * chat, runs [BonusClickScript] and is destroyed and wiped (cookies, site storage) once the button was pressed or
 * after [TIMEOUT_MS]. Only on phones whose WebView supports profiles; one at a time.
 */
@Singleton
class BonusClaimer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val webLogin: WebLoginStore,
) {
    private val mutex = Mutex()

    /** Whether this phone can do it (WebView profiles). Loads WebView; main thread. */
    fun supported(): Boolean = WebSessionCookies.profilesSupported()

    /** True once Twitch's button was pressed (the points events then say whether it counted). */
    suspend fun claim(login: String): Boolean = mutex.withLock {
        withContext(Dispatchers.Main) {
            val token = webLogin.token
            if (token == null || !supported()) return@withContext false
            val signedIn = CompletableDeferred<Boolean>()
            WebSessionCookies.restoreInProfile(context, PROFILE, token) { signedIn.complete(it) }
            if (!signedIn.await()) {
                WebSessionCookies.wipeProfile(context, PROFILE)
                return@withContext false
            }
            val clicked = CompletableDeferred<Unit>()
            val view = createView(clicked)
            val host = attachHidden(view)
            try {
                DebugLog.log("points", "Pressing the bonus button on Twitch's page (accessibility)")
                view.loadUrl(ChannelPageLinks.chatUrl(login))
                val ok = withTimeoutOrNull(TIMEOUT_MS) {
                    coroutineScope {
                        // In case the page was ready before the script went in (or reloaded itself).
                        val again = launch { while (true) { delay(5_000); view.evaluateJavascript(BonusClickScript.SOURCE, null) } }
                        clicked.await()
                        again.cancel()
                    }
                    true
                } ?: false
                // Let Twitch's page send the claim before it goes.
                if (ok) delay(3_000)
                DebugLog.log("points", if (ok) "Bonus button pressed on Twitch's page" else "No bonus button on Twitch's page in time")
                ok
            } finally {
                runCatching { host?.removeView(view) }
                runCatching { view.stopLoading(); view.destroy() }
                WebSessionCookies.wipeProfile(context, PROFILE)
            }
        }
    }

    /**
     * Puts [view] in the app's window, fully transparent, off screen and out of reach of touches and accessibility,
     * so Chromium runs the page as a shown one (an unattached web view may be throttled). Null without a window: it
     * then works unattached, as before.
     */
    private fun attachHidden(view: WebView): android.view.ViewGroup? {
        val root = app.ultraviolet.ui.common.ForegroundActivity.get()?.window?.decorView as? android.view.ViewGroup ?: return null
        view.alpha = 0f
        view.translationX = -2f * WIDTH_PX
        view.isFocusable = false
        view.isClickable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        return runCatching { root.addView(view, android.view.ViewGroup.LayoutParams(WIDTH_PX, HEIGHT_PX)); root }.getOrNull()
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature") // profiles checked in claim()
    private fun createView(clicked: CompletableDeferred<Unit>): WebView {
        val view = WebView(context)
        WebViewCompat.setProfile(view, PROFILE) // first: nothing else may happen to the web view before
        app.ultraviolet.web.UserScripts.installInto(view)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.mediaPlaybackRequiresUserGesture = true
        // Never attached to a window: give it a phone-sized layout so Twitch's chat lays out as on a phone.
        view.measure(View.MeasureSpec.makeMeasureSpec(WIDTH_PX, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(HEIGHT_PX, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, WIDTH_PX, HEIGHT_PX)
        view.webViewClient = object : WebViewClient() {
            // Unhandled, a renderer crash (or Android killing it for memory) would end the whole app; the claim then
            // simply times out.
            override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail) =
                app.ultraviolet.ui.common.WebViewCrash.handle(v, "bonus")

            override fun onPageFinished(v: WebView, url: String?) {
                v.evaluateJavascript(BonusClickScript.SOURCE, null)
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.message() == BonusClickScript.CLICKED) clicked.complete(Unit)
                return true
            }
        }
        return view
    }

    private companion object {
        const val PROFILE = "bonus_claim"
        const val TIMEOUT_MS = 45_000L
        const val WIDTH_PX = 720
        const val HEIGHT_PX = 1_280
    }
}
