package app.ultraviolet.ui.weblogin

import android.graphics.Bitmap
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.WebViewCrash
import app.ultraviolet.ui.login.LoginWebLinks

/** Page-load progress and console logging, for both login web views. */
class LoginChromeClient(private val onProgress: (Int) -> Unit) : WebChromeClient() {
    override fun onProgressChanged(view: WebView, newProgress: Int) = onProgress(newProgress)
    override fun onConsoleMessage(message: ConsoleMessage) = LoginPageLog.console(message)
}

/**
 * The rules both login web views share: twitch.tv pages stay inside; Google/Apple/Facebook sign-in is stopped
 * ([onBlockedSignIn]: they refuse web views); other web links open in the browser; any other scheme (intent://,
 * twitch:// …) goes nowhere, so the login never leaves for another app. Also logs pages, feeds [watch] and recovers
 * from a crashed renderer. [onPageDone] runs after each finished page and history change.
 */
class LoginWebViewClient(
    private val watch: BlankPageWatch,
    private val onBlockedSignIn: (WebView) -> Unit,
    private val onHistory: (WebView) -> Unit,
    private val onPageDone: () -> Unit = {},
) : WebViewClient() {
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail) = WebViewCrash.handle(view, "auth")

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false // captcha and other frames
        val uri = request.url
        return when {
            uri.scheme == "https" && LoginWebLinks.staysInside(uri.host) -> false
            LoginWebLinks.isBlockedSignIn(uri.host) -> {
                onBlockedSignIn(view)
                true
            }
            uri.scheme == "https" || uri.scheme == "http" -> {
                Browser.open(view.context, uri)
                true
            }
            else -> true
        }
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = watch.pageChanged()

    override fun onPageFinished(view: WebView, url: String?) {
        LoginPageLog.finished(url)
        watch.pageChanged()
        onPageDone()
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) =
        LoginPageLog.error(request, error)

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) =
        LoginPageLog.httpError(request, response)

    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
        onHistory(view)
        onPageDone()
    }
}
