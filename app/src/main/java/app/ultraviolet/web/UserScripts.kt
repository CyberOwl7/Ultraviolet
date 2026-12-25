package app.ultraviolet.web

import android.content.Context
import android.webkit.WebView
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import app.ultraviolet.debug.DebugLog
import app.ultraviolet.di.AppScope
import app.ultraviolet.storage.SafeFile
import app.ultraviolet.storage.guardedDataStore
import app.ultraviolet.twitch.text
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private val Context.userScripts by guardedDataStore("user_scripts")

/** One `domains##+js(name, args…)` line. Empty [domains]: every page. */
data class ScriptRule(val domains: List<String>, val name: String, val args: List<String>)

/**
 * uBlock Origin style scriptlet rules for the app's own Twitch pages (Twitch presence, the channel page, the hidden
 * bonus page; never the login or payment pages), e.g.
 * ```
 * twitch.tv##+js(vaft-ublock-origin)
 * twitch.tv##+js(no-fetch-if, edge.ads.twitch.tv)
 * ```
 * A rule's name is a built-in scriptlet ([Scriptlets]) or a resource from a list the user added by URL (uBO's
 * resource files: `name.js text/javascript` headers, or a whole file named after itself). `{{1}}`, `{{2}}` … in a
 * resource are replaced by the rule's arguments, as uBO does. Each runs at document start, wrapped so one failing
 * script can't stop the others. Pure parts are in the companion, for tests.
 */
