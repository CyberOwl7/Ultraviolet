package app.ultraviolet.ui.weblogin

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.ultraviolet.BuildConfig
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.ui.common.fillParent

/**
 * What the twitch.tv login web views look like to Twitch: Chrome (user agent and client hints without the WebView
 * marks), or WebView's own identity once Chrome's stayed blank. The choice holds for the rest of the app's run.
 */
class LoginWebIdentity private constructor(private val view: WebView) {
    private val plainAgent: String = runCatching { WebSettings.getDefaultUserAgent(view.context) }.getOrDefault(view.settings.userAgentString)
    private val plainMetadata: UserAgentMetadata? = runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) WebSettingsCompat.getUserAgentMetadata(view.settings) else null
    }.getOrNull()

    var disguised = false
        private set

    private fun disguise() {
        view.settings.userAgentString = browserUserAgent(plainAgent)
        useChromeClientHints(view)
        disguised = true
    }

    /** Back to WebView's own user agent and client hints (they then match what the page can see). */
    fun usePlain() {
        view.settings.userAgentString = plainAgent
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            plainMetadata?.let { m -> runCatching { WebSettingsCompat.setUserAgentMetadata(view.settings, m) } }
        }
        disguised = false
        plainFromNowOn = true
    }

    companion object {
        /** Set once Chrome's identity left the page blank and WebView's own was tried: later logins start with it. */
        @Volatile private var plainFromNowOn = false

        /**
         * The settings both login web views share: JavaScript, storage, no file or content access, cookies (also the
         * third-party ones of passport.twitch.tv), remote debugging in debug builds, and the identity.
         */
        @SuppressLint("SetJavaScriptEnabled")
        fun setUp(view: WebView): LoginWebIdentity {
            view.settings.javaScriptEnabled = true
            view.settings.domStorageEnabled = true
            view.settings.setSupportMultipleWindows(false)
            // The page where the account's password is typed has no business with the phone's files or with other
            // apps' content (file access is off by default on current Android already; said outright here).
            view.settings.allowFileAccess = false
            view.settings.allowContentAccess = false
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
            // chrome://inspect on a computer shows what the page did (debug builds only).
            runCatching { WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG) }
            // Which engine draws the page (Chrome's WebView, Vanadium on GrapheneOS, …): a blank page often depends on it.
            runCatching { WebViewCompat.getCurrentWebViewPackage(view.context) }.getOrNull()?.let {
                DebugLog.log("auth", "WebView: ${it.packageName} ${it.versionName}")
            }
            return LoginWebIdentity(view).also { if (!plainFromNowOn) it.disguise() }
        }
    }
}

/**
 * Notices a login page that loaded but drew nothing (Twitch's bot check can leave the page empty): [CHECK_AFTER_MS]
 * after the last page start / finish it counts the page's text and controls. Blank with Chrome's identity: logged,
 * then reloaded with WebView's own. Blank again: [onStuck]. Main thread.
 */
class BlankPageWatch(private val view: WebView, private val identity: LoginWebIdentity, private val onStuck: () -> Unit) {
    private var retried = false
    private var stretched = false
    private val probe = Runnable { view.evaluateJavascript(PROBE) { onProbe(it) } }

    fun pageChanged() {
        stretched = false // a new page has its own styles
        view.removeCallbacks(probe)
        view.postDelayed(probe, CHECK_AFTER_MS)
    }

    fun stop() = view.removeCallbacks(probe)

