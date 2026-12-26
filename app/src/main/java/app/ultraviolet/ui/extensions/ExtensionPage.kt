package app.ultraviolet.ui.extensions

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Message
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.extensions.ExtensionSession
import app.ultraviolet.twitch.extensions.ExtensionHost
import app.ultraviolet.ui.common.Browser
import app.ultraviolet.ui.common.WebViewCrash
import app.ultraviolet.ui.common.fillParent
import app.ultraviolet.ui.common.noLocalAccess
import app.ultraviolet.websession.WebSessionCookies

/**
 * The page an extension runs in. An extension is somebody else's program, so it is kept to itself:
 *
 * - It runs inside Twitch's own frame in `assets/extension_host.html`, on hosts of its own (*.ext-twitch.tv), and can talk to
 *   the app only in the messages [ExtensionHost] knows. No object of the app's is reachable from its scripts.
 * - Its web view has cookies and storage of its own where the phone's WebView can do that, and never a twitch.tv login.
 * - Links and new windows open in the browser, and only after a tap; no files, camera, microphone or location.
 */
@Composable
fun ExtensionPage(session: ExtensionSession, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val page = remember(session) { Page(context, session) }
    LaunchedEffect(page) { session.messages.collect { page.say(it.toString()) } }
    DisposableEffect(page) { onDispose { page.close() } }
    AndroidView(factory = { page.view }, modifier = modifier)
}

/** Whether this phone's WebView can run extensions (it can since 2021). */
fun extensionsSupported(): Boolean =
    runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) }.getOrDefault(false)

/** The extensions' own cookies and storage, apart from the app's signed-in pages. */
internal const val EXTENSIONS_PROFILE = "extensions"

@SuppressLint("SetJavaScriptEnabled", "RequiresFeature") // extensionsSupported() and profilesSupported() are asked before
private class Page(context: Context, session: ExtensionSession) {
    private var reply: JavaScriptReplyProxy? = null
    private var closed = false

    val view: WebView = WebView(context).fillParent().apply {
        if (WebSessionCookies.profilesSupported()) {
            runCatching {
                ProfileStore.getInstance().getOrCreateProfile(EXTENSIONS_PROFILE)
                WebViewCompat.setProfile(this, EXTENSIONS_PROFILE)
            }
        }
        setBackgroundColor(Color.TRANSPARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Their sounds would play over the stream.
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            noLocalAccess()
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        WebViewCompat.addWebMessageListener(this, "uvHost", setOf(ExtensionHost.ORIGIN)) { _, message, origin, mainFrame, proxy ->
            // The app's own page only: the frames in it are on other hosts.
            if (!mainFrame || closed || origin.toString() != ExtensionHost.ORIGIN) return@addWebMessageListener
            reply = proxy
            message.data?.let(session::heard)
        }
        val html = context.assets.open("extension_host.html").use { it.readBytes().decodeToString() }
        // Twitch's frame shows only in a page of twitch.tv: this one passes for it. Nothing is loaded from there.
        loadDataWithBaseURL(ExtensionHost.ORIGIN + "/", html, "text/html", "utf-8", null)
    }

    init {
        session.restart()
    }

    fun say(message: String) {
        if (!closed) runCatching { reply?.postMessage(message) }
    }

    fun close() {
        if (closed) return
        closed = true
        reply = null
        runCatching {
            view.stopLoading()
            view.destroy()
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            // Inside its frame an extension goes where it wants; the page around it stays.
            if (!request.isForMainFrame) return request.url.scheme != "https"
            if (request.hasGesture()) Browser.openOrTell(view.context, request.url)
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            closed = true
            reply = null
            return WebViewCrash.handle(view, "extensions")
        }
    }

    private class Chrome : WebChromeClient() {
        /** A link for a new window: its address is only told to a web view, so one takes it and is gone. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val catcher = WebView(view.context)
            catcher.webViewClient = object : WebViewClient() {
                private var done = false

                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    open(v, request.url.toString())
                    return true
                }

                override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                    if (url != "about:blank") open(v, url)
                }

                override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail) = WebViewCrash.handle(v, "extensions")

                private fun open(v: WebView, url: String) {
                    if (done) return
                    done = true
                    Browser.openOrTell(view.context, url)
                    v.stopLoading()
                    v.post { v.destroy() }
                }
            }
            (resultMsg.obj as WebView.WebViewTransport).webView = catcher
            resultMsg.sendToTarget()
            return true
        }

        // Its dialogs would carry twitch.tv's name.
        override fun onJsAlert(view: WebView, url: String, message: String, result: JsResult): Boolean = refuse(result)
        override fun onJsConfirm(view: WebView, url: String, message: String, result: JsResult): Boolean = refuse(result)
        override fun onJsBeforeUnload(view: WebView, url: String, message: String, result: JsResult): Boolean = true.also { result.confirm() }
        override fun onJsPrompt(view: WebView, url: String, message: String, defaultValue: String?, result: JsPromptResult): Boolean = refuse(result)

        private fun refuse(result: JsResult): Boolean {
            DebugLog.log("extensions", "A dialog of an extension's was refused")
            result.cancel()
            return true
        }
    }
}
