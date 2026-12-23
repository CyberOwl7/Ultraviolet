package app.ultraviolet.ui.channelpage

import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.ui.common.BackTopBar
import app.ultraviolet.ui.common.MenuEntry
import app.ultraviolet.ui.common.TwitchLinks
import app.ultraviolet.ui.common.fillParent
import app.ultraviolet.ui.common.noLocalAccess
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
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
import androidx.core.net.toUri
import app.ultraviolet.R
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.login.LoginWebLinks
import app.ultraviolet.ui.weblogin.WebLoginCleanup
import app.ultraviolet.websession.WebSessionPurpose
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    enum class Target { Inside, Browser, Nowhere }

    /**
     * Where a link in the page leads that stands on [from] (the page's address), for a page opened for [purpose] (null:
     * logged out). twitch.tv stays in the view. So does a payment provider's page during a checkout (PayPal, and from
     * there a bank's card check), but any other site only from the checkout itself: Twitch's chat is on the Bits page,
     * and a link someone posts there must not open in a page that looks like a part of the app. That goes for a
     * provider's pages that anyone can set up to be paid on, too. Anything that isn't a web page (intent://, twitch://
     * and the like) goes nowhere.
     */
    fun target(scheme: String?, host: String?, path: String?, purpose: WebSessionPurpose?, from: String?): Target = when {
        scheme == "http" -> Target.Browser
        scheme != "https" -> Target.Nowhere
        staysInside(host, path) -> Target.Inside
        // Approving the TV login: the activation page (a login page otherwise) stays too.
        purpose == WebSessionPurpose.Activate && LoginWebLinks.staysInside(host) -> Target.Inside
        purpose?.purchase == true && (inCheckout(from) || isPaymentProvider(host) && !isAnyonesPage(host, path)) -> Target.Inside
        else -> Target.Browser
    }

    /** Whether [url] is one of Twitch's checkout pages, or a page the checkout has led to. */
    private fun inCheckout(url: String?): Boolean {
        // (Not java.net.URI: it refuses characters that a payment page's address may well have, such as a | after the ?.)
        val page = url?.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return false
        return !TwitchLinks.isTwitchHost(page.host) || page.pathSegments.first().lowercase() in CHECKOUT_PAGES
    }

    private fun isPaymentProvider(host: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return PAYMENT_PROVIDERS.any { h == it || h.endsWith(".$it") }
    }

    /** Whether a payment provider's page is one its customers make and share (a payment link, an invoice, a donation). */
    private fun isAnyonesPage(host: String?, path: String?): Boolean {
        val h = host?.lowercase() ?: return false
        return h in SHARED_PAYMENT_HOSTS ||
            (h == "paypal.com" || h.endsWith(".paypal.com")) && path.orEmpty().trim('/').substringBefore('/').lowercase() in SHARED_PAYPAL_PAGES
    }

    /** twitch.tv pages stay in the view (login pages excepted); everything else opens in the browser. */
    fun staysInside(host: String?, path: String?): Boolean {
        val h = host?.lowercase() ?: return false
        if (!TwitchLinks.isTwitchHost(h)) return false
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
    private val CHECKOUT_PAGES = setOf("subs", "products", "checkout", "bits", "bits-checkout", "payments", "wallet")
    private val PAYMENT_PROVIDERS = setOf(
        "paypal.com", "xsolla.com", "adyen.com", "adyenpayments.com", "stripe.com", "recurly.com", "klarna.com", "skrill.com",
        "paysafecard.com", "amazon.com", "amazon.co.uk", "amazon.de",
    )
    private val SHARED_PAYMENT_HOSTS = setOf("buy.stripe.com", "donate.stripe.com", "book.stripe.com", "invoice.stripe.com")
    private val SHARED_PAYPAL_PAGES = setOf("paypalme", "donate", "ncp", "invoice", "pools")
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
    // The site a signed-in page is on, when that isn't Twitch (a payment provider's): there's no address bar to see it in.
    var elsewhere by remember { mutableStateOf<String?>(null) }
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
            BackTopBar(route.login, onBack = onBack) {
                IconButton(onClick = { webView?.reload() }) { Icon(Icons.Default.Refresh, stringResource(R.string.refresh)) }
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.menu)) }
                AppDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    ChannelPageLinks.Section.entries.forEach { s ->
                        AppMenuItem(text = { Text(stringResource(s.label())) }, onClick = { menu = false; section = s })
                    }
                    MenuEntry(R.string.nav_open_in_browser, Icons.AutoMirrored.Filled.OpenInNew) {
                        menu = false
                        Browser.openOrTell(context, webView?.url ?: url)
                    }
                }
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            signedIn?.let { SignedInPageNote(it) }
            elsewhere?.let { SitePageNote(it) }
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
                                // Settings › Scripts, but never where a payment or a login is approved.
                                if (signedIn?.purpose?.let { it.purchase || it == WebSessionPurpose.Activate } != true) {
                                    app.ultraviolet.web.UserScripts.installInto(this)
                                }
                                settings.javaScriptEnabled = true
                                settings.noLocalAccess()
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
                                        // A frame inside the page, such as a bank's card check in the checkout.
                                        if (!request.isForMainFrame && uri.scheme == "https") return false
                                        val target = ChannelPageLinks.target(uri.scheme, uri.host, uri.path, signedIn?.purpose, view.url)
                                        if (target == ChannelPageLinks.Target.Browser) Browser.openOrTell(view.context, uri)
                                        return target != ChannelPageLinks.Target.Inside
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

                                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = moved(view, url)
                                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = moved(view, url)

                                    private fun moved(view: WebView, url: String?) {
                                        canGoBack = view.canGoBack()
                                        elsewhere = url?.toUri()?.host?.takeIf { signedIn != null && !TwitchLinks.isTwitchHost(it) }
                                    }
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
