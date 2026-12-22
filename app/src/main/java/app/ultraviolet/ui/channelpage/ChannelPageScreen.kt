package app.ultraviolet.ui.channelpage

import androidx.compose.ui.text.style.TextOverflow
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.ui.common.fillParent
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.ultraviolet.R
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.login.LoginWebLinks
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import app.ultraviolet.websession.WebSessionPurpose
import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import app.ultraviolet.ui.common.AppDropdownMenu
import app.ultraviolet.ui.common.AppMenuItem

/** A channel's twitch.tv page inside the app, mobile (m.twitch.tv) or desktop (www.twitch.tv) site. */
@Serializable data class ChannelPageRoute(
    val login: String,
    val desktop: Boolean,
    /** Set (a WebSessionPurpose name): opened with the user's twitch.tv session to use Twitch's own buttons. */
    val webSession: String? = null,
    /** The channel's ID, with [webSession] (to re-check the follow afterwards). */
    val channelId: String? = null,
)

/** Where the channel page web view may go, and where its links go instead. Pure, for tests. */
object ChannelPageLinks {
    enum class Section(val path: String) { Home(""), About("/about"), Schedule("/schedule"), Videos("/videos"), Clips("/clips") }

    fun url(login: String, desktop: Boolean, section: Section = Section.Home): String =
        twitchChannelUrl(login, mobile = !desktop) + section.path

    /** The channel's chat on its own (Twitch's popout chat), with the channel points button under it. */
    fun chatUrl(login: String): String = "https://www.twitch.tv/popout/$login/chat"

    /** Twitch's device activation page with [code] filled in (the Android TV login). */
    fun activateUrl(code: String): String = "https://www.twitch.tv/activate?device-code=" + java.net.URLEncoder.encode(code, "UTF-8")

    /** Twitch's checkout for subscribing to the channel or gifting subs in it. */
    fun subsUrl(login: String): String = "https://www.twitch.tv/subs/$login"

    /** twitch.tv pages stay in the view (login pages excepted); everything else opens in the browser. */
    fun staysInside(host: String?, path: String?): Boolean {
        val h = host?.lowercase() ?: return false
        if (h != "twitch.tv" && !h.endsWith(".twitch.tv")) return false
        val first = path.orEmpty().trim('/').substringBefore('/').lowercase()
        return first !in LOGIN_PAGES && h != "id.twitch.tv" && h != "passport.twitch.tv"
    }

    /** Video (Twitch's player streams from *.ttvnw.net / usher) is blocked here: it would cost data and play over the app's player. */
    fun isVideo(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h == "ttvnw.net" || h.endsWith(".ttvnw.net") || h == "usher.twitch.tv"
    }

    /** A desktop Chrome user agent from the WebView's own (same engine version, no "Android"/"Mobile"/"; wv"). */
    fun desktopUserAgent(mobile: String): String {
        val chrome = Regex("Chrome/[\\d.]+").find(mobile)?.value ?: "Chrome/131.0.0.0"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) $chrome Safari/537.36"
    }

    private val LOGIN_PAGES = setOf("login", "signup", "passport-callback", "activate")
}

