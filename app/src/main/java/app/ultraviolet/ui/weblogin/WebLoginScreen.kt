package app.ultraviolet.ui.weblogin

import app.ultraviolet.background.screenScope
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.UnofficialLine
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import app.ultraviolet.R
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.session.WebLoginStore
import app.ultraviolet.ui.common.rememberSafeScope
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class WebLoginViewModel @Inject constructor(val store: WebLoginStore) : ViewModel(screenScope())

/** Removes everything the login page left in the app's WebView (cookies, storage). */
object WebLoginCleanup {
    /**
     * Main thread. Does nothing when the phone has no working WebView (it then has nothing stored either).
     * [then] runs once the cookies are really gone (removal is asynchronous), or right away without a WebView.
     */
    fun clearWebView(then: (() -> Unit)? = null) {
        val cleared = runCatching {
            WebStorage.getInstance().deleteAllData()
            CookieManager.getInstance().removeAllCookies {
                CookieManager.getInstance().flush()
                then?.invoke()
            }
        }
        if (cleared.isFailure) then?.invoke()
    }

    /** The twitch.tv "auth-token" cookie the web view holds after a login on twitch.tv, if any. Main thread. */
    fun authTokenCookie(): String? = runCatching {
        CookieManager.getInstance().getCookie("https://www.twitch.tv")
            ?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("auth-token=") }
            ?.substringAfter('=')?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /** False when the phone's WebView is missing or broken (then logins go through the browser). */
    fun webViewWorks(): Boolean = runCatching { CookieManager.getInstance() }.isSuccess
}

/**
 * twitch.tv's own login page in a WebView. Once Twitch sets its "auth-token" cookie, that token is checked, stored
 * encrypted (WebLoginStore) and the WebView's cookies and storage are wiped. Google/Apple sign-in buttons don't work
 * inside apps; use a Twitch username and password, or paste a token in Settings instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebLoginScreen(onDone: (String?) -> Unit, vm: WebLoginViewModel = hiltViewModel()) {
    val scope = rememberSafeScope()
    var saving by remember { mutableStateOf(false) }
    // The login was kept and the web view's store wiped behind it: nothing is left to wipe when the screen goes.
    var kept by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // No looking for the cookie until the old ones are wiped and the login page is loading.
    var started by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    val noGoogle = stringResource(R.string.nav_login_no_google)

    fun checkCookie() {
        if (saving || !started) return
        val token = WebLoginCleanup.authTokenCookie() ?: return
        saving = true
        scope.launch {
            val result = vm.store.save(token)
            WebLoginCleanup.clearWebView()
            result.onSuccess {
                kept = true
                onDone(it)
            }.onFailure {
                error = it.message
                saving = false
            }
        }
    }

    // Twitch's login is a single-page app: after "Log In" it may set the cookie without a page load or history
    // change, so look for it every second too.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            checkCookie()
        }
    }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(R.string.web_login_title), onBack = { onDone(null) })
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            UnofficialLine(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
            // Page loading: a thin bar under the title, gone once loaded.
            AnimatedVisibility(started && progress < 100, enter = fadeIn(), exit = fadeOut()) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            Box(Modifier.fillMaxSize()) {
                LoginWebView(
                    blankHint = stringResource(R.string.web_login_blank_hint),
                    load = {
                        // Start from a clean slate (so the cookie found is from this login), but only once the
                        // old cookies are really gone: wiping them while the page loads also wiped the session
                        // and anti-bot cookies Twitch sets on the way, and the login then failed. Should the
                        // wipe never report back, the page loads anyway after a moment (it stayed blank before).
                        val open = Runnable {
                            if (!started) {
                                started = true
                                loadUrl("https://www.twitch.tv/login")
                            }
                        }
                        WebLoginCleanup.clearWebView { post(open) }
                        postDelayed({
                            if (!started) DebugLog.warn("auth", "Cookie wipe didn't finish; loading the login page anyway")
                            open.run()
                        }, WIPE_WAIT_MS)
                    },
                    onBlockedSignIn = { error = noGoogle },
                    onProgress = { progress = it },
                    modifier = Modifier.fillMaxSize(),
                    onPageDone = ::checkCookie,
                    onRelease = {
                        // Left before the login was kept (or while Twitch was still checking it): what the page
                        // stored, a twitch.tv session cookie included, doesn't stay behind in the web view's store.
                        // Not after a kept login: that wipe is done, and one more now could take the cookie another
                        // twitch.tv page of the app has just been given.
                        if (!kept) WebLoginCleanup.clearWebView()
                    },
                )
                if (saving) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }
}

/** How long the login page waits for the old cookies to be wiped before it loads anyway. */
private const val WIPE_WAIT_MS = 2_000L

/** The WebView's user agent as Chrome's own: without "; wv" and "Version/4.0", which mark an embedded browser. */
internal fun browserUserAgent(webView: String): String =
    webView.replace("; wv", "").replace(Regex("""\s*Version/\d+(\.\d+)*"""), "")

/**
 * Make the user-agent client hints (Sec-CH-UA, navigator.userAgentData) say Chrome rather than "Android WebView",
 * matching the user agent: a page that compares the two (Twitch's bot check) can otherwise stay blank.
 * (WebView no longer sends X-Requested-With by default; its allow-list API is deprecated and restricted.)
 */
internal fun useChromeClientHints(view: WebView) {
    runCatching {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val current = WebSettingsCompat.getUserAgentMetadata(view.settings)
            val brands = chromeBrands(current.brandVersionList.map { it.brand to it.majorVersion })
            if (brands != null) {
                val list = brands.map { (brand, major) ->
                    androidx.webkit.UserAgentMetadata.BrandVersion.Builder()
                        .setBrand(brand).setMajorVersion(major).setFullVersion("$major.0.0.0").build()
                }
                val metadata = androidx.webkit.UserAgentMetadata.Builder(current).setBrandVersionList(list).build()
                WebSettingsCompat.setUserAgentMetadata(view.settings, metadata)
            }
        }
    }
}

/** The client-hint brands with "Android WebView" replaced by "Google Chrome" (same version); null if none to replace. Pure. */
internal fun chromeBrands(brands: List<Pair<String, String>>): List<Pair<String, String>>? {
    if (brands.none { it.first == "Android WebView" }) return null
    return brands.map { (brand, major) -> if (brand == "Android WebView") "Google Chrome" to major else brand to major }
}
