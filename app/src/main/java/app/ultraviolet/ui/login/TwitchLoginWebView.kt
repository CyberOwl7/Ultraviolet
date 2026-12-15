package app.ultraviolet.ui.login

import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.ui.common.fillParent
import app.ultraviolet.ui.weblogin.BlankPageNotice
import app.ultraviolet.ui.weblogin.BlankPageWatch
import app.ultraviolet.ui.weblogin.LoginChromeClient
import app.ultraviolet.ui.weblogin.LoginWebViewClient
import app.ultraviolet.ui.weblogin.LoginWebIdentity

/** Where the login web view may go. Pure, for tests. */
object LoginWebLinks {
    /** twitch.tv's own pages (login, activation, authorization, 2FA, password reset) stay in the web view. */
    fun staysInside(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "twitch.tv" || h.endsWith(".twitch.tv")
    }

    /** Google and Apple refuse to sign in inside an app's web view ("disallowed_useragent"). */
    fun isBlockedSignIn(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "accounts.google.com" || h == "appleid.apple.com" || h.endsWith(".facebook.com")
    }
}

/**
 * twitch.tv in a web view, opened at the device-code activation page ([url] already carries the code). If the user
 * isn't signed in, twitch.tv shows its login first and comes back to the activation page; then one tap on Twitch's
 * Authorize approves the code the app is waiting for. twitch.tv pages stay inside; Google/Apple sign-in pages are
 * stopped ([onBlockedSignIn]: they refuse web views); other links open in the browser.
 */
@Composable
fun TwitchLoginWebView(url: String, onBlockedSignIn: () -> Unit, modifier: Modifier = Modifier) {
    var progress by remember { mutableIntStateOf(0) }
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
                    webChromeClient = LoginChromeClient { progress = it }
                    webViewClient = LoginWebViewClient(watch, onBlockedSignIn = { blocked() }, onHistory = { canGoBack = it.canGoBack() })
                    loadUrl(url)
                    webView = this
                }
            },
            onRelease = {
                blankWatch?.stop()
                if (webView === it) webView = null
                it.destroy()
            },
        )
        if (stuck) {
            BlankPageNotice(stringResource(R.string.login_blank_hint_device), onReload = {
                stuck = false
                webView?.reload()
            }, modifier = Modifier.align(Alignment.BottomCenter))
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}