@Singleton
class UserScripts @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: OkHttpClient,
    @AppScope private val scope: CoroutineScope,
) {
    private val rulesKey = stringPreferencesKey("rules")
    private val sourcesKey = stringPreferencesKey("sources")
    private val dir get() = File(context.filesDir, "userscripts")

    val rules: Flow<String> = context.userScripts.data.map { it[rulesKey].orEmpty() }.distinctUntilChanged()
    val sources: Flow<String> = context.userScripts.data.map { it[sourcesKey].orEmpty() }.distinctUntilChanged()

    private val _status = MutableStateFlow<Status>(Status.Idle)
    /** The last update of the resource lists. */
    val status: StateFlow<Status> = _status.asStateFlow()

    sealed interface Status {
        data object Idle : Status
        data object Loading : Status
        data class Ready(val resources: Int, val rules: Int, val unknown: List<String>, val failed: List<String>) : Status
    }

    /** What WebViews get, kept in memory so a WebView can be set up the moment it is created. */
    @Volatile private var compiled: List<Pair<ScriptRule, String>> = emptyList()

    /**
     * One rebuild at a time, each reading the stored rules when its turn comes: the last one asked for wins. (Before
     * the init block, which starts the first rebuild on another thread.)
     */
    private val rebuilding = Mutex()

    init {
        active = this
        scope.launch { rebuild(download = false) }
    }

    /**
     * Stores both texts in one write, then loads the lists and rebuilds the scripts in the app's scope: a slow
     * download (or one already running) can't hold up the write, and leaving Settings can't cut the rebuild short.
     */
    suspend fun save(rules: String, sources: String) {
        context.userScripts.edit {
            it[rulesKey] = rules
            it[sourcesKey] = sources
        }
        scope.launch { rebuild(download = true) }
    }

    /** Downloads the resource lists again and rebuilds the scripts. */
    suspend fun update() = rebuild(download = true)

    /**
     * Adds the scripts whose rules match pages the view will load. Call once, right after creating it (scripts added
     * later only run on the next page load). Without DOCUMENT_START_SCRIPT support (old WebView) nothing is added.
     */
    @android.annotation.SuppressLint("RequiresFeature") // checked just below
    fun install(view: WebView) {
        val list = compiled
        if (list.isEmpty()) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            DebugLog.warn(TAG, "This WebView can't run scripts at page start: user scripts skipped")
            return
        }
        // One by one, in the rules' order: joined into one script, a syntax error in any of them (a resource that
        // isn't JavaScript) would keep all the others for those pages from running too.
        list.forEach { (rule, script) ->
            runCatching { WebViewCompat.addDocumentStartJavaScript(view, script, originRules(rule.domains)) }
                .onFailure { DebugLog.warn(TAG, "Script not added: ${it.javaClass.simpleName}") }
        }
    }

    private suspend fun rebuild(download: Boolean) = rebuilding.withLock { rebuildNow(download) }

    /** Whole or not at all: half a script list would run as one. */
    private fun keep(text: String, file: File) {
        val fresh = File(file.path + ".tmp")
        SafeFile.writeWhole(fresh, text.toByteArray())
        SafeFile.replace(fresh, file)
    }

    private suspend fun rebuildNow(download: Boolean) = withContext(Dispatchers.IO) {
        val p = context.userScripts.data.first()
        val rules = parse(p[rulesKey].orEmpty())
        val urls = p[sourcesKey].orEmpty().lines().map { it.trim() }.filter { it.startsWith("https://") }
        if (download && urls.isNotEmpty()) _status.value = Status.Loading
        val failed = mutableListOf<String>()
        val resources = HashMap<String, String>()
        dir.mkdirs()
        for (url in urls) {
            val file = File(dir, sha(url) + ".js")
            if (download || !file.exists()) {
                val problem = runCatching {
                    http.newCall(Request.Builder().url(url).build()).execute().use { r ->
                        if (r.isSuccessful) { keep(r.body.text(), file); null } else "HTTP ${r.code}"
                    }
                }.getOrElse { it.javaClass.simpleName } // the kind only: the exception's text names the list's address
                if (problem != null) {
                    failed += url
                    DebugLog.warn(TAG, "Script list not loaded ($problem)")
                }
            }
            if (file.exists()) resources += resourcesOf(url.substringAfterLast('/').substringBefore('?'), file.readText())
        }
        val unknown = mutableListOf<String>()
        compiled = rules.mapNotNull { r ->
            val code = build(r, resources)
            if (code == null) unknown += r.name
            code?.let { r to it }
        }
        _status.value = Status.Ready(resources.size, compiled.size, unknown.distinct(), failed)
    }

    companion object {
        private const val TAG = "scripts"

        /** The app's instance (created at start, UltravioletApp), for WebViews made outside Hilt. */
        @Volatile private var active: UserScripts? = null

        /** [install] on the app's instance, if it exists yet. */
        fun installInto(view: WebView) { active?.install(view) }

        /** The `##+js(…)` lines of [text]; comments (`!`, `#`) and other filters are skipped. Pure. */
        fun parse(text: String): List<ScriptRule> = text.lines().mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("!") || line.startsWith("# ")) return@mapNotNull null
            val at = line.indexOf("##+js(")
            if (at < 0 || !line.endsWith(")")) return@mapNotNull null
            val listed = line.substring(0, at).split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            val domains = listed.filterNot { it.startsWith("~") }
            // Only exclusions ("~twitch.tv"): WebView origin rules can't leave a site out, so the rule is skipped
            // rather than run everywhere, the excluded sites included.
            if (domains.isEmpty() && listed.isNotEmpty()) return@mapNotNull null
            val parts = splitArgs(line.substring(at + 6, line.length - 1))
            val name = parts.firstOrNull()?.removeSuffix(".js")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            ScriptRule(domains, name, parts.drop(1))
        }

        /** Arguments split at commas, `\,` keeping one; quotes around an argument removed. */
        internal fun splitArgs(s: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length && s[i + 1] == ',') { cur.append(','); i += 2; continue }
                if (c == ',') { out += cur.toString(); cur.clear() } else cur.append(c)
                i++
            }
            out += cur.toString()
            return out.map { a -> a.trim().let { if (it.length >= 2 && (it[0] == '"' || it[0] == '\'') && it.last() == it[0]) it.substring(1, it.length - 1) else it } }
        }

        /**
         * The resources in a uBO resource file: sections that start with a `name.js text/javascript` (or
         * `application/javascript`) line; a file without such lines is one resource named after [fileName]. The
         * file's own name (without .js) also names its first resource, so `+js(vaft-ublock-origin)` finds
         * vaft-ublock-origin.js. Pure.
         */
        fun resourcesOf(fileName: String, text: String): Map<String, String> {
            val header = Regex("""^([\w.\-]+?)(?:\.js)?\s+(?:text|application)/javascript\s*$""")
            val out = LinkedHashMap<String, String>()
            var name: String? = null
            val body = StringBuilder()
            fun flush() { name?.let { out[it] = body.toString().trim() }; body.clear() }
            for (line in text.lines()) {
                val m = header.find(line.trim())
                if (m != null) { flush(); name = m.groupValues[1] } else if (name != null) body.appendLine(line)
            }
            flush()
            val own = fileName.removeSuffix(".js")
            if (out.isEmpty()) return mapOf(own to text)
            if (own.isNotBlank() && own !in out) out[own] = out.values.first()
            return out
        }

        /** The script for [rule]: a built-in scriptlet, or a resource with its arguments filled in; null if unknown. */
        fun build(rule: ScriptRule, resources: Map<String, String>): String? {
            val code = Scriptlets.code(rule.name, rule.args)
                ?: resources[rule.name]?.let { r -> rule.args.foldIndexed(r) { i, acc, a -> acc.replace("{{${i + 1}}}", a.replace("\\", "\\\\").replace("'", "\\'")) } }
                ?: return null
            return "try {\n$code\n} catch (e) { console.warn('user script ${rule.name.replace("'", "")}', e); }"
        }

        /** WebView origin rules for [domains]: the domain and its subdomains, over HTTPS. None named: twitch.tv only,
         * as the signed-in web views also show others' pages (the payment provider's in a checkout). */
        fun originRules(domains: List<String>): Set<String> =
            domains.ifEmpty { listOf("twitch.tv") }.flatMap { listOf("https://$it", "https://*.$it") }.toSet()

        private fun sha(s: String): String = s.encodeUtf8().sha256().hex().take(16)
    }
}
