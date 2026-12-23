package app.ultraviolet.ui.login

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.ultraviolet.R
import app.ultraviolet.ui.weblogin.LoginWebView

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
    Box(modifier) {
        LoginWebView(
            blankHint = stringResource(R.string.login_blank_hint_device),
            load = { loadUrl(url) },
            onBlockedSignIn = onBlockedSignIn,
            onProgress = { progress = it },
            modifier = Modifier.fillMaxSize(),
        )
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}