/**
 * The channel's twitch.tv page (about panels, schedule, videos, clips) in a web view of its own. Not logged in:
 * cookies and site storage are wiped when it opens and closes, so nothing is shared with the login web view or
 * kept. Video in the page is blocked (watch in the app). Links off twitch.tv open in the browser; Back goes back in
 * the page first.
 *
 * With [ChannelPageRoute.webSession] it is signed in instead, for one job (see SignedInPage.kt): the user's
 * twitch.tv session is put in for this page only and wiped when it closes.
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelPageScreen(route: ChannelPageRoute, onBack: () -> Unit) {
    val context = LocalContext.current
    val signedIn = rememberSignedInPage(route)
    // Twitch's chat and checkout pages: the desktop site (the mobile one has no Bits or subscribe buttons).
    var desktop by rememberSaveable { mutableStateOf(route.desktop || signedIn?.purpose?.let { it.chat || it.purchase } == true) }
    var section by rememberSaveable { mutableStateOf(ChannelPageLinks.Section.Home) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    val url = when (signedIn?.purpose) {
        WebSessionPurpose.Points, WebSessionPurpose.BuyBits -> ChannelPageLinks.chatUrl(route.login)
        WebSessionPurpose.Subscribe, WebSessionPurpose.GiftSubs -> ChannelPageLinks.subsUrl(route.login)
        WebSessionPurpose.Activate -> ChannelPageLinks.activateUrl(route.login)
        else -> ChannelPageLinks.url(route.login, desktop, section)
    }

    if (signedIn == null) {
        DisposableEffect(Unit) {
            WebLoginCleanup.clearWebView()
            onDispose { WebLoginCleanup.clearWebView() }
        }
    }
    BackHandler(enabled = canGoBack) { webView?.goBack() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(route.login, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
                actions = {
                    IconButton(onClick = { webView?.reload() }) { Icon(Icons.Default.Refresh, stringResource(R.string.nav_refresh)) }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.menu)) }
                    AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ChannelPageLinks.Section.entries.forEach { s ->
                            AppMenuItem(text = { Text(stringResource(s.label())) }, onClick = { menu = false; section = s })
                        }
                        AppMenuItem(
                            text = { Text(stringResource(R.string.nav_open_in_browser)) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) },
                            onClick = {
                                menu = false
                                if (!Browser.open(context, webView?.url ?: url)) Toast.makeText(context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
                            },
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            signedIn?.let { SignedInPageNote(it) }
            if (signedIn?.purpose?.chat != true) SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                SegmentedButton(
                    selected = !desktop, onClick = { desktop = false },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = { Icon(Icons.Default.PhoneAndroid, null) },
                ) { Text(stringResource(R.string.nav_site_mobile)) }
                SegmentedButton(
                    selected = desktop, onClick = { desktop = true },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = { Icon(Icons.Default.Computer, null) },
                ) { Text(stringResource(R.string.nav_site_desktop)) }
            }
            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth()) {
                // A new web view per site: user agent and viewport are set before the first load.
                // Signed in: only once the session cookie is in.
                if (signedIn?.ready != false) androidx.compose.runtime.key(desktop) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            WebView(ctx).fillParent().apply {
                                app.ultraviolet.web.UserScripts.installInto(this) // Settings › Scripts
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.mediaPlaybackRequiresUserGesture = true
                                settings.setSupportMultipleWindows(false)
                                val mobileUa = settings.userAgentString.replace("; wv", "")
                                settings.userAgentString = if (desktop) ChannelPageLinks.desktopUserAgent(mobileUa) else mobileUa
                                val pageUa = settings.userAgentString
                                // Twitch's popout chat is a narrow page already: desktop agent, phone viewport.
                                val wide = desktop && signedIn?.purpose?.chat != true
                                settings.useWideViewPort = wide
                                settings.loadWithOverviewMode = wide
                                settings.builtInZoomControls = wide
                                settings.displayZoomControls = false
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = app.ultraviolet.ui.common.WebViewCrash.handle(view, "channelpage")
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        val uri: Uri = request.url
                                        if (uri.scheme == "https" && ChannelPageLinks.staysInside(uri.host, uri.path)) return false
                                        // Approving the TV login: the activation page (a login page otherwise) stays too.
                                        if (uri.scheme == "https" && signedIn?.purpose == WebSessionPurpose.Activate && LoginWebLinks.staysInside(uri.host)) return false
                                        // Checkout: a payment provider's page (PayPal, a bank's card check) belongs to it.
                                        if (uri.scheme == "https" && signedIn?.purpose?.purchase == true) return false
                                        if (uri.scheme == "http" || uri.scheme == "https") {
                                            if (!Browser.open(view.context, uri)) Toast.makeText(view.context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
                                        }
                                        return true // intent://, twitch:// and the like: never
                                    }

                                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                        // Opt-in integrity token test: only reads the headers, the request goes on unchanged.
                                        if (signedIn != null && request.url.host == "gql.twitch.tv") {
                                            signedIn.onGqlRequest(request.url.path, request.requestHeaders.orEmpty(), pageUa)
                                        }
                                        return if (ChannelPageLinks.isVideo(request.url.host)) {
                                            WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                        } else {
                                            null
                                        }
                                    }

                                    override fun onPageFinished(view: WebView, url: String?) {
                                        // Accessibility (Settings › Chat): press the bonus button for the user.
                                        if (signedIn?.purpose == WebSessionPurpose.Points && signedIn.pressBonus) {
                                            view.evaluateJavascript(app.ultraviolet.live.BonusClickScript.SOURCE, null)
                                        }
                                    }

                                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) { canGoBack = view.canGoBack() }
                                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { canGoBack = view.canGoBack() }
                                }
                                tag = url
                                loadUrl(url)
                                webView = this
                            }
                        },
                        // Another section picked from the menu.
                        update = { view ->
                            if (view.tag != url) {
                                view.tag = url
                                view.loadUrl(url)
                            }
                        },
                        onRelease = {
                            if (webView === it) webView = null
                            it.destroy()
                        },
                    )
                }
            }
            if (signedIn == null) Text(
                stringResource(R.string.nav_channel_page_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }
}

private fun ChannelPageLinks.Section.label(): Int = when (this) {
    ChannelPageLinks.Section.Home -> R.string.nav_page_home
    ChannelPageLinks.Section.About -> R.string.nav_page_about
    ChannelPageLinks.Section.Schedule -> R.string.nav_page_schedule
    ChannelPageLinks.Section.Videos -> R.string.nav_page_videos
    ChannelPageLinks.Section.Clips -> R.string.nav_page_clips
}
