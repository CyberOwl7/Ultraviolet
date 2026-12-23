package app.ultraviolet.ui.common

import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView

/**
 * Call first in an `AndroidView` factory. AndroidView hands its view WRAP_CONTENT layout params, and a WebView with
 * a WRAP_CONTENT height lays the page out at height 0: `100%` and `vh` become 0, so full-height pages such as
 * twitch.tv's login stay blank although the page loaded (same in Chrome's and Vanadium's WebView).
 */
fun WebView.fillParent(): WebView = apply {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
}

/**
 * For every web view of the app: its pages, most of them signed in to twitch.tv, have no business with the phone's files
 * or with other apps' content (Android has file access off by default by now, content access not).
 */
fun WebSettings.noLocalAccess() {
    allowFileAccess = false
    allowContentAccess = false
}