    private fun onProbe(result: String?) {
        if (!looksBlank(result)) return
        val url = LoginPageLog.short(view.url)
        if (isZeroHeight(result) && !stretched && view.height > 0) {
            // Laid out at no height although the view has one: give the page the view's height in CSS pixels.
            stretched = true
            val cssHeight = (view.height / view.resources.displayMetrics.density).toInt()
            DebugLog.warn("auth", "Page laid out at no height: $url; stretching it to ${cssHeight}px")
            view.evaluateJavascript(stretchScript(cssHeight), null)
            view.postDelayed(probe, CHECK_AFTER_MS)
            return
        }
        if (!retried && identity.disguised) {
            retried = true
            DebugLog.warn("auth", "Page stayed blank ($result): $url; reloading with WebView's own user agent")
            identity.usePlain()
            view.reload()
        } else {
            DebugLog.warn("auth", "Page stayed blank ($result): $url (disguised: ${identity.disguised})")
            onStuck()
        }
    }

    companion object {
        const val CHECK_AFTER_MS = 8_000L

        /**
         * Characters of text plus form controls, frames and pictures on the page; 0 when there's no body, "h0" when
         * the page is laid out at no height (it is in the DOM but nothing shows).
         */
        private const val PROBE =
            "(function(){var b=document.body;if(!b)return 0;" +
                "if(document.documentElement.getBoundingClientRect().height<1)return 'h0';" +
                "return (b.innerText||'').trim().length+b.querySelectorAll('input,button,iframe,img,svg,canvas,video').length;})()"

        /** [evaluateJavascript]'s answer to [PROBE] means the page is laid out at no height. Pure. */
        fun isZeroHeight(result: String?): Boolean = result?.trim()?.trim('"') == "h0"

        /** Script that gives the page (html, body and Twitch's root) [cssHeight] CSS pixels of height. Pure. */
        fun stretchScript(cssHeight: Int): String =
            "(function(){var h='${cssHeight}px';" +
                "[document.documentElement,document.body,document.getElementById('root')].forEach(function(e){" +
                "if(e){e.style.setProperty('height',h,'important');e.style.setProperty('min-height',h,'important');}});})()"

        /** [evaluateJavascript]'s answer to [PROBE] means an empty page. Pure. */
        fun looksBlank(result: String?): Boolean {
            val r = result?.trim()?.trim('"') ?: return true
            return r == "null" || r == "h0" || r.toDoubleOrNull() == 0.0
        }
    }
}

/**
 * The web view both logins show twitch.tv in: its identity ([LoginWebIdentity]), back within the page, and a notice with
 * [blankHint] while the page stays blank. [load] opens the first page; [onRelease] runs once the web view is gone.
 */
@Composable
fun LoginWebView(
    blankHint: String,
    load: WebView.() -> Unit,
    onBlockedSignIn: () -> Unit,
    onProgress: (Int) -> Unit,
    modifier: Modifier = Modifier,
    onPageDone: () -> Unit = {},
    onRelease: () -> Unit = {},
) {
    var canGoBack by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var stuck by remember { mutableStateOf(false) }
    var blankWatch by remember { mutableStateOf<BlankPageWatch?>(null) }
    val blocked by rememberUpdatedState(onBlockedSignIn)
    BackHandler(enabled = canGoBack) { webView?.goBack() }
    Box(modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).fillParent().apply {
                    val identity = LoginWebIdentity.setUp(this)
                    val watch = BlankPageWatch(this, identity) { stuck = true }
                    blankWatch = watch
                    webView = this
                    webChromeClient = LoginChromeClient(onProgress)
                    webViewClient = LoginWebViewClient(watch, { blocked() }, onHistory = { canGoBack = it.canGoBack() }, onPageDone = onPageDone)
                    load()
                }
            },
            onRelease = {
                blankWatch?.stop()
                webView = null
                it.destroy()
                onRelease()
            },
        )
        if (stuck) {
            BlankPageNotice(blankHint, onReload = {
                stuck = false
                webView?.reload()
            }, modifier = Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** Shown over a login page that stayed blank: reload, with [hint] on what else to try. */
@Composable
private fun BlankPageNotice(hint: String, onReload: () -> Unit, modifier: Modifier) {
    Card(modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.login_page_blank), style = MaterialTheme.typography.titleSmall)
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onReload) { Text(stringResource(R.string.login_page_reload)) }
            }
        }
    }
}
