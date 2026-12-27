package app.ultraviolet.translate

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.ui.common.WebViewCrash
import app.ultraviolet.ui.common.noLocalAccess
import app.ultraviolet.web.HiddenWebView
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Tells languages and translates; may throw [IOException]. */
interface Translator {
    /** How well [text] fits each language (0 to 1). */
    suspend fun detect(text: String): Map<String, Double>
    /** [text] through [steps] (one, or two through English). */
    suspend fun translate(text: String, steps: List<LanguagePair>): String
}

/**
 * Firefox's translation engine in a web view nobody sees (assets/translate/page.html): the text never leaves the phone. The
 * page gets the app's own files and nothing else, not even from the network. It takes a good deal of memory with its models,
 * so it goes away [IDLE_MS] after the last message.
 */
@Singleton
class TranslateEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    @AppScope private val scope: CoroutineScope,
) : Translator {
    // All on the main thread, where web views live.
    private var page: Page? = null
    private var idle: Job? = null
    private var calls = 0

    override suspend fun detect(text: String): Map<String, Double> =
        ask { put("detect", text) }.jsonObject.mapNotNull { (language, score) -> score.jsonPrimitive.doubleOrNull?.let { language to it } }.toMap()

    override suspend fun translate(text: String, steps: List<LanguagePair>): String = ask {
        put("translate", text)
        putJsonArray("steps") {
            for (step in steps) addJsonObject {
                fun path(name: String) = "$MODELS_PATH${step.folder}/$name"
                put("key", step.folder)
                put("model", path("model"))
                put("shortlist", path("lexicalShortlist"))
                putJsonArray("vocabs") { step.files.filter { it.endsWith("ocab") }.forEach { add(path(it)) } }
            }
        }
    }.jsonPrimitive.content

    private suspend fun ask(what: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonElement = withContext(Dispatchers.Main.immediate) {
        idle?.cancel()
        val page = page ?: Page().also { page = it }
        val id = ++calls
        try {
            withTimeoutOrNull(TIMEOUT_MS) { page.ask(id, buildJsonObject { put("id", id); what() }) } ?: throw IOException("No answer")
        } catch (e: IOException) {
            // A fresh page next time: this one may be stuck, or out of memory.
            DebugLog.warn(TAG, "Translation failed: ${e.message}")
            close(page, "closed")
            throw e
        } finally {
            page.waiting.remove(id)
            if (page.waiting.isEmpty()) idle = scope.launch(Dispatchers.Main) { delay(IDLE_MS); close(page, "idle") }
        }
    }

    private fun close(which: Page, why: String) {
        if (page === which) page = null
        which.close(why)
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature") // WEB_MESSAGE_LISTENER is asked for first
    private inner class Page {
        val waiting = HashMap<Int, CompletableDeferred<JsonElement>>()
        private val ready = CompletableDeferred<JavaScriptReplyProxy>()
        private val assets = WebViewAssetLoader.AssetsPathHandler(context)
        private val files = WebViewAssetLoader.Builder()
            .addPathHandler(APP_PATH) { path -> assets.handle("translate/$path") }
            .addPathHandler(MODELS_PATH, WebViewAssetLoader.InternalStoragePathHandler(context, folder(context)))
            .build()
        private val view: WebView
        private var parent: ViewGroup? = null

        init {
            if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) throw IOException("This phone's WebView is too old")
            // No web view at all (being updated, or turned off) is thrown as all kinds of things.
            view = try { WebView(context) } catch (e: RuntimeException) { throw IOException("No WebView", e) }
            view.settings.apply {
                javaScriptEnabled = true
                noLocalAccess()
            }
            view.webViewClient = Client()
            WebViewCompat.addWebMessageListener(view, "uvTranslate", setOf(ORIGIN)) { _, message, _, mainFrame, proxy ->
                if (mainFrame) message.data?.let { heard(it, proxy) }
            }
            // As a page that is shown, or Android may slow it down.
            parent = HiddenWebView.attach(view, 1, 1)
            view.loadUrl("$ORIGIN${APP_PATH}page.html")
        }

        suspend fun ask(id: Int, what: JsonObject): JsonElement {
            val answer = CompletableDeferred<JsonElement>().also { waiting[id] = it }
            ready.await().postMessage(what.toString())
            return answer.await()
        }

        private fun heard(data: String, proxy: JavaScriptReplyProxy) {
            val message = Json.parseToJsonElement(data).jsonObject
            val id = message["id"]?.jsonPrimitive?.content?.toIntOrNull()
            if (id == null) {
                ready.complete(proxy)
                return
            }
            val answer = waiting[id] ?: return
            message["result"]?.let(answer::complete) ?: answer.completeExceptionally(IOException(message["error"]?.jsonPrimitive?.content ?: "?"))
        }

        /** The page is gone: whoever still waits hears [why]. */
        fun close(why: String) {
            gone(why)
            runCatching { (view.parent as? ViewGroup ?: parent)?.removeView(view) }
            runCatching { view.destroy() }
        }

        private fun gone(why: String) {
            ready.completeExceptionally(IOException(why))
            waiting.values.toList().forEach { it.completeExceptionally(IOException(why)) }
        }

        private inner class Client : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                // The page's own scripts, made from the app's files.
                if (request.url.scheme == "blob") return null
                return files.shouldInterceptRequest(request.url)
                    ?: WebResourceResponse("text/plain", "utf-8", 404, "Not here", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                if (page === this@Page) page = null
                gone("renderer gone")
                return WebViewCrash.handle(view, TAG)
            }
        }
    }

    companion object {
        private const val TAG = "translate"
        private val ORIGIN = Uri.Builder().scheme("https").authority(WebViewAssetLoader.DEFAULT_DOMAIN).build().toString()
        private const val APP_PATH = "/app/"
        private const val MODELS_PATH = "/models/"
        /** Reading 40 MB of model and starting the engine takes a slow phone several seconds. */
        private const val TIMEOUT_MS = 45_000L
        private const val IDLE_MS = 60_000L

        /** Where the language files are kept ([LanguageFiles]). */
        fun folder(context: Context) = File(context.filesDir, "translate")
    }
}
