package app.ultraviolet.web

import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import app.ultraviolet.ui.common.ForegroundActivity
import app.ultraviolet.ui.common.TwitchLinks

/** A background page (integrity grab, bonus claim) run as a shown one. */
object HiddenWebView {
    /**
     * Whether [request] would take the page off twitch.tv: refused (from shouldOverrideUrlLoading), as nobody sees where
     * a hidden page, most often a signed-in one, has gone.
     */
    fun leavesTwitch(request: WebResourceRequest): Boolean =
        request.isForMainFrame && !(request.url.scheme == "https" && TwitchLinks.isTwitchHost(request.url.host))

    /**
     * Puts [view] in the shown activity's window at [widthPx] x [heightPx], fully transparent, off screen and out of
     * reach of touches and accessibility, so Chromium runs the page as a shown one (an unattached web view may be
     * throttled). Returns the parent to remove it from when done; null without a window (it then works unattached).
     */
    fun attach(view: WebView, widthPx: Int, heightPx: Int): ViewGroup? {
        val root = ForegroundActivity.get()?.window?.decorView as? ViewGroup ?: return null
        view.alpha = 0f
        view.translationX = -2f * widthPx
        view.isFocusable = false
        view.isClickable = false
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        return runCatching { root.addView(view, ViewGroup.LayoutParams(widthPx, heightPx)); root }.getOrNull()
    }
}
