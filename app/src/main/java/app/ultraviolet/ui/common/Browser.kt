package app.ultraviolet.ui.common

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.browser.customtabs.CustomTabsService
import androidx.core.net.toUri
import app.ultraviolet.R

/**
 * Opens web pages in the phone's browser, never in an app that claims the address.
 *
 * Twitch's own app is verified for every twitch.tv link, so a plain link to twitch.tv/activate opens it instead of a
 * browser (and it can't approve another app's login). Ultraviolet itself may also be allowed to open twitch.tv links.
 * Naming the browser's package skips both. The `<queries>` in the manifest let us see the installed browsers.
 */
object Browser {
    /** Any https page: what answers it is a browser, unlike a twitch.tv address that apps claim. */
    private val PROBE = "https://example.com/".toUri()

    private val WEB_SCHEMES = setOf("http", "https")

    /** The browser to use: the default one if the user picked one, else one with Custom Tabs, else any. */
    fun packageName(context: Context): String? {
        val pm = context.packageManager
        val probe = Intent(Intent.ACTION_VIEW, PROBE).addCategory(Intent.CATEGORY_BROWSABLE)
        val browsers = pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName }
            .filter { it != context.packageName }
            .distinct()
        if (browsers.isEmpty()) return null
        // With no default browser this resolves to Android's chooser ("android"), which isn't in the list.
        val default = pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        if (default in browsers) return default
        val withCustomTabs = pm.queryIntentServices(Intent(CustomTabsService.ACTION_CUSTOM_TABS_CONNECTION), 0)
            .map { it.serviceInfo.packageName }
            .toSet()
        return browsers.firstOrNull { it in withCustomTabs } ?: browsers.first()
    }

    /** [open], with a note when there is no browser. */
    fun openOrTell(context: Context, url: String) = openOrTell(context, url.toUri())

    fun openOrTell(context: Context, uri: Uri) {
        if (!open(context, uri)) Toast.makeText(context, R.string.no_browser_for_page, Toast.LENGTH_LONG).show()
    }

    /** Opens [url] in a browser tab. False if there is no browser to open it in. */
    fun open(context: Context, url: String): Boolean = open(context, url.toUri())

    fun open(context: Context, uri: Uri): Boolean {
        // Web pages only. Links also come from Twitch's data (a panel, a drop's account page): one with another
        // scheme (file:, content:, javascript:) is not handed to the browser.
        if (uri.scheme?.lowercase() !in WEB_SCHEMES) return false
        val browser = packageName(context) ?: return false
        val newTask = context.findActivity() == null
        val tab = CustomTabsIntent.Builder()
            // Keep the page in the tab rather than handing it to an app that claims it (Custom Tabs default).
            .setSendToExternalDefaultHandlerEnabled(false)
            .build()
        tab.intent.setPackage(browser)
        if (newTask) tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            tab.launchUrl(context, uri)
            true
        } catch (_: ActivityNotFoundException) {
            // The browser refused the Custom Tab: try it as a plain link, still in that browser.
            val plain = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(browser)
            if (newTask) plain.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(plain) }.isSuccess
        }
    }

    private fun Context.findActivity(): Activity? {
        var c: Context? = this
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
