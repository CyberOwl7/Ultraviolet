package app.ultraviolet.presence

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.webkit.ConsoleMessage
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.ultraviolet.channels.twitchChannelUrl
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.ui.channelpage.ChannelPageLinks
import app.ultraviolet.ui.common.Browser

/**
 * Twitch's own channel page for the companion, the way a browser tab would show it. The app changes only how it
 * looks and sounds ([PRESENTATION_SCRIPT]): the video element is muted, the player's own stored quality preference
 * is set to its lowest, and while the view is small, CSS shows just the video. The one thing clicked is what stands
 * between the page and its video ([GATE_SCRIPT]: the cookie banner, the mature-content and content-classification
 * warnings), so the page can load without anyone looking at it. Nothing is read or sent by the app; requests are
 * never blocked or changed (only the host of a request is looked at, to see whether video is loading at all).
 */
object PresencePage {
    fun url(login: String, site: PresenceSite): String = twitchChannelUrl(login, mobile = site == PresenceSite.Mobile)

    /** What the page reports to the app. Video and loading may be called from WebView's own threads. */
    interface Events {
        fun pageStarted()
        fun videoSeen()
        fun failed(what: String)
        fun crashed()
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature") // DOCUMENT_START_SCRIPT is checked (documentStart)
    fun create(context: Context, site: PresenceSite, session: PresenceWebSession, events: Events): WebView {
        val view = WebView(context)
        session.attach(view) // the profile first: nothing else may happen to the web view before
        app.ultraviolet.web.UserScripts.installInto(view) // the user's scriptlet rules (Settings › Scripts)
        view.setBackgroundColor(Color.BLACK)
        view.isVerticalScrollBarEnabled = false
        view.isHorizontalScrollBarEnabled = false
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            // A signed-in page of Twitch's needs neither the phone's files nor other apps' content: off, as on the
            // login pages (file access is off by default on current Android already; said outright here).
            allowFileAccess = false
            allowContentAccess = false
            // Sound never starts by itself (muted video still autoplays); the script mutes the rest.
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            val mobileUa = userAgentString.replace("; wv", "")
            userAgentString = if (site == PresenceSite.Desktop) ChannelPageLinks.desktopUserAgent(mobileUa) else mobileUa
            useWideViewPort = site == PresenceSite.Desktop
            loadWithOverviewMode = site == PresenceSite.Desktop
            builtInZoomControls = site == PresenceSite.Desktop
            displayZoomControls = false
        }
        val documentStart = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) }.getOrDefault(false)
        if (documentStart) {
            runCatching { WebViewCompat.addDocumentStartJavaScript(view, PAGE_SCRIPT, ORIGINS) }
        }
        view.webChromeClient = object : WebChromeClient() {
            // No camera, microphone or the like for the page.
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()

            // The gate script says what it clicked (for debug reports); the page's own console stays out of the log.
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                val text = message.message() ?: return false
                if (!text.startsWith(GATE_LOG)) return false
                DebugLog.log("presence", "Page gate resolved: ${text.removePrefix(GATE_LOG).take(80)}")
                return true
            }
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                val uri = request.url
                if (uri.scheme == "https" && ChannelPageLinks.staysInside(uri.host, uri.path)) return false
                // twitch.tv's login pages: the companion uses the app's web login only (Settings).
                if (uri.scheme == "https" && isTwitch(uri.host)) return true
                if (uri.scheme == "http" || uri.scheme == "https") Browser.open(v.context, uri)
                return true
            }

            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (PageHealth.isVideoHost(request.url.host)) events.videoSeen()
                return null // never blocked or changed
            }

            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                events.pageStarted()
                if (!documentStart) v.evaluateJavascript(PAGE_SCRIPT, null)
            }

            override fun onPageCommitVisible(v: WebView, url: String?) {
                if (!documentStart) v.evaluateJavascript(PAGE_SCRIPT, null)
            }

            override fun onPageFinished(v: WebView, url: String?) {
                if (!documentStart) v.evaluateJavascript(PAGE_SCRIPT, null)
                v.evaluateJavascript(compactScript(v.tag as? Boolean ?: true), null)
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) events.failed("error ${error.errorCode}")
            }

            override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 400) events.failed("HTTP ${response.statusCode}")
            }

            // The page's renderer crashed or was killed for memory: the app goes on, this web view can't.
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                events.crashed()
                return true
            }
        }
        return view
    }

    /** Small (video only) or full page (in the sheet, where the user can use the page). */
    fun setCompact(view: WebView, compact: Boolean) {
        view.tag = compact
        runCatching { view.evaluateJavascript(compactScript(compact), null) }
    }

    private fun isTwitch(host: String?): Boolean = host?.lowercase()?.let { it == "twitch.tv" || it.endsWith(".twitch.tv") } == true

    private fun compactScript(compact: Boolean) =
        "document.documentElement && document.documentElement.classList.toggle('uv-compact', $compact);"

    private val ORIGINS = setOf("https://www.twitch.tv", "https://m.twitch.tv")

    private const val GATE_LOG = "uv-gate:"

    /**
     * Presentation only: Twitch's player's own stored preferences (lowest quality, muted) before it starts; every
     * video/audio element muted whenever it starts or its volume changes; and a style that, while the html element
     * has the class "uv-compact", lays the video over the whole (small) view. Runs at document start where the
     * phone's WebView supports that, else as early as the page lets it (then the stored quality may only apply from
     * the next load). Idempotent.
     */
    internal const val PRESENTATION_SCRIPT = """(function () {
  if (window.__uvPresence) return; window.__uvPresence = true;
  try {
    localStorage.setItem('video-quality', JSON.stringify({ default: '160p30' }));
    localStorage.setItem('video-muted', JSON.stringify({ default: true }));
  } catch (e) {}
  var mute = function (e) { var t = e.target; if (t && (t.tagName === 'VIDEO' || t.tagName === 'AUDIO') && !t.muted) t.muted = true; };
  ['play', 'playing', 'loadedmetadata', 'volumechange'].forEach(function (n) { document.addEventListener(n, mute, true); });
  var css = 'html.uv-compact video{position:fixed!important;left:0!important;top:0!important;width:100vw!important;' +
    'height:100vh!important;max-width:none!important;max-height:none!important;transform:none!important;' +
    'z-index:2147483647!important;background:#000!important;object-fit:contain!important}' +
    'html.uv-compact,html.uv-compact body{overflow:hidden!important}';
  var addStyle = function () {
    if (document.getElementById('uv-presence-style')) return;
    var s = document.createElement('style'); s.id = 'uv-presence-style'; s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
    document.querySelectorAll('video,audio').forEach(function (m) { m.muted = true; });
  };
  addStyle();
  document.addEventListener('DOMContentLoaded', addStyle);
  document.documentElement.classList.add('uv-compact');
})();"""

    /**
     * Clears what Twitch puts in front of the video, which nobody sees in the hidden tile and which keeps the player
     * from starting: the cookie consent banner (the refusing choice where it offers one, else accept), the mature
     * content warning and the content-classification gate ("Start watching"). Only buttons inside such a banner or
     * gate are clicked, found by Twitch's `data-a-target` names, or by their words inside a gate as a fallback (for
     * renamed targets, other languages); each button once. Once cookies are refused, no accept button is pressed.
     * Watches the page for gates that appear later (a raid, a new stream) only while no video plays: gates stand
     * before playback, and stops after 200 scans with nothing to click (until the video pauses or empties again, or the address changes). Logs what it clicked to the console ([GATE_LOG]) for the debug log. Idempotent.
     */
    internal const val GATE_SCRIPT = """(function () {
  if (window.__uvGates) return; window.__uvGates = true;
  var targets = ['content-classification-gate-overlay-start-watching-button', 'player-overlay-mature-accept',
    'watch-mature', 'consent-banner-reject', 'consent-banner-accept'];
  var consent = '[data-a-target*="consent-banner"],[class*="consent-banner"]';
  var gates = consent + ',[data-a-target*="content-classification-gate"],[class*="content-classification-gate"],' +
    '[data-a-target*="player-overlay-mature"],[data-a-target*="mature-gate"],[class*="mature-gate"]';
  var refused = false;
  var go = /start watching|watch anyway|continue|i understand|accept|agree|\bok\b|ansehen|weiter|akzeptieren|zustimmen|verstanden|regarder|continuer|accepter|aceptar|guarda|accetta|aceitar|assistir/i;
  var refuse = /reject|decline|necessary only|only necessary|ablehnen|nur notwendige|refuser|rechazar|rifiuta|recusar/i;
  var skip = /learn|more|manage|setting|custom|preference|back|privacy|policy|mehr|verwalten|einstellung|zur.ck|datenschutz/i;
  var done = function (b) { return b.getAttribute('data-uv-clicked') === '1'; };
  var press = function (b, why, refusing) {
    if (!b || done(b) || b.disabled) return false;
    b.setAttribute('data-uv-clicked', '1');
    if (refusing) refused = true;
    idle = 0;
    try { b.click(); console.log('$GATE_LOG' + why); } catch (e) {}
    later(); // the next gate may come without the page changing much
    return true;
  };
  var label = function (b) { return ((b.innerText || b.textContent || '') + ' ' + (b.getAttribute('aria-label') || '')).trim(); };
  var offersRefusal = function () {
    var bs = document.querySelectorAll('[data-a-target*="consent-banner"] button,[class*="consent-banner"] button,' +
      '[data-a-target*="consent-banner"] [role=button],[class*="consent-banner"] [role=button]');
    // Only a refusing button that can be pressed: a disabled or hidden one mustn't hold back the accept button.
    for (var k = 0; k < bs.length; k++) {
      var r = bs[k];
      if (!done(r) && !r.disabled && r.getClientRects().length > 0 && refuse.test(label(r))) return true;
    }
    return false;
  };
  var idle = 0;
  var scan = function () {
    var i, b;
    // Refusing cookies where Twitch offers it, before the accept button (also a refusing button found by its words).
    for (i = 0; i < targets.length; i++) {
      b = document.querySelector('[data-a-target="' + targets[i] + '"]');
      if (b && b.tagName !== 'BUTTON' && b.querySelector) b = b.closest('button,a,[role=button]') || b.querySelector('button,[role=button]') || b;
      if ((refused || offersRefusal()) && targets[i] === 'consent-banner-accept') continue;
      if (press(b, targets[i], targets[i] === 'consent-banner-reject')) return;
    }
    var boxes = document.querySelectorAll(gates);
    for (i = 0; i < boxes.length; i++) {
      var buttons = boxes[i].querySelectorAll('button,[role=button]');
      var isConsent = boxes[i].matches && boxes[i].matches(consent);
      var pick = null, fallback = null;
      for (var j = 0; j < buttons.length; j++) {
        b = buttons[j]; if (done(b)) continue;
        var t = label(b); if (!t) continue;
        if (isConsent && refuse.test(t)) { pick = b; break; }
        if (!fallback && !(isConsent && refused) && go.test(t) && !skip.test(t)) fallback = b;
      }
      var c = pick || fallback;
      if (c && press(c, 'button "' + label(c).slice(0, 40) + '"', c === pick)) return;
    }
    // Nothing to click for a while (no video ever plays, or a gate it can't solve): stop watching the page.
    if (++idle >= 200) disarm();
  };
  var timer = 0;
  var later = function () { if (!timer) timer = setTimeout(function () { timer = 0; scan(); }, 300); };
  var observer = null;
  var arm = function () {
    idle = 0;
    later();
    if (observer) return;
    try { observer = new MutationObserver(later); observer.observe(document.documentElement, { childList: true, subtree: true }); } catch (e) { observer = null; }
  };
  var disarm = function () { if (observer) { observer.disconnect(); observer = null; } };
  var start = function () {
    scan();
    arm();
    // Gates stand before playback: watch only while no video plays (a raid or a new stream pauses or empties it).
    document.addEventListener('playing', disarm, true);
    document.addEventListener('pause', arm, true);
    document.addEventListener('emptied', arm, true);
    // Twitch moves between channels (a raid) without a reload: watch again on a new address, even after going idle.
    var href = location.href;
    setInterval(function () { if (location.href !== href) { href = location.href; arm(); } }, 2000);
  };
  if (document.documentElement) start(); else document.addEventListener('DOMContentLoaded', start);
})();"""

    /**
     * Both scripts, in one injection; an error thrown while the first runs doesn't stop the second (a syntax error in
     * either still stops both: the injection is parsed as one script).
     */
    private const val PAGE_SCRIPT = "try {\n" + PRESENTATION_SCRIPT + "\n} catch (e) {}\n" + GATE_SCRIPT
}
