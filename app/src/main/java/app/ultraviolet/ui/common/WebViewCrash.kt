package app.ultraviolet.ui.common

import android.view.ViewGroup
import android.webkit.WebView
import app.ultraviolet.debug.DebugLog

/**
 * For the app's web views' `onRenderProcessGone`: the page's renderer crashed or was killed for memory. Unhandled,
 * Android ends the whole app; handled, the web view is taken off screen and destroyed (its screen stays empty until
 * the user leaves it). Main thread.
 */
object WebViewCrash {
    fun handle(view: WebView, tag: String): Boolean {
        DebugLog.warn(tag, "Web page renderer gone; the page was closed")
        runCatching { (view.parent as? ViewGroup)?.removeView(view) }
        runCatching { view.destroy() }
        return true
    }
}
