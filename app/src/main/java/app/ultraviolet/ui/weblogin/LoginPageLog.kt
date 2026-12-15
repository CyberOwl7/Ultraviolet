package app.ultraviolet.ui.weblogin

import android.webkit.ConsoleMessage
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import app.ultraviolet.debug.DebugLog

/**
 * What the twitch.tv login web views run into, for the debug report ("auth"): a blank page otherwise leaves no
 * trace. Only the host and path are logged (the query holds the device code); console lines only for errors.
 */
object LoginPageLog {
    private var consoleLines = 0

    fun finished(url: String?) {
        consoleLines = 0
        DebugLog.log("auth", "Page loaded: ${short(url)}")
    }

    fun error(request: WebResourceRequest, error: WebResourceError) {
        if (!request.isForMainFrame && !isScript(request)) return
        DebugLog.warn("auth", "Load failed (${error.errorCode} ${error.description}): ${short(request.url.toString())}")
    }

    fun httpError(request: WebResourceRequest, response: WebResourceResponse) {
        if (!request.isForMainFrame && !isScript(request)) return
        DebugLog.warn("auth", "HTTP ${response.statusCode}: ${short(request.url.toString())}")
    }

    fun console(message: ConsoleMessage): Boolean {
        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR && consoleLines++ < MAX_CONSOLE_LINES) {
            DebugLog.warn("auth", "Page error: ${message.message().take(200)} (${short(message.sourceId())}:${message.lineNumber()})")
        }
        return false
    }

    private fun isScript(request: WebResourceRequest): Boolean = request.url.path?.endsWith(".js") == true

    /** Host and path, no query (device codes, tokens). */
    internal fun short(url: String?): String = url?.substringBefore('?')?.substringBefore('#')?.removePrefix("https://")?.take(120) ?: "?"

    private const val MAX_CONSOLE_LINES = 10
}
